package app.pliko

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** A crash saved by the previous run is shown once on the next start. */
@RunWith(AndroidJUnit4::class)
class CrashReportTest {
    companion object {
        private val file get() = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "last_crash.txt")

        @JvmStatic
        @BeforeClass
        fun prepare() {
            TestPrep.skipStartup()
            file.writeText("Pliko test\njava.lang.IllegalStateException: przykładowy błąd\n\tat app.pliko.Test.run(Test.kt:1)")
        }
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @Test
    fun showsLastCrashOnce() {
        rule.waitUntil(15_000) { rule.onAllNodesWithText("Pliko zamknęło się nieoczekiwanie").fetchSemanticsNodes().isNotEmpty() }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("przykładowy błąd", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText("Zamknij").onFirst().performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Pliko zamknęło się nieoczekiwanie").fetchSemanticsNodes().isEmpty() }
        assertFalse(file.exists())
    }
}
