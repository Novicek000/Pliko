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
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.media.MediaOpener
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Pliko 2.4.1: video gestures (double tap ±10 s, swipe for brightness / volume) with their animations. */
@RunWith(AndroidJUnit4::class)
class V241Test {
    companion object {
        val DIR = File(Environment.getExternalStorageDirectory(), "AAF_Pliko241")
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
            TestPrep.screenshot("241-fail-$what")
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

    @Test
    fun doubleTapSeeksWithAnimation() {
        val start = position()
        rule.onNodeWithTag("video_player").performTouchInput { doubleClick(Offset(width * 0.85f, height * 0.5f)) }
        waitFor("seek hint") { exists("video_seek_hint") }
        assertEquals("10 s", textOf("video_seek_seconds"))
        // One more tap on the same side right away adds 10 s more.
        rule.onNodeWithTag("video_player").performTouchInput { click(Offset(width * 0.85f, height * 0.5f)) }
        waitFor("20 s") { textOf("video_seek_seconds") == "20 s" }
        TestPrep.screenshot("241-01-dwuklik-prawo")
        waitFor("hint gone", 5_000) { !exists("video_seek_hint") }
        SystemClock.sleep(400)
        val forward = position()
        assertTrue("forward: $start → $forward", forward in start + 18..start + 22)

        // 10 s back on the left (the controls are on screen now, the double tap works over them too).
        SystemClock.sleep(500)
        rule.onNodeWithTag("video_player").performTouchInput { doubleClick(Offset(width * 0.15f, height * 0.5f)) }
        waitFor("back hint") { textOf("video_seek_seconds") == "10 s" }
        TestPrep.screenshot("241-02-dwuklik-lewo")
        waitFor("back hint gone", 5_000) { !exists("video_seek_hint") }
        SystemClock.sleep(400)
        val back = position()
        assertTrue("back: $forward → $back", back in forward - 11..forward - 9)
    }

    @Test
    fun swipesChangeVolumeAndBrightness() {
        val audio = context.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
        val max = audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
        audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, max / 5, 0)
        rule.onNodeWithTag("video_player").performTouchInput { click(center) }
        SystemClock.sleep(300)

        // Right half, upwards: louder.
        rule.onNodeWithTag("video_player").performTouchInput {
            swipe(Offset(width * 0.8f, height * 0.7f), Offset(width * 0.8f, height * 0.4f), 600)
        }
        waitFor("volume hud") { exists("video_level_hud") }
        val volumeShown = textOf("video_level_value")?.toIntOrNull() ?: -1
        TestPrep.screenshot("241-03-glosnosc")
        assertTrue("volume level $volumeShown", volumeShown > 30)
        assertTrue("stream volume", audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) > max / 5)
        waitFor("volume hud gone", 15_000) { !exists("video_level_hud") }

        // Left half, downwards: darker, only for the player window.
        rule.onNodeWithTag("video_player").performTouchInput {
            swipe(Offset(width * 0.2f, height * 0.3f), Offset(width * 0.2f, height * 0.75f), 600)
        }
        waitFor("brightness hud") { exists("video_level_hud") }
        TestPrep.screenshot("241-04-jasnosc")
        val brightnessText = textOf("video_level_value")
        val brightness = brightnessText?.toIntOrNull() ?: -1
        // 2.5.1: at the very bottom the level turns into automatic brightness.
        assertTrue("brightness level $brightnessText", brightness in 0..60 || brightnessText == "Auto")
        // The swipe did not pause, play or seek.
        waitFor("brightness hud gone", 15_000) { !exists("video_level_hud") }
        assertTrue(!exists("video_seek_hint"))
    }
}
