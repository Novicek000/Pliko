package app.pliko

import android.os.Environment
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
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

/** Pliko 2.7.2: video gestures work only sideways; upright a tap just shows or hides the controls. */
@RunWith(AndroidJUnit4::class)
class V272Test {
    companion object {
        val DIR = File(Environment.getExternalStorageDirectory(), "AAF_Pliko272")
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
            TestPrep.screenshot("272-fail-$what")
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

    /** Fails if any gesture hint shows up within a moment (it would stay on screen for at least 0.7 s). */
    private fun assertNoHint(what: String) {
        val end = SystemClock.uptimeMillis() + 600
        do {
            rule.waitForIdle()
            listOf("video_seek_hint", "video_level_hud", "video_zoom_hint").forEach { assertTrue("$it after $what", !exists(it)) }
            SystemClock.sleep(50)
        } while (SystemClock.uptimeMillis() < end)
    }

    @Test
    fun gesturesWorkOnlySideways() {
        assertTrue("the phone starts upright: ${screen()}", screen().height > screen().width)
        val fit = surface()
        val before = position()

        // Upright: nothing but the tap, and moving fingers do not touch the controls either.
        rule.onNodeWithTag("video_player").performTouchInput { doubleClick(Offset(width * 0.85f, height * 0.3f)) }
        assertNoHint("double tap")
        assertTrue("two taps leave the controls as they were", exists("video_position"))
        rule.onNodeWithTag("video_player").performTouchInput {
            swipe(Offset(width * 0.2f, height * 0.3f), Offset(width * 0.2f, height * 0.7f), 600)
        }
        assertNoHint("brightness swipe")
        rule.onNodeWithTag("video_player").performTouchInput {
            swipe(Offset(width * 0.9f, height * 0.7f), Offset(width * 0.9f, height * 0.3f), 600)
        }
        assertNoHint("volume swipe")
        pinch(out = true)
        assertNoHint("pinch")
        assertTrue("picture size changed", surface() == fit)
        assertTrue("controls hidden by a gesture", exists("video_position"))
        // Still paused, no 10 s jump. The shown time refreshes 5 times a second, so the one read right after
        // pausing can be a second behind.
        val label = rule.onNodeWithTag("video_play").fetchSemanticsNode().config
            .getOrElseNullable(SemanticsProperties.ContentDescription) { null }?.joinToString()
        assertTrue("playing after the gestures: $label", label == "Odtwórz")
        val after = position()
        assertTrue("position moved: $before → $after", kotlin.math.abs(after - before) <= 1)
        TestPrep.screenshot("272-01-pion")
        rule.onNodeWithTag("video_player").performTouchInput { click(Offset(width * 0.85f, height * 0.3f)) }
        waitFor("tap hides the controls") { !exists("video_position") }
        rule.onNodeWithTag("video_player").performTouchInput { click(Offset(width * 0.85f, height * 0.3f)) }
        waitFor("tap shows the controls") { exists("video_position") }

        // Sideways: they all work.
        rule.turnVideo(sideways = true)
        rule.onNodeWithTag("video_player").performTouchInput { doubleClick(Offset(width * 0.85f, height * 0.5f)) }
        waitFor("seek hint") { exists("video_seek_hint") }
        TestPrep.screenshot("272-02-poziom")
        waitFor("seek hint gone") { !exists("video_seek_hint") }
        rule.onNodeWithTag("video_player").performTouchInput {
            swipe(Offset(width * 0.8f, height * 0.7f), Offset(width * 0.8f, height * 0.4f), 600)
        }
        waitFor("volume hud") { exists("video_level_hud") }
        waitFor("volume hud gone", 15_000) { !exists("video_level_hud") }
        pinch(out = true)
        waitFor("fill hint") { exists("video_zoom_hint") }

        // Filled sideways, then upright again: the whole picture is visible, there is no pinch to undo it.
        position()
        rule.turnVideo(sideways = false)
        waitFor("fitted upright") { kotlin.math.abs(surface().width - fit.width) <= 1 && kotlin.math.abs(surface().height - fit.height) <= 1 }
    }
}
