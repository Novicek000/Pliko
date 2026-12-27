package app.pliko

import android.os.Environment
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.media.MediaOpener
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Pliko 2.5.1: brightness swiped all the way down turns into automatic brightness. */
@RunWith(AndroidJUnit4::class)
class V251Test {
    companion object {
        val DIR = File(Environment.getExternalStorageDirectory(), "AAF_Pliko251")
        private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

        @JvmStatic
        @BeforeClass
        fun prepare() {
            TestPrep.shell("appops set ${context.packageName} MANAGE_EXTERNAL_STORAGE allow")
            TestPrep.skipStartup()
            DIR.deleteRecursively()
            DIR.mkdirs()
            File(DIR, ".nomedia").writeText("")
            InstrumentationRegistry.getInstrumentation().context.assets.open("sample_long.mp4").use { input ->
                File(DIR, "dlugi_film.mp4").outputStream().use { input.copyTo(it) }
            }
        }

        @JvmStatic
        @org.junit.AfterClass
        fun cleanUp() {
            DIR.deleteRecursively()
        }
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private fun textOf(tag: String): String? =
        rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
            ?.config?.getOrElseNullable(SemanticsProperties.Text) { null }?.joinToString { it.text }

    private fun exists(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(what: String, ms: Long = 10_000, check: () -> Boolean) {
        try {
            rule.waitUntil(ms) { check() }
        } catch (e: Throwable) {
            TestPrep.screenshot("251-fail-$what")
            throw AssertionError("$what (position ${textOf("video_position")})", e)
        }
    }

    /** "1:05" → 65. */
    private fun seconds(text: String?): Int = text?.split(':')?.let { it[0].toInt() * 60 + it[1].toInt() } ?: -1

    private var sortBefore: app.pliko.core.fs.SortOrder? = null

    @Before
    fun open() {
        runBlocking {
            val s = TestPrep.container.settings
            sortBefore = s.flow.first().sort
            s.setBuiltInVideo(true)
            s.setViewMode(app.pliko.data.ViewMode.LIST)
        }
        rule.waitUntil(15_000) { rule.onAllNodesWithText("Pamięć urządzenia").fetchSemanticsNodes().isNotEmpty() }
        rule.runOnUiThread { MainActivity.debugNavigator?.push(app.pliko.ui.Screen.Browser(DIR.path, DIR.name)) }
        rule.waitUntil(20_000) { rule.onAllNodesWithText("dlugi_film.mp4").fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText("dlugi_film.mp4")[0].performClick()
        waitFor("player") { exists("video_player") }
        waitFor("playing", 30_000) { seconds(textOf("video_position")) >= 1 }
        // Pause so the position only moves through the gestures.
        rule.onNodeWithTag("video_play").performClick()
        // 2.7.2: the gestures work only sideways.
        rule.turnVideo(sideways = true)
        SystemClock.sleep(300)
    }

    @After
    fun close() {
        rule.runOnUiThread { MediaOpener.closeViewer() }
        runBlocking { sortBefore?.let { TestPrep.container.settings.setSort(it) } }
    }

    /** Shows the controls again (a tap in the middle) and returns the shown position in seconds. */
    private fun position(): Int {
        if (!exists("video_position")) {
            rule.onNodeWithTag("video_player").performTouchInput { click(center) }
            waitFor("controls") { exists("video_position") }
        }
        return seconds(textOf("video_position"))
    }

    private fun swipeBrightness(from: Float, to: Float) {
        rule.onNodeWithTag("video_player").performTouchInput {
            swipe(Offset(width * 0.2f, height * from), Offset(width * 0.2f, height * to), 700)
        }
    }

    @Test
    fun swipeToBottomTurnsOnAutoBrightness() {
        rule.onNodeWithTag("video_player").performTouchInput { click(center) }
        SystemClock.sleep(300)
        // Manual first: a short swipe up gives a number.
        swipeBrightness(0.6f, 0.45f)
        waitFor("manual hud") { textOf("video_level_value")?.toIntOrNull() != null }
        waitFor("hud gone", 15_000) { !exists("video_level_hud") }

        // All the way down (twice, from any level): "Auto" with the automatic icon.
        swipeBrightness(0.15f, 0.85f)
        waitFor("hud gone 2", 15_000) { !exists("video_level_hud") }
        swipeBrightness(0.15f, 0.85f)
        waitFor("auto") { textOf("video_level_value") == "Auto" }
        TestPrep.screenshot("251-01-jasnosc-auto")
        waitFor("hud gone 3", 15_000) { !exists("video_level_hud") }

        // Up again: back to manual brightness.
        swipeBrightness(0.6f, 0.4f)
        waitFor("manual again") { (textOf("video_level_value")?.toIntOrNull() ?: -1) > 0 }
        TestPrep.screenshot("251-02-jasnosc-reczna")
    }
}
