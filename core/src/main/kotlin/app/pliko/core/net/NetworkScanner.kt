package app.pliko.core.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import kotlin.coroutines.coroutineContext

/** A server found on the local network. */
data class DiscoveredServer(val host: String, val port: Int, val type: ServerType, val name: String?) {
    val label: String get() = name ?: host
}

/**
 * Finds file servers on the local network: probes every address of the /24 subnet for SMB, FTP,
 * SFTP and WebDAV ports, then asks for the machine name (NetBIOS, then reverse DNS).
 */
class NetworkScanner(
    private val connectTimeoutMs: Int = 350,
    private val parallelism: Int = 64,
) {
    private data class Probe(val port: Int, val type: ServerType, val http: Boolean = false)

    private val probes = listOf(
        Probe(445, ServerType.SMB),
        Probe(21, ServerType.FTP),
        Probe(22, ServerType.SFTP),
        Probe(2121, ServerType.FTP),
        Probe(80, ServerType.WEBDAV, http = true),
        Probe(5005, ServerType.WEBDAV, http = true),
        Probe(8080, ServerType.WEBDAV, http = true),
        Probe(8081, ServerType.WEBDAV, http = true),
    )

    /** "192.168.1.23" -> the 254 addresses of 192.168.1.0/24 (without [own]). */
    fun subnetHosts(own: String): List<String> {
        val parts = own.split('.')
        if (parts.size != 4) return emptyList()
        val prefix = parts.take(3).joinToString(".") + "."
        return (1..254).map { prefix + it }.filter { it != own }
    }

    suspend fun scan(hosts: List<String>, onFound: (DiscoveredServer) -> Unit = {}, onProgress: (Int, Int) -> Unit = { _, _ -> }): List<DiscoveredServer> =
        withContext(Dispatchers.IO) {
            val gate = Semaphore(parallelism)
            val found = java.util.Collections.synchronizedList(mutableListOf<DiscoveredServer>())
            val done = java.util.concurrent.atomic.AtomicInteger()
            coroutineScope {
                hosts.map { host ->
                    async {
                        gate.withPermit {
                            coroutineContext.ensureActive()
                            val open = probes.filter { isOpen(host, it) }
                            if (open.isNotEmpty()) {
                                val name = machineName(host)
                                for (p in open) {
                                    val server = DiscoveredServer(host, p.port, p.type, name)
                                    found += server
                                    onFound(server)
                                }
                            }
                            onProgress(done.incrementAndGet(), hosts.size)
                        }
                    }
                }.awaitAll()
            }
            found.sortedWith(compareBy({ it.label.lowercase() }, { it.port }))
        }

    private fun isOpen(host: String, probe: Probe): Boolean {
        val reachable = runCatching {
            Socket().use { it.connect(InetSocketAddress(host, probe.port), connectTimeoutMs) }
            true
        }.getOrDefault(false)
        if (!reachable || !probe.http) return reachable
        return isWebDav(host, probe.port)
    }

    /** An open HTTP port only counts when the server answers OPTIONS with a "DAV" header. */
    private fun isWebDav(host: String, port: Int): Boolean = runCatching {
        val c = URL("http://$host:$port/").openConnection() as HttpURLConnection
        c.requestMethod = "OPTIONS"
        c.connectTimeout = 1000
        c.readTimeout = 1500
        c.instanceFollowRedirects = false
        try {
            c.responseCode
            c.getHeaderField("DAV") != null
        } finally {
            c.disconnect()
        }
    }.getOrDefault(false)

    private fun machineName(host: String): String? =
        netbiosName(host) ?: runCatching {
            val n = InetAddress.getByName(host).canonicalHostName
            n.takeIf { it != host }?.removeSuffix(".local")?.removeSuffix(".lan")?.removeSuffix(".home")
        }.getOrNull()

    /** NetBIOS node status query (UDP 137): returns the Windows / Samba computer name. */
    fun netbiosName(host: String, timeoutMs: Int = 700): String? = runCatching {
        val q = ByteArray(50)
        q[0] = 0x50; q[1] = 0x4C // transaction id
        q[5] = 1 // one question
        q[12] = 0x20
        val name = ByteArray(16).also { it[0] = '*'.code.toByte() }
        for (i in 0 until 16) {
            val b = name[i].toInt() and 0xFF
            q[13 + i * 2] = ('A'.code + (b shr 4)).toByte()
            q[14 + i * 2] = ('A'.code + (b and 0x0F)).toByte()
        }
        q[45] = 0; q[46] = 0; q[47] = 0x21 // NBSTAT
        q[48] = 0; q[49] = 1 // IN
        DatagramSocket().use { s ->
            s.soTimeout = timeoutMs
            s.send(DatagramPacket(q, q.size, InetAddress.getByName(host), 137))
            val buf = ByteArray(1024)
            val resp = DatagramPacket(buf, buf.size)
            s.receive(resp)
            val count = buf[56].toInt() and 0xFF
            for (i in 0 until count) {
                val off = 57 + i * 18
                if (off + 18 > resp.length) break
                val suffix = buf[off + 15].toInt() and 0xFF
                val group = (buf[off + 16].toInt() and 0x80) != 0
                if (suffix == 0 && !group) {
                    return@runCatching String(buf, off, 15, Charsets.US_ASCII).trim().ifEmpty { null }
                }
            }
            null
        }
    }.getOrNull()
}
