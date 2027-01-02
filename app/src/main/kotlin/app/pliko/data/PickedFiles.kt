package app.pliko.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.FileNames
import app.pliko.core.fs.FileSource
import app.pliko.core.fs.FileSourceException
import app.pliko.core.fs.PathUtils
import java.io.InputStream
import java.io.OutputStream

/** Files chosen in the system's file picker or shared by another app, as one folder that can be copied from. */
class PickedFiles(
    private val context: Context,
    uris: List<Uri>,
    /** A shared text, as a file: its name and contents. */
    text: Pair<String, String>? = null,
    fixName: (String, Uri) -> String = { name, _ -> name },
) : FileSource {
    override val id: String = "picked"

    private val textFile = text?.let { (name, content) -> FileEntry(name, "/$name", false, content.encodeToByteArray().size.toLong(), System.currentTimeMillis()) to content.encodeToByteArray() }

    private val files: Map<String, Pair<FileEntry, Uri>> by lazy {
        val out = LinkedHashMap<String, Pair<FileEntry, Uri>>()
        for (uri in uris) {
            var name: String? = null
            var size = -1L
            runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        name = c.getString(0)
                        if (!c.isNull(1)) size = c.getLong(1)
                    }
                }
            }
            val clean = (name ?: uri.lastPathSegment.orEmpty()).substringAfterLast('/').ifBlank { "plik" }.let { fixName(it, uri) }
            // Two files from different folders can share a name.
            val unique = FileNames.uniqueName(clean, false) { "/$it" in out }
            out["/$unique"] = FileEntry(unique, "/$unique", false, size, System.currentTimeMillis()) to uri
        }
        out
    }

    override fun list(path: String): List<FileEntry> = listOfNotNull(textFile?.first) + files.values.map { it.first }
    override fun stat(path: String): FileEntry? = list("/").firstOrNull { it.path == PathUtils.normalize(path) }
    override fun openInput(path: String): InputStream =
        textFile?.takeIf { it.first.path == PathUtils.normalize(path) }?.second?.inputStream() ?:
        files[PathUtils.normalize(path)]?.let { context.contentResolver.openInputStream(it.second) } ?: throw FileSourceException("Cannot read $path")

    override val readOnly: Boolean get() = true
    private fun ro(): Nothing = throw FileSourceException("Read-only")
    override fun openOutput(path: String): OutputStream = ro()
    override fun createDirectory(path: String): FileEntry = ro()
    override fun createFile(path: String): FileEntry = ro()
    override fun delete(path: String) = ro()
    override fun rename(path: String, newName: String): FileEntry = ro()
}
