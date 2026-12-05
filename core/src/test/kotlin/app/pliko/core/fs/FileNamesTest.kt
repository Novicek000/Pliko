package app.pliko.core.fs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FileNamesTest {
    @Test fun validate() {
        assertNull(FileNames.validate("zdjęcie.jpg"))
        assertEquals(FileNames.Problem.EMPTY, FileNames.validate("  "))
        assertEquals(FileNames.Problem.ILLEGAL_CHAR, FileNames.validate("a:b"))
        assertEquals(FileNames.Problem.DOT_ONLY, FileNames.validate(".."))
        assertEquals(FileNames.Problem.TOO_LONG, FileNames.validate("ą".repeat(200)))
    }

    @Test fun uniqueName() {
        val taken = setOf("a.jpg", "a (1).jpg", "dir")
        assertEquals("a (2).jpg", FileNames.uniqueName("a.jpg", false) { it in taken })
        assertEquals("a (2).jpg", FileNames.uniqueName("a (1).jpg", false) { it in taken })
        assertEquals("dir (1)", FileNames.uniqueName("dir", true) { it in taken })
        assertEquals("free.txt", FileNames.uniqueName("free.txt", false) { it in taken })
        assertEquals(".nomedia (1)", FileNames.uniqueName(".nomedia", false) { it == ".nomedia" })
    }
}
