package app.pliko.data

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.FileTypes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

enum class Category { PHOTOS, VIDEOS, AUDIO, DOCUMENTS, APK, ARCHIVES }

data class RecentFile(val entry: FileEntry, val addedMillis: Long)

/** Reads categories and recent files from MediaStore (fast, indexed by Android). */
class MediaRepository(private val context: Context) {
    private val filesUri: Uri = MediaStore.Files.getContentUri("external")

    @Suppress("DEPRECATION")
    private val projection = arrayOf(
        MediaStore.MediaColumns.DATA,
        MediaStore.MediaColumns.DISPLAY_NAME,
        MediaStore.MediaColumns.SIZE,
        MediaStore.MediaColumns.DATE_MODIFIED,
        MediaStore.MediaColumns.DATE_ADDED,
    )

    private fun extensionSelection(exts: Collection<String>): Pair<String, Array<String>> {
        val sel = exts.joinToString(" OR ") { "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?" }
        return "($sel)" to exts.map { "%.$it" }.toTypedArray()
    }

    private fun query(category: Category): Triple<Uri, String?, Array<String>?> = when (category) {
        Category.PHOTOS -> Triple(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, null, null)
        Category.VIDEOS -> Triple(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, null, null)
        Category.AUDIO -> Triple(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, null, null)
        Category.DOCUMENTS -> extensionSelection(FileTypes.documentExtensions).let { Triple(filesUri, it.first, it.second) }
        Category.APK -> Triple(filesUri, "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?", arrayOf("%.apk"))
        Category.ARCHIVES -> extensionSelection(FileTypes.archiveExtensions).let { Triple(filesUri, it.first, it.second) }
    }

    suspend fun count(category: Category): Int = withContext(Dispatchers.IO) {
        val (uri, sel, args) = query(category)
        runCatching {
            context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), sel, args, null)?.use { it.count }
        }.getOrNull() ?: 0
    }

    suspend fun files(category: Category): List<FileEntry> = withContext(Dispatchers.IO) {
        val (uri, sel, args) = query(category)
        read(uri, sel, args, "${MediaStore.MediaColumns.DATE_MODIFIED} DESC").map { it.entry }.distinctBy { it.path }
    }

    /** Files added in the last [days] days, newest first. */
    suspend fun recent(days: Int = 30, limit: Int = 400): List<RecentFile> = withContext(Dispatchers.IO) {
        val since = System.currentTimeMillis() / 1000 - days * 24L * 3600
        val sel = "${MediaStore.MediaColumns.DATE_ADDED} >= ? AND ${MediaStore.Files.FileColumns.MEDIA_TYPE} != ? AND ${MediaStore.MediaColumns.SIZE} > 0"
        val args = arrayOf(since.toString(), MediaStore.Files.FileColumns.MEDIA_TYPE_NONE.toString())
        read(filesUri, sel, args, "${MediaStore.MediaColumns.DATE_ADDED} DESC")
            .filterNot { it.entry.path.contains("/.") }
            .distinctBy { it.entry.path }
            .take(limit)
    }

    @Suppress("DEPRECATION")
    private fun read(uri: Uri, sel: String?, args: Array<String>?, order: String): List<RecentFile> {
        val out = mutableListOf<RecentFile>()
        runCatching {
            context.contentResolver.query(uri, projection, sel, args, order)?.use { c ->
                val iData = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATA)
                val iName = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val iSize = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val iMod = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
                val iAdd = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                while (c.moveToNext()) {
                    val path = c.getString(iData) ?: continue
                    val name = c.getString(iName) ?: File(path).name
                    out += RecentFile(
                        FileEntry(
                            name = name,
                            path = path,
                            isDirectory = false,
                            size = c.getLong(iSize),
                            lastModified = c.getLong(iMod) * 1000,
                        ),
                        addedMillis = c.getLong(iAdd) * 1000,
                    )
                }
            }
        }
        return out
    }
}
