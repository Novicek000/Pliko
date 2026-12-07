package app.pliko.core.net

import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.FileSource
import app.pliko.core.fs.FileSourceException
import app.pliko.core.fs.PathUtils
import app.pliko.core.fs.StreamUtils
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPFile
import org.apache.commons.net.ftp.FTPReply
import org.apache.commons.net.ftp.FTPSClient
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.Duration

/** FTP / FTPS through Apache commons-net. Streams get their own connection. */
class FtpFileSource(private val config: ServerConfig) : FileSource {
    override val id: String = config.sourceId

    private val idle = ArrayDeque<FTPClient>()
    private var mlsd: Boolean? = null

    private fun connect(): FTPClient {
        val client = if (config.type == ServerType.FTPS) FTPSClient(config.implicitTls) else FTPClient()
        client.controlEncoding = config.encoding.ifBlank { "UTF-8" }
        client.connectTimeout = 15_000
        client.defaultTimeout = 30_000
        try {
            client.connect(config.host, config.port)
            if (!FTPReply.isPositiveCompletion(client.replyCode)) throw FileSourceException("FTP: ${client.replyString.trim()}")
            client.soTimeout = 60_000
            if (client is FTPSClient) {
                client.execPBSZ(0)
                client.execPROT("P")
            }
            val user = if (config.anonymous || config.username.isBlank()) "anonymous" else config.username
            val pass = if (config.anonymous || config.username.isBlank()) "pliko@" else config.password
            if (!client.login(user, pass)) throw FileSourceException("FTP login failed: ${client.replyString.trim()}")
            if (config.activeMode) client.enterLocalActiveMode() else client.enterLocalPassiveMode()
            client.setFileType(FTP.BINARY_FILE_TYPE)
            client.setControlKeepAliveTimeout(Duration.ofSeconds(30))
            if (client.controlEncoding.equals("UTF-8", ignoreCase = true)) runCatching { client.sendCommand("OPTS UTF8 ON") }
            if (mlsd == null) mlsd = runCatching { client.hasFeature("MLSD") }.getOrDefault(false)
            return client
        } catch (e: Exception) {
            runCatching { client.disconnect() }
            throw if (e is FileSourceException) e else FileSourceException("FTP: ${e.message}", e)
        }
    }

    private fun borrow(): FTPClient = synchronized(idle) { idle.removeFirstOrNull() } ?: connect()

    private fun release(client: FTPClient) {
        if (!client.isConnected) return
        synchronized(idle) {
            if (idle.size < 2) idle.addLast(client) else runCatching { client.disconnect() }
        }
    }

    private fun discard(client: FTPClient) {
        runCatching { client.disconnect() }
    }

    /** Runs [block] on a pooled connection, retrying once on a fresh one when the old one died. */
    private fun <T> withClient(block: (FTPClient) -> T): T {
        var attempt = 0
        while (true) {
            val client = borrow()
            try {
                val result = block(client)
                release(client)
                return result
            } catch (e: IOException) {
                discard(client)
                if (++attempt >= 2) throw FileSourceException("FTP: ${e.message}", e)
            } catch (e: Exception) {
                discard(client)
                throw e
            }
        }
    }

    private fun toEntry(dir: String, f: FTPFile): FileEntry = FileEntry(
        name = f.name,
        path = PathUtils.join(dir, f.name),
        isDirectory = f.isDirectory,
        size = if (f.isDirectory) 0 else f.size.coerceAtLeast(0),
        lastModified = f.timestamp?.timeInMillis ?: 0L,
        permissions = permissionsOf(f),
    )

    /** rwx bits from the listing (LIST "-rwxr-xr-x" or MLSD "UNIX.mode"), -1 when the server sends none. */
    private fun permissionsOf(f: FTPFile): Int {
        f.rawListing?.let { raw ->
            Regex("""(?i)unix\.mode=0?([0-7]{3,4});""").find(raw)?.let { return it.groupValues[1].toInt(8) and 0x1FF }
        }
        var mode = 0
        var any = false
        val groups = intArrayOf(FTPFile.USER_ACCESS, FTPFile.GROUP_ACCESS, FTPFile.WORLD_ACCESS)
        val perms = intArrayOf(FTPFile.READ_PERMISSION, FTPFile.WRITE_PERMISSION, FTPFile.EXECUTE_PERMISSION)
        for ((gi, g) in groups.withIndex()) for ((pi, p) in perms.withIndex()) {
            if (f.hasPermission(g, p)) { mode = mode or (1 shl (8 - gi * 3 - pi)); any = true }
        }
        // MLSD without UNIX.mode reports nothing useful: unknown rather than "000".
        return if (any || (f.rawListing?.firstOrNull() in setOf('-', 'd', 'l'))) mode else -1
    }

    override val supportsPermissions: Boolean get() = true

    override fun setPermissions(path: String, mode: Int) = withClient { c ->
        val octal = Integer.toOctalString(mode and 0xFFF).padStart(3, '0')
        if (!c.sendSiteCommand("CHMOD $octal ${PathUtils.normalize(path)}")) {
            throw FileSourceException("FTP CHMOD: ${c.replyString.trim()}")
        }
    }

    /**
     * Lists a folder by changing into it first and listing "here". Some servers ignore the path
     * given to LIST/MLSD (they list the current folder instead), and LIST of a symbolic link shows
     * the link rather than its contents; both made every folder look like the top one.
     */
    private fun listRaw(client: FTPClient, path: String): Array<FTPFile> {
        val p = PathUtils.normalize(path)
        val inside = runCatching { client.changeWorkingDirectory(p) }.getOrDefault(false)
        val files = when {
            inside && mlsd == true -> client.mlistDir()
            inside -> client.listFiles()
            mlsd == true -> client.mlistDir(p)
            else -> client.listFiles(p)
        }
        val failed = files == null ||
            (files.isEmpty() && !FTPReply.isPositiveCompletion(client.replyCode) && !FTPReply.isPositivePreliminary(client.replyCode))
        val reply = client.replyString?.trim()
        // Don't stay inside: a server may refuse to remove or rename the current folder.
        if (inside) runCatching { client.changeWorkingDirectory("/") }
        if (failed) throw FileSourceException("FTP: $reply")
        return files!!
    }

    override fun list(path: String): List<FileEntry> = withClient { c ->
        val dir = PathUtils.normalize(path)
        listRaw(c, path)
            // Some servers answer with full paths ("/data/x"): keep just the name.
            .onEach { if (it.name.contains('/')) it.name = it.name.trimEnd('/').substringAfterLast('/') }
            .filter { it.name != "." && it.name != ".." && it.name.isNotEmpty() }
            .map { f ->
                val e = toEntry(dir, f)
                // A link to a folder opens as a folder.
                if (f.isSymbolicLink && runCatching { c.changeWorkingDirectory(e.path) }.getOrDefault(false)) {
                    runCatching { c.changeWorkingDirectory("/") }
                    e.copy(isDirectory = true, size = 0)
                } else e
            }
    }

    override fun stat(path: String): FileEntry? {
        val p = PathUtils.normalize(path)
        if (p == "/") return FileEntry("/", "/", true, 0, 0)
        val parent = PathUtils.parent(p) ?: "/"
        val name = PathUtils.name(p)
        return runCatching { list(parent) }.getOrNull()?.firstOrNull { it.name == name }
    }

    override fun openInput(path: String): InputStream = openInput(path, 0)

    override fun openInput(path: String, offset: Long): InputStream {
        val client = connect()
        try {
            if (offset > 0) client.restartOffset = offset
            val stream = client.retrieveFileStream(PathUtils.normalize(path))
                ?: throw FileSourceException("FTP: ${client.replyString.trim()}")
            return StreamUtils.onClose(stream) {
                runCatching { client.abort() }
                runCatching { client.completePendingCommand() }
                discard(client)
            }
        } catch (e: Exception) {
            discard(client)
            throw if (e is FileSourceException) e else FileSourceException("FTP: ${e.message}", e)
        }
    }

    override fun openOutput(path: String): OutputStream {
        val client = connect()
        try {
            val stream = client.storeFileStream(PathUtils.normalize(path))
                ?: throw FileSourceException("FTP: ${client.replyString.trim()}")
            return object : java.io.FilterOutputStream(stream) {
                private var closed = false
                override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
                override fun close() {
                    if (closed) return
                    closed = true
                    try {
                        out.close()
                        if (!client.completePendingCommand()) throw IOException("FTP upload failed: ${client.replyString.trim()}")
                    } finally {
                        discard(client)
                    }
                }
            }
        } catch (e: Exception) {
            discard(client)
            throw if (e is FileSourceException) e else FileSourceException("FTP: ${e.message}", e)
        }
    }

    override fun createDirectory(path: String): FileEntry = withClient { c ->
        if (!c.makeDirectory(PathUtils.normalize(path))) throw FileSourceException("FTP: ${c.replyString.trim()}")
        FileEntry(PathUtils.name(path), PathUtils.normalize(path), true, 0, System.currentTimeMillis())
    }

    override fun createFile(path: String): FileEntry = withClient { c ->
        if (!c.storeFile(PathUtils.normalize(path), ByteArrayInputStream(ByteArray(0)))) throw FileSourceException("FTP: ${c.replyString.trim()}")
        FileEntry(PathUtils.name(path), PathUtils.normalize(path), false, 0, System.currentTimeMillis())
    }

    override fun delete(path: String) {
        val entry = stat(path) ?: return
        withClient { c -> deleteRecursive(c, entry) }
    }

    private fun deleteRecursive(c: FTPClient, entry: FileEntry) {
        if (entry.isDirectory) {
            listRaw(c, entry.path).filter { it.name != "." && it.name != ".." }.forEach { deleteRecursive(c, toEntry(entry.path, it)) }
            if (!c.removeDirectory(entry.path)) throw FileSourceException("FTP: ${c.replyString.trim()}")
        } else if (!c.deleteFile(entry.path)) {
            throw FileSourceException("FTP: ${c.replyString.trim()}")
        }
    }

    override fun rename(path: String, newName: String): FileEntry = withClient { c ->
        val target = PathUtils.join(PathUtils.parent(path) ?: "/", newName)
        if (!c.rename(PathUtils.normalize(path), target)) throw FileSourceException("FTP: ${c.replyString.trim()}")
        null
    }.let { stat(PathUtils.join(PathUtils.parent(path) ?: "/", newName)) ?: throw FileSourceException("Rename failed") }

    override fun moveWithin(from: String, toDirectory: String, newName: String): Boolean = runCatching {
        withClient { c -> c.rename(PathUtils.normalize(from), PathUtils.join(toDirectory, newName)) }
    }.getOrDefault(false)

    override fun setLastModified(path: String, time: Long): Boolean = runCatching {
        val stamp = java.text.SimpleDateFormat("yyyyMMddHHmmss", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }.format(java.util.Date(time))
        withClient { c -> c.setModificationTime(PathUtils.normalize(path), stamp) }
    }.getOrDefault(false)

    override fun close() {
        synchronized(idle) {
            idle.forEach { runCatching { it.logout(); it.disconnect() } }
            idle.clear()
        }
    }
}
