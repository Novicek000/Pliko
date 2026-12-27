package app.pliko.core.archive

import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.FileSource
import app.pliko.core.fs.FileSourceException
import app.pliko.core.fs.PathUtils
import app.pliko.core.fs.Progress
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Changes to an archive that have not been written yet. It looks like the archive after the changes, so any
 * file operation can work on it; [commit] then writes them all in one go. Until that succeeds the archive
 * itself is untouched.
 */
class ArchiveEdit internal constructor(private val source: ArchiveFileSource, private val base: ArchiveFileSource.State) : FileSource, Closeable {
    override val id: String get() = source.id

    private class Node(
        val isDirectory: Boolean,
        val size: Long,
        var lastModified: Long,
        /** Entries of the archive this stands for. */
        val originals: List<Int> = emptyList(),
        /** Contents of a new or changed file, or a new folder. */
        val open: (() -> InputStream)? = null,
        /** Entry replaced by the new contents. */
        val replaces: Int? = null,
    ) {
        val isNew: Boolean get() = open != null
    }

    private val nodes = LinkedHashMap<String, Node>()
    private val children = HashMap<String, LinkedHashSet<String>>()
    /** Files deleted so far: a new file with the same name takes over their attributes. */
    private val gone = HashMap<String, Int>()
    private val staged = mutableListOf<File>()

    /** True once something differs from the archive. */
    var changed = false
        private set

    init {
        for ((path, e) in base.entries) insert(path, Node(e.isDirectory, e.size, e.lastModified, base.indexes[path].orEmpty()))
    }

    private fun insert(path: String, node: Node) {
        nodes[path] = node
        if (path != "/") children.getOrPut(PathUtils.parent(path) ?: "/") { LinkedHashSet() } += path
    }

    private fun entry(path: String, n: Node) =
        FileEntry(PathUtils.name(path), path, n.isDirectory, n.size, n.lastModified, childCount = if (n.isDirectory) children[path]?.size ?: 0 else -1)

    @Synchronized
    override fun list(path: String): List<FileEntry> {
        val p = PathUtils.normalize(path)
        if (nodes[p]?.isDirectory != true) throw FileSourceException("Not a folder: $p")
        return children[p].orEmpty().map { entry(it, nodes.getValue(it)) }
    }

    @Synchronized
    override fun stat(path: String): FileEntry? = PathUtils.normalize(path).let { p -> nodes[p]?.let { entry(p, it) } }

    @Synchronized
    private fun contents(path: String): () -> InputStream {
        val n = nodes[PathUtils.normalize(path)]?.takeIf { !it.isDirectory } ?: throw FileSourceException("Not in archive: $path")
        n.open?.let { return it }
        val index = n.originals.last()
        return { source.current().let { it.reader.open(it.items[index]) } }
    }

    override fun openInput(path: String): InputStream = contents(path)()

    /** The folder [path] and those above it, so that a new file has a place. */
    private fun ensureFolder(path: String) {
        val n = nodes[path]
        if (n != null) {
            if (!n.isDirectory) throw FileSourceException("Not a folder: $path")
            return
        }
        PathUtils.parent(path)?.let(::ensureFolder)
        addFolder(path)
    }

    private fun addFolder(path: String) {
        insert(path, Node(true, 0, System.currentTimeMillis(), open = { throw IOException("folder") }))
        changed = true
    }

    /** Adds the file [path] or replaces its contents; [open] is called when the archive is written. */
    @Synchronized
    fun put(path: String, size: Long, lastModified: Long, open: () -> InputStream): FileEntry {
        val p = PathUtils.normalize(path)
        val old = nodes[p]
        if (old?.isDirectory == true) throw FileSourceException("Is a folder: $p")
        if (old != null) remove(p)
        ensureFolder(PathUtils.parent(p) ?: throw FileSourceException("No name"))
        val node = Node(false, size, lastModified, open = open, replaces = gone[p])
        insert(p, node)
        changed = true
        return entry(p, node)
    }

    /** A file on the way in is read only when the archive is written, so nothing is copied twice. */
    override fun addLater(path: String, entry: FileEntry, open: () -> InputStream): Boolean {
        put(path, entry.size, entry.lastModified, open)
        return true
    }

    override fun openOutput(path: String): OutputStream {
        val file = File.createTempFile("archive", ".tmp").also { synchronized(this) { staged += it } }
        return object : java.io.FilterOutputStream(file.outputStream()) {
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
            override fun close() {
                super.close()
                put(path, file.length(), System.currentTimeMillis()) { file.inputStream() }
            }
        }
    }

    @Synchronized
    override fun createDirectory(path: String): FileEntry {
        val p = PathUtils.normalize(path)
        ensureFolder(p)
        return entry(p, nodes.getValue(p))
    }

    override fun createFile(path: String): FileEntry = put(path, 0, System.currentTimeMillis()) { ByteArray(0).inputStream() }

    private fun subtree(path: String): List<String> = listOf(path) + children[path].orEmpty().flatMap(::subtree)

    private fun remove(path: String) {
        for (p in subtree(path)) {
            val n = nodes.remove(p) ?: continue
            children.remove(p)
            if (!n.isDirectory) (n.originals.lastOrNull() ?: n.replaces)?.let { gone[p] = it }
        }
        children[PathUtils.parent(path) ?: "/"]?.remove(path)
        changed = true
    }

    /** A folder that existed only because of the files in it stays when the last one leaves. */
    private fun keepFolder(path: String?) {
        val n = nodes[path ?: return] ?: return
        if (path == "/" || n.isNew || n.originals.isNotEmpty() || !children[path].isNullOrEmpty()) return
        nodes.remove(path)
        addFolder(path)
    }

    @Synchronized
    override fun delete(path: String) {
        val p = PathUtils.normalize(path)
        if (p == "/") throw FileSourceException("Cannot delete the whole archive")
        if (p !in nodes) return
        remove(p)
        keepFolder(PathUtils.parent(p))
    }

    override fun rename(path: String, newName: String): FileEntry {
        val parent = PathUtils.parent(path) ?: throw FileSourceException("Cannot rename the whole archive")
        moveWithin(path, parent, newName)
        return stat(PathUtils.join(parent, newName))!!
    }

    @Synchronized
    override fun moveWithin(from: String, toDirectory: String, newName: String): Boolean {
        val src = PathUtils.normalize(from)
        val dst = PathUtils.join(toDirectory, newName)
        if (src == dst) return true
        if (src == "/" || src !in nodes) throw FileSourceException("Not in archive: $from")
        if (dst in nodes) throw FileSourceException("Already exists: $newName")
        if (PathUtils.isSameOrDescendant(src, dst)) throw FileSourceException("Target is inside source: $newName")
        ensureFolder(PathUtils.normalize(toDirectory))
        val moved = subtree(src).map { it to nodes.getValue(it) }
        for ((p, _) in moved) { nodes.remove(p); children.remove(p) }
        val parent = PathUtils.parent(src)
        children[parent ?: "/"]?.remove(src)
        for ((p, n) in moved) insert(PathUtils.normalize(dst + p.removePrefix(src)), n)
        if (PathUtils.normalize(toDirectory) != parent) keepFolder(parent)
        changed = true
        return true
    }

    @Synchronized
    override fun setLastModified(path: String, time: Long): Boolean {
        val n = nodes[PathUtils.normalize(path)]?.takeIf { it.isNew } ?: return false
        n.lastModified = time
        return true
    }

    /**
     * Writes the archive again with the changes. May be called once more after a
     * [app.pliko.core.fs.PasswordRequiredException], with the password set in the source.
     */
    fun commit(onProgress: (Progress) -> Unit = {}) {
        if (!changed) return
        val plan = synchronized(this) {
            val left = HashSet<Int>()
            val renamed = HashMap<Int, String>()
            val added = mutableListOf<ArchiveAddition>()
            for ((path, n) in nodes) {
                for (i in n.originals) {
                    left += i
                    if (base.items[i].path != path) renamed[i] = path
                }
                n.open?.let { added += ArchiveAddition(path, n.isDirectory, n.size, n.lastModified, n.replaces, it) }
            }
            val removed = base.indexes.values.flatten().filterNotTo(HashSet()) { it in left }
            ArchivePlan(removed, renamed, added)
        }
        source.save(plan, base.stamp, onProgress)
        changed = false
    }

    /** Forgets what was not committed. */
    override fun close() {
        staged.forEach { it.delete() }
        staged.clear()
    }
}
