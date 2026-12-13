package app.pliko.core.net

import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.FileSource
import app.pliko.core.fs.FileSourceException
import app.pliko.core.fs.PathUtils
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msdtyp.FileTime
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.msfscc.fileinformation.FileBasicInformation
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import com.rapid7.client.dcerpc.mssrvs.ServerService
import com.rapid7.client.dcerpc.transport.SMBTransportFactories
import java.io.InputStream
import java.io.OutputStream
import java.util.EnumSet
import java.util.concurrent.TimeUnit

/**
 * SMB 2/3 through smbj. Paths look like "/share/folder/file"; the root lists the shares.
 */
class SmbFileSource(private val config: ServerConfig) : FileSource {
    override val id: String = config.sourceId

    private val client = SMBClient(
        SmbConfig.builder()
            .withTimeout(30, TimeUnit.SECONDS)
            .withSoTimeout(60, TimeUnit.SECONDS)
            .withMultiProtocolNegotiate(true)
            .build(),
    )
    private var connection: Connection? = null
    private var session: Session? = null
    private val shares = HashMap<String, DiskShare>()

    @Synchronized
    private fun session(): Session {
        val s = session
        if (s != null && connection?.isConnected == true) return s
        shares.clear()
        try {
            val c = client.connect(config.host, config.port)
            val auth = if (config.anonymous || config.username.isBlank()) AuthenticationContext.guest()
            else AuthenticationContext(config.username, config.password.toCharArray(), config.domain.ifBlank { null })
            connection = c
            return c.authenticate(auth).also { session = it }
        } catch (e: Exception) {
            throw FileSourceException("SMB: ${e.message}", e)
        }
    }

    @Synchronized
    private fun share(name: String): DiskShare {
        shares[name]?.takeIf { it.isConnected }?.let { return it }
        val share = session().connectShare(name) as? DiskShare ?: throw FileSourceException("SMB: $name is not a disk share")
        shares[name] = share
        return share
    }

    private class Loc(val share: String, val inner: String)

    private fun loc(path: String): Loc? {
        val parts = PathUtils.normalize(path).trim('/').split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        return Loc(parts.first(), parts.drop(1).joinToString("\\"))
    }

    private fun <T> call(block: () -> T): T {
        var attempt = 0
        while (true) {
            try {
                return block()
            } catch (e: SMBApiException) {
                throw FileSourceException("SMB: ${e.status.name}", e)
            } catch (e: FileSourceException) {
                throw e
            } catch (e: Exception) {
                reconnect()
                if (++attempt >= 2) throw FileSourceException("SMB: ${e.message}", e)
            }
        }
    }

    fun listShares(): List<String> = call {
        val transport = SMBTransportFactories.SRVSVC.getTransport(session())
        ServerService(transport).shares1
            .filter { (it.type and 0xFFFF) == 0 && !it.netName.endsWith("$") }
            .map { it.netName }
    }

    private fun isDir(attrs: Long) = (attrs and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value) != 0L
    private fun isHidden(attrs: Long) = (attrs and FileAttributes.FILE_ATTRIBUTE_HIDDEN.value) != 0L

    override fun list(path: String): List<FileEntry> {
        val dir = PathUtils.normalize(path)
        val l = loc(dir)
            ?: return runCatching { listShares() }.getOrElse { e ->
                val configured = loc(config.path)?.share ?: throw e
                listOf(configured)
            }.map { FileEntry(it, "/$it", true, 0, 0) }
        return call {
            share(l.share).list(l.inner).filter { it.fileName != "." && it.fileName != ".." }.map {
                val d = isDir(it.fileAttributes)
                FileEntry(
                    name = it.fileName,
                    path = PathUtils.join(dir, it.fileName),
                    isDirectory = d,
                    size = if (d) 0 else it.endOfFile,
                    lastModified = it.lastWriteTime.toEpochMillis(),
                    isHidden = it.fileName.startsWith(".") || isHidden(it.fileAttributes),
                )
            }
        }
    }

    override fun stat(path: String): FileEntry? {
        val p = PathUtils.normalize(path)
        val l = loc(p) ?: return FileEntry("/", "/", true, 0, 0)
        if (l.inner.isEmpty()) return FileEntry(l.share, p, true, 0, 0)
        return try {
            call {
                val share = share(l.share)
                if (!share.fileExists(l.inner) && !share.folderExists(l.inner)) return@call null
                val info = share.getFileInformation(l.inner)
                val d = info.standardInformation.isDirectory
                FileEntry(
                    name = PathUtils.name(p),
                    path = p,
                    isDirectory = d,
                    size = if (d) 0 else info.standardInformation.endOfFile,
                    lastModified = info.basicInformation.lastWriteTime.toEpochMillis(),
                )
            }
        } catch (e: FileSourceException) {
            val status = (e.cause as? SMBApiException)?.status?.name ?: throw e
            if (status.contains("NOT_FOUND") || status == "STATUS_NO_SUCH_FILE" || status == "STATUS_OBJECT_NAME_INVALID") null else throw e
        }
    }

    override fun openInput(path: String): InputStream = openInput(path, 0)

    override fun openInput(path: String, offset: Long): InputStream {
        val l = loc(path) ?: throw FileSourceException("SMB: not a file")
        fun open() = call {
            share(l.share).openFile(
                l.inner, EnumSet.of(AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL,
                SMB2CreateDisposition.FILE_OPEN, EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
            )
        }
        val first = open()
        val size = runCatching { first.fileInformation.standardInformation.endOfFile }.getOrDefault(Long.MAX_VALUE)
        return object : InputStream() {
            var file = first
            var position = offset
            var closed = false
            val one = ByteArray(1)
            override fun read(): Int = if (read(one, 0, 1) <= 0) -1 else one[0].toInt() and 0xFF
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (closed) throw java.io.IOException("SMB: stream closed")
                if (len == 0) return 0
                if (position >= size) return -1
                val want = minOf(len.toLong(), size - position, 1L shl 20).toInt()
                var attempt = 0
                while (true) {
                    try {
                        val n = file.read(b, position, off, want)
                        if (n <= 0) return -1
                        position += n
                        return n
                    } catch (e: Exception) {
                        // The share or the whole connection went away under us (server idle
                        // timeout, another call reconnected, Wi-Fi switch): open the file again
                        // and carry on from the same position instead of failing the stream.
                        if (closed || ++attempt > 2) throw java.io.IOException("SMB: ${e.message}", e)
                        runCatching { file.close() }
                        if (attempt == 2) reconnect()
                        file = try {
                            open()
                        } catch (again: Exception) {
                            throw java.io.IOException("SMB: ${again.message}", again)
                        }
                    }
                }
            }
            override fun skip(n: Long): Long {
                val k = n.coerceIn(0, (size - position).coerceAtLeast(0))
                position += k
                return k
            }

            override fun available(): Int = (size - position).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
            override fun close() {
                if (closed) return
                closed = true
                runCatching { file.close() }
            }
        }
    }

    /** Drops the cached connection so the next call connects again. */
    private fun reconnect() {
        synchronized(this) {
            runCatching { connection?.close() }
            connection = null
            session = null
            shares.clear()
        }
    }

    override fun openOutput(path: String): OutputStream {
        val l = loc(path) ?: throw FileSourceException("SMB: not a file")
        val file = call {
            share(l.share).openFile(
                l.inner, EnumSet.of(AccessMask.GENERIC_WRITE), null, SMB2ShareAccess.ALL,
                SMB2CreateDisposition.FILE_OVERWRITE_IF, EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
            )
        }
        val out = file.outputStream
        return object : OutputStream() {
            var closed = false
            override fun write(b: Int) = out.write(b)
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
            override fun flush() = out.flush()
            override fun close() {
                if (closed) return
                closed = true
                try {
                    out.close()
                } finally {
                    runCatching { file.close() }
                }
            }
        }
    }

    override fun createDirectory(path: String): FileEntry {
        val l = loc(path)?.takeIf { it.inner.isNotEmpty() } ?: throw FileSourceException("SMB: cannot create a share")
        call { share(l.share).mkdir(l.inner) }
        return stat(path) ?: throw FileSourceException("SMB: mkdir failed")
    }

    override fun createFile(path: String): FileEntry {
        openOutput(path).close()
        return stat(path) ?: throw FileSourceException("SMB: create failed")
    }

    override fun delete(path: String) {
        val e = stat(path) ?: return
        val l = loc(path)?.takeIf { it.inner.isNotEmpty() } ?: throw FileSourceException("SMB: cannot delete a share")
        call {
            if (e.isDirectory) share(l.share).rmdir(l.inner, true) else share(l.share).rm(l.inner)
        }
    }

    private fun renameTo(from: Loc, to: Loc) {
        if (from.share != to.share) throw FileSourceException("SMB: different shares")
        val share = share(from.share)
        val entry = share.open(
            from.inner, EnumSet.of(AccessMask.DELETE, AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL,
            SMB2CreateDisposition.FILE_OPEN, null,
        )
        entry.use { it.rename(to.inner, false) }
    }

    override fun rename(path: String, newName: String): FileEntry {
        val from = loc(path) ?: throw FileSourceException("SMB: cannot rename")
        val target = PathUtils.join(PathUtils.parent(path) ?: "/", newName)
        call { renameTo(from, loc(target)!!) }
        return stat(target) ?: throw FileSourceException("SMB: rename failed")
    }

    override fun moveWithin(from: String, toDirectory: String, newName: String): Boolean = runCatching {
        val a = loc(from) ?: return false
        val b = loc(PathUtils.join(toDirectory, newName)) ?: return false
        if (a.share != b.share || a.inner.isEmpty()) return false
        call { renameTo(a, b) }
        true
    }.getOrDefault(false)

    override fun setLastModified(path: String, time: Long): Boolean = runCatching {
        val l = loc(path) ?: return false
        call {
            val share = share(l.share)
            val info = share.getFileInformation(l.inner).basicInformation
            val ft = FileTime.ofEpochMillis(time)
            share.setFileInformation(
                l.inner,
                FileBasicInformation(info.creationTime, ft, ft, info.changeTime, info.fileAttributes),
            )
        }
        true
    }.getOrDefault(false)

    override fun close() {
        synchronized(this) {
            runCatching { connection?.close() }
            connection = null
            session = null
            shares.clear()
        }
    }
}
