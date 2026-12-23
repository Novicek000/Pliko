package app.pliko

import android.os.Environment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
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

/**
 * Pliko 2.5.2: paste into the other pane from its ⋮ menu or a long press on an empty spot,
 * "already exists" (replace / rename / skip) after dragging between panes, dragging files out
 * of an archive, and folders listing extracted files after going back.
 */
@RunWith(AndroidJUnit4::class)
class V252Test {
    companion object {
        val DIR = File(Environment.getExternalStorageDirectory(), "AA0_Pliko252")
        val A = File(DIR, "Gorny")
        val B = File(DIR, "Dolny")
        private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

        @JvmStatic
        @BeforeClass
        fun prepare() {
            TestPrep.shell("appops set ${context.packageName} MANAGE_EXTERNAL_STORAGE allow")
            TestPrep.skipStartup()
        }

        @JvmStatic
        @org.junit.AfterClass
        fun cleanUp() {
            DIR.deleteRecursively()
        }
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private var sortBefore: app.pliko.core.fs.SortOrder? = null

    private fun exists(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun hasText(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(shot: String, ms: Long = 15_000, cond: () -> Boolean) {
        try {
            rule.waitUntil(ms) { cond() }
        } catch (e: Throwable) {
            TestPrep.screenshot("252-fail-$shot")
            throw AssertionError("$shot: timed out", e)
        }
    }

    @Before
    fun open() {
        DIR.deleteRecursively()
        A.mkdirs(); B.mkdirs()
        File(A, "dup.txt").writeText("nowy z gory")
        File(A, "foto.txt").writeText("foto")
        File(B, "dup.txt").writeText("stary na dole")
        java.util.zip.ZipOutputStream(File(A, "paczka.zip").outputStream()).use { z ->
            z.putNextEntry(java.util.zip.ZipEntry("w_srodku.txt")); z.write("Pliko 2.5.2".toByteArray()); z.closeEntry()
        }
        runBlocking {
            val s = TestPrep.container.settings
            sortBefore = s.flow.first().sort
            s.setSort(app.pliko.core.fs.SortOrder(app.pliko.core.fs.SortField.NAME, ascending = true))
            s.setViewMode(app.pliko.data.ViewMode.LIST)
        }
        rule.runOnUiThread { app.pliko.ui.browser.FileClipboard.set(TestPrep.container.sources, null) }
        waitFor("home", 20_000) { hasText("Pamięć urządzenia") }
        rule.runOnUiThread { MainActivity.debugNavigator?.push(app.pliko.ui.Screen.Browser(A.path, A.name)) }
        waitFor("open", 20_000) { hasText("foto.txt") }
    }

    @After
    fun close() {
        rule.runOnUiThread { app.pliko.ui.browser.FileClipboard.set(TestPrep.container.sources, null) }
        runBlocking { sortBefore?.let { TestPrep.container.settings.setSort(it) } }
    }

    /** Split view with folder [B] in the lower pane (picked from the home list, like a user would). */
    private fun splitWithLowerB() {
        rule.onAllNodesWithContentDescription("Więcej")[0].performClick()
        waitFor("menu") { hasText("Podziel widok") }
        rule.onAllNodesWithText("Podziel widok")[0].performClick()
        waitFor("split") { exists("split_divider") && exists("pane_home") }
        rule.onAllNodesWithText("Pamięć urządzenia").let { it[it.fetchSemanticsNodes().size - 1].performClick() }
        waitFor("lower-storage") { hasText(DIR.name) }
        rule.onAllNodesWithText(DIR.name).let { it[it.fetchSemanticsNodes().size - 1].performClick() }
        waitFor("lower-dir") { hasText(B.name) }
        rule.onAllNodesWithText(B.name).let { it[it.fetchSemanticsNodes().size - 1].performClick() }
        // The lower pane shows B's dup.txt next to the upper pane's one.
        waitFor("lower-b") { rule.onAllNodesWithText("dup.txt").fetchSemanticsNodes().size == 2 }
    }

    /** Holds the (selected) item at [from] and carries it to [to] without lifting the finger. */
    private fun carry(from: Offset, to: Offset) {
        rule.onRoot().performTouchInput {
            down(from)
            advanceEventTime(900)
            move()
            val steps = 14
            for (i in 1..steps) {
                moveTo(Offset(from.x + (to.x - from.x) * i / steps, from.y + (to.y - from.y) * i / steps))
                advanceEventTime(25)
            }
        }
        waitFor("drag-stack", 5_000) { exists("drag_stack") }
    }

    private fun lowerPaneSpot(): Offset {
        val panes = rule.onAllNodesWithTag("pane_content").fetchSemanticsNodes()
        val lower = panes.maxBy { it.boundsInRoot.top }.boundsInRoot
        // Above the paste / selection bar: with blur the list reaches under it.
        return Offset(lower.center.x, lower.bottom - with(rule.density) { 110.dp.toPx() })
    }

    @Test
    fun dragOntoSameNameAsksMoveCopyThenReplaceOrRename() {
        splitWithLowerB()
        val upperDup = rule.onAllNodesWithText("dup.txt").fetchSemanticsNodes().minBy { it.boundsInRoot.top }.boundsInRoot.center
        rule.onRoot().performTouchInput { longClick(upperDup) }
        waitFor("selected") { hasText("1 wybrane") }
        carry(upperDup, lowerPaneSpot())
        rule.onRoot().performTouchInput { up() }
        // First: move or copy?
        waitFor("drop-choice") { exists("drop_choice") }
        TestPrep.screenshot("252-01-drop-choice")
        rule.onNodeWithTag("drop_copy").performClick()
        // Then: the file is already there.
        waitFor("conflict") { exists("conflict_dialog") }
        TestPrep.screenshot("252-02-conflict")
        rule.onNodeWithTag("conflict_rename", useUnmergedTree = true).performClick()
        waitFor("rename-field") { exists("conflict_name") }
        rule.waitForIdle()
        Thread.sleep(600) // let the field finish unfolding before the screenshot
        TestPrep.screenshot("252-03-conflict-rename")
        rule.onNodeWithTag("conflict_rename_ok", useUnmergedTree = true).performClick()
        waitFor("renamed-copy") { File(B, "dup (1).txt").exists() }
        assertEquals("stary na dole", File(B, "dup.txt").readText())
        assertEquals("nowy z gory", File(B, "dup (1).txt").readText())
        // The lower pane lists the new copy.
        waitFor("listed") { hasText("dup (1).txt") }

        // Same again, this time replacing (and moving).
        val again = rule.onAllNodesWithText("dup.txt").fetchSemanticsNodes().minBy { it.boundsInRoot.top }.boundsInRoot.center
        rule.onRoot().performTouchInput { longClick(again) }
        waitFor("selected-2") { hasText("1 wybrane") }
        carry(again, lowerPaneSpot())
        rule.onRoot().performTouchInput { up() }
        waitFor("drop-choice-2") { exists("drop_choice") }
        rule.onNodeWithTag("drop_move").performClick()
        waitFor("conflict-2") { exists("conflict_dialog") }
        rule.onNodeWithTag("conflict_replace", useUnmergedTree = true).performClick()
        // Replacing deletes the old file first: it can be missing for a moment.
        waitFor("replaced") { runCatching { File(B, "dup.txt").readText() }.getOrNull() == "nowy z gory" && !File(A, "dup.txt").exists() }
    }

    @Test
    fun copiedFilePastesFromMenuAndLongPressInOtherPane() {
        splitWithLowerB()
        // Upper pane: select foto.txt, "Więcej" → "Kopiuj".
        rule.onAllNodesWithText("foto.txt")[0].performTouchInput { longClick() }
        waitFor("selected") { hasText("1 wybrane") }
        rule.onAllNodesWithText("Więcej").let { it[it.fetchSemanticsNodes().size - 1].performClick() }
        waitFor("more") { hasText("Kopiuj") }
        rule.onAllNodesWithText("Kopiuj")[0].performClick()
        // Lower pane: hold an empty spot → the menu offers "Wklej tutaj (1)".
        rule.onRoot().performTouchInput { longClick(lowerPaneSpot()) }
        waitFor("pane-menu") { exists("pane_menu_paste") }
        TestPrep.screenshot("252-04-long-press-menu")
        rule.onNodeWithTag("pane_menu_paste", useUnmergedTree = true).performClick()
        waitFor("pasted") { File(B, "foto.txt").exists() }
        assertTrue(File(A, "foto.txt").exists())
        waitFor("listed") { rule.onAllNodesWithText("foto.txt").fetchSemanticsNodes().size == 2 }

        // The ⋮ menu of the lower pane pastes too.
        rule.onAllNodesWithText("foto.txt").fetchSemanticsNodes().minBy { it.boundsInRoot.top }.boundsInRoot.center.let { c ->
            rule.onRoot().performTouchInput { longClick(c) }
        }
        waitFor("selected-2") { hasText("1 wybrane") }
        rule.onAllNodesWithText("Więcej").let { it[it.fetchSemanticsNodes().size - 1].performClick() }
        waitFor("more-2") { hasText("Kopiuj") }
        rule.onAllNodesWithText("Kopiuj")[0].performClick()
        rule.onRoot().performTouchInput { click(lowerPaneSpot()) }
        rule.onAllNodesWithContentDescription("Więcej")[0].performClick()
        waitFor("top-menu") { exists("menu_paste") }
        TestPrep.screenshot("252-05-menu-paste")
        rule.onNodeWithTag("menu_paste", useUnmergedTree = true).performClick()
        waitFor("conflict") { exists("conflict_dialog") }
        rule.onNodeWithTag("conflict_skip", useUnmergedTree = true).performClick()
        waitFor("skipped") { !exists("conflict_dialog") }
        assertFalse(File(B, "foto (1).txt").exists())
    }

    @Test
    fun fileDraggedOutOfArchiveInSplitPane() {
        splitWithLowerB()
        rule.onAllNodesWithText("paczka.zip")[0].performClick()
        waitFor("zip-open") { hasText("w_srodku.txt") && exists("pane_screen") }
        rule.onAllNodesWithText("w_srodku.txt")[0].performTouchInput { longClick() }
        waitFor("selected") { hasText("1 wybrane") }
        val from = rule.onAllNodesWithText("w_srodku.txt")[0].fetchSemanticsNode().boundsInRoot.center
        carry(from, lowerPaneSpot())
        TestPrep.screenshot("252-06-drag-from-zip")
        rule.onRoot().performTouchInput { up() }
        waitFor("drop-choice") { exists("drop_choice") }
        TestPrep.screenshot("252-07-drop-from-zip")
        // Moving out of an archive isn't possible: only "Kopiuj" works.
        rule.onNodeWithTag("drop_move").performClick()
        assertTrue(exists("drop_choice"))
        rule.onNodeWithTag("drop_copy").performClick()
        waitFor("copied") { File(B, "w_srodku.txt").exists() }
        assertEquals("Pliko 2.5.2", File(B, "w_srodku.txt").readText())
        waitFor("listed") { hasText("w_srodku.txt") && rule.onAllNodesWithText("w_srodku.txt").fetchSemanticsNodes().size == 2 }
    }

    @Test
    fun extractedFilesShowAfterGoingBack() {
        rule.onAllNodesWithText("paczka.zip")[0].performClick()
        waitFor("zip-open") { hasText("w_srodku.txt") }
        rule.onAllNodesWithContentDescription("Wypakuj wszystko")[0].performClick()
        waitFor("extract-dialog") { hasText("Tutaj (bieżący folder)") }
        rule.onAllNodesWithText("Tutaj (bieżący folder)")[0].performClick()
        rule.onAllNodesWithText("Wypakuj").let { it[it.fetchSemanticsNodes().size - 1].performClick() }
        waitFor("extracted", 20_000) { File(A, "w_srodku.txt").exists() }
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        waitFor("back") { hasText("foto.txt") }
        // Without leaving the folder, the extracted file is listed.
        waitFor("listed-after-back") { hasText("w_srodku.txt") }
        TestPrep.screenshot("252-08-extracted-listed")
    }
}
