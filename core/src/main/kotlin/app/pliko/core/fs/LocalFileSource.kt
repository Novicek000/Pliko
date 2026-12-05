package app.pliko.core.fs

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream

/** Plain java.io access, used for shared storage with "All files access". */
class LocalFileSource(
    override val id: String = "local",
    private val countChildren: Boolean = true,
) : FileSource {

    private fun file(path: String) = File(PathUtils.normalize(path))

    fun toEntry(f: File): FileEntry {
        val dir = f.isDirectory
        return FileEntry(
            name = f.name.ifEmpty { "/" },
            path = PathUtils.normalize(f.absolutePath),
            isDirectory = dir,
            size = if (dir) 0L else f.length(),
            lastModified = f.lastModified(),
            childCount = if (dir && countChildren) (f.list()?.size ?: -1) else -1,
        )
    }

    override fun list(path: String): List<FileEntry> {
        val dir = file(path)
        if (!dir.isDirectory) throw FileSourceException("Not a folder: $path")
        val children = dir.listFiles() ?: throw FileSourceException("Access denied: $path")
        return children.map(::toEntry)
    }

    override fun stat(path: String): FileEntry? = file(path).takeIf { it.exists() }?.let(::toEntry)

    override fun openInput(path: String): InputStream = FileInputStream(file(path))

    override fun openInput(path: String, offset: Long): InputStream {
        val input = FileInputStream(file(path))
        if (offset > 0) input.channel.position(offset)
        return input
    }

    override fun setLastModified(path: String, time: Long): Boolean = file(path).setLastModified(time)

    override fun openOutput(path: String): OutputStream {
        val f = file(path)
        f.parentFile?.mkdirs()
        return FileOutputStream(f)
    }

    override fun createDirectory(path: String): FileEntry {
        val f = file(path)
        if (f.exists()) throw FileSourceException("Already exists: ${f.name}")
        if (!f.mkdirs()) throw FileSourceException("Cannot create folder: ${f.name}")
        return toEntry(f)
    }

    override fun createFile(path: String): FileEntry {
        val f = file(path)
        if (!f.createNewFile()) throw FileSourceException("Cannot create file: ${f.name}")
        return toEntry(f)
    }

    override fun delete(path: String) {
        val f = file(path)
        if (!f.exists()) return
        if (!f.deleteRecursively()) throw FileSourceException("Cannot delete: ${f.name}")
    }

    override fun rename(path: String, newName: String): FileEntry {
        val f = file(path)
        val target = File(f.parentFile, newName)
        if (target.exists() && !target.path.equals(f.path, ignoreCase = false)) {
            // Allow pure case changes ("a.txt" -> "A.txt") on case-insensitive storage.
            if (!target.canonicalPath.equals(f.canonicalPath)) throw FileSourceException("Already exists: $newName")
        }
        if (!f.renameTo(target)) throw FileSourceException("Cannot rename: ${f.name}")
        return toEntry(target)
    }

    override fun moveWithin(from: String, toDirectory: String, newName: String): Boolean {
        val src = file(from)
        val dst = File(file(toDirectory), newName)
        if (dst.exists()) return false
        return src.renameTo(dst)
    }
}
