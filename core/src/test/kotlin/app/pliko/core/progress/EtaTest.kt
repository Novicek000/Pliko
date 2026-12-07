package app.pliko.core.progress

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaTest {
    private var now = 0L
    private val eta = Eta(clock = { now })

    @Test fun steadySpeed() {
        // 1 % per second: 100 s total.
        assertNull(eta.update(0f))
        now = 1_000; assertNull(eta.update(0.01f)) // still warming up
        var last: Long? = null
        for (sec in 2..30) { now = sec * 1_000L; last = eta.update(sec / 100f) }
        assertNotNull(last)
        assertTrue("left=$last", last!! in 65_000L..75_000L)
        now = 100_000; assertEquals(0L, eta.update(1f))
    }

    @Test fun followsSpeedChange() {
        for (sec in 0..20) { now = sec * 1_000L; eta.update(sec / 100f) }
        // Now 4x faster: 4 % per second.
        var last = 0L
        for (sec in 21..35) { now = sec * 1_000L; last = eta.update(0.2f + (sec - 20) * 0.04f)!! }
        // 20 % left at 4 %/s = 5 s.
        assertTrue("left=$last", last in 3_000L..12_000L)
    }

    @Test fun unknownAndRestart() {
        assertNull(eta.update(null))
        for (sec in 0..10) { now = sec * 1_000L; eta.update(sec / 20f) }
        now = 11_000; assertNotNull(eta.update(0.55f))
        // A new phase starts from 0 again: estimate resets.
        now = 12_000; assertNull(eta.update(0f))
    }

    @Test fun parts() {
        assertEquals(Triple(0L, 0L, 3L), Eta.parts(2_100))
        assertEquals(Triple(0L, 0L, 15L), Eta.parts(11_000))
        assertEquals(Triple(0L, 1L, 0L), Eta.parts(58_000))
        assertEquals(Triple(0L, 2L, 10L), Eta.parts(125_000))
        assertEquals(Triple(0L, 15L, 0L), Eta.parts(14 * 60_000L + 5_000))
        assertEquals(Triple(1L, 5L, 0L), Eta.parts(65 * 60_000L))
    }
}
