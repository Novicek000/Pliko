package app.pliko.core.text

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextFilesTest {
    @Test
    fun recognisesTextFiles() {
        listOf("a.txt", "run.sh", "README.md", "app.LOG", "x.json", "Makefile", ".bashrc", "build.prop", "a.yaml").forEach {
            assertTrue(it, TextFiles.isText(it))
        }
        listOf("a.jpg", "b.mp4", "c.zip", "noext", "x.apk").forEach { assertFalse(it, TextFiles.isText(it)) }
    }

    @Test
    fun roundTripsUtf8Crlf() {
        val bytes = "zażółć\r\ngęślą\r\n".toByteArray()
        val d = TextFiles.decode(bytes)
        assertEquals("zażółć\ngęślą\n", d.text)
        assertEquals("\r\n", d.lineSeparator)
        assertArrayEquals(bytes, TextFiles.encode(d.text, d))
    }

    @Test
    fun keepsBomAndUtf16() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "abc".toByteArray()
        val d = TextFiles.decode(bom)
        assertEquals("abc", d.text)
        assertArrayEquals(bom, TextFiles.encode("abc", d))
        val le = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "hi\n".toByteArray(Charsets.UTF_16LE)
        val d2 = TextFiles.decode(le)
        assertEquals("hi\n", d2.text)
        assertArrayEquals(le, TextFiles.encode(d2.text, d2))
    }

    @Test
    fun fallsBackToWindows1250() {
        val cp = charset("windows-1250")
        val bytes = "Łódź".toByteArray(cp)
        val d = TextFiles.decode(bytes)
        assertEquals("Łódź", d.text)
        assertArrayEquals(bytes, TextFiles.encode(d.text, d))
    }

    @Test
    fun truncatedUtf8IsStillUtf8() {
        val bytes = "aąą".toByteArray()
        val cut = bytes.copyOf(bytes.size - 1)
        assertEquals(Charsets.UTF_8, TextFiles.decode(cut).charset)
    }
}
