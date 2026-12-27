package app.pliko

import android.os.Environment
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.core.fs.SortField
import app.pliko.core.fs.SortOrder
import app.pliko.data.ThemeMode
import app.pliko.data.ViewMode
import app.pliko.ui.Screen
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
import kotlin.math.abs

/** Pliko 2.6.4: a steady "Convert to" dialog with sliders, room above the first setting, blur in the split view. */
@RunWith(AndroidJUnit4::class)
class V264Test {
    companion object {
        val DIR = File(Environment.getExternalStorageDirectory(), "AA0_Pliko264")

        @JvmStatic
        @BeforeClass
        fun prepare() {
            TestPrep.shell("appops set ${InstrumentationRegistry.getInstrumentation().targetContext.packageName} MANAGE_EXTERNAL_STORAGE allow")
            TestPrep.skipStartup()
            DIR.deleteRecursively()
            DIR.mkdirs()
            File(DIR, ".nomedia").writeText("")
            // The dialog goes by the names only.
            for (name in listOf("film.mp4", "praca.pdf", "utwor.mp3")) File(DIR, name).writeText("Pliko")
            val colors = listOf(0xFFE53935, 0xFF1E88E5, 0xFF43A047, 0xFFFDD835, 0xFF8E24AA, 0xFFFB8C00)
            repeat(12) { i ->
                val bmp = android.graphics.Bitmap.createBitmap(200, 200, android.graphics.Bitmap.Config.ARGB_8888)
                bmp.eraseColor(colors[i % colors.size].toInt())
                File(DIR, "zdjecie_%02d.png".format(i)).outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }
            }
        }
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val settings get() = TestPrep.container.settings
    private var sortBefore: SortOrder? = null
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

    @Before
    fun home() {
        runBlocking {
            sortBefore = settings.flow.first().sort
            settings.setSort(SortOrder(SortField.NAME, ascending = true))
            settings.setViewMode(ViewMode.LIST)
            settings.setTheme(ThemeMode.LIGHT)
        }
        waitText(s(R.string.device_storage))
    }

    @After
    fun restore() {
        TestPrep.shell("settings put system font_scale 1.0")
        runBlocking {
            sortBefore?.let { settings.setSort(it) }
            settings.setTheme(ThemeMode.SYSTEM)
        }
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

    /** Picks every format in turn: no tile and no title may move or change size. */
    private fun assertSteady(formats: List<String>) {
        fun all() = formats.map { place(hasTestTag("convert_$it")) } + place(hasText(s(R.string.convert_title)))
        val before = all()
        for (f in formats + formats.first()) {
            rule.onNodeWithTag("convert_$f").performClick()
            rule.waitForIdle()
            assertEquals("after $f", before, all())
        }
    }

    @Test
    fun convertDialogStaysInPlace() {
        TestPrep.shell("settings put system font_scale 1.3")
        rule.waitUntil(20_000) { rule.activity.resources.configuration.fontScale > 1.2f }
        waitText(s(R.string.device_storage))
        openConvert("utwor.mp3")
        assertSteady(listOf("M4A", "WAV", "FLAC", "OPUS"))
        rule.onNodeWithTag("convert_M4A").performClick()
        shot("v264-1-audio-m4a")
        rule.onNodeWithTag("convert_bitrate").performSemanticsAction(SemanticsActions.SetProgress) { it(4f) }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("320 kb/s").fetchSemanticsNodes().isNotEmpty() }
        // OPUS goes up to 256 only.
        rule.onNodeWithTag("convert_OPUS").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("256 kb/s").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("convert_WAV").performClick()
        rule.waitUntil(5_000) { !exists("convert_bitrate") }
        shot("v264-2-audio-wav")
        rule.onNodeWithText(s(R.string.cancel)).performClick()

        openConvert("praca.pdf")
        assertSteady(listOf("DOCX", "PPTX", "JPG", "PNG"))
        shot("v264-3-pdf-docx")
        rule.onNodeWithTag("convert_JPG").performClick()
        shot("v264-4-pdf-jpg")
        rule.onNodeWithText(s(R.string.cancel)).performClick()

        openConvert("film.mp4")
        shot("v264-5-video-mkv")
        rule.onNodeWithTag("convert_GIF").performScrollTo().performClick()
        rule.onNodeWithTag("convert_gif_length").performScrollTo()
        shot("v264-6-video-gif")
        rule.onNodeWithText(s(R.string.cancel)).performClick()
        rule.runOnUiThread { MainActivity.debugNavigator?.popToHome() }
        rule.waitForIdle()
    }

    @Test
    fun settingsStartWithRoomAboveTheFirstCard() {
        rule.runOnUiThread { MainActivity.debugNavigator?.push(Screen.SettingsPage(app.pliko.ui.settings.SettingsSection.APPEARANCE)) }
        waitText(s(R.string.theme_dark))
        shot("v264-7-settings")
        rule.onNodeWithText(s(R.string.theme_dark)).performScrollTo()
        // Equal pills from edge to edge.
        val pills = listOf(R.string.theme_system, R.string.theme_light, R.string.theme_dark).map { place(hasText(s(it))) }
        assertTrue("$pills", pills.maxOf { it.width } - pills.minOf { it.width } <= 2f)
        shot("v264-8-settings-pills")
        rule.runOnUiThread { MainActivity.debugNavigator?.popToHome() }
        rule.waitForIdle()
    }

    @Test
    fun splitViewListsRunUnderTheBars() {
        rule.runOnUiThread { MainActivity.debugNavigator?.push(Screen.Browser(DIR.path, DIR.name)) }
        waitText("film.mp4")
        rule.onAllNodesWithContentDescription(s(R.string.more)).onFirst().performClick()
        waitText(s(R.string.menu_split_view))
        rule.onNodeWithText(s(R.string.menu_split_view)).performClick()
        rule.waitUntil(10_000) { exists("split_divider") && exists("pane_home") }
        shot("v264-9-split-home")
        rule.lowest(s(R.string.device_storage)).performClick()
        waitText(DIR.name)
        rule.waitUntil(10_000) { rule.onAllNodesWithText(DIR.name).fetchSemanticsNodes().size >= 2 }
        rule.lowest(DIR.name).performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("film.mp4").fetchSemanticsNodes().size == 2 }
        rule.waitForIdle()

        val panes = rule.onAllNodesWithTag("pane_content").fetchSemanticsNodes().map { it.boundsInWindow }.sortedBy { it.top }
        val divider = rule.onNodeWithTag("split_divider").fetchSemanticsNode().boundsInWindow
        val height = rule.activity.window.decorView.height
        // With blur the upper list starts at the very top, behind the bar, and the lower one reaches the screen's end.
        assertTrue("$panes of $height", panes[0].top < 2f && panes[1].bottom > height - 2f)
        // The first file is still below the header of its pane, not hidden.
        val first = rule.onAllNodesWithText("film.mp4").fetchSemanticsNodes().map { it.boundsInWindow }.sortedBy { it.top }
        val header = rule.onAllNodesWithText(s(R.string.sort_name)).fetchSemanticsNodes().map { it.boundsInWindow }.sortedBy { it.top }
        assertTrue("$first under $header", first[0].top >= header[0].bottom && first[1].top >= header[1].bottom)
        // The bar between the panes is in the middle of what the screen's bars leave free.
        val middle = with(rule.density) { (height + 64.dp.toPx()) / 2 }
        assertTrue("$divider vs $middle", abs(divider.center.y - middle) < with(rule.density) { 40.dp.toPx() })

        rule.onAllNodesWithTag("files_list").let { lists ->
            repeat(2) { i -> lists[i].performTouchInput { swipeUp(startY = this.height * 0.75f, endY = this.height * 0.75f - 330f, durationMillis = 400) } }
        }
        shot("v264-10-split-light")
        runBlocking { settings.setTheme(ThemeMode.DARK) }
        shot("v264-11-split-dark")
        // The selection bar at the bottom is glass over the lower list.
        rule.lowest("zdjecie_03.png").performTouchInput { longClick() }
        waitText(s(R.string.act_share))
        shot("v264-12-split-selection")
        rule.runOnUiThread { MainActivity.debugNavigator?.popToHome() }
        rule.waitForIdle()
    }
}
