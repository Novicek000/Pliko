package app.pliko.core.archive

import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.FileSource
import app.pliko.core.fs.FileSourceException
import app.pliko.core.fs.PasswordRequiredException
import app.pliko.core.fs.PathUtils
import app.pliko.core.fs.Progress
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap

/** Where an opened archive is kept. */
class ArchiveLocation(
    /** The archive itself, or a local copy of one that is on a server, in a cloud or inside another archive. */
    val file: File,
    val name: String,
    /** False when a changed archive could not be saved back. */
    val writable: Boolean,
    /** The place the archive was opened from. */
    val origin: FileSource? = null,
    val originPath: String = file.path,
    /** Sends the changed archive back to where [file] was copied from; null when [file] is the archive itself. */
    val publish: ((File) -> Unit)? = null,
)

/**
 * View of an archive so it can be browsed like a folder. In formats Pliko can write (zip, 7z, tar...) files
 * can also be added, changed, renamed and deleted: one at a time through the [FileSource] functions, each of
 * which writes the archive again, or several at once with [edit].
 */
class ArchiveFileSource(
    override val id: String,
    initialReader: ArchiveReader,
    val location: ArchiveLocation? = null,
    password: String? = null,
) : FileSource {

    /** One reading of the archive's list of files. */
    internal class State(val reader: ArchiveReader, val password: String?, val stamp: Any?) {
        val items: List<ArchiveItem> = reader.items
        val entries: Map<String, FileEntry>
        val children: Map<String, List<FileEntry>>
        /** Path -> indexes in [items]; a tar can hold the same file more than once, the last one counts. */
        val indexes: Map<String, List<Int>>

        init {
            val all = LinkedHashMap<String, FileEntry>()
            all["/"] = FileEntry("/", "/", true, 0, 0)
            val found = HashMap<String, MutableList<Int>>()
            items.forEachIndexed { index, item ->
                if (item.path == "/") return@forEachIndexed
                found.getOrPut(item.path) { ArrayList(1) } += index
                all[item.path] = FileEntry(item.name, item.path, item.isDirectory, item.size, item.lastModified)
                // Implicit parent folders.
                var parent = PathUtils.parent(item.path)
                while (parent != null && parent != "/" && !all.containsKey(parent)) {
                    all[parent] = FileEntry(PathUtils.name(parent), parent, true, 0, item.lastModified)
                    parent = PathUtils.parent(parent)
                }
            }
            entries = all
            indexes = found
            children = all.values.filter { it.path != "/" }.groupBy { it.parentPath ?: "/" }
        }
    }

    @Volatile private var state = State(initialReader, password, stamp())
    @Volatile private var closed = false
    private val loading = Any()

    val reader: ArchiveReader get() = current().reader
    val name: String get() = location?.name ?: id
    val canAskPassword: Boolean get() = location != null

    /** Held while the archive is being changed, by every view of the same file. */
    val editing: Mutex = location?.let { l -> locks.getOrPut(l.file.absolutePath) { Mutex() } } ?: Mutex()

    private fun stamp(): Any? = location?.file?.let { f -> Triple(f.lastModified(), f.length(), versions[f.absolutePath]) }

    /** The list of files, read again when the archive was changed elsewhere (e.g. in the other pane). */
    internal fun current(): State {
        val s = state
        val l = location ?: return s
        if (closed || s.stamp == stamp()) return s
        synchronized(loading) {
            if (closed || state.stamp == stamp()) return state
            // Half-copied or gone: keep showing what was there.
            runCatching { load(l, state.password) }.onSuccess(::swap)
            return state
        }
    }

    private fun load(l: ArchiveLocation, password: String?): State {
        val stamp = stamp()
        val reader = Archives.open(l.file, l.name, password)
        return try {
            State(reader, password, stamp)
        } catch (e: Throwable) {
            runCatching { reader.close() }
            throw e
        }
    }

    private fun swap(next: State) {
        val old = state
        state = next
        runCatching { old.reader.close() }
    }

    /** Switches to a reader that uses [password]. */
    fun usePassword(password: String) {
        val l = location ?: throw FileSourceException("Cannot reopen archive")
        synchronized(loading) { swap(load(l, password)) }
    }

    /** Throws [PasswordRequiredException] when the files at [paths] cannot be read without a (different) password. */
    fun checkReadable(paths: List<String>) {
        val s = current()
        val item = when (s.reader.format) {
            ArchiveFormat.ZIP -> s.items.firstOrNull { i -> i.encrypted && !i.isDirectory && i.size > 0 && paths.any { PathUtils.isSameOrDescendant(it, i.path) } }
            // Protected as a whole; its first file is the quickest to reach.
            ArchiveFormat.SEVEN_Z -> s.items.firstOrNull { !it.isDirectory && it.size > 0 }
            else -> null
        } ?: return
        s.reader.open(item).use { it.read() }
    }

    override val readOnly: Boolean get() = location?.writable != true || !state.reader.format.canEdit

    override fun list(path: String): List<FileEntry> {
        val p = PathUtils.normalize(path)
        val s = current()
        if (s.entries[p]?.isDirectory != true) throw FileSourceException("Not a folder: $p")
        return s.children[p].orEmpty().map { if (it.isDirectory) it.copy(childCount = s.children[it.path]?.size ?: 0) else it }
    }

    override fun stat(path: String): FileEntry? = current().entries[PathUtils.normalize(path)]

    override fun openInput(path: String): InputStream {
        val s = current()
        val index = s.indexes[PathUtils.normalize(path)]?.last() ?: throw FileSourceException("Not in archive: $path")
        return s.reader.open(s.items[index])
    }

    // ------------------------------------------------------------------ changes

    /** Collects changes to be written together with [ArchiveEdit.commit]. Take [editing] first. */
    fun edit(): ArchiveEdit {
        if (readOnly) throw FileSourceException("Archive is read-only")
        return ArchiveEdit(this, current())
    }

    private fun <T> change(block: (ArchiveEdit) -> T): T = runBlocking {
        editing.withLock { edit().use { e -> block(e).also { e.commit() } } }
    }

    override fun openOutput(path: String): OutputStream {
        if (readOnly) throw FileSourceException("Archive is read-only")
        val staged = File.createTempFile("archive", ".tmp")
        return object : FilterOutputStream(staged.outputStream()) {
            private var open = true
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
            override fun close() {
                if (!open) return
                open = false
                try {
                    out.close()
                    change { it.put(path, staged.length(), System.currentTimeMillis()) { staged.inputStream() } }
                } finally {
                    staged.delete()
                }
            }
        }
    }

    override fun createDirectory(path: String): FileEntry = change { it.createDirectory(path) }
    override fun createFile(path: String): FileEntry = change { it.createFile(path) }
    override fun delete(path: String) = change { it.delete(path) }
    override fun rename(path: String, newName: String): FileEntry = change { it.rename(path, newName) }
    override fun moveWithin(from: String, toDirectory: String, newName: String): Boolean = change { it.moveWithin(from, toDirectory, newName) }

    /** Writes the changed archive next to the old one, then puts it in its place. */
    internal fun save(plan: ArchivePlan, base: Any?, onProgress: (Progress) -> Unit) {
        val l = location ?: throw FileSourceException("Archive is read-only")
        val s = current()
        if (s.stamp != base) throw FileSourceException("The archive was changed by another app")
        val file = l.file.canonicalFile
        val new = File(file.parentFile, ".pliko-" + Integer.toHexString(file.name.hashCode()) + ".tmp")
        try {
            // Its own reader: the screen showing the archive may be closed meanwhile.
            Archives.open(file, l.name, s.password).use { reader ->
                if (reader.items.size != s.items.size) throw FileSourceException("The archive was changed by another app")
                ArchiveEditor.rewrite(file, reader, s.password, plan, new, onProgress)
            }
            l.publish?.invoke(new)
            if (!new.renameTo(file)) Files.move(new.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            new.delete()
        }
        versions.merge(l.file.absolutePath, 1, Int::plus)
        synchronized(loading) { if (!closed) runCatching { load(l, s.password) }.onSuccess(::swap) }
    }

    override fun close() {
        synchronized(loading) {
            closed = true
            state.reader.close()
        }
    }

    private companion object {
        val locks = ConcurrentHashMap<String, Mutex>()
        /** Counts the changes made by Pliko: a quick one may not show in the file's time and size. */
        val versions = ConcurrentHashMap<String, Int>()
    }
}
