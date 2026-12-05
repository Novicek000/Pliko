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
) {
    val usedBytes: Long get() = (totalBytes - freeBytes).coerceAtLeast(0)
    val usedFraction: Float get() = if (totalBytes <= 0) 0f else usedBytes.toFloat() / totalBytes
}

class StorageRepository(private val context: Context) {
    val primaryRoot: String get() = Environment.getExternalStorageDirectory().absolutePath

    fun volumes(): List<StorageVolumeInfo> {
        val sm = context.getSystemService(StorageManager::class.java)
        val result = mutableListOf<StorageVolumeInfo>()
        val volumes = sm?.storageVolumes.orEmpty()
        for (v in volumes) {
            if (v.state != Environment.MEDIA_MOUNTED && v.state != Environment.MEDIA_MOUNTED_READ_ONLY) continue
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
