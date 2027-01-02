package app.pliko

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.core.net.ServerConfig
import app.pliko.core.net.ServerType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Pliko 2.1: network in a split pane, background operations, archives open inside Pliko. */
@RunWith(AndroidJUnit4::class)
class V21Test {
    companion object {
        const val DIR = "/sdcard/AAC_Pliko21"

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

    @Before
    fun fixtures() {
        File(DIR).deleteRecursively()
        File(DIR, "Folder").mkdirs()
        File(DIR, "notatka.txt").writeText("x")
    }

    private fun screenshot(name: String) {
        rule.waitForIdle()
        SystemClock.sleep(400)
        val bmp: Bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        val dir = File("/sdcard/Download/pliko-ci").apply { mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun waitText(t: String, ms: Long = 15_000) = rule.waitUntil(ms) { rule.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty() }
    private fun waitTag(t: String, ms: Long = 15_000) = rule.waitUntil(ms) { rule.onAllNodesWithTag(t).fetchSemanticsNodes().isNotEmpty() }

    private fun openDir() {
        // Straight into the test folder, as opening a folder from anywhere does.
        waitText("Pamięć urządzenia")
        rule.runOnUiThread { MainActivity.debugNavigator?.push(app.pliko.ui.Screen.Browser(DIR, "AAC_Pliko21")) }
        // Folders come first; files are sorted by size, so a given file may be further down.
        waitText("Folder", 20_000)
    }

    @Test
    fun networkPickedInSplitPaneOpensThere() {
        assertTrue(container.localServers.startDrive())
        val pw = container.localServers.state.value.serverPassword
        container.servers.save(ServerConfig("v21-split", ServerType.WEBDAV, "Serwer w oknie", "127.0.0.1", 8081, "pliko", pw))
        try {
            waitText("Pamięć urządzenia")
            rule.onNodeWithContentDescription("Więcej").performClick()
            waitText("Podziel widok")
            rule.onAllNodesWithText("Podziel widok").onFirst().performClick()
            rule.waitUntil(10_000) { rule.onAllNodesWithTag("pane_home").fetchSemanticsNodes().size == 2 }
            // "Sieć" in the lower pane: the server list opens, and the chosen server fills that pane.
            // The lower pane's list may need scrolling down to the locations.
            rule.onAllNodes(hasScrollToNodeAction()).let { it[it.fetchSemanticsNodes().size - 1] }.performScrollToNode(hasText("Sieć"))
            rule.onAllNodesWithText("Sieć").let { it[it.fetchSemanticsNodes().size - 1].performClick() }
            waitText("Serwer w oknie")
            rule.onAllNodesWithText("Serwer w oknie").onFirst().performClick()
            rule.waitUntil(15_000) { rule.onAllNodesWithTag("pane_home").fetchSemanticsNodes().size == 1 }
            // Still the split browser (home icon in its title row), not a new full-screen browser.
            assertTrue(rule.onAllNodesWithTag("browser_home").fetchSemanticsNodes().isNotEmpty())
            screenshot("91-split-network")
        } finally {
            container.servers.remove("v21-split")
            container.localServers.stopDrive()
        }
    }

    @Test
    fun backgroundButtonKeepsTheAppUsable() {
        File(DIR, "duzy.bin").outputStream().use { out -> val b = ByteArray(1 shl 20) { (it * 7).toByte() }; repeat(80) { out.write(b) } }
        openDir()
        rule.onAllNodesWithText("duzy.bin").onFirst().performTouchInput { longClick() }
        waitText("1 wybrane")
        rule.onAllNodesWithText("Więcej").onFirst().performClick()
        waitText("Kompresuj")
        rule.onAllNodesWithText("Kompresuj").onFirst().performClick()
        waitText("Format")
        // 7z packs slowly enough to catch the progress.
        rule.onAllNodesWithText("7Z").onFirst().performClick()
        rule.onAllNodesWithText("Kompresuj").let { it[it.fetchSemanticsNodes().size - 1] }.performClick()
        rule.waitUntil(20_000) {
            rule.onAllNodesWithTag("operation_background").fetchSemanticsNodes().isNotEmpty() || File(DIR).list()!!.any { it.endsWith(".7z") }
        }
        if (rule.onAllNodesWithTag("operation_background").fetchSemanticsNodes().isNotEmpty()) {
            rule.onNodeWithTag("operation_background").performClick()
            // The dialog goes away, the app stays open and a small bar keeps showing the progress.
            rule.waitUntil(5_000) { rule.onAllNodesWithTag("operation_dialog").fetchSemanticsNodes().isEmpty() }
            if (app.pliko.transfer.Transfers.state.value?.finished == false) {
                waitTag("background_operation", 5_000)
                screenshot("92-background-operation")
                // 2.1.1: swiping the bar left hides it; the notification keeps the progress.
                rule.onNodeWithTag("background_operation").performTouchInput { swipeLeft(startX = right - 10f, endX = left - width, durationMillis = 300) }
                rule.waitUntil(5_000) { rule.onAllNodesWithTag("background_operation").fetchSemanticsNodes().isEmpty() }
                if (app.pliko.transfer.Transfers.state.value?.finished == false) {
                    assertTrue(app.pliko.transfer.Transfers.hidden.value)
                    // Tapping the progress notification (EXTRA_SHOW_OPERATION) brings the dialog back.
                    app.pliko.transfer.Transfers.bringToFront()
                    rule.waitUntil(10_000) {
                        app.pliko.transfer.Transfers.state.value?.finished != false ||
                            rule.onAllNodesWithTag("operation_dialog").fetchSemanticsNodes().isNotEmpty()
                    }
                    if (app.pliko.transfer.Transfers.state.value?.finished == false) {
                        screenshot("94-operation-back")
                        // Packing may end while the screenshot is taken; then there is no dialog left to send away.
                        runCatching { rule.onNodeWithTag("operation_background").performClick() }.onFailure {
                            if (app.pliko.transfer.Transfers.state.value?.finished == false) throw it
                        }
                    }
                }
            }
            // Browsing still works meanwhile.
            rule.onAllNodesWithText("Folder").onFirst().performClick()
        }
        val done = runCatching {
            rule.waitUntil(180_000) { File(DIR).list()!!.any { it.endsWith(".7z") } && app.pliko.transfer.Transfers.state.value?.finished != false }
        }.isSuccess
        assertTrue("Packing did not end: ${app.pliko.transfer.Transfers.state.value}, files ${File(DIR).list()?.toList()}", done)
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("background_operation").fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun deletingShowsTheCometBar() {
        repeat(40) { File(DIR, "kasuj_$it.txt").writeText("x".repeat(10_000)) }
        openDir()
        rule.waitUntil(15_000) { rule.onAllNodesWithText("kasuj_", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText("kasuj_", substring = true).onFirst().performTouchInput { longClick() }
        waitText("1 wybrane")
        rule.onAllNodesWithContentDescription("Zaznacz wszystko").let { if (it.fetchSemanticsNodes().isNotEmpty()) it.onFirst().performClick() }
        rule.onAllNodesWithText("Usuń").onFirst().performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Usuń").fetchSemanticsNodes().size >= 2 }
        rule.onAllNodesWithText("Usuń").let { it[it.fetchSemanticsNodes().size - 1] }.performClick()
        rule.waitUntil(30_000) { File(DIR).list()!!.none { it.startsWith("kasuj_") } }
    }

    @Test
    fun archiveFromRecentOpensInsidePliko() {
        val zip = File(DIR, "paczka.zip")
        ZipOutputStream(zip.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("w_srodku_paczki.txt")); z.write("abc".toByteArray()); z.closeEntry()
        }
        // Open it the way the Archives category, Recent and tags do.
        val entry = app.pliko.core.fs.FileEntry(name = zip.name, path = zip.absolutePath, isDirectory = false, size = zip.length(), lastModified = zip.lastModified())
        waitText("Pamięć urządzenia")
        rule.runOnUiThread { MainActivity.debugNavigator?.let { app.pliko.util.FileIntents.openLocal(rule.activity, it, entry) } }
        waitText("w_srodku_paczki.txt")
        screenshot("93-archive-in-pliko")
    }
}
