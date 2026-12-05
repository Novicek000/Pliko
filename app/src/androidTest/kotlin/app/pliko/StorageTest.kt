package app.pliko

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.core.storage.FileSystem
import app.pliko.core.storage.PublicVolume
import app.pliko.core.storage.VolumeTools
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File
import java.io.FileOutputStream

/**
 * Memory cards and USB drives, using the emulator's virtual SD card (`sm set-virtual-disk`).
 * Formatting is tested with the same commands Pliko runs: as root (`su 0`) and as shell (= Shizuku).
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class StorageTest {
    companion object {
        private val container get() = TestPrep.container

        private fun publicVolumes(): List<PublicVolume> = VolumeTools.parseVolumes(TestPrep.shell("sm list-volumes public"))

        fun waitVolume(timeoutMs: Long = 90_000, condition: (PublicVolume) -> Boolean): PublicVolume? {
            val end = SystemClock.uptimeMillis() + timeoutMs
            while (SystemClock.uptimeMillis() < end) {
                publicVolumes().firstOrNull(condition)?.let { return it }
                SystemClock.sleep(1000)
            }
            return null
        }

        @JvmStatic
        @BeforeClass
        fun setUp() {
            TestPrep.skipStartup()
            // ci/emulator.sh turns the virtual disk on before the tests (doing it here kills the app).
            assumeTrue("virtual SD card", waitVolume(30_000) { it.mounted } != null)
        }

    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val shotsDir = File("/sdcard/Download/pliko-ci")

    private fun screenshot(name: String) {
        rule.waitForIdle()
        SystemClock.sleep(400)
        val bmp: Bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        shotsDir.mkdirs()
        FileOutputStream(File(shotsDir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun visibleTexts(): String = runCatching {
        rule.onAllNodes(SemanticsMatcher("has text") { it.config.contains(SemanticsProperties.Text) })
            .fetchSemanticsNodes().joinToString(" | ") { n -> n.config.getOrElseNullable(SemanticsProperties.Text) { null }?.joinToString().orEmpty() }
    }.getOrDefault("")

    private fun waitText(text: String, timeout: Long = 20_000, substring: Boolean = false) {
        try {
            rule.waitUntil(timeout) { rule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: Throwable) {
            screenshot("fail-" + text.filter { it.isLetterOrDigit() }.take(30))
            throw AssertionError("Text '$text' not found. Visible: ${visibleTexts()}".take(3000), e)
        }
    }

    private fun mountType(volume: PublicVolume): String? {
        val uuid = volume.uuid ?: return null
        return TestPrep.shell("cat /proc/mounts").lines().firstOrNull { it.contains("/mnt/media_rw/$uuid") }?.split(" ")?.getOrNull(2)
    }

    @Test
    fun a_cardAppearsOnHomeAndIsBrowsable() {
        rule.waitUntil(60_000) { container.storageMonitor.volumes.value.any { it.isRemovable && it.mounted } }
        val card = container.storageMonitor.volumes.value.first { it.isRemovable && it.mounted }
        File(card.path, "Z_karty.txt").writeText("z karty")
        val label = card.label.ifBlank { "Karta SD" }
        waitText(label)
        screenshot("52-home-sd-card")
        rule.onAllNodesWithText(label).onFirst().performClick()
        waitText("LOST.DIR")
        rule.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction()).onFirst()
            .performScrollToNode(androidx.compose.ui.test.hasText("Z_karty.txt"))
        waitText("Z_karty.txt")
        screenshot("53-sd-card-browse")
        rule.onAllNodesWithContentDescription("Wstecz").onFirst().performClick()
        waitText(label)
        rule.onAllNodesWithContentDescription("Zarządzaj nośnikiem").onFirst().performClick()
        waitText("Wysuń bezpiecznie")
        waitText("Otwórz ustawienia pamięci") // no root or Shizuku for the app on the emulator
        screenshot("54-volume-screen")
    }

    @Test
    fun b_formatAsRootWithChosenFileSystem() {
        assumeTrue("su available", TestPrep.shell("su 0 id").contains("uid=0"))
        for (fs in listOf(FileSystem.EXFAT, FileSystem.FAT32)) {
            val volume = waitVolume { it.mounted } ?: error("no virtual disk: " + TestPrep.shell("sm list-volumes all"))
            val tool = fs.tool.firstNotNullOfOrNull { t -> TestPrep.shell("su 0 which $t").lines().firstOrNull { it.startsWith("/") }?.trim() }
            if (tool == null) continue
            val script = File("/sdcard/Download/pliko-format.sh")
            script.writeText(VolumeTools.formatScript(volume, fs, tool, "PLIKO TEST"))
            val out = TestPrep.shell("su 0 sh ${script.absolutePath}")
            var after = waitVolume(30_000) { it.id == volume.id && it.mounted }
            if (after == null) {
                // Leave the card usable for the next tests, then report.
                val state = TestPrep.shell("sm list-volumes all")
                TestPrep.shell("sm mount ${volume.id}")
                waitVolume(30_000) { it.id == volume.id && it.mounted }
                error("${fs.label}: not mounted after format. Output: $out / $state")
            }
            assertTrue("${fs.label} remount failed: $out / ${TestPrep.shell("sm list-volumes all")}", after != null)
            val type = mountType(after)
            assertTrue("${fs.label}: mounted as $type ($out)", type == (if (fs == FileSystem.FAT32) "vfat" else "exfat") || type == "fuseblk" || type == null)
        }
        File("/sdcard/Download/pliko-format.sh").delete()
    }

    @Test
    fun c_formatLikeShizuku() {
        val volume = waitVolume { it.mounted } ?: run {
            publicVolumes().forEach { TestPrep.shell("sm mount ${it.id}") }
            waitVolume { it.mounted }
        } ?: error("no SD card: " + TestPrep.shell("sm list-volumes all"))
        val marker = File("/storage/${volume.uuid}/marker.txt")
        runCatching { marker.writeText("x") }
        // The same commands Pliko sends through Shizuku, run with shell rights.
        TestPrep.shell("sm unmount ${volume.id}")
        val out = TestPrep.shell("sm format ${volume.id}")
        var after: PublicVolume? = null
        for (i in 1..8) {
            TestPrep.shell("sm mount ${volume.id}")
            after = waitVolume(5_000) { it.id == volume.id && it.mounted }
            if (after != null) break
        }
        assertTrue("shell format failed: $out / ${TestPrep.shell("sm list-volumes all")}", after != null)
        assertTrue(!File("/storage/${after!!.uuid}/marker.txt").exists())
    }
}
