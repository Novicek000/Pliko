package app.pliko.core.fs

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class SizeFormatTest {
    private val pl = Locale("pl", "PL")
    @Test fun format() {
        assertEquals("999 B", SizeFormat.format(999, pl))
        assertEquals("1,5 KB", SizeFormat.format(1500, pl))
        assertEquals("28,4 MB", SizeFormat.format(28_400_000, pl))
        assertEquals("140 GB", SizeFormat.format(140_000_000_000, pl))
        assertEquals("256 GB", SizeFormat.format(256_000_000_000, pl))
    }

    @Test fun counter() {
        assertEquals("0 B", SizeFormat.counter(0, pl))
        assertEquals("640 KB", SizeFormat.counter(640_900, pl))
        assertEquals("8,0 MB", SizeFormat.counter(8_040_000, pl))
        assertEquals("350 MB", SizeFormat.counter(350_400_000, pl))
        assertEquals("999 MB", SizeFormat.counter(999_990_000, pl))
        assertEquals("8,50 GB", SizeFormat.counter(8_504_000_000, pl))
        assertEquals("11,99 GB", SizeFormat.counter(11_990_000_000, pl))
        assertEquals("11.99 GB", SizeFormat.counter(11_990_000_000, Locale.ENGLISH))
    }
}
