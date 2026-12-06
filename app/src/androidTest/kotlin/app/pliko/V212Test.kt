package app.pliko

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.SystemClock
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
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

    private fun leaveAndComeBack(awayMs: Long) {
        val instr = InstrumentationRegistry.getInstrumentation()
        instr.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        SystemClock.sleep(awayMs)
        val ctx = instr.targetContext
        ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        SystemClock.sleep(1500)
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
}
