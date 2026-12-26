package app.pliko

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.pliko.data.UpdateChecker
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 2.2.1: a slider in Settings picks how often updates are checked automatically. */
@RunWith(AndroidJUnit4::class)
class V221Test {
    companion object {
        @JvmStatic
        @BeforeClass
        fun prepare() {
            TestPrep.shell("appops set ${androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.packageName} MANAGE_EXTERNAL_STORAGE allow")
            TestPrep.skipStartup()
        }
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private fun waitText(t: String, ms: Long = 15_000) =
        rule.waitUntil(ms) { rule.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun updateIntervalSlider() {
        val settings = TestPrep.container.settings
        waitText("Pamięć urządzenia")
        rule.onNodeWithContentDescription("Więcej").performClick()
        waitText("Ustawienia")
        rule.onAllNodesWithText("Ustawienia").onFirst().performClick()
        rule.openSettingsSection(app.pliko.ui.settings.SettingsSection.UPDATES)
        rule.onNodeWithTag("update_interval").performScrollTo()
        // Default: weekly (position 4 of 12 h, 1 d, 2 d, 5 d, 1 week, 2 weeks).
        rule.onNodeWithTag("update_interval_value").assertTextEquals("Co tydzień")
        rule.onNodeWithTag("update_interval").performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        rule.waitUntil(5_000) { settings.current.updateIntervalHours == 12 }
        rule.onNodeWithTag("update_interval_value").assertTextEquals("Co 12 godzin")
        rule.onNodeWithTag("update_interval").performSemanticsAction(SemanticsActions.SetProgress) { it(5f) }
        rule.waitUntil(5_000) { settings.current.updateIntervalHours == 336 }
        rule.onNodeWithTag("update_interval_value").assertTextEquals("Co 2 tygodnie")
        rule.onNodeWithTag("update_interval").performSemanticsAction(SemanticsActions.SetProgress) { it(4f) }
        rule.waitUntil(5_000) { settings.current.updateIntervalHours == UpdateChecker.DEFAULT_INTERVAL_HOURS }
        rule.runOnUiThread { MainActivity.debugNavigator?.popToHome() }
    }
}
