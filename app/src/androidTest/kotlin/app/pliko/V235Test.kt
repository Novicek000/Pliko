package app.pliko

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Environment
import android.os.SystemClock
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.data.ViewMode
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
import java.io.FileOutputStream

/** Pliko 2.3.5: four file layouts and the size panel under the view button (long press). */
@RunWith(AndroidJUnit4::class)
class V235Test {
    companion object {
        val DIR = File(Environment.getExternalStorageDirectory(), "AAE_Pliko235")

        @JvmStatic
        @BeforeClass
        fun prepare() {
            TestPrep.shell("appops set ${InstrumentationRegistry.getInstrumentation().targetContext.packageName} MANAGE_EXTERNAL_STORAGE allow")
            TestPrep.skipStartup()
            DIR.deleteRecursively()
            DIR.mkdirs()
            File(DIR, "Dokumenty").mkdirs()
            repeat(12) { File(DIR, "Dokumenty/plik_$it.txt").writeText("x") }
            File(DIR, "Muzyka").mkdirs()
            val hues = listOf(0f, 30f, 55f, 120f, 180f, 210f, 270f, 320f)
            hues.forEachIndexed { i, h ->
                val bmp = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888)
                val c = Canvas(bmp)
                c.drawColor(android.graphics.Color.HSVToColor(floatArrayOf(h, 0.55f, 0.95f)))
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.HSVToColor(floatArrayOf((h + 40) % 360, 0.8f, 0.7f)) }
                c.drawCircle(110f + i * 12, 200f - i * 8, 90f, p)
                FileOutputStream(File(DIR, "zdjecie_${i + 1}.jpg")).use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            }
            File(DIR, "notatki.txt").writeText("Pliko 2.3.5\n".repeat(40))
            File(DIR, "raport.pdf").writeBytes(ByteArray(48_000))
        }
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val settings get() = TestPrep.container.settings
    private fun current() = runBlocking { settings.flow.first() }

    @Before
    fun open() {
        runBlocking {
            ViewMode.entries.forEach { settings.setViewSize(it, ViewMode.DEFAULT_SIZE) }
            settings.setViewMode(ViewMode.LIST)
            // By name, so folders and the small text file are on screen (size order puts them last).
            settings.setSort(app.pliko.core.fs.SortOrder(app.pliko.core.fs.SortField.NAME, ascending = true))
        }
        // The navigator is static: wait for this activity's home screen, or an old one gets the push.
        rule.waitUntil(15_000) { rule.onAllNodesWithText("Pamięć urządzenia").fetchSemanticsNodes().isNotEmpty() }
        rule.runOnUiThread { MainActivity.debugNavigator?.push(app.pliko.ui.Screen.Browser(DIR.path, DIR.name)) }
        try {
            rule.waitUntil(20_000) { rule.onAllNodesWithText("zdjecie_1.jpg").fetchSemanticsNodes().isNotEmpty() }
        } catch (e: Throwable) {
            TestPrep.screenshot("235-fail-open")
            throw e
        }
    }

    @After
    fun reset() {
        runBlocking {
            ViewMode.entries.forEach { settings.setViewSize(it, ViewMode.DEFAULT_SIZE) }
            settings.setViewMode(ViewMode.LIST)
        }
    }

    private fun waitMode(m: ViewMode) = rule.waitUntil(5_000) { current().viewMode == m }

    private fun openPanel() {
        rule.onNodeWithTag("view_mode_button", useUnmergedTree = true).performTouchInput { longClick() }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("view_size_slider", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
    }

    private fun closePanel() {
        androidx.test.uiautomator.UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("view_size_slider", useUnmergedTree = true).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun tapCyclesAllFourLayouts() {
        for (m in listOf(ViewMode.COMPACT, ViewMode.GRID, ViewMode.GALLERY, ViewMode.LIST)) {
            rule.onNodeWithTag("view_mode_button", useUnmergedTree = true).performClick()
            waitMode(m)
        }
    }

    /** 2.3.6: the folder item count stays on one line in the smallest grid. */
    @Test
    fun smallestGridKeepsCountOnOneLine() {
        runBlocking {
            settings.setViewSize(ViewMode.GRID, 0)
            settings.setViewMode(ViewMode.GRID)
        }
        rule.waitUntil(10_000) { rule.onAllNodesWithText("12 elementów").fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
        TestPrep.screenshot("236-grid-smallest")
        val subtitles = rule.onAllNodesWithTag("grid_subtitle", useUnmergedTree = true).fetchSemanticsNodes()
        val count = subtitles.first { n ->
            n.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }?.joinToString { t -> t.text } == "12 elementów"
        }
        // One line of small text is far below 2 lines of 12 sp.
        val heightDp = count.size.height / count.layoutInfo.density.density
        org.junit.Assert.assertTrue("subtitle height $heightDp dp", heightDp < 22f)
    }

    @Test
    fun panelChangesLayoutAndSize_withScreenshots() {
        openPanel()
        TestPrep.screenshot("235-01-panel-list")
        closePanel()
        TestPrep.screenshot("235-02-list")

        openPanel()
        rule.onNodeWithTag("view_mode_compact", useUnmergedTree = true).performClick()
        waitMode(ViewMode.COMPACT)
        closePanel()
        TestPrep.screenshot("235-03-compact")

        openPanel()
        rule.onNodeWithTag("view_mode_grid", useUnmergedTree = true).performClick()
        waitMode(ViewMode.GRID)
        rule.waitForIdle()
        TestPrep.screenshot("235-04-panel-grid")
        rule.onNodeWithTag("view_size_slider", useUnmergedTree = true).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(0f) }
        rule.waitUntil(5_000) { current().viewSize(ViewMode.GRID) == 0 }
        closePanel()
        TestPrep.screenshot("235-05-grid-small")

        openPanel()
        rule.onNodeWithTag("view_mode_gallery", useUnmergedTree = true).performClick()
        waitMode(ViewMode.GALLERY)
        closePanel()
        SystemClock.sleep(800)
        TestPrep.screenshot("235-06-gallery")

        openPanel()
        rule.onNodeWithTag("view_size_slider", useUnmergedTree = true).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(ViewMode.MAX_SIZE.toFloat()) }
        rule.waitUntil(5_000) { current().viewSize(ViewMode.GALLERY) == ViewMode.MAX_SIZE }
        closePanel()
        SystemClock.sleep(800)
        TestPrep.screenshot("235-07-gallery-large")

        // Each layout keeps its own size.
        assertEquals(0, current().viewSize(ViewMode.GRID))
        assertEquals(ViewMode.DEFAULT_SIZE, current().viewSize(ViewMode.LIST))
    }
}
