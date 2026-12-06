package app.pliko.core.session

import org.junit.Test
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class IdleResetTest {
    private val hour = IdleReset.IDLE_MS

    @Test
    fun shortBreakKeepsThePlace() {
        assertFalse(IdleReset.shouldReset(leftAt = 1_000, lastWorkEndedAt = 0, now = 1_000 + hour - 1, busy = false))
    }

    @Test
    fun anHourAwayGoesHome() {
        assertTrue(IdleReset.shouldReset(leftAt = 1_000, lastWorkEndedAt = 0, now = 1_000 + hour, busy = false))
    }

    @Test
    fun runningOperationKeepsThePlace() {
        assertFalse(IdleReset.shouldReset(leftAt = 1_000, lastWorkEndedAt = 0, now = 1_000 + 5 * hour, busy = true))
    }

    @Test
    fun hourCountsFromTheEndOfTheOperation() {
        val left = 1_000L
        val ended = left + 3 * hour
        assertFalse(IdleReset.shouldReset(left, ended, now = ended + hour - 1, busy = false))
        assertTrue(IdleReset.shouldReset(left, ended, now = ended + hour, busy = false))
    }

    @Test
    fun neverLeftNeverResets() {
        assertFalse(IdleReset.shouldReset(leftAt = 0, lastWorkEndedAt = 0, now = 10 * hour, busy = false))
    }
}
