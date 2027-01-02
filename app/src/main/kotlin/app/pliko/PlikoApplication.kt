package app.pliko

import app.pliko.root.RootShell
import app.pliko.root.RootStorageSource
import app.pliko.sync.SyncScheduler
import app.pliko.server.ServerPower
import app.pliko.cache.AppCache
import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.VideoFrameDecoder
import app.pliko.core.fs.FileOperations
import app.pliko.core.fs.LocalFileSource
import app.pliko.data.AppSettings
import app.pliko.data.MediaRepository
import app.pliko.data.StorageRepository
import app.pliko.data.StorageMonitor
import app.pliko.storage.VolumeAdmin
import app.pliko.storage.VolumeJobs
import app.pliko.data.TagsRepository
import app.pliko.data.UpdateChecker
import app.pliko.data.CloudStore
import app.pliko.data.ServerStore
import app.pliko.data.SmartLocalSource
import app.pliko.data.SourceRegistry
import app.pliko.data.SyncStore
import app.pliko.data.TrashRepository
import app.pliko.server.LocalServers
import app.pliko.shizuku.ShizukuFileSource
import app.pliko.shizuku.ShizukuManager
import app.pliko.update.SilentUpdate
import app.pliko.vault.VaultManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

class PlikoApplication : Application(), ImageLoaderFactory {
    lateinit var container: AppContainer
        private set

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(app.pliko.i18n.AppLanguage.wrap(newBase))
    }

    override fun onCreate() {
        super.onCreate()
        app.pliko.util.CrashLog.install(this)
        container = AppContainer(this)
        app.pliko.util.Format.init(this)
        app.pliko.util.AppVisibility.install(this)
        container.start()
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .components { add(VideoFrameDecoder.Factory()) }
        .crossfade(true)
        .build()
}

/** Tiny manual DI container: one instance of each service for the whole app. */
class AppContainer(private val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = AppSettings(app)
    val shizuku = ShizukuManager(app)
    val plainLocal = LocalFileSource()
    val localSource = SmartLocalSource(
        plainLocal,
        ShizukuFileSource(shizuku),
        useShizuku = { settings.current.useShizuku },
        shizukuReady = { shizuku.ready() },
        rootStorage = RootStorageSource(),
        useRoot = { settings.current.rootEnabled && RootShell.available() },
        rootKnownReady = { settings.current.rootEnabled && RootShell.known != false },
    )
    val http = OkHttpClient()
    val servers = ServerStore(app)
    val clouds = CloudStore(app)
    val syncJobs = SyncStore(app)
    val sources = SourceRegistry(app, localSource, servers, clouds, settings, http)
    val trash = TrashRepository(app)
    val vault = VaultManager(app)
    val localServers = LocalServers(app, this)
    val fileOperations = FileOperations()
    val storage = StorageRepository(app)
    val storageMonitor = StorageMonitor(app, storage, scope)
    val volumeAdmin = VolumeAdmin(this)
    val volumeJobs = VolumeJobs(app, this)
    val media = MediaRepository(app)
    val tags = TagsRepository(app)
    val updates = UpdateChecker(app)

    fun start() {
        scope.launch {
            settings.flow.collect {
                val before = settings.current
                settings.current = it
                if (before.syncOnlyCharging != it.syncOnlyCharging) SyncScheduler.reschedule(app, syncJobs.items.value)
                if (before.silentUpdates != it.silentUpdates || before.autoCheckUpdates != it.autoCheckUpdates || before.updateIntervalHours != it.updateIntervalHours) {
                    runCatching { SilentUpdate.schedule(app, it) }
                }
                if (before.serverPowerSaving != it.serverPowerSaving && localServers.state.value.anyRunning) {
                    ServerPower.serversRunning(app, it.serverPowerSaving)
                }
                if (trash.retentionDays != it.trashDays) {
                    trash.retentionDays = it.trashDays
                    runCatching { trash.purgeExpired() }
                }
            }
        }
        // Ask su once in the background, so Android/data via root needs no wait on the UI thread later.
        scope.launch(Dispatchers.IO) {
            if (settings.flow.first().rootEnabled) runCatching { RootShell.available() }
        }
        runCatching { shizuku.start() }
        sources.vaultSource = { vault.sourceIfUnlocked() }
        scope.launch(Dispatchers.IO) { runCatching { trash.purgeExpired() } }
        SyncScheduler.reschedule(app, syncJobs.items.value)
        runCatching { AppCache.schedule(app) }
        storageMonitor.start()
    }
}
