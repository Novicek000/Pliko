package app.pliko.storage

import android.content.Context
import android.system.Os
import android.widget.Toast
import app.pliko.AppContainer
import app.pliko.R
import app.pliko.data.StorageVolumeInfo
import app.pliko.media.MusicPlayer
import app.pliko.transfer.Transfers
import app.pliko.ui.Navigator
import app.pliko.ui.browser.FileClipboard
import app.pliko.util.MainToast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Ejects and formats drives without taking Pliko down with them. While unmounting a drive Android kills
 * every process that has a file open on it, and also every process in the middle of a call to the system's
 * documents provider when that provider is killed. So Pliko first goes back to its home screen, closes
 * everything it has open on the drive and stops looking at it, and only then asks for the unmount.
 */
class VolumeJobs(private val context: Context, private val container: AppContainer) {
    private val _busy = MutableStateFlow<Int?>(null)
    /** Text (string resource) of the job that is running, for the dialog over the home screen. */
    val busy: StateFlow<Int?> = _busy

    /** Goes to the home screen and runs [action] with nothing of Pliko's open on [volume]. */
    fun run(volume: StorageVolumeInfo, navigator: Navigator, message: Int, done: Int, ejects: Boolean, action: () -> Result<Unit>) {
        if (_busy.value != null) return
        _busy.value = message
        container.scope.launch(Dispatchers.Main) {
            val uuid = volume.uuid
            val result = runCatching {
                // Files are being copied to or from the drive: that has to end first.
                if (uuid != null && Transfers.busy && withContext(Dispatchers.IO) { usedDuring(uuid, 600) }) error(context.getString(R.string.volume_in_use))
                if (uuid != null) UsbDrives.ejecting += uuid
                navigator.goHome()
                if (uuid != null) {
                    letGo(volume, uuid)
                    if (!withContext(Dispatchers.IO) { waitUntilFree(uuid) }) error(context.getString(R.string.volume_in_use))
                }
                withContext(Dispatchers.IO) { action() }.getOrThrow()
                if (ejects && uuid != null) UsbDrives.ejected += uuid
            }
            if (uuid != null) UsbDrives.ejecting -= uuid
            _busy.value = null
            container.storageMonitor.refresh(delayMs = 1500)
            val text = if (result.isSuccess) context.getString(done) else context.getString(R.string.volume_failed, result.exceptionOrNull()?.message ?: "")
            MainToast.makeText(context, text, Toast.LENGTH_LONG).show()
        }
    }

    /** Closes what can outlive the screens: music from the drive and files waiting on the clipboard. */
    private suspend fun letGo(volume: StorageVolumeInfo, uuid: String) {
        fun onDrive(sourceId: String, path: String) =
            if (volume.sourceId == "local") sourceId == "local" && path.startsWith(volume.path.trimEnd('/') + "/") else sourceId == volume.sourceId
        if (MusicPlayer.active.value && MusicPlayer.current()?.queue.orEmpty().any { onDrive(it.sourceId, it.path) }) MusicPlayer.close(context)
        val clip = FileClipboard.current ?: return
        val archive = clip.source.id.startsWith("archive:")
        if (clip.items.any { onDrive(clip.source.id, it.path) } || (archive && withContext(Dispatchers.IO) { hasOpenFiles(uuid) })) {
            FileClipboard.set(container.sources, null)
        }
    }

    private suspend fun usedDuring(uuid: String, ms: Long): Boolean {
        repeat((ms / 50).toInt()) {
            if (inUse(uuid)) return true
            delay(50)
        }
        return false
    }

    /** Waits up to 5 s for reads that were under way and for closed screens to let go of the drive. */
    private suspend fun waitUntilFree(uuid: String): Boolean {
        var free = 0
        repeat(50) { i ->
            if (inUse(uuid)) free = 0 else if (++free >= 3) return true
            // A stream nobody closed is closed when it is collected.
            if (i % 10 == 5 && free == 0) Runtime.getRuntime().gc()
            delay(100)
        }
        return false
    }

    private fun inUse(uuid: String) = UsbDrives.callsRunning(uuid) || hasOpenFiles(uuid)

    companion object {
        /** True when this process has a file open on the drive (what Android kills processes for). */
        fun hasOpenFiles(uuid: String): Boolean = File("/proc/self/fd").list().orEmpty().any { fd ->
            val target = runCatching { Os.readlink("/proc/self/fd/$fd") }.getOrNull() ?: return@any false
            target.contains("/$uuid/", ignoreCase = true) || target.endsWith("/$uuid", ignoreCase = true)
        }
    }
}
