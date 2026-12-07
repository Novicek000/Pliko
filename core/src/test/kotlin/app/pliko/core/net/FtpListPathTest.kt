package app.pliko.core.net

import org.apache.ftpserver.FtpServerFactory
import org.apache.ftpserver.command.Command
import org.apache.ftpserver.command.CommandFactoryFactory
import org.apache.ftpserver.command.impl.LIST
import org.apache.ftpserver.command.impl.MLSD
import org.apache.ftpserver.ftplet.FtpRequest
import org.apache.ftpserver.impl.DefaultFtpRequest
import org.apache.ftpserver.impl.FtpIoSession
import org.apache.ftpserver.impl.FtpServerContext
import org.apache.ftpserver.listener.ListenerFactory
import org.apache.ftpserver.DataConnectionConfigurationFactory
import org.apache.ftpserver.filesystem.nativefs.NativeFileSystemFactory
import org.apache.ftpserver.usermanager.PropertiesUserManagerFactory
import org.apache.ftpserver.usermanager.impl.BaseUser
import org.apache.ftpserver.usermanager.impl.WritePermission
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.ServerSocket

/**
 * Some FTP servers ignore the folder given to LIST / MLSD and always list the current folder.
 * Entering "data" then showed the top folder again (Adrian, 2.2.3).
 */
class FtpListPathTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun freePort() = ServerSocket(0).use { it.localPort }

    /** Runs [inner] as if the client had sent the command without a path. */
    private class IgnorePath(private val inner: Command, private val name: String) : Command {
        override fun execute(session: FtpIoSession, context: FtpServerContext, request: FtpRequest) =
            inner.execute(session, context, DefaultFtpRequest(name))
    }

    private fun server(root: File, port: Int, pasv: Int, mlsd: Boolean): org.apache.ftpserver.FtpServer {
        val factory = FtpServerFactory()
        factory.addListener("default", ListenerFactory().apply {
            this.port = port
            dataConnectionConfiguration = DataConnectionConfigurationFactory().apply { passivePorts = "$pasv-${pasv + 20}" }.createDataConnectionConfiguration()
        }.createListener())
        factory.fileSystem = NativeFileSystemFactory().apply { isCreateHome = false }
        factory.commandFactory = CommandFactoryFactory().apply {
            addCommand("LIST", IgnorePath(LIST(), "LIST"))
            addCommand("MLSD", IgnorePath(MLSD(), "MLSD"))
            if (!mlsd) addCommand("FEAT", object : Command {
                override fun execute(session: FtpIoSession, context: FtpServerContext, request: FtpRequest) {
                    session.write(org.apache.ftpserver.ftplet.DefaultFtpReply(211, "Features:\nUTF8\nEnd"))
                }
            })
        }.createCommandFactory()
        val users = PropertiesUserManagerFactory().createUserManager()
        users.save(BaseUser().apply { name = "u"; password = "p"; homeDirectory = root.absolutePath; authorities = listOf(WritePermission()) })
        factory.userManager = users
        return factory.createServer().also { it.start() }
    }

    private fun check(mlsd: Boolean) {
        val root = tmp.newFolder("root-$mlsd")
        File(root, "data/inner").mkdirs()
        File(root, "data/plik w data.txt").writeText("x")
        File(root, "na gorze.txt").writeText("y")
        val port = freePort()
        val srv = server(root, port, freePort(), mlsd)
        try {
            val src = FtpFileSource(ServerConfig("t", ServerType.FTP, "t", "127.0.0.1", port, "u", "p"))
            assertEquals(setOf("data", "na gorze.txt"), src.list("/").map { it.name }.toSet())
            assertEquals(setOf("inner", "plik w data.txt"), src.list("/data").map { it.name }.toSet())
            assertEquals(emptyList<String>(), src.list("/data/inner").map { it.name })
            // Back at the top after going down.
            assertEquals(setOf("data", "na gorze.txt"), src.list("/").map { it.name }.toSet())
            src.close()
        } finally {
            srv.stop()
        }
    }

    @Test fun serverIgnoringMlsdPath() = check(mlsd = true)
    @Test fun serverIgnoringListPath() = check(mlsd = false)
}
