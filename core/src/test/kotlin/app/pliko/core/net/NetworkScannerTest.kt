package app.pliko.core.net

import app.pliko.core.fs.LocalFileSource
import app.pliko.core.server.HttpServer
import app.pliko.core.server.WebDavHandler
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.nio.file.Files

class NetworkScannerTest {
    @Test
    fun subnetHostsSkipsOwnAddress() {
        val hosts = NetworkScanner().subnetHosts("192.168.1.23")
        assertEquals(253, hosts.size)
        assertTrue("192.168.1.1" in hosts && "192.168.1.254" in hosts && "192.168.1.23" !in hosts)
    }

    @Test
    fun findsWebDavButNotPlainHttp() {
        val dir = Files.createTempDirectory("scan").toFile()
        val free = runCatching { ServerSocket(8081).close(); true }.getOrDefault(false) &&
            runCatching { ServerSocket(8080).close(); true }.getOrDefault(false)
        org.junit.Assume.assumeTrue(free)
        val dav = HttpServer(8081, null, WebDavHandler(LocalFileSource(), dir.path, "u", "p", false)).also { it.start() }
        // A plain web server (not WebDAV) on 8080 must not be reported.
        val plain = HttpServer(8080, null, { _ -> app.pliko.core.server.HttpResponse.text(200, "hi") }).also { it.start() }
        try {
            val found = runBlocking { NetworkScanner().scan(listOf("127.0.0.1")) }
            assertTrue(found.toString(), found.any { it.port == 8081 && it.type == ServerType.WEBDAV })
            assertTrue(found.toString(), found.none { it.port == 8080 })
        } finally {
            dav.stop()
            plain.stop()
        }
    }
}
