package app.pliko.core.vault

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.random.Random

class VaultTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun roundTripAndRandomAccess() {
        val dir = tmp.newFolder("vault")
        val data = Random(3).nextBytes(VaultCrypto.CHUNK * 3 + 1234)
        val v = Vault(dir, iterations = 1000)
        v.setUp("1234".toCharArray(), "kot")
        val item = v.add("film ą.mp4", "/sdcard/DCIM/film ą.mp4", 1000, data.inputStream())
        assertEquals(data.size.toLong(), item.size)
        assertArrayEquals(data, v.open(item).use { it.readBytes() })
        for (off in listOf(0L, 1L, VaultCrypto.CHUNK.toLong() - 1, VaultCrypto.CHUNK.toLong(), data.size.toLong() - 5)) {
            assertArrayEquals(data.copyOfRange(off.toInt(), data.size), v.open(item, off).use { it.readBytes() })
        }
        // Content and names are not readable on disk.
        val raw = File(dir, "data/${item.id}").readBytes()
        assertEquals(VaultCrypto.encryptedSize(data.size.toLong()), raw.size.toLong())
        assertFalse(File(dir, "index.bin").readText(Charsets.ISO_8859_1).contains("film"))

        v.lock()
        val again = Vault(dir, iterations = 1000)
        assertFalse(again.unlock("0000".toCharArray()))
        assertTrue(again.unlock("1234".toCharArray()))
        assertEquals("kot", again.hint)
        assertEquals(listOf("film ą.mp4"), again.items().map { it.name })
        assertTrue(again.changePassword("1234".toCharArray(), "9999".toCharArray()))
        assertTrue(Vault(dir, 1000).unlock("9999".toCharArray()))
        again.remove(again.items().first())
        assertTrue(again.items().isEmpty())
    }

    @Test fun emptyAndTamper() {
        val dir = tmp.newFolder("vault2")
        val v = Vault(dir, iterations = 1000)
        v.setUp("pw".toCharArray())
        val empty = v.add("pusty.txt", "/x", 0, ByteArray(0).inputStream())
        assertEquals(0, v.open(empty).use { it.readBytes() }.size)
        val item = v.add("a.bin", "/a", 0, ByteArray(100) { it.toByte() }.inputStream())
        val f = File(dir, "data/${item.id}")
        val bytes = f.readBytes()
        bytes[VaultCrypto.HEADER + 3] = (bytes[VaultCrypto.HEADER + 3].toInt() xor 1).toByte()
        f.writeBytes(bytes)
        try {
            v.open(item).use { it.readBytes() }
            throw AssertionError("tampering not detected")
        } catch (e: java.io.IOException) {
            assertTrue(e.message!!.contains("damaged"))
        }
    }
}
