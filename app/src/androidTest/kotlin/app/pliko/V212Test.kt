package app.pliko

import android.os.SystemClock
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Pliko 2.1.2: back on the home screen after a long idle break in the background. */
@RunWith(AndroidJUnit4::class)
class V212Test {
    companion object {
        const val DIR = "/sdcard/AAD_Pliko212"

        @JvmStatic
        @BeforeClass
        fun prepare() {
            val pkg = InstrumentationRegistry.getInstrumentation().targetContext.packageName
            val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("appops set $pkg MANAGE_EXTERNAL_STORAGE allow")
            android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes() }
            TestPrep.skipStartup()
            File(DIR).mkdirs()
            File(DIR, "plik.txt").writeText("x")
        }
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @After
    fun restore() { MainActivity.idleResetMs = app.pliko.core.session.IdleReset.IDLE_MS }

    private fun waitText(t: String, ms: Long = 15_000) = rule.waitUntil(ms) { rule.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty() }

    /** Like pressing the home button, waiting, and opening Pliko again (onStop … onStart). */
    private fun leaveAndComeBack(awayMs: Long) {
        rule.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        SystemClock.sleep(awayMs)
        rule.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        rule.waitForIdle()
    }

    private fun openFolder() {
        waitText("Pamięć urządzenia")
        rule.runOnUiThread { MainActivity.debugNavigator?.push(app.pliko.ui.Screen.Browser(DIR, "AAD_Pliko212")) }
        waitText("plik.txt")
    }

    @Test
    fun shortBreakKeepsTheFolder() {
        MainActivity.idleResetMs = 60_000
        openFolder()
        leaveAndComeBack(1500)
        waitText("plik.txt")
        assertTrue(rule.onAllNodesWithTag("browser_home").fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun longIdleBreakOpensHome() {
        MainActivity.idleResetMs = 2_000
        openFolder()
        leaveAndComeBack(3_500)
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("browser_home").fetchSemanticsNodes().isEmpty() }
        waitText("Pamięć urządzenia")
    }

    @Test
    fun batterySettingsAreOnByDefaultAndCanBeTurnedOff() {
        val container = (InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PlikoApplication).container
        val s = container.settings.current
        assertTrue(s.serverPowerSaving && s.syncOnlyCharging && s.webAutoOff)
        waitText("Pamięć urządzenia")
        rule.onAllNodesWithContentDescription("Więcej").onFirst().performClick()
        waitText("Ustawienia")
        rule.onAllNodesWithText("Ustawienia").onFirst().performClick()
        rule.openSettingsSection(app.pliko.ui.settings.SettingsSection.BATTERY)
        rule.onAllNodesWithText("Wyłączaj Web Access po 2 godzinach").onFirst().performScrollTo().performClick()
        rule.waitUntil(5_000) { !container.settings.current.webAutoOff }
        screenshot("95-battery-settings")
        rule.onAllNodesWithText("Wyłączaj Web Access po 2 godzinach").onFirst().performClick()
        rule.waitUntil(5_000) { container.settings.current.webAutoOff }
    }

    private fun screenshot(name: String) {
        rule.waitForIdle()
        SystemClock.sleep(400)
        val bmp = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        val dir = File("/sdcard/Download/pliko-ci").apply { mkdirs() }
        java.io.FileOutputStream(File(dir, "$name.png")).use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }
    }
}
