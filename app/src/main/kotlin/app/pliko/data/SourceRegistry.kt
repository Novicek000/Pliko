package app.pliko.data

import android.content.Context
import app.pliko.BuildConfig
import app.pliko.core.archive.ArchiveFileSource
import app.pliko.core.cloud.CloudAccount
import app.pliko.core.cloud.CloudProvider
import app.pliko.core.cloud.CloudSources
import app.pliko.core.cloud.OAuth
import app.pliko.core.cloud.OAuthConfig
import app.pliko.core.fs.FileSource
import app.pliko.core.net.NetworkSources
import app.pliko.core.net.ServerConfig
import app.pliko.root.RootFileSource
import app.pliko.storage.SafFileSource
import app.pliko.storage.UsbDrives
import okhttp3.OkHttpClient
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Resolves source ids ("local", "root", "net:<id>", "cloud:<id>", "archive:<id>", "vault"). */
class SourceRegistry(
    private val context: Context,
    val local: SmartLocalSource,
    private val servers: ServerStore,
    private val clouds: CloudStore,
    private val settings: AppSettings,
    val http: OkHttpClient,
) {
    private val cache = ConcurrentHashMap<String, FileSource>()
    private val archives = ConcurrentHashMap<String, ArchiveFileSource>()
    val root = RootFileSource()
    var vaultSource: (() -> FileSource?)? = null

    private val tempDir get() = File(context.cacheDir, "upload").also { it.mkdirs() }

    fun get(id: String): FileSource? = when {
        id == "local" -> local
        id == "root" -> root
        id == "vault" -> vaultSource?.invoke()
        id.startsWith("archive:") -> archives[id]
        id.startsWith("net:") -> cache.getOrPut(id) {
            val cfg = servers.items.value.firstOrNull { it.sourceId == id } ?: return null
            NetworkSources.create(cfg, tempDir)
        }
        id.startsWith("cloud:") -> cache.getOrPut(id) {
            val acc = clouds.items.value.firstOrNull { it.sourceId == id } ?: return null
            CloudSources.create(acc, oauthConfig(acc.provider), http, tempDir) { tokens -> clouds.updateTokens(acc.id, tokens) }
        }
        id.startsWith(UsbDrives.PREFIX) -> {
            val uuid = id.removePrefix(UsbDrives.PREFIX)
            cache[id] ?: UsbDrives.grantedTrees(context)[uuid]?.let { tree ->
                SafFileSource(context, uuid, tree).also { cache[id] = it }
            }
        }
        else -> null
    }

    fun server(id: String): ServerConfig? = servers.items.value.firstOrNull { it.sourceId == id }
    fun cloud(id: String): CloudAccount? = clouds.items.value.firstOrNull { it.sourceId == id }

    /** Drops a cached connection (after editing a server, signing out...). */
    fun invalidate(id: String) {
        cache.remove(id)?.let { s -> Thread { runCatching { s.close() } }.start() }
    }

    fun registerArchive(source: ArchiveFileSource): String {
        archives[source.id] = source
        return source.id
    }

    fun newArchiveId() = "archive:" + UUID.randomUUID()

    private val archiveUsers = HashMap<String, Int>()
    private val archiveClosePending = HashSet<String>()

    /**
     * Keeps an opened archive alive while a background operation (extracting, copying out...) reads
     * from it, even if its screen is closed meanwhile. Pair with [releaseArchive].
     */
    fun holdArchive(id: String) {
        if (!id.startsWith("archive:")) return
        synchronized(archiveUsers) { archiveUsers[id] = (archiveUsers[id] ?: 0) + 1 }
    }

    fun releaseArchive(id: String) {
        if (!id.startsWith("archive:")) return
        val close = synchronized(archiveUsers) {
            val left = (archiveUsers[id] ?: 1) - 1
            if (left > 0) { archiveUsers[id] = left; false } else {
                archiveUsers.remove(id)
                archiveClosePending.remove(id)
            }
        }
        if (close) archives.remove(id)?.let { runCatching { it.close() } }
    }

    /** Closes an archive, or once its last background operation ends when one is still running. */
    fun closeArchive(id: String) {
        val inUse = synchronized(archiveUsers) {
            ((archiveUsers[id] ?: 0) > 0).also { if (it) archiveClosePending += id }
        }
        if (!inUse) archives.remove(id)?.let { runCatching { it.close() } }
    }

    fun clientId(provider: CloudProvider): String {
        val s = settings.current
        return when (provider) {
            CloudProvider.DROPBOX -> s.dropboxKey.ifBlank { BuildConfig.DROPBOX_APP_KEY }
            CloudProvider.GOOGLE_DRIVE -> s.googleClientId.ifBlank { BuildConfig.GOOGLE_CLIENT_ID }
            CloudProvider.ONEDRIVE -> s.oneDriveClientId.ifBlank { BuildConfig.ONEDRIVE_CLIENT_ID }
            CloudProvider.OWNCLOUD -> ""
        }
    }

    fun oauthConfig(provider: CloudProvider): OAuthConfig? {
        if (provider == CloudProvider.OWNCLOUD) return null
        val id = clientId(provider).ifBlank { return null }
        val secret = if (provider == CloudProvider.GOOGLE_DRIVE) settings.current.googleClientSecret.ifBlank { BuildConfig.GOOGLE_CLIENT_SECRET } else null
        return OAuth.config(provider, id, secret)
    }

    /** Human label for a source id, used in titles and pickers. */
    fun label(id: String): String? = when {
        id.startsWith("net:") -> server(id)?.name
        id.startsWith("cloud:") -> cloud(id)?.name
        else -> null
    }
}
