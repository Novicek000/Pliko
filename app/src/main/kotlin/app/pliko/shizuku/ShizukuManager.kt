package app.pliko.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import app.pliko.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import rikka.shizuku.Shizuku
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

enum class ShizukuState { NOT_INSTALLED, NOT_RUNNING, NO_PERMISSION, READY }

/** Tracks Shizuku and keeps the [FileService] bound while it is usable. */
class ShizukuManager(private val context: Context) {
    private val _state = MutableStateFlow(ShizukuState.NOT_RUNNING)
    val state: StateFlow<ShizukuState> = _state

    @Volatile private var service: IFileService? = null
    private var bound = false
    private val lock = Object()

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(context.packageName, FileService::class.java.name))
            .daemon(false)
            .processNameSuffix("files")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder != null && binder.pingBinder()) {
                service = IFileService.Stub.asInterface(binder)
                synchronized(lock) { lock.notifyAll() }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            bound = false
        }
    }

    private val binderReceived = Shizuku.OnBinderReceivedListener { refresh() }
    private val binderDead = Shizuku.OnBinderDeadListener {
        service = null
        bound = false
        refresh()
    }
    private val permissionResult = Shizuku.OnRequestPermissionResultListener { _, _ -> refresh() }

    fun start() {
        Shizuku.addBinderReceivedListenerSticky(binderReceived)
        Shizuku.addBinderDeadListener(binderDead)
        Shizuku.addRequestPermissionResultListener(permissionResult)
        refresh()
    }

    fun isInstalled(): Boolean = runCatching {
        context.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0); true
    }.getOrDefault(false)

    fun refresh() {
        _state.value = when {
            !Shizuku.pingBinder() -> if (isInstalled()) ShizukuState.NOT_RUNNING else ShizukuState.NOT_INSTALLED
            Shizuku.isPreV11() -> ShizukuState.NOT_RUNNING
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> ShizukuState.NO_PERMISSION
            else -> ShizukuState.READY
        }
    }

    fun requestPermission() {
        if (Shizuku.pingBinder() && Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            if (!Shizuku.shouldShowRequestPermissionRationale()) Shizuku.requestPermission(REQUEST_CODE)
        }
        refresh()
    }

    fun openShizukuApp() {
        val intent = context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
            ?: android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://shizuku.rikka.app/download/"))
        context.startActivity(intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Returns the bound service, binding (and waiting up to 5 s) if needed. Null when unavailable. */
    fun service(): IFileService? {
        service?.takeIf { it.asBinder().pingBinder() }?.let { return it }
        refresh()
        if (_state.value != ShizukuState.READY) return null
        synchronized(lock) {
            if (!bound) {
                runCatching { Shizuku.bindUserService(args, connection) }.onFailure { return null }
                bound = true
            }
            val latch = CountDownLatch(1)
            val deadline = System.currentTimeMillis() + 5000
            while (service == null && System.currentTimeMillis() < deadline) lock.wait(250)
            latch.countDown()
        }
        return service
    }

    /** Shizuku hands its binder over a moment after Pliko's process starts: waits up to [ms] for it. */
    suspend fun awaitReady(ms: Long): Boolean {
        refresh()
        return kotlinx.coroutines.withTimeoutOrNull(ms) { state.first { it == ShizukuState.READY } } != null
    }

    fun ready(): Boolean = _state.value == ShizukuState.READY

    companion object {
        const val REQUEST_CODE = 4711
        @Suppress("unused") private val unused = TimeUnit.SECONDS
    }
}
