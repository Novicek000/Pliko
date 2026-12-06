package app.pliko.core.server

import org.apache.ftpserver.ConnectionConfigFactory
import org.apache.ftpserver.DataConnectionConfigurationFactory
import org.apache.ftpserver.FtpServer
import org.apache.ftpserver.FtpServerFactory
import org.apache.ftpserver.filesystem.nativefs.NativeFileSystemFactory
import org.apache.ftpserver.ftplet.Authority
import org.apache.ftpserver.listener.ListenerFactory
import org.apache.ftpserver.usermanager.PropertiesUserManagerFactory
import org.apache.ftpserver.usermanager.impl.BaseUser
import org.apache.ftpserver.usermanager.impl.ConcurrentLoginPermission
import org.apache.ftpserver.usermanager.impl.WritePermission
import java.io.File

/** Exposes a local folder over FTP ("phone as network drive"). */
class FtpServerHost(
    private val home: File,
    private val port: Int,
    private val username: String,
    private val password: String,
    private val allowAnonymous: Boolean,
    private val readOnly: Boolean = false,
    private val passivePorts: String = "50000-50100",
    /** Called for every FTP command, so the app can keep Wi-Fi awake while in use. */
    private val onActivity: () -> Unit = {},
    /** A file transfer started (true) or ended (false). */
    private val onTransfer: (Boolean) -> Unit = {},
) {
    private var server: FtpServer? = null

    private companion object {
        val TRANSFERS = setOf("RETR", "STOR", "APPE", "STOU")
    }

    val isRunning: Boolean get() = server?.let { !it.isStopped && !it.isSuspended } == true

    @Synchronized
    fun start() {
        if (isRunning) return
        val factory = FtpServerFactory()
        val listener = ListenerFactory().apply {
            port = this@FtpServerHost.port
            dataConnectionConfiguration = DataConnectionConfigurationFactory().apply {
                passivePorts = this@FtpServerHost.passivePorts
            }.createDataConnectionConfiguration()
            idleTimeout = 300
        }
        factory.addListener("default", listener.createListener())
        factory.connectionConfig = ConnectionConfigFactory().apply {
            isAnonymousLoginEnabled = allowAnonymous
            maxLogins = 20
            maxAnonymousLogins = if (allowAnonymous) 10 else 0
        }.createConnectionConfig()
        factory.fileSystem = NativeFileSystemFactory().apply { isCreateHome = false }
        // (DefaultFtplet's per-command callbacks return null, which drops the connection: answer DEFAULT ourselves.)
        factory.ftplets = mapOf("activity" to object : org.apache.ftpserver.ftplet.DefaultFtplet() {
            override fun beforeCommand(session: org.apache.ftpserver.ftplet.FtpSession, request: org.apache.ftpserver.ftplet.FtpRequest): org.apache.ftpserver.ftplet.FtpletResult {
                onActivity()
                if (request.command?.uppercase() in TRANSFERS) onTransfer(true)
                return org.apache.ftpserver.ftplet.FtpletResult.DEFAULT
            }
            override fun afterCommand(session: org.apache.ftpserver.ftplet.FtpSession, request: org.apache.ftpserver.ftplet.FtpRequest, reply: org.apache.ftpserver.ftplet.FtpReply): org.apache.ftpserver.ftplet.FtpletResult {
                if (request.command?.uppercase() in TRANSFERS) onTransfer(false)
                onActivity()
                return org.apache.ftpserver.ftplet.FtpletResult.DEFAULT
            }
        })
        val users = PropertiesUserManagerFactory().createUserManager()
        fun user(name: String, pass: String?) = BaseUser().apply {
            this.name = name
            this.password = pass
            homeDirectory = home.absolutePath
            maxIdleTime = 600
            authorities = buildList<Authority> {
                if (!readOnly) add(WritePermission())
                add(ConcurrentLoginPermission(10, 10))
            }
        }
        if (username.isNotBlank()) users.save(user(username, password))
        if (allowAnonymous) users.save(user("anonymous", null))
        factory.userManager = users
        server = factory.createServer().also { it.start() }
    }

    @Synchronized
    fun stop() {
        runCatching { server?.stop() }
        server = null
    }
}
