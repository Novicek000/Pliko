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
}
