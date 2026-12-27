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

    /** Opens a file for reading starting at [offset] bytes (used for streaming / Range requests). */
    fun openInput(path: String, offset: Long): InputStream {
        val input = openInput(path)
        if (offset > 0) StreamUtils.skipFully(input, offset)
        return input
    }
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

    /**
     * Remembers a file to be read (with [open]) later, when all changes are written at once. Returns false when
     * the source writes files right away: the caller then copies the data into [openOutput].
     */
    fun addLater(path: String, entry: FileEntry, open: () -> InputStream): Boolean = false

    /** True when the source can only be browsed (archives, plain "System" view). */
    val readOnly: Boolean get() = false

    /** Sets the modification time if the source supports it (used by folder sync). */
    fun setLastModified(path: String, time: Long): Boolean = false

    /** True when [setPermissions] works (FTP, SFTP: like "chmod"). */
    val supportsPermissions: Boolean get() = false

    /** Sets Unix permissions ([mode] like 0755) of one file or folder. */
    fun setPermissions(path: String, mode: Int): Unit = throw UnsupportedOperationException("chmod")

    /** Releases network connections etc. The source stays usable and reconnects on demand. */
    fun close() {}
}

/** Thrown when an encrypted archive or vault needs a (correct) password. */
class PasswordRequiredException(val wrongPassword: Boolean, message: String = "Password required") : Exception(message)

class FileSourceException(message: String, cause: Throwable? = null) : Exception(message, cause)
