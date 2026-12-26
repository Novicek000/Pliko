package app.pliko

import android.os.Environment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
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
 * Pliko 2.5.3: files held under the finger stay there on every screen (home, another location,
 * Settings) and can be dropped in a folder opened meanwhile; resting on a home-screen location
 * opens it. Also the "Wbudowany / Inna aplikacja" switch in Settings → Odtwarzanie.
 */
@RunWith(AndroidJUnit4::class)
class V253Test {
    companion object {
        val DIR = File(Environment.getExternalStorageDirectory(), "AA0_Pliko253")
        val A = File(DIR, "Zrodlo")
        val B = File(DIR, "Cel")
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
            TestPrep.screenshot("253-fail-$shot")
            throw AssertionError("$shot: timed out", e)
        }
    }

    @Before
    fun open() {
        DIR.deleteRecursively()
        A.mkdirs(); B.mkdirs()
        File(A, "niesiony.txt").writeText("Pliko 2.5.3")
        runBlocking {
            val s = TestPrep.container.settings
            sortBefore = s.flow.first().sort
            s.setSort(app.pliko.core.fs.SortOrder(app.pliko.core.fs.SortField.NAME, ascending = true))
            s.setViewMode(app.pliko.data.ViewMode.LIST)
        }
        waitFor("home", 20_000) { hasText("Pamięć urządzenia") }
    }

    @After
    fun close() {
        runBlocking { sortBefore?.let { TestPrep.container.settings.setSort(it) } }
    }

    private fun push(screen: app.pliko.ui.Screen) = rule.runOnUiThread { MainActivity.debugNavigator?.push(screen) }

    /** Holds the selected item at [from] and carries it a little, without lifting the finger. */
    private fun pickUp(from: Offset) {
        rule.onRoot().performTouchInput {
            down(from)
            advanceEventTime(900)
            move()
            for (i in 1..10) {
                moveTo(Offset(from.x + 8f * i, from.y + 12f * i))
                advanceEventTime(25)
            }
        }
        finger = Offset(from.x + 80f, from.y + 120f)
        waitFor("drag-stack", 5_000) { exists("drag_stack") }
    }

    private fun moveFinger(to: Offset) {
        rule.onRoot().performTouchInput {
            val from = finger
            for (i in 1..10) {
                moveTo(Offset(from.x + (to.x - from.x) * i / 10, from.y + (to.y - from.y) * i / 10))
                advanceEventTime(25)
            }
        }
        finger = to
    }

    private var finger = Offset.Zero

    private fun paneSpot(): Offset {
        val pane = rule.onAllNodesWithTag("pane_content").fetchSemanticsNodes().first().boundsInRoot
        return Offset(pane.center.x, pane.bottom - 80f)
    }

    @Test
    fun heldFilesStayUnderFingerOnOtherScreens() {
        push(app.pliko.ui.Screen.Browser(A.path, A.name))
        waitFor("open") { hasText("niesiony.txt") }
        val item = rule.onAllNodesWithText("niesiony.txt").fetchSemanticsNodes().first().boundsInRoot.center
        rule.onRoot().performTouchInput { longClick(item) }
        waitFor("selected") { hasText("1 wybrane") }
        pickUp(item)

        // Home button (tapped with another finger): the file is still under the finger.
        rule.runOnUiThread { MainActivity.debugNavigator?.popToHome() }
        waitFor("home-again") { hasText("Pamięć urządzenia") && !hasText("1 wybrane") }
        assertTrue("stack gone on the home screen", exists("drag_stack"))
        moveFinger(Offset(300f, 260f))
        TestPrep.screenshot("253-01-home-with-files")

        // Settings too.
        push(app.pliko.ui.Screen.Settings)
        waitFor("settings") { exists("player_choice_images") || hasText("Wygląd") }
        assertTrue("stack gone in Settings", exists("drag_stack"))
        TestPrep.screenshot("253-02-settings-with-files")
        rule.runOnUiThread { MainActivity.debugNavigator?.pop() }
        waitFor("home-3") { hasText("Pamięć urządzenia") }

        // Another folder, opened while carrying: drop there.
        push(app.pliko.ui.Screen.Browser(B.path, B.name))
        waitFor("target") { exists("pane_content") && !hasText("niesiony.txt") }
        assertTrue("stack gone in the other folder", exists("drag_stack"))
        moveFinger(paneSpot())
        TestPrep.screenshot("253-03-over-other-folder")
        rule.onRoot().performTouchInput { up() }
        waitFor("drop-choice") { exists("drop_choice") }
        rule.onNodeWithTag("drop_copy").performClick()
        // The copy appears before its content is written: wait for the whole file.
        waitFor("copied") { File(B, "niesiony.txt").let { it.exists() && it.readText() == "Pliko 2.5.3" } }
        assertTrue(File(A, "niesiony.txt").exists())
        waitFor("listed") { hasText("niesiony.txt") }
        assertFalse(exists("drag_stack"))
    }

    @Test
    fun restingOnHomeLocationOpensIt() {
        push(app.pliko.ui.Screen.Browser(A.path, A.name))
        waitFor("open") { hasText("niesiony.txt") }
        val item = rule.onAllNodesWithText("niesiony.txt").fetchSemanticsNodes().first().boundsInRoot.center
        rule.onRoot().performTouchInput { longClick(item) }
        waitFor("selected") { hasText("1 wybrane") }
        pickUp(item)
        rule.runOnUiThread { MainActivity.debugNavigator?.popToHome() }
        waitFor("home-again") { hasText("Pamięć urządzenia") && !hasText("1 wybrane") }
        // Rest on the device storage card: it opens by itself.
        val card = rule.onAllNodesWithText("Pamięć urządzenia").fetchSemanticsNodes().first().boundsInRoot.center
        moveFinger(card)
        TestPrep.screenshot("253-04-rest-on-storage")
        waitFor("spring-opened", 8_000) { hasText(DIR.name) }
        assertTrue(exists("drag_stack"))
        rule.onRoot().performTouchInput { up() }
        // Let go over the storage root: asks, cancel leaves everything as it was.
        waitFor("drop-choice") { exists("drop_choice") }
        rule.onAllNodesWithText("Anuluj").let { if (it.fetchSemanticsNodes().isNotEmpty()) it[0].performClick() }
        rule.waitForIdle()
        assertTrue(File(A, "niesiony.txt").exists())
    }

    @Test
    fun playerChoiceIsOneSwitch() {
        val before = runBlocking { TestPrep.container.settings.flow.first().builtInVideo }
        push(app.pliko.ui.Screen.SettingsPage(app.pliko.ui.settings.SettingsSection.PLAYERS))
        waitFor("settings") { exists("player_choice_video") }
        rule.onNodeWithTag("player_choice_audio").performScrollTo()
        // Both halves side by side on one line.
        val b = rule.onNodeWithTag("player_choice_video_builtin", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val e = rule.onNodeWithTag("player_choice_video_external", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals(b.top, e.top, 2f)
        assertTrue(e.left > b.right - 1f)
        rule.onNodeWithTag("player_choice_video_external", useUnmergedTree = true).performClick()
        waitFor("switched") { runBlocking { !TestPrep.container.settings.flow.first().builtInVideo } }
        Thread.sleep(400)
        TestPrep.screenshot("253-05-player-choice")
        runBlocking { TestPrep.container.settings.setBuiltInVideo(before) }
    }
}
