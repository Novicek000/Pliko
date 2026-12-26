package app.pliko

import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * End-to-end UI tests run on an emulator in CI. They also save screenshots
 * of the main screens to /sdcard/Download/pliko-ci for visual review.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class AppTest {

    companion object {
        const val ROOT = "/sdcard"
        const val TEST_DIR = "$ROOT/AAA_PlikoTest"
        val shotsDir = File("$ROOT/Download/pliko-ci")

        private fun shell(cmd: String) {
            val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(cmd)
            android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes() }
        }

        @JvmStatic
        @BeforeClass
        fun setUp() {
            val pkg = InstrumentationRegistry.getInstrumentation().targetContext.packageName
            shell("appops set $pkg MANAGE_EXTERNAL_STORAGE allow")
            TestPrep.skipStartup()
            shell("mkdir -p ${shotsDir.absolutePath}")
            resetFixtures()
        }

        fun resetFixtures() {
            File(TEST_DIR).deleteRecursively()
            File(TEST_DIR, "Folder").mkdirs()
            File(TEST_DIR, "plik1.txt").writeText("Hello Pliko")
            File(TEST_DIR, "notatki.md").writeText("# Pliko")
            File(TEST_DIR, "Folder/w_srodku.txt").writeText("x")
        }
    }

    @Before
    fun fixtures() = resetFixtures()

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private fun screenshot(name: String) {
        rule.waitForIdle()
        SystemClock.sleep(400)
        val bmp: Bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        shotsDir.mkdirs()
        FileOutputStream(File(shotsDir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun waitText(text: String, timeout: Long = 15_000) {
        try {
            rule.waitUntil(timeout) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: Throwable) {
            screenshot("fail-" + text.filter { it.isLetterOrDigit() })
            val tree = runCatching {
                rule.onAllNodes(isRoot()).fetchSemanticsNodes().joinToString("\n---\n") { root ->
                    root.children.joinToString("\n") { it.config.toString() }
                }
            }.getOrDefault("")
            val texts = runCatching {
                rule.onAllNodes(hasTextAny()).fetchSemanticsNodes().joinToString(" | ") {
                    it.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }?.joinToString().orEmpty()
                }
            }.getOrDefault("")
            throw AssertionError("Text '$text' not found. Visible texts: $texts\n$tree".take(3000), e)
        }
    }

    private fun hasTextAny() = androidx.compose.ui.test.SemanticsMatcher("has text") {
        it.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Text)
    }

    private fun text(t: String): SemanticsNodeInteraction = rule.onAllNodesWithText(t).onFirst()

    private fun openTestFolder() {
        waitText("Pamięć urządzenia")
        // The home cards can shift while storage volumes appear: tap again if the first tap missed.
        for (attempt in 0 until 3) {
            text("Pamięć urządzenia").performClick()
            val opened = runCatching { rule.waitUntil(4_000) { rule.onAllNodesWithText("AAA_PlikoTest").fetchSemanticsNodes().isNotEmpty() } }.isSuccess
            if (opened) break
        }
        waitText("AAA_PlikoTest")
        text("AAA_PlikoTest").performClick()
        waitText("plik1.txt")
    }

    private fun openMenuItem(item: String) {
        rule.onNodeWithContentDescription("Więcej").performClick()
        waitText(item)
        text(item).performClick()
    }

    @Test
    fun homeShowsStorageCategoriesAndTabs() {
        waitText("Pamięć urządzenia")
        text("Zdjęcia").assertExistsCompat()
        screenshot("01-home-files")
        // With an SD card inserted the sources may be below the fold.
        rule.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction()).onFirst()
            .performScrollToNode(androidx.compose.ui.test.hasText("Pobrane"))
        text("Źródła").assertExistsCompat()
        text("Pobrane").assertExistsCompat()
        text("Ostatnie").performClick()
        rule.waitForIdle()
        screenshot("02-home-recent")
        text("Znacznik").performClick()
        waitText("Ważne")
        screenshot("03-home-tags")
    }

    @Test
    fun browseCreateRenameDelete() {
        openTestFolder()
        screenshot("04-browser-list")

        openMenuItem("Nowy folder")
        rule.onNode(hasSetTextAction()).performTextReplacement("Nowy folder testowy")
        text("Zapisz").performClick()
        waitText("Nowy folder testowy")
        assertTrue(File(TEST_DIR, "Nowy folder testowy").isDirectory)

        text("plik1.txt").performTouchInput { longClick() }
        waitText("1 wybrane")
        screenshot("05-selection")
        rule.onAllNodesWithText("Więcej").onFirst().performClick()
        waitText("Zmień nazwę")
        text("Zmień nazwę").performClick()
        rule.onNode(hasSetTextAction()).performTextReplacement("zmieniony.txt")
        text("Zapisz").performClick()
        waitText("zmieniony.txt")
        assertTrue(File(TEST_DIR, "zmieniony.txt").exists())

        text("zmieniony.txt").performTouchInput { longClick() }
        waitText("1 wybrane")
        text("Usuń").performClick()
        waitText("Elementy trafią do „Ostatnio usuniętych” i zostaną trwale usunięte po 30 dniach.")
        screenshot("06-delete-dialog")
        rule.onAllNodesWithText("Usuń").let { nodes ->
            val n = nodes.fetchSemanticsNodes().size
            nodes[n - 1].performClick()
        }
        rule.waitUntil(10_000) { !File(TEST_DIR, "zmieniony.txt").exists() }
        assertFalse(File(TEST_DIR, "zmieniony.txt").exists())
    }

    /** The second pane slides in from the edge: its storage card must be there before the lowest one is tapped. */
    private fun waitForLowerHome() = rule.waitUntil(10_000) {
        val divider = rule.onNodeWithTag("split_divider").fetchSemanticsNode().boundsInRoot.bottom
        rule.onAllNodesWithText("Pamięć urządzenia").fetchSemanticsNodes().any { it.boundsInRoot.top > divider && it.boundsInRoot.height > 0f }
    }

    @Test
    fun splitViewCopyToOtherPane() {
        openTestFolder()
        openMenuItem("Podziel widok")
        // The second pane starts at Pliko's home screen.
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("pane_home").fetchSemanticsNodes().isNotEmpty() }
        screenshot("07a-split-picker")
        waitForLowerHome()
        rule.lowest("Pamięć urządzenia").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("AAA_PlikoTest").fetchSemanticsNodes().size >= 2 }
        rule.lowest("AAA_PlikoTest").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("notatki.md").fetchSemanticsNodes().size >= 2 }
        screenshot("07-split-view")
        text("notatki.md").performTouchInput { longClick() }
        waitText("1 wybrane")
        rule.onAllNodesWithText("Więcej").onFirst().performClick()
        waitText("Kopiuj do drugiego panelu")
        text("Kopiuj do drugiego panelu").performClick()
        rule.waitUntil(10_000) { File(TEST_DIR, "notatki (1).md").exists() }
        screenshot("08-split-after-copy")
    }

    @Test
    fun splitViewKeepsSelectionAndClosesByDragging() {
        openTestFolder()
        openMenuItem("Podziel widok")
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("pane_home").fetchSemanticsNodes().isNotEmpty() }
        waitForLowerHome()
        rule.lowest("Pamięć urządzenia").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("AAA_PlikoTest").fetchSemanticsNodes().size >= 2 }
        rule.lowest("AAA_PlikoTest").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("notatki.md").fetchSemanticsNodes().size >= 2 }
        // Select in the top pane, then open a folder in the bottom pane.
        text("notatki.md").performTouchInput { longClick() }
        waitText("1 wybrane")
        rule.lowest("Folder").performClick()
        waitText("w_srodku.txt")
        // Back in the top pane the selection is still there: another tap adds to it instead of opening the file.
        text("plik1.txt").performClick()
        waitText("2 wybrane")
        screenshot("08b-split-selection-kept")
        // Dragging the bar to the bottom closes split view and keeps the top pane.
        rule.onNodeWithTag("split_divider").performTouchInput { swipeDown(startY = centerY, endY = centerY + 1100f, durationMillis = 500) }
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("split_divider").fetchSemanticsNodes().isEmpty() }
        rule.waitUntil(10_000) { rule.onAllNodesWithText("w_srodku.txt").fetchSemanticsNodes().isEmpty() }
        assertTrue(rule.onAllNodesWithText("notatki.md").fetchSemanticsNodes().size == 1)
        screenshot("08c-split-closed")
    }

    @Test
    fun splitViewDraggedUpOverLocationsGoesHome() {
        openTestFolder()
        openMenuItem("Podziel widok")
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("pane_home").fetchSemanticsNodes().isNotEmpty() }
        // The bottom pane still shows the list of locations; dragging the bar to the top leaves it, so home takes over.
        rule.onNodeWithTag("split_divider").performTouchInput { swipeUp(startY = centerY, endY = centerY - 1100f, durationMillis = 500) }
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("split_divider").fetchSemanticsNodes().isEmpty() }
        rule.waitUntil(10_000) { rule.onAllNodesWithContentDescription("Wstecz").fetchSemanticsNodes().isEmpty() }
        waitText("Pamięć urządzenia")
        screenshot("08d-split-to-home")
    }

    @Test
    fun landscapeSplitIsSideBySide() {
        fun orient(o: Int) {
            rule.runOnUiThread { rule.activity.requestedOrientation = o }
            rule.waitForIdle()
        }
        fun dividerIsVertical(): Boolean? = rule.onAllNodesWithTag("split_divider").fetchSemanticsNodes()
            .firstOrNull()?.boundsInRoot?.let { it.height > it.width }
        try {
            orient(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
            rule.waitUntil(10_000) { rule.onAllNodesWithTag("home_rail").fetchSemanticsNodes().isNotEmpty() }
            screenshot("09a-landscape-home")
            openTestFolder()
            screenshot("09b-landscape-folder")
            openMenuItem("Podziel widok")
            rule.waitUntil(10_000) { rule.onAllNodesWithTag("pane_home").fetchSemanticsNodes().isNotEmpty() }
            // Side by side in landscape: the bar between the panes stands upright.
            rule.waitUntil(10_000) { dividerIsVertical() == true }
            screenshot("09c-landscape-split")
            // Turning the phone back puts the panes on top of each other.
            orient(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
            rule.waitUntil(10_000) { dividerIsVertical() == false }
            screenshot("09d-portrait-split")
        } finally {
            orient(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
        }
    }

    @Test
    fun copyAndPasteIntoSubfolder() {
        openTestFolder()
        text("plik1.txt").performTouchInput { longClick() }
        waitText("1 wybrane")
        rule.onAllNodesWithText("Więcej").onFirst().performClick()
        waitText("Kopiuj")
        text("Kopiuj").performClick()
        text("Folder").performClick()
        waitText("w_srodku.txt")
        text("Wklej tutaj").performClick()
        rule.waitUntil(10_000) { File(TEST_DIR, "Folder/plik1.txt").exists() }
        assertTrue(File(TEST_DIR, "plik1.txt").exists())
    }

    /**
     * The view button changes its description after each tap (next layout); click only once the new one is
     * in the merged tree, else a tap right after the previous one finds nothing (failed now and then in CI).
     */
    private fun clickViewButton(description: String) {
        rule.waitUntil(10_000) { rule.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription(description).performClick()
        rule.waitForIdle()
    }

    @Test
    fun gridViewAndSort() {
        openTestFolder()
        // A tap moves to the next layout: List → Compact → Grid.
        clickViewButton("Przełącz na: Kompakt")
        clickViewButton("Przełącz na: Siatka")
        screenshot("09-grid")
        text("Nazwa pliku").performClick()
        waitText("Rozmiar")
        screenshot("10-sort-menu")
        text("Rozmiar").performClick()
        clickViewButton("Przełącz na: Galeria")
        clickViewButton("Przełącz na: Lista")
    }

    @Test
    fun settingsAccentAndTheme() {
        waitText("Pamięć urządzenia")
        rule.onNodeWithContentDescription("Więcej").performClick()
        waitText("Ustawienia")
        text("Ustawienia").performClick()
        waitText("Szukaj w ustawieniach")
        screenshot("11-settings")
        rule.openSettingsSection(app.pliko.ui.settings.SettingsSection.APPEARANCE)
        text("Ciemny").performClick()
        rule.waitForIdle()
        screenshot("12-settings-dark")
        rule.runOnUiThread { MainActivity.debugNavigator?.popToHome() }
        waitText("Pamięć urządzenia")
        screenshot("13-home-dark")
        rule.onNodeWithContentDescription("Więcej").performClick()
        text("Ustawienia").performClick()
        rule.openSettingsSection(app.pliko.ui.settings.SettingsSection.APPEARANCE)
        waitText("Systemowy")
        text("Systemowy").performClick()
    }

    private fun SemanticsNodeInteraction.assertExistsCompat() {
        fetchSemanticsNode()
    }
}
