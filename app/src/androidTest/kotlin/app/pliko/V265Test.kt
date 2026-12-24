package app.pliko

import android.os.Environment
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.data.ThemeMode
import app.pliko.data.ViewMode
import app.pliko.ui.Screen
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Pliko 2.6.5: "Convert to" for a film has a Video | Audio switch. */
@RunWith(AndroidJUnit4::class)
class V265Test {
    companion object {
        val DIR = File(Environment.getExternalStorageDirectory(), "AA0_Pliko265")

        @JvmStatic
        @BeforeClass
        fun prepare() {
            TestPrep.shell("appops set ${InstrumentationRegistry.getInstrumentation().targetContext.packageName} MANAGE_EXTERNAL_STORAGE allow")
            TestPrep.skipStartup()
            DIR.deleteRecursively()
            DIR.mkdirs()
            // The dialog goes by the names only.
            for (name in listOf("film.mp4", "utwor.mp3")) File(DIR, name).writeText("Pliko")
        }
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val settings get() = TestPrep.container.settings
    private fun s(id: Int) = rule.activity.getString(id)
    private fun exists(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun waitText(text: String) = rule.waitUntil(20_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    private fun shot(name: String) { rule.waitForIdle(); Thread.sleep(800); TestPrep.screenshot(name) }

    /** On the screen, not in the window: the dialog's window itself must not move either. */
    private fun place(matcher: SemanticsMatcher): Rect {
        val n = rule.onNode(matcher).fetchSemanticsNode()
        val at = n.positionOnScreen
        return Rect(at.x, at.y, at.x + n.size.width, at.y + n.size.height)
    }

    private fun isOn(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected) == true

    /** On a small screen the formats scroll: back to the switch at the very top. */
    private fun toTop() {
        rule.onNodeWithTag("convert_dialog").performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -20_000f) }
        rule.waitForIdle()
    }

    @Before
    fun home() {
        runBlocking {
            settings.setViewMode(ViewMode.LIST)
            settings.setTheme(ThemeMode.LIGHT)
        }
        waitText(s(R.string.device_storage))
    }

    @After
    fun restore() {
        TestPrep.shell("settings put system font_scale 1.0")
        runBlocking { settings.setTheme(ThemeMode.SYSTEM) }
    }

    private fun openConvert(file: String) {
        // Home first: the same folder pushed at once would keep the file selected before.
        rule.runOnUiThread { MainActivity.debugNavigator?.popToHome() }
        rule.waitUntil(10_000) { exists("home_list") && !exists("files_list") }
        rule.runOnUiThread { MainActivity.debugNavigator?.push(Screen.Browser(DIR.path, DIR.name)) }
        waitText(file)
        rule.onNodeWithText(file).performTouchInput { longClick() }
        waitText(s(R.string.act_more))
        rule.onAllNodesWithText(s(R.string.act_more)).onFirst().performClick()
        rule.waitUntil(10_000) { exists("menu_convert") }
        rule.onNodeWithTag("menu_convert").performClick()
        rule.waitUntil(10_000) { exists("convert_dialog") }
        rule.waitForIdle()
    }

    private fun checkSwitch(shots: String?) {
        val steady = listOf(hasText(s(R.string.convert_title)), hasTestTag("convert_group_video"), hasTestTag("convert_group_audio"))
        fun places() = steady.map { place(it) }
        // Opens on Video, with film formats only.
        assertTrue(isOn("convert_group_video"))
        assertTrue(exists("convert_MKV") && exists("convert_GIF"))
        assertFalse(exists("convert_MP3") || exists("convert_bitrate"))
        val before = places()
        assertEquals("equal halves", before[1].width, before[2].width, 1.5f)
        shots?.let { shot("$it-1-video") }
        rule.onNodeWithTag("convert_WEBM").performScrollTo().performClick()
        toTop()

        rule.onNodeWithTag("convert_group_audio").performClick()
        rule.waitUntil(5_000) { exists("convert_MP3") }
        rule.waitForIdle()
        assertTrue(isOn("convert_group_audio"))
        assertFalse(exists("convert_MKV") || exists("convert_GIF") || exists("convert_resolution"))
        assertTrue(exists("convert_bitrate"))
        assertEquals("after switching to audio", before, places())
        shots?.let { shot("$it-2-audio") }
        rule.onNodeWithTag("convert_WAV").performScrollTo().performClick()
        rule.waitUntil(5_000) { !exists("convert_bitrate") }

        // Each side remembers its format.
        toTop()
        rule.onNodeWithTag("convert_group_video").performClick()
        rule.waitUntil(5_000) { exists("convert_WEBM") }
        rule.waitForIdle()
        assertEquals("back on video", before, places())
        assertFalse("H.265 is not for WEBM", rule.onAllNodesWithText(s(R.string.convert_h265)).fetchSemanticsNodes().isNotEmpty())
        rule.onNodeWithTag("convert_group_audio").performClick()
        rule.waitUntil(5_000) { exists("convert_WAV") }
        rule.waitForIdle()
        assertFalse("WAV has no bitrate", exists("convert_bitrate"))
        rule.onNodeWithText(s(R.string.cancel)).performClick()
    }

    @Test
    fun filmHasVideoAndAudioGroups() {
        openConvert("film.mp4")
        checkSwitch("v265")
        // A sound file has one group, so no switch.
        openConvert("utwor.mp3")
        assertFalse(exists("convert_group_video"))
        assertTrue(exists("convert_M4A"))
        rule.onNodeWithText(s(R.string.cancel)).performClick()
        rule.runOnUiThread { MainActivity.debugNavigator?.popToHome() }
        rule.waitForIdle()
    }

    @Test
    fun switchStaysInPlaceWithLargeFont() {
        TestPrep.shell("settings put system font_scale 1.3")
        rule.waitUntil(20_000) { rule.activity.resources.configuration.fontScale > 1.2f }
        waitText(s(R.string.device_storage))
        openConvert("film.mp4")
        checkSwitch("v265-large")
        rule.runOnUiThread { MainActivity.debugNavigator?.popToHome() }
        rule.waitForIdle()
    }
}
