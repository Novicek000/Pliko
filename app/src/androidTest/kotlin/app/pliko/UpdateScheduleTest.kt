package app.pliko

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.data.UpdateChecker
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The automatic update check runs at most once a week. */
@RunWith(AndroidJUnit4::class)
class UpdateScheduleTest {
    @Test
    fun autoCheckRunsWeekly() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.getSharedPreferences("updates", 0).edit().clear().commit()
        val checker = UpdateChecker(context)
        val day = 24L * 60 * 60 * 1000
        val start = 1_800_000_000_000L
        assertTrue(checker.autoCheckDue(start))
        checker.markAutoChecked(start)
        assertFalse(checker.autoCheckDue(start + day))
        assertFalse(checker.autoCheckDue(start + 6 * day))
        assertTrue(checker.autoCheckDue(start + 7 * day))
        context.getSharedPreferences("updates", 0).edit().clear().commit()
    }
}
