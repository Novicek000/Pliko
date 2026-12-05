package app.pliko.core.fs

import java.io.InputStream
import java.io.OutputStream

/**
 * Abstraction over every place Pliko can browse: local storage, root, Shizuku,
 * network servers and cloud drives. All paths are absolute and '/'-separated.
 */
interface FileSource {
    /** Stable id, e.g. "local", "smb:nas". */
    val id: String

    fun list(path: String): List<FileEntry>
    fun stat(path: String): FileEntry?
    fun exists(path: String): Boolean = stat(path) != null
    fun openInput(path: String): InputStream
    fun openOutput(path: String): OutputStream
    fun createDirectory(path: String): FileEntry
    fun createFile(path: String): FileEntry
    fun delete(path: String)
    fun rename(path: String, newName: String): FileEntry

    /**
     * Fast move inside the same source (e.g. File.renameTo). Returns false when the
     * source cannot do it, in which case callers fall back to copy + delete.
     */
    fun moveWithin(from: String, toDirectory: String, newName: String): Boolean = false
}

class FileSourceException(message: String, cause: Throwable? = null) : Exception(message, cause)
