package app.pliko

import android.content.Context
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.WindowInsets
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.core.season.Season
import app.pliko.ui.home.SeasonState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * Pliko 2.6.7: on a tablet held sideways the snow falls across the whole screen, not only over the middle
 * column, and the home list scrolls until its last row is clear of the system navigation bar.
 */
@RunWith(AndroidJUnit4::class)
class V267Test {
    companion object {
        private fun shell(command: String) {
            val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
            ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes() }
        }

        @JvmStatic
        @BeforeClass
        fun prepare() {
            shell("appops set ${InstrumentationRegistry.getInstrumentation().targetContext.packageName} MANAGE_EXTERNAL_STORAGE allow")
            TestPrep.skipStartup()
        }
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun screenshot(name: String) {
        rule.waitForIdle()
        SystemClock.sleep(400)
        val bmp: Bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        val dir = File("/sdcard/Download/pliko-ci").apply { mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    @Test
    fun homeOnATabletHeldSideways() {
        try {
            // 1280 x 800 dp, a common 11-inch tablet.
            shell("wm size 2560x1600")
            shell("wm density 320")
            rule.runOnUiThread {
                SeasonState.unlockTestMenu(context)
                SeasonState.force(context, Season.SNOW)
            }
            rule.waitUntil(20_000) {
                rule.onAllNodesWithTag("home_rail").fetchSemanticsNodes().isNotEmpty() &&
                    rule.onAllNodesWithTag("season_snow").fetchSemanticsNodes().isNotEmpty() &&
                    context.resources.displayMetrics.let { it.widthPixels > it.heightPixels }
            }
            screenshot("267-tablet-snow")
            val snow = rule.onNodeWithTag("season_snow").fetchSemanticsNode().boundsInRoot
            val window = rule.activity.window.decorView
            assertTrue("window ${window.width}x${window.height}", window.width > window.height)
            assertEquals(0f, snow.left, 1f)
            assertEquals(0f, snow.top, 1f)
            assertEquals(window.width.toFloat(), snow.right, 1f)
            assertEquals(window.height.toFloat(), snow.bottom, 1f)

            repeat(8) { rule.onNodeWithTag("home_list").performTouchInput { swipeUp() }; rule.waitForIdle() }
            screenshot("267-tablet-end")
            val last = rule.onNodeWithText("Telefon jako dysk sieciowy").fetchSemanticsNode().boundsInRoot
            val bar = window.rootWindowInsets.getInsets(WindowInsets.Type.navigationBars()).bottom
            val gap = 20 * context.resources.displayMetrics.density
            assertTrue("row ends at ${last.bottom}, bar $bar of ${window.height}", last.bottom <= window.height - bar - gap)
        } finally {
            shell("wm size reset")
            shell("wm density reset")
            context.getSharedPreferences("season", Context.MODE_PRIVATE).edit().clear().commit()
            rule.runOnUiThread { SeasonState.refresh(context) }
        }
    }
}
