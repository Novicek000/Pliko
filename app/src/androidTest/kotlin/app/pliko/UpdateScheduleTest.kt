package app.pliko

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.data.UpdateChecker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The automatic update check runs at most once per interval set in Settings (weekly by default). */
@RunWith(AndroidJUnit4::class)
class UpdateScheduleTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val hour = 60L * 60 * 1000
    private val start = 1_800_000_000_000L

    private fun fresh(): UpdateChecker {
        context.getSharedPreferences("updates", 0).edit().clear().commit()
        return UpdateChecker(context)
    }

    @Test
    fun autoCheckRunsWeeklyByDefault() {
        val checker = fresh()
        val day = 24 * hour
        assertTrue(checker.autoCheckDue(start))
        checker.markAutoChecked(start)
        assertFalse(checker.autoCheckDue(start + day))
        assertFalse(checker.autoCheckDue(start + 6 * day))
        assertTrue(checker.autoCheckDue(start + 7 * day))
        fresh()
    }

    @Test
    fun everyIntervalFromTheSlider() {
        assertEquals(listOf(12, 24, 48, 120, 168, 336), UpdateChecker.INTERVAL_HOURS)
        for (h in UpdateChecker.INTERVAL_HOURS) {
            val checker = fresh()
            checker.markAutoChecked(start)
            assertFalse("$h h", checker.autoCheckDue(start + h * hour - 1, h))
            assertTrue("$h h", checker.autoCheckDue(start + h * hour, h))
        }
        fresh()
    }
}
