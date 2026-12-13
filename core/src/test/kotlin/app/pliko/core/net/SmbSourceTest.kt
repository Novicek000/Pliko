package app.pliko.core.net

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Runs against a real SMB server when PLIKO_SMB_TEST="host:port:share:user:password" is set,
 * e.g. impacket's smbserver.py started by the developer or CI.
 */
class SmbSourceTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun smb() {
        val spec = System.getenv("PLIKO_SMB_TEST")
        assumeTrue("PLIKO_SMB_TEST not set", !spec.isNullOrBlank())
        val (host, port, share, user, pass) = spec!!.split(':')
        val src = SmbFileSource(ServerConfig("t", ServerType.SMB, "t", host, port.toInt(), user, pass, path = "/$share"))
        val shares = src.list("/").map { it.name }
        assertTrue("shares: $shares", shares.any { it.equals(share, ignoreCase = true) })
        SourceContract.run(src, "/$share", tmp.newFolder("scratch"))
        src.close()
    }

    /** A stream keeps reading after the connection under it was dropped (2.4.1 crash). */
    @Test fun streamSurvivesClosedShare() {
        val spec = System.getenv("PLIKO_SMB_TEST")
        assumeTrue("PLIKO_SMB_TEST not set", !spec.isNullOrBlank())
        val (host, port, share, user, pass) = spec!!.split(':')
        val src = SmbFileSource(ServerConfig("t", ServerType.SMB, "t", host, port.toInt(), user, pass, path = "/$share"))
        val data = ByteArray(3 shl 20) { (it * 31 + 7).toByte() }
        val path = "/$share/reconnect-${System.nanoTime()}.bin"
        src.openOutput(path).use { it.write(data) }
        try {
            val got = java.io.ByteArrayOutputStream()
            src.openInput(path, 0).use { input ->
                val buf = ByteArray(64 * 1024)
                var n = input.read(buf)
                got.write(buf, 0, n)
                src.close() // the share and connection are gone now
                while (true) {
                    n = input.read(buf)
                    if (n < 0) break
                    got.write(buf, 0, n)
                }
            }
            org.junit.Assert.assertArrayEquals(data, got.toByteArray())
        } finally {
            runCatching { src.delete(path) }
            src.close()
        }
    }
}
