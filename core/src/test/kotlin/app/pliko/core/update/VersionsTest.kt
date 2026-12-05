package app.pliko.core.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionsTest {
    @Test fun compare() {
        assertTrue(Versions.isNewer("v0.2.0", "0.1.9"))
        assertTrue(Versions.isNewer("1.10", "1.9.9"))
        assertFalse(Versions.isNewer("v0.1.0", "0.1.0-debug"))
        assertFalse(Versions.isNewer("0.1", "0.1.0"))
        assertEquals(listOf(1, 2, 3), Versions.parse("V1.2.3+45"))
    }
}
