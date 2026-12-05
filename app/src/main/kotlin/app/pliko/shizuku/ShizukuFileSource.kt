package app.pliko.shizuku

import android.os.ParcelFileDescriptor
import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.FileSource
import app.pliko.core.fs.FileSourceException
import app.pliko.core.fs.PathUtils
import java.io.DataInputStream
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream

/** File access through the Shizuku [FileService] (Android/data, Android/obb). */
class ShizukuFileSource(private val manager: ShizukuManager, override val id: String = "shizuku") : FileSource {

    private fun svc(): IFileService = manager.service() ?: throw FileSourceException("Shizuku is not available")

    override fun list(path: String): List<FileEntry> {
        val dir = PathUtils.normalize(path)
        val pfd = svc().list(dir)
        DataInputStream(ParcelFileDescriptor.AutoCloseInputStream(pfd).buffered()).use { input ->
            val count = input.readInt()
            if (count < 0) throw FileSourceException("Access denied: $dir")
            return List(count) {
                val name = input.readUTF()
                val isDir = input.readBoolean()
                val size = input.readLong()
                val modified = input.readLong()
                val children = input.readInt()
                FileEntry(name, PathUtils.join(dir, name), isDir, size, modified, children)
            }
        }
    }

    override fun stat(path: String): FileEntry? {
        val p = PathUtils.normalize(path)
        val s = svc().stat(p) ?: return null
        val parts = s.split('|')
        return FileEntry(PathUtils.name(p).ifEmpty { "/" }, p, parts[0] == "1", parts[1].toLong(), parts[2].toLong(), parts[3].toInt())
    }

    override fun openInput(path: String): InputStream = ParcelFileDescriptor.AutoCloseInputStream(svc().openRead(PathUtils.normalize(path)))

    override fun openInput(path: String, offset: Long): InputStream {
        val stream = ParcelFileDescriptor.AutoCloseInputStream(svc().openRead(PathUtils.normalize(path)))
        if (offset > 0) (stream as FileInputStream).channel.position(offset)
        return stream
    }

    override fun openOutput(path: String): OutputStream =
        ParcelFileDescriptor.AutoCloseOutputStream(svc().openWrite(PathUtils.normalize(path)))

    override fun createDirectory(path: String): FileEntry {
        if (!svc().mkdirs(PathUtils.normalize(path))) throw FileSourceException("Cannot create folder: ${PathUtils.name(path)}")
        return stat(path)!!
    }

    override fun createFile(path: String): FileEntry {
        if (!svc().createFile(PathUtils.normalize(path))) throw FileSourceException("Cannot create file: ${PathUtils.name(path)}")
        return stat(path)!!
    }

    override fun delete(path: String) {
        if (!svc().delete(PathUtils.normalize(path))) throw FileSourceException("Cannot delete: ${PathUtils.name(path)}")
    }

    override fun rename(path: String, newName: String): FileEntry {
        val target = PathUtils.join(PathUtils.parent(path) ?: "/", newName)
        if (stat(target) != null && !target.equals(PathUtils.normalize(path), ignoreCase = true)) throw FileSourceException("Already exists: $newName")
        if (!svc().rename(PathUtils.normalize(path), target)) throw FileSourceException("Cannot rename: ${PathUtils.name(path)}")
        return stat(target)!!
    }

    override fun moveWithin(from: String, toDirectory: String, newName: String): Boolean {
        val target = PathUtils.join(toDirectory, newName)
        if (stat(target) != null) return false
        return runCatching { svc().rename(PathUtils.normalize(from), target) }.getOrDefault(false)
    }

    override fun setLastModified(path: String, time: Long): Boolean =
        runCatching { svc().setLastModified(PathUtils.normalize(path), time) }.getOrDefault(false)
}
