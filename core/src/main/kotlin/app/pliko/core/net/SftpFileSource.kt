package app.pliko.core.net

import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.FileSource
import app.pliko.core.fs.FileSourceException
import app.pliko.core.fs.PathUtils
import app.pliko.core.fs.StreamUtils
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.SftpATTRS
import com.jcraft.jsch.SftpException
import java.io.InputStream
import java.io.OutputStream
import java.util.Properties

/** SFTP through JSch. One SSH session, a small pool of SFTP channels. */
class SftpFileSource(private val config: ServerConfig) : FileSource {
    override val id: String = config.sourceId

    private var session: Session? = null
    private val idle = ArrayDeque<ChannelSftp>()

    @Synchronized
    private fun session(): Session {
        session?.takeIf { it.isConnected }?.let { return it }
        try {
            val jsch = JSch()
            if (config.privateKey.isNotBlank()) {
                jsch.addIdentity("pliko", config.privateKey.toByteArray(), null, config.password.takeIf { it.isNotEmpty() }?.toByteArray())
            }
            val s = jsch.getSession(config.username, config.host, config.port)
            if (config.password.isNotEmpty()) s.setPassword(config.password)
            s.setConfig(Properties().apply {
                put("StrictHostKeyChecking", "no")
                put("PreferredAuthentications", "publickey,keyboard-interactive,password")
            })
            s.setServerAliveInterval(20_000)
            s.connect(15_000)
            session = s
            return s
        } catch (e: Exception) {
            throw FileSourceException("SFTP: ${e.message}", e)
        }
    }

    private fun newChannel(): ChannelSftp {
        val ch = session().openChannel("sftp") as ChannelSftp
        ch.connect(15_000)
        return ch
    }

    private fun borrow(): ChannelSftp = synchronized(idle) { idle.removeFirstOrNull()?.takeIf { it.isConnected } } ?: newChannel()

    private fun release(ch: ChannelSftp) = synchronized(idle) {
        if (ch.isConnected && idle.size < 3) idle.addLast(ch) else ch.disconnect()
    }

    private fun <T> withChannel(block: (ChannelSftp) -> T): T {
        var attempt = 0
        while (true) {
            val ch = try {
                borrow()
            } catch (e: Exception) {
                synchronized(this) { session?.disconnect(); session = null }
                if (++attempt >= 2) throw if (e is FileSourceException) e else FileSourceException("SFTP: ${e.message}", e)
                continue
            }
            try {
                val r = block(ch)
                release(ch)
                return r
            } catch (e: SftpException) {
                release(ch)
                throw FileSourceException("SFTP: ${e.message}", e)
            } catch (e: Exception) {
                ch.disconnect()
                if (e is FileSourceException) throw e
                if (++attempt >= 2) throw FileSourceException("SFTP: ${e.message}", e)
                synchronized(this) { session?.disconnect(); session = null }
            }
        }
    }

    private fun entry(path: String, name: String, a: SftpATTRS) = FileEntry(
        name = name,
        path = path,
        isDirectory = a.isDir,
        size = if (a.isDir) 0 else a.size,
        lastModified = a.mTime * 1000L,
        permissions = a.permissions and 0x1FF,
    )

    override val supportsPermissions: Boolean get() = true

    override fun setPermissions(path: String, mode: Int) = withChannel { ch -> ch.chmod(mode and 0xFFF, PathUtils.normalize(path)) }

    override fun list(path: String): List<FileEntry> = withChannel { ch ->
        val dir = PathUtils.normalize(path)
        val result = mutableListOf<FileEntry>()
        ch.ls(dir) { e ->
            val name = e.filename
            if (name != "." && name != "..") {
                var attrs = e.attrs
                if (attrs.isLink) attrs = runCatching { ch.stat(PathUtils.join(dir, name)) }.getOrDefault(attrs)
                result += entry(PathUtils.join(dir, name), name, attrs)
            }
            ChannelSftp.LsEntrySelector.CONTINUE
        }
        result
    }

    override fun stat(path: String): FileEntry? {
        val p = PathUtils.normalize(path)
        return try {
            withChannel { ch -> entry(p, PathUtils.name(p).ifEmpty { "/" }, ch.stat(p)) }
        } catch (e: FileSourceException) {
            val cause = e.cause
            if (cause is SftpException && cause.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) null else throw e
        }
    }

    override fun openInput(path: String): InputStream = openInput(path, 0)

    override fun openInput(path: String, offset: Long): InputStream {
        val ch = newChannel()
        return try {
            StreamUtils.onClose(ch.get(PathUtils.normalize(path), null, offset)) { ch.disconnect() }
        } catch (e: Exception) {
            ch.disconnect()
            throw FileSourceException("SFTP: ${e.message}", e)
        }
    }

    override fun openOutput(path: String): OutputStream {
        val ch = newChannel()
        return try {
            StreamUtils.onClose(ch.put(PathUtils.normalize(path), ChannelSftp.OVERWRITE)) { ch.disconnect() }
        } catch (e: Exception) {
            ch.disconnect()
            throw FileSourceException("SFTP: ${e.message}", e)
        }
    }

    override fun createDirectory(path: String): FileEntry {
        withChannel { it.mkdir(PathUtils.normalize(path)) }
        return stat(path) ?: throw FileSourceException("SFTP: mkdir failed")
    }

    override fun createFile(path: String): FileEntry {
        openOutput(path).close()
        return stat(path) ?: throw FileSourceException("SFTP: create failed")
    }

    override fun delete(path: String) {
        val e = stat(path) ?: return
        withChannel { ch -> deleteRecursive(ch, e) }
    }

    private fun deleteRecursive(ch: ChannelSftp, e: FileEntry) {
        if (e.isDirectory) {
            val children = mutableListOf<FileEntry>()
            ch.ls(e.path) { le ->
                if (le.filename != "." && le.filename != "..") children += entry(PathUtils.join(e.path, le.filename), le.filename, le.attrs)
                ChannelSftp.LsEntrySelector.CONTINUE
            }
            children.forEach { deleteRecursive(ch, it) }
            ch.rmdir(e.path)
        } else {
            ch.rm(e.path)
        }
    }

    override fun rename(path: String, newName: String): FileEntry {
        val target = PathUtils.join(PathUtils.parent(path) ?: "/", newName)
        withChannel { it.rename(PathUtils.normalize(path), target) }
        return stat(target) ?: throw FileSourceException("SFTP: rename failed")
    }

    override fun moveWithin(from: String, toDirectory: String, newName: String): Boolean = runCatching {
        withChannel { it.rename(PathUtils.normalize(from), PathUtils.join(toDirectory, newName)) }
        true
    }.getOrDefault(false)

    override fun setLastModified(path: String, time: Long): Boolean = runCatching {
        withChannel { it.setMtime(PathUtils.normalize(path), (time / 1000).toInt()) }
        true
    }.getOrDefault(false)

    override fun close() {
        synchronized(idle) { idle.forEach { it.disconnect() }; idle.clear() }
        synchronized(this) { session?.disconnect(); session = null }
    }
}
