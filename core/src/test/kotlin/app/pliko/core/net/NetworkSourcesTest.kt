package app.pliko.core.net

import app.pliko.core.fs.LocalFileSource
import app.pliko.core.server.FtpServerHost
import app.pliko.core.server.HttpServer
import app.pliko.core.server.WebDavHandler
import org.apache.sshd.common.file.virtualfs.VirtualFileSystemFactory
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider
import org.apache.sshd.sftp.server.SftpSubsystemFactory
import org.junit.Rule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetAddress
import java.net.ServerSocket

class NetworkSourcesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun freePort() = ServerSocket(0).use { it.localPort }

    @Test fun local() {
        val root = tmp.newFolder("root")
        SourceContract.run(LocalFileSource(), root.absolutePath, tmp.newFolder("scratch"))
    }

    @Test fun ftp() {
        val root = tmp.newFolder("ftproot")
        val port = freePort()
        val pasv = freePort()
        val server = FtpServerHost(root, port, "adrian", "tajne", allowAnonymous = false, passivePorts = "$pasv-${pasv + 20}")
        server.start()
        try {
            val src = FtpFileSource(ServerConfig("t", ServerType.FTP, "t", "127.0.0.1", port, "adrian", "tajne"))
            SourceContract.run(src, "/", tmp.newFolder("scratch"))
            src.close()
        } finally {
            server.stop()
        }
    }

    @Test fun webdav() {
        val root = tmp.newFolder("davroot")
        val server = HttpServer(0, InetAddress.getLoopbackAddress(), WebDavHandler(LocalFileSource(), root.absolutePath, "adrian", "tajne"))
        server.start()
        try {
            val src = WebDavFileSource(ServerConfig("t", ServerType.WEBDAV, "t", "127.0.0.1", server.actualPort, "adrian", "tajne", path = "/"), tmp.newFolder("tmp"))
            SourceContract.run(src, "/", tmp.newFolder("scratch"))
        } finally {
            server.stop()
        }
    }

    @Test fun webdavWithBasePath() {
        val root = tmp.newFolder("davroot2")
        java.io.File(root, "remote.php/dav/files/adrian").mkdirs()
        val server = HttpServer(0, InetAddress.getLoopbackAddress(), WebDavHandler(LocalFileSource(), root.absolutePath, null, null))
        server.start()
        try {
            val src = WebDavFileSource(
                ServerConfig("t", ServerType.WEBDAV, "t", "127.0.0.1", server.actualPort, path = "/remote.php/dav/files/adrian"),
                tmp.newFolder("tmp"),
            )
            SourceContract.run(src, "/", tmp.newFolder("scratch"))
        } finally {
            server.stop()
        }
    }

    @Test fun sftp() {
        val root = tmp.newFolder("sftproot")
        val sshd = SshServer.setUpDefaultServer().apply {
            port = 0
            host = "127.0.0.1"
            keyPairProvider = SimpleGeneratorHostKeyProvider(tmp.newFile("hostkey.ser").toPath())
            setPasswordAuthenticator { u, p, _ -> u == "adrian" && p == "tajne" }
            subsystemFactories = listOf(SftpSubsystemFactory())
            fileSystemFactory = VirtualFileSystemFactory(root.toPath())
        }
        sshd.start()
        try {
            val src = SftpFileSource(ServerConfig("t", ServerType.SFTP, "t", "127.0.0.1", sshd.port, "adrian", "tajne"))
            SourceContract.run(src, "/", tmp.newFolder("scratch"))
            src.close()
        } finally {
            sshd.stop(true)
        }
    }

    @Test fun sftpPermissions() = kotlinx.coroutines.runBlocking {
        val root = tmp.newFolder("sftpperm")
        java.io.File(root, "dir/sub").mkdirs()
        java.io.File(root, "dir/a.txt").writeText("a")
        java.io.File(root, "dir/sub/b.txt").writeText("b")
        val sshd = SshServer.setUpDefaultServer().apply {
            port = 0
            host = "127.0.0.1"
            keyPairProvider = SimpleGeneratorHostKeyProvider(tmp.newFile("hostkey2.ser").toPath())
            setPasswordAuthenticator { u, p, _ -> u == "adrian" && p == "tajne" }
            subsystemFactories = listOf(SftpSubsystemFactory())
            fileSystemFactory = VirtualFileSystemFactory(root.toPath())
        }
        sshd.start()
        try {
            val src = SftpFileSource(ServerConfig("t", ServerType.SFTP, "t", "127.0.0.1", sshd.port, "adrian", "tajne"))
            assertTrue(src.supportsPermissions)
            val dir = src.stat("/dir")!!
            // Only files inside, recursively.
            val failed = app.pliko.core.fs.Permissions.apply(src, listOf(dir), 0b111_000_000, recursive = true, target = app.pliko.core.fs.PermissionTarget.FILES_ONLY)
            assertEquals(emptyList<Pair<String, String>>(), failed)
            assertEquals("700", app.pliko.core.fs.Permissions.octal(src.stat("/dir/a.txt")!!.permissions))
            assertEquals("700", app.pliko.core.fs.Permissions.octal(src.stat("/dir/sub/b.txt")!!.permissions))
            // Folders untouched.
            assertTrue(src.stat("/dir/sub")!!.permissions != 0b111_000_000)
            // Single file, 644.
            app.pliko.core.fs.Permissions.apply(src, listOf(src.stat("/dir/a.txt")!!), "644".toInt(8), recursive = false)
            assertEquals("rw-r--r--", app.pliko.core.fs.Permissions.symbolic(src.stat("/dir/a.txt")!!.permissions))
            src.close()
        } finally {
            sshd.stop(true)
        }
    }
}
