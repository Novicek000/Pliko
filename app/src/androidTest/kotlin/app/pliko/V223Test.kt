package app.pliko

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.core.net.ServerConfig
import app.pliko.core.net.ServerType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/** Pliko 2.2.3: in split view, screens opened from a pane stay inside that pane. */
@RunWith(AndroidJUnit4::class)
class V223Test {
    companion object {
        @JvmStatic
        @BeforeClass
        fun prepare() {
            val pkg = InstrumentationRegistry.getInstrumentation().targetContext.packageName
            val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("appops set $pkg MANAGE_EXTERNAL_STORAGE allow")
            android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes() }
            TestPrep.skipStartup()
        }
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val container get() = (InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PlikoApplication).container

    private fun screenshot(name: String) {
        rule.waitForIdle()
        SystemClock.sleep(400)
        val bmp: Bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        val dir = File("/sdcard/Download/pliko-ci").apply { mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun waitText(t: String, ms: Long = 15_000) = rule.waitUntil(ms) { rule.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty() }
    private fun count(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().size

    private fun openSplit() {
        waitText("Pamięć urządzenia")
        rule.onNodeWithContentDescription("Więcej").performClick()
        waitText("Podziel widok")
        rule.onAllNodesWithText("Podziel widok").onFirst().performClick()
        rule.waitUntil(10_000) { count("pane_home") == 2 }
    }

    private fun clickInLowerPane(text: String) {
        rule.onAllNodes(hasScrollToNodeAction()).let { it[it.fetchSemanticsNodes().size - 1] }.performScrollToNode(hasText(text))
        rule.onAllNodesWithText(text).let { it[it.fetchSemanticsNodes().size - 1].performClick() }
    }

    @Test
    fun networkListOpensInsideThePane() {
        assertTrue(container.localServers.startDrive())
        val pw = container.localServers.state.value.serverPassword
        container.servers.save(ServerConfig("v223-split", ServerType.WEBDAV, "Serwer w panelu", "127.0.0.1", 8081, "pliko", pw))
        try {
            openSplit()
            clickInLowerPane("Sieć")
            waitText("Serwer w panelu")
            // The server list is inside the lower pane: the upper pane and the split bar stay.
            assertEquals(1, count("pane_screen"))
            assertEquals(1, count("pane_home"))
            assertTrue(count("split_divider") > 0)
            screenshot("92-split-network-in-pane")
            rule.onAllNodesWithText("Serwer w panelu").onFirst().performClick()
            rule.waitUntil(15_000) { count("pane_screen") == 0 && count("pane_home") == 1 }
            assertTrue(count("browser_home") > 0)
        } finally {
            container.servers.remove("v223-split")
            container.localServers.stopDrive()
        }
    }

    @Test
    fun trashOpensInsideThePaneAndBackCloses() {
        openSplit()
        clickInLowerPane("Ostatnio usunięte")
        rule.waitUntil(10_000) { count("pane_screen") == 1 }
        assertEquals(1, count("pane_home"))
        assertTrue(count("split_divider") > 0)
        screenshot("93-split-trash-in-pane")
        // Back closes the screen inside the pane, not the split view.
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitUntil(10_000) { count("pane_screen") == 0 && count("pane_home") == 2 }
    }
}
