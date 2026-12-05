package app.pliko.core.archive

import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.FileSource
import app.pliko.core.fs.FileSourceException
import app.pliko.core.fs.PathUtils
import java.io.InputStream
import java.io.OutputStream

/**
 * Read-only view of an archive so it can be browsed like a folder. [reopen] opens the same archive
 * with a password, for archives whose listing is readable but whose contents are encrypted.
 */
class ArchiveFileSource(
    override val id: String,
    initialReader: ArchiveReader,
    private val reopen: ((String) -> ArchiveReader)? = null,
) : FileSource {
    @Volatile
    var reader: ArchiveReader = initialReader
        private set

    val canAskPassword: Boolean get() = reopen != null

    /** Switches to a reader that uses [password]; the listing stays the same. */
    fun usePassword(password: String) {
        val next = (reopen ?: throw FileSourceException("Cannot reopen archive")).invoke(password)
        val old = reader
        reader = next
        runCatching { old.close() }
    }

    private val entries: Map<String, FileEntry>
    private val children: Map<String, List<FileEntry>>
    val itemsByPath: Map<String, ArchiveItem>

    init {
        val all = LinkedHashMap<String, FileEntry>()
        all["/"] = FileEntry("/", "/", true, 0, 0)
        val items = HashMap<String, ArchiveItem>()
        for (item in initialReader.items) {
            if (item.path == "/") continue
            items[item.path] = item
            all[item.path] = FileEntry(item.name, item.path, item.isDirectory, item.size.coerceAtLeast(0), item.lastModified)
            // Implicit parent folders.
            var parent = PathUtils.parent(item.path)
            while (parent != null && parent != "/" && !all.containsKey(parent)) {
                all[parent] = FileEntry(PathUtils.name(parent), parent, true, 0, item.lastModified)
                parent = PathUtils.parent(parent)
            }
        }
        entries = all
        itemsByPath = items
        children = all.values.filter { it.path != "/" }.groupBy { it.parentPath ?: "/" }
    }

    override val readOnly: Boolean get() = true

    override fun list(path: String): List<FileEntry> {
        val p = PathUtils.normalize(path)
        if (entries[p]?.isDirectory != true) throw FileSourceException("Not a folder: $p")
        return children[p].orEmpty().map { if (it.isDirectory) it.copy(childCount = children[it.path]?.size ?: 0) else it }
    }

    override fun stat(path: String): FileEntry? = entries[PathUtils.normalize(path)]

    override fun openInput(path: String): InputStream {
        val item = itemsByPath[PathUtils.normalize(path)] ?: throw FileSourceException("Not in archive: $path")
        return reader.open(item)
    }

    private fun ro(): Nothing = throw FileSourceException("Archive is read-only")
    override fun openOutput(path: String): OutputStream = ro()
    override fun createDirectory(path: String): FileEntry = ro()
    override fun createFile(path: String): FileEntry = ro()
    override fun delete(path: String) = ro()
    override fun rename(path: String, newName: String): FileEntry = ro()
    override fun close() = reader.close()
}
