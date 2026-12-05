package app.pliko.root

import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.FileSource
import app.pliko.core.fs.PathUtils
import app.pliko.core.fs.RootPaths
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * Root access to the parts of shared storage that apps can't reach (Android/data, Android/obb).
 * Paths are translated to the real locations (/data/media/0, /mnt/media_rw/...) and every new
 * or rewritten item gets the owner and SELinux label of its folder, so the owning app can still
 * read and write it afterwards.
 */
class RootStorageSource(private val root: RootFileSource = RootFileSource("local-root")) : FileSource {
    override val id: String = "local"
    private val q = RootShell::quote

    private fun outer(e: FileEntry) = e.copy(path = RootPaths.fromRoot(e.path))
    private fun r(path: String) = RootPaths.toRoot(path)

    /** Gives [rootPath] the uid:gid and SELinux context of its parent folder. */
    private fun fixOwner(rootPath: String, recursive: Boolean = false) {
        val p = q(rootPath)
        val rec = if (recursive) "-R " else ""
        RootShell.run(
            "d=\$(dirname $p); o=\$(stat -c '%u:%g' \"\$d\"); c=\$(stat -c '%C' \"\$d\" 2>/dev/null); " +
                "chown $rec\"\$o\" $p; [ -n \"\$c\" ] && chcon $rec\"\$c\" $p 2>/dev/null; true",
        )
    }

    override fun list(path: String): List<FileEntry> = root.list(r(path)).map(::outer)
    override fun stat(path: String): FileEntry? = root.stat(r(path))?.let(::outer)
    override fun openInput(path: String): InputStream = root.openInput(r(path))
    override fun openInput(path: String, offset: Long): InputStream = root.openInput(r(path), offset)

    override fun openOutput(path: String): OutputStream {
        val target = r(path)
        val existed = root.stat(target) != null
        val out = root.openOutput(target)
        return object : FilterOutputStream(out) {
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
            override fun close() {
                super.close()
                if (!existed) fixOwner(target)
            }
        }
    }

    override fun createDirectory(path: String): FileEntry = root.createDirectory(r(path)).also { fixOwner(r(path)) }.let(::outer)
    override fun createFile(path: String): FileEntry = root.createFile(r(path)).also { fixOwner(r(path)) }.let(::outer)
    override fun delete(path: String) = root.delete(r(path))
    override fun rename(path: String, newName: String): FileEntry = outer(root.rename(r(path), newName))
    override fun setLastModified(path: String, time: Long): Boolean = root.setLastModified(r(path), time)

    override fun moveWithin(from: String, toDirectory: String, newName: String): Boolean {
        val ok = root.moveWithin(r(from), r(toDirectory), newName)
        if (ok) fixOwner(PathUtils.join(r(toDirectory), newName), recursive = true)
        return ok
    }
}
