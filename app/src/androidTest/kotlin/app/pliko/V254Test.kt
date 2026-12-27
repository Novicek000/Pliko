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
import androidx.compose.ui.test.pinch
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.media.MediaOpener
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Pliko 2.5.4: spreading two fingers fills the screen with the video, pinching fits it again. */
@RunWith(AndroidJUnit4::class)
class V254Test {
    companion object {
        val DIR = File(Environment.getExternalStorageDirectory(), "AAF_Pliko254")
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
            TestPrep.screenshot("254-fail-$what")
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

    private fun surface() = rule.onNodeWithTag("video_surface", useUnmergedTree = true).fetchSemanticsNode().size
    private fun screen() = rule.onNodeWithTag("video_player").fetchSemanticsNode().size

    private fun pinch(out: Boolean) {
        rule.onNodeWithTag("video_player").performTouchInput {
            val c = center
            val near = minOf(width, height) * 0.08f
            val far = minOf(width, height) * 0.35f
            val (a, b) = if (out) near to far else far to near
            pinch(Offset(c.x - a, c.y - a), Offset(c.x - b, c.y - b), Offset(c.x + a, c.y + a), Offset(c.x + b, c.y + b), 400)
        }
    }

    @Test
    fun pinchFillsAndFitsTheScreen() {
        val box = screen()
        val fit = surface()
        // Fitted: whole picture visible, black bars on one side.
        assertTrue("fit $fit in $box", fit.width <= box.width + 1 && fit.height <= box.height + 1)
        assertTrue("sample already fills $box", fit.width < box.width - 2 || fit.height < box.height - 2)
        val before = position()

        pinch(out = true)
        waitFor("fill hint") { textOf("video_zoom_text") == "Wypełnij ekran" }
        waitFor("filled", 3_000) { surface().let { it.width >= box.width - 1 && it.height >= box.height - 1 } }
        TestPrep.screenshot("254-01-wypelnij")
        val fill = surface()
        assertTrue("fill $fill should overflow $box", fill.width > box.width + 2 || fill.height > box.height + 2)
        // The pinch is no tap and no swipe: no seek, no brightness / volume box.
        assertTrue("level hud during pinch", !exists("video_level_hud"))
        val after = position()
        // Still paused (no play / pause double tap) and no 10 s jump (no seek double tap).
        val label = rule.onNodeWithTag("video_play").fetchSemanticsNode().config
            .getOrElseNullable(SemanticsProperties.ContentDescription) { null }?.joinToString()
        assertTrue("playing after pinch: $label", label == "Odtwórz")
        assertTrue("position moved: $after vs $before", kotlin.math.abs(after - before) <= 1)

        // Stays filled while playing on.
        waitFor("hint gone", 5_000) { !exists("video_zoom_hint") }
        assertTrue("fill changed", surface() == fill)

        pinch(out = false)
        waitFor("fit hint") { textOf("video_zoom_text") == "Dopasuj do ekranu" }
        waitFor("fitted", 3_000) { surface().let { kotlin.math.abs(it.width - fit.width) <= 1 && kotlin.math.abs(it.height - fit.height) <= 1 } }
        TestPrep.screenshot("254-02-dopasuj")
    }
}
