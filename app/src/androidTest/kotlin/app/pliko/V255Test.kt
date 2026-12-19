package app.pliko

import android.os.Environment
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.media.MediaOpener
import app.pliko.media.Transcoder
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale

/** Pliko 2.5.5: subtitles and audio track buttons at the top right of the video player. */
@RunWith(AndroidJUnit4::class)
class V255Test {
    companion object {
        val DIR = File(Environment.getExternalStorageDirectory(), "AAG_Pliko255")
        private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

        private fun asset(name: String, to: String) {
            InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { input ->
                File(DIR, to).outputStream().use { input.copyTo(it) }
            }
        }

        @JvmStatic
        @BeforeClass
        fun prepare() {
            TestPrep.shell("appops set ${context.packageName} MANAGE_EXTERNAL_STORAGE allow")
            TestPrep.skipStartup()
            DIR.deleteRecursively()
            DIR.mkdirs()
            File(DIR, ".nomedia").writeText("")
            asset("sample_tracks.mkv", "a_sciezki.mkv")
            asset("sample_tracks_wmv.mkv", "b_konwersja.mkv")
            asset("sample_long.mp4", "c_plik_obok.mp4")
            // Old Polish subtitles: MicroDVD in Windows-1250, next to the video.
            val micro = (0 until 30).joinToString("\n") { "{${it * 50}}{${it * 50 + 45}}Zażółć napis ${it + 1}" }
            File(DIR, "c_plik_obok.pl.txt").writeBytes(("{1}{1}25\n$micro\n").toByteArray(charset("windows-1250")))
        }

        @JvmStatic
        @org.junit.AfterClass
        fun cleanUp() {
            DIR.deleteRecursively()
        }
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private fun exists(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun subtitle(): String? =
        rule.onAllNodesWithTag("video_subtitle", useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
            ?.config?.getOrElseNullable(SemanticsProperties.Text) { null }?.joinToString { it.text }

    private fun waitFor(what: String, ms: Long = 15_000, check: () -> Boolean) {
        try {
            rule.waitUntil(ms) { check() }
        } catch (e: Throwable) {
            TestPrep.screenshot("255-fail-$what")
            throw AssertionError("$what (subtitle ${subtitle()})", e)
        }
    }

    private fun language(code: String) = Locale(code).getDisplayLanguage(Locale.getDefault())
        .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }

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
        rule.waitUntil(20_000) { rule.onAllNodesWithText("a_sciezki.mkv").fetchSemanticsNodes().isNotEmpty() }
    }

    @After
    fun close() {
        rule.runOnUiThread { MediaOpener.closeViewer() }
        runBlocking { sortBefore?.let { TestPrep.container.settings.setSort(it) } }
    }

    private fun play(name: String) {
        rule.onAllNodesWithText(name)[0].performClick()
        waitFor("player") { exists("video_player") }
    }

    private fun showControls() {
        if (!exists("viewer_title")) {
            rule.onNodeWithTag("video_player").performTouchInput { click(center) }
            waitFor("controls", 5_000) { exists("viewer_title") }
        }
    }

    /** Opens the list behind [button] and picks the row called [title]. */
    private fun pick(button: String, title: String, shot: String? = null) {
        showControls()
        waitFor("button $button", 30_000) { exists(button) }
        rule.onNodeWithTag(button).performClick()
        waitFor("panel") { exists("track_panel") }
        waitFor("option $title") { rule.onAllNodes(hasTestTag("track_option") and hasText(title, substring = true)).fetchSemanticsNodes().isNotEmpty() }
        shot?.let { TestPrep.screenshot(it) }
        rule.onAllNodes(hasTestTag("track_option") and hasText(title, substring = true))[0].performClick()
        waitFor("panel closed") { !exists("track_panel") }
    }

    private fun assertChosen(button: String, title: String) {
        showControls()
        rule.onNodeWithTag(button).performClick()
        waitFor("panel") { exists("track_panel") }
        val chosen: SemanticsMatcher = hasTestTag("track_option") and isSelected()
        val rows = rule.onAllNodes(chosen).fetchSemanticsNodes()
        val text = rows.joinToString { n -> n.config.getOrElseNullable(SemanticsProperties.Text) { null }?.joinToString { it.text } ?: "" }
        assertEquals("one chosen row", 1, rows.size)
        assert(rows.isNotEmpty() && rule.onAllNodes(chosen and hasText(title, substring = true)).fetchSemanticsNodes().size == 1) { "chosen: $text, want $title" }
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        waitFor("panel closed by Back") { !exists("track_panel") }
        // Back closed only the list, not the player.
        assert(exists("video_player"))
    }

    @Test
    fun builtInTracks() {
        play("a_sciezki.mkv")
        pick("video_subtitles", language("pl"), "255-01-napisy")
        waitFor("polish subtitle") { subtitle()?.startsWith("Napis polski") == true }
        TestPrep.screenshot("255-02-napis")
        pick("video_audio", language("en"), "255-03-audio")
        assertChosen("video_audio", language("en"))
        pick("video_subtitles", language("en"))
        waitFor("english subtitle") { subtitle()?.startsWith("English line") == true }
        pick("video_subtitles", "Wyłączone")
        waitFor("subtitles off") { subtitle() == null }
    }

    @Test
    fun subtitleFileNextToVideo() {
        play("c_plik_obok.mp4")
        // Picked automatically: same name as the video, Windows-1250 decoded.
        waitFor("file subtitle", 20_000) { subtitle()?.startsWith("Zażółć napis") == true }
        TestPrep.screenshot("255-04-plik-obok")
        assertChosen("video_subtitles", language("pl"))
    }

    @Test
    fun convertedVideo() {
        if (!Transcoder.available(context)) return
        play("b_konwersja.mkv")
        pick("video_subtitles", language("en"))
        waitFor("converted english subtitle", 30_000) { subtitle()?.startsWith("English line") == true }
        pick("video_audio", language("en"))
        assertChosen("video_audio", language("en"))
        TestPrep.screenshot("255-05-konwersja")
    }

    @Test
    fun ffmpegStreamList() {
        val s = Transcoder.parseStreams(
            listOf(
                "Input #0, matroska,webm, from 'pipe:0':",
                "  Stream #0:0: Video: h264 (High), yuv420p, 1920x800, 23.98 fps",
                "  Stream #0:1(pol): Audio: ac3, 48000 Hz, 5.1(side), fltp, 448 kb/s (default)",
                "      Metadata:",
                "        title           : Lektor",
                "  Stream #0:2[0x2](eng): Audio: dts (DTS), 48000 Hz, stereo, fltp",
                "  Stream #0:3(pol): Subtitle: subrip (srt)",
                "  Stream #0:4(eng): Subtitle: hdmv_pgs_subtitle",
                "Stream mapping:",
                "  Stream #0:5(ger): Audio: aac",
            ),
        )
        assertEquals(2, s.audio.size)
        assertEquals(Transcoder.StreamInfo(0, "pol", "ac3", "Lektor", "5.1", true), s.audio[0])
        assertEquals("stereo", s.audio[1].channels)
        assertEquals(listOf(true, false), s.subtitles.map { it.isText })
    }
}
