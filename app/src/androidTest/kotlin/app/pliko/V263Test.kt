package app.pliko

import android.os.Environment
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.core.fs.SortField
import app.pliko.core.fs.SortOrder
import app.pliko.data.Settings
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

/** Pliko 2.6.3: blur in the normal Settings, and the selection bar's labels with a large system font. */
@RunWith(AndroidJUnit4::class)
class V263Test {
    companion object {
        val DIR = File(Environment.getExternalStorageDirectory(), "AA0_Pliko263")

        @JvmStatic
        @BeforeClass
        fun prepare() {
            TestPrep.shell("appops set ${InstrumentationRegistry.getInstrumentation().targetContext.packageName} MANAGE_EXTERNAL_STORAGE allow")
            TestPrep.skipStartup()
            DIR.deleteRecursively()
            DIR.mkdirs()
            repeat(3) { File(DIR, "plik_$it.txt").writeText("Pliko") }
        }
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val settings get() = TestPrep.container.settings
    private var sortBefore: SortOrder? = null
    private fun s(id: Int) = rule.activity.getString(id)
    private fun saved() = runBlocking { settings.flow.first() }
    private fun shown(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun waitText(text: String) = rule.waitUntil(20_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    private fun shot(name: String) { rule.waitForIdle(); Thread.sleep(1000); TestPrep.screenshot(name) }

    @Before
    fun home() {
        runBlocking {
            sortBefore = settings.flow.first().sort
            settings.setSort(SortOrder(SortField.NAME, ascending = true))
            settings.setViewMode(ViewMode.LIST)
        }
        waitText(s(R.string.device_storage))
    }

    @After
    fun restore() {
        TestPrep.shell("settings put system font_scale 1.0")
        runBlocking {
            sortBefore?.let { settings.setSort(it) }
            settings.setTheme(ThemeMode.SYSTEM)
            settings.setBlur(null); settings.setBlurStrength(Settings.DEFAULT_BLUR_STRENGTH)
        }
    }

    @Test
    fun blurSettings() {
        runBlocking { settings.setTheme(ThemeMode.DARK) }
        rule.runOnUiThread { MainActivity.debugNavigator?.push(Screen.SettingsPage(app.pliko.ui.settings.SettingsSection.APPEARANCE)) }
        rule.waitUntil(10_000) { shown("settings_blur") }
        // On by itself, at 50 %.
        assertEquals(null, saved().blur)
        rule.onNodeWithTag("blur_preview").performScrollTo()
        rule.onNodeWithTag("blur_preview").assertIsDisplayed()
        shot("v263-1-settings-50")
        for (percent in listOf(10, 100)) {
            rule.onNodeWithTag("blur_strength").performSemanticsAction(SemanticsActions.SetProgress) { it(percent.toFloat()) }
            rule.waitUntil(5_000) { saved().blurStrength == percent }
            shot("v263-2-settings-$percent")
        }
        rule.onNodeWithText(s(R.string.blur_effect)).performClick()
        rule.waitUntil(5_000) { saved().blur == false && !shown("blur_preview") }
        shot("v263-3-settings-off")
        rule.onNodeWithText(s(R.string.blur_effect)).performClick()
        rule.waitUntil(5_000) { saved().blur == true && shown("blur_preview") }
        // The strength is kept while blur is off.
        assertEquals(100, saved().blurStrength)
        rule.runOnUiThread { MainActivity.debugNavigator?.popToHome() }
        rule.waitForIdle()
    }

    /** "Udostępnij" touched the edge of the screen with a large font. */
    @Test
    fun selectionBarWithLargeFont() {
        TestPrep.shell("settings put system font_scale 1.5")
        rule.waitUntil(20_000) { rule.activity.resources.configuration.fontScale > 1.4f }
        waitText(s(R.string.device_storage))
        rule.runOnUiThread { MainActivity.debugNavigator?.push(Screen.Browser(DIR.path, DIR.name)) }
        waitText("plik_0.txt")
        rule.onNodeWithText("plik_0.txt").performTouchInput { longClick() }
        waitText(s(R.string.act_share))
        shot("v263-4-selection-large-font")
        assertEquals("Wyślij", s(R.string.act_share))
        val margin = with(rule.density) { 8.dp.toPx() }
        val width = rule.activity.window.decorView.width
        for (label in listOf(R.string.act_share, R.string.act_tag, R.string.act_move, R.string.act_delete, R.string.act_more)) {
            val b = rule.onNodeWithText(s(label), useUnmergedTree = true).fetchSemanticsNode().boundsInWindow
            assertTrue("${s(label)} at $b of $width", b.left >= margin && b.right <= width - margin)
        }
        rule.runOnUiThread { MainActivity.debugNavigator?.popToHome() }
        rule.waitForIdle()
    }
}
