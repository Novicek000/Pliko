package app.pliko.data

import android.content.Context
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.os.Build
import app.pliko.R
import app.pliko.storage.SafFileSource
import app.pliko.storage.UsbDrives
import java.io.File
import java.util.concurrent.ConcurrentHashMap

data class StorageVolumeInfo(
    val label: String,
    val path: String,
    val totalBytes: Long,
    val freeBytes: Long,
    val isPrimary: Boolean,
    val isRemovable: Boolean,
    /** Environment.MEDIA_* state; removable volumes may be "unmountable" (unsupported format). */
    val state: String = Environment.MEDIA_MOUNTED,
    val uuid: String? = null,
    /** "local" for volumes with a normal path, "usb:<uuid>" for drives read through the system picker. */
    val sourceId: String = "local",
    /** A USB drive is plugged in but hidden from apps: the user has to pick it once in the system picker. */
    val needsAccess: Boolean = false,
    /** Android says it is connected through USB (see [UsbDrives.isUsbVolume]). */
    val usb: Boolean = false,
) {
    val mounted: Boolean get() = !needsAccess && (state == Environment.MEDIA_MOUNTED || state == Environment.MEDIA_MOUNTED_READ_ONLY)
    /** A USB drive (OTG) rather than a memory card. */
    val isUsb: Boolean get() = isRemovable && (usb || needsAccess || sourceId.startsWith(UsbDrives.PREFIX) || label.contains("USB", ignoreCase = true))
    val key: String get() = if (needsAccess) NEEDS_ACCESS_KEY else uuid ?: path.ifEmpty { label }

    companion object {
        const val NEEDS_ACCESS_KEY = "usb-needs-access"
    }
    val usedBytes: Long get() = (totalBytes - freeBytes).coerceAtLeast(0)
    val usedFraction: Float get() = if (totalBytes <= 0) 0f else usedBytes.toFloat() / totalBytes
}

class StorageRepository(private val context: Context) {
    val primaryRoot: String get() = Environment.getExternalStorageDirectory().absolutePath

    /**
     * Storage volumes with a file path. [includeUnmounted] adds unreadable cards/drives and USB drives
     * that are hidden from apps (path "/" in their own "usb:" source, or a placeholder asking for access).
     */
    fun volumes(includeUnmounted: Boolean = false, measure: Boolean = true): List<StorageVolumeInfo> {
        val sm = context.getSystemService(StorageManager::class.java)
        val result = mutableListOf<StorageVolumeInfo>()
        val volumes = sm?.storageVolumes.orEmpty()
        // Safely ejected but not pulled out yet (or just being mounted): nothing to read and nothing wrong with them.
        val idle = mutableListOf<StorageVolumeInfo>()
        for (v in volumes) {
            if (v.uuid != null && v.uuid in UsbDrives.debugHiddenUuids) continue
            if (v.uuid != null && v.uuid in UsbDrives.ejecting) {
                idle += StorageVolumeInfo(v.getDescription(context) ?: "", "", 0, 0, false, v.isRemovable, v.state, v.uuid)
                continue
            }
            if (v.state != Environment.MEDIA_MOUNTED && v.state != Environment.MEDIA_MOUNTED_READ_ONLY) {
                // A plugged-in card or USB drive Android can't read (e.g. NTFS): show it so it can be formatted.
                if (includeUnmounted && v.isRemovable) {
                    val info = StorageVolumeInfo(v.getDescription(context) ?: "", "", 0, 0, false, true, v.state, v.uuid)
                    when (v.state) {
                        Environment.MEDIA_UNMOUNTABLE, Environment.MEDIA_NOFS -> result += info
                        Environment.MEDIA_UNMOUNTED, Environment.MEDIA_CHECKING, "ejecting" -> idle += info
                    }
                }
                continue
            }
            val dir: File = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> v.directory
                v.isPrimary -> Environment.getExternalStorageDirectory()
                else -> v.uuid?.let { File("/storage/$it") }
            } ?: continue
            val stat = runCatching { StatFs(dir.absolutePath) }.getOrNull() ?: continue
            result += StorageVolumeInfo(
                label = v.getDescription(context) ?: dir.name,
                path = dir.absolutePath,
                totalBytes = stat.totalBytes,
                freeBytes = stat.availableBytes,
                isPrimary = v.isPrimary,
                isRemovable = v.isRemovable,
                state = v.state,
                uuid = v.uuid,
                usb = v.isRemovable && UsbDrives.isUsbVolume(context, v.uuid),
            )
        }
        if (result.none { it.isPrimary }) {
            val dir = Environment.getExternalStorageDirectory()
            val stat = StatFs(dir.absolutePath)
            result.add(0, StorageVolumeInfo("", dir.absolutePath, stat.totalBytes, stat.availableBytes, true, false))
        }
        if (includeUnmounted) result += hiddenUsbDrives(result + idle, measure)
        return result.sortedByDescending { it.isPrimary }
    }

    /** Last known size of each hidden drive, so an empty drive is measured (with a temp file) only once. */
    private val usbSpace = ConcurrentHashMap<String, Pair<Long, Long>>()

    /**
     * USB drives that Android keeps hidden from apps (see [UsbDrives]): the ones the user already
     * granted are listed as normal volumes, and a plugged-in drive without access gets a
     * placeholder that asks for it.
     */
    private fun hiddenUsbDrives(visible: List<StorageVolumeInfo>, measure: Boolean): List<StorageVolumeInfo> {
        val out = mutableListOf<StorageVolumeInfo>()
        var ejected = 0
        val known = visible.mapNotNull { it.uuid?.lowercase() }.toSet()
        for ((uuid, tree) in UsbDrives.grantedTrees(context)) {
            if (uuid.lowercase() in known) continue
            // Being ejected right now: not even a look (see VolumeJobs).
            if (uuid in UsbDrives.ejecting) { ejected++; continue }
            val src = SafFileSource(context, uuid, tree)
            if (!src.available()) {
                if (uuid in UsbDrives.ejected) ejected++
                continue
            }
            UsbDrives.ejected -= uuid // mounted again without being pulled out
            val space = usbSpace[uuid]?.takeIf { !measure } ?: src.space(probe = !usbSpace.containsKey(uuid))?.also { usbSpace[uuid] = it } ?: usbSpace[uuid]
            out += StorageVolumeInfo(
                label = src.rootName()?.takeIf { it.isNotBlank() } ?: context.getString(R.string.usb_drive),
                path = "/",
                totalBytes = space?.first ?: 0,
                freeBytes = space?.second ?: 0,
                isPrimary = false,
                isRemovable = true,
                uuid = uuid,
                sourceId = UsbDrives.sourceId(uuid),
            )
        }
        val plugged = UsbDrives.massStorageCount(context)
        // An ejected drive waiting to be pulled out needs no access either. Visible removable volumes that aren't SD cards are USB drives the system already shows us.
        val reachable = out.size + ejected + visible.count { it.isRemovable && !it.label.contains("SD", ignoreCase = true) }
        if (plugged > reachable) {
            out += StorageVolumeInfo(
                label = context.getString(R.string.usb_drive), path = "", totalBytes = 0, freeBytes = 0,
                isPrimary = false, isRemovable = true, needsAccess = true,
            )
        }
        return out
    }

    fun downloadsPath(): String =
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath

    fun bluetoothPath(): String? = listOf(
        File(primaryRoot, "Download/Bluetooth"),
        File(primaryRoot, "Bluetooth"),
    ).firstOrNull { it.isDirectory }?.absolutePath
}
