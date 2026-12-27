package app.pliko.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Keeps the list of storage volumes current: memory cards and USB drives appear and
 * disappear as soon as Android mounts or removes them.
 */
class StorageMonitor(private val context: Context, private val repo: StorageRepository, private val scope: CoroutineScope) {
    private val _volumes = MutableStateFlow<List<StorageVolumeInfo>>(emptyList())
    val volumes: StateFlow<List<StorageVolumeInfo>> = _volumes

    /** True for a path on a USB drive: files deleted there do not go to the trash. */
    fun isOnUsb(path: String): Boolean = _volumes.value.any { it.isUsb && it.sourceId == "local" && it.path.isNotEmpty() && (path == it.path || path.startsWith(it.path + "/")) }

    /** Label of a card or drive that was just connected (for a short message). */
    private val _attached = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val attached: SharedFlow<String> = _attached

    private var pending: Job? = null
    private var started = false

    fun start() {
        if (started) return
        started = true
        val filter = IntentFilter().apply {
            listOf(
                Intent.ACTION_MEDIA_MOUNTED, Intent.ACTION_MEDIA_UNMOUNTED, Intent.ACTION_MEDIA_REMOVED,
                Intent.ACTION_MEDIA_BAD_REMOVAL, Intent.ACTION_MEDIA_EJECT, Intent.ACTION_MEDIA_UNMOUNTABLE,
                Intent.ACTION_MEDIA_CHECKING, Intent.ACTION_MEDIA_NOFS,
            ).forEach { addAction(it) }
            addDataScheme("file")
        }
        runCatching {
            ContextCompat.registerReceiver(context, object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) = refresh(delayMs = 300, measure = false)
            }, filter, ContextCompat.RECEIVER_EXPORTED)
        }
        // USB drives that Android hides from apps send no media broadcasts to us: watch the USB port
        // itself, and look again a few times while the drive is being mounted.
        runCatching {
            val usb = IntentFilter().apply {
                addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            }
            ContextCompat.registerReceiver(context, object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) {
                    if (intent.action == UsbManager.ACTION_USB_DEVICE_DETACHED) app.pliko.storage.UsbDrives.ejected.clear()
                    refreshSoon()
                }
            }, usb, ContextCompat.RECEIVER_EXPORTED)
        }
        if (Build.VERSION.SDK_INT >= 30) {
            runCatching {
                context.getSystemService(StorageManager::class.java).registerStorageVolumeCallback(
                    context.mainExecutor,
                    object : StorageManager.StorageVolumeCallback() {
                        override fun onStateChanged(volume: StorageVolume) = refresh(delayMs = 300, measure = false)
                    },
                )
            }
        }
        refresh()
    }

    private var settle: Job? = null

    /** Refreshes now and again while a newly attached drive is still being mounted. */
    fun refreshSoon() {
        settle?.cancel()
        settle = scope.launch {
            for (wait in listOf(500L, 1500L, 3000L, 5000L)) {
                delay(wait)
                refresh(measure = false)
            }
        }
    }

    /**
     * Re-reads the volumes (debounced: several broadcasts arrive for one change). Without [measure] a hidden
     * USB drive keeps its last known size: measuring opens a file on it, and Android closes apps that have
     * one open while the drive is being ejected, which is exactly when most of the broadcasts arrive.
     */
    fun refresh(delayMs: Long = 0, measure: Boolean = true) {
        pending?.cancel()
        pending = scope.launch(Dispatchers.IO) {
            if (delayMs > 0) delay(delayMs)
            val before = _volumes.value
            val now = runCatching { repo.volumes(includeUnmounted = true, measure = measure) }.getOrDefault(before)
            _volumes.value = now
            if (before.isNotEmpty()) {
                now.filter { v -> v.isRemovable && before.none { it.key == v.key && it.state == v.state && it.needsAccess == v.needsAccess } && (v.mounted || v.needsAccess) }
                    .forEach { _attached.tryEmit(it.label) }
            }
        }
    }
}
