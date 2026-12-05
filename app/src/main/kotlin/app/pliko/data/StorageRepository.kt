package app.pliko.data

import android.content.Context
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.os.Build
import java.io.File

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
) {
    val mounted: Boolean get() = state == Environment.MEDIA_MOUNTED || state == Environment.MEDIA_MOUNTED_READ_ONLY
    /** A USB drive (OTG) rather than a memory card, guessed from the system's description. */
    val isUsb: Boolean get() = isRemovable && label.contains("USB", ignoreCase = true)
    val key: String get() = uuid ?: path.ifEmpty { label }
    val usedBytes: Long get() = (totalBytes - freeBytes).coerceAtLeast(0)
    val usedFraction: Float get() = if (totalBytes <= 0) 0f else usedBytes.toFloat() / totalBytes
}

class StorageRepository(private val context: Context) {
    val primaryRoot: String get() = Environment.getExternalStorageDirectory().absolutePath

    fun volumes(includeUnmounted: Boolean = false): List<StorageVolumeInfo> {
        val sm = context.getSystemService(StorageManager::class.java)
        val result = mutableListOf<StorageVolumeInfo>()
        val volumes = sm?.storageVolumes.orEmpty()
        for (v in volumes) {
            if (v.state != Environment.MEDIA_MOUNTED && v.state != Environment.MEDIA_MOUNTED_READ_ONLY) {
                // A plugged-in card or USB drive Android can't read (e.g. NTFS): show it so it can be formatted.
                if (includeUnmounted && v.isRemovable && v.state in listOf(Environment.MEDIA_UNMOUNTABLE, Environment.MEDIA_UNMOUNTED, Environment.MEDIA_CHECKING, Environment.MEDIA_NOFS)) {
                    result += StorageVolumeInfo(v.getDescription(context) ?: "", "", 0, 0, false, true, v.state, v.uuid)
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
            )
        }
        if (result.none { it.isPrimary }) {
            val dir = Environment.getExternalStorageDirectory()
            val stat = StatFs(dir.absolutePath)
            result.add(0, StorageVolumeInfo("", dir.absolutePath, stat.totalBytes, stat.availableBytes, true, false))
        }
        return result.sortedByDescending { it.isPrimary }
    }

    fun downloadsPath(): String =
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath

    fun bluetoothPath(): String? = listOf(
        File(primaryRoot, "Download/Bluetooth"),
        File(primaryRoot, "Bluetooth"),
    ).firstOrNull { it.isDirectory }?.absolutePath
}
