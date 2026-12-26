package app.pliko

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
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
import org.junit.Assert.assertEquals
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

    /** 2.6.8: a card ejected but still in the phone is not a damaged one that needs formatting. */
    @Test
    fun a_ejectedCardIsNotShownAsDamaged() {
        val volume = mountedCard()
        waitText("Pamięć urządzenia")
        rule.waitUntil(60_000) { container.storageMonitor.volumes.value.any { it.isRemovable && it.mounted } }
        try {
            TestPrep.shell(VolumeTools.unmountScript(volume))
            assertTrue("not unmounted", waitVolume(30_000) { it.id == volume.id && !it.mounted } != null)
            rule.waitUntil(30_000) { container.storageMonitor.volumes.value.none { it.isRemovable } }
            SystemClock.sleep(2_000) // any late broadcasts
            screenshot("268-ejected")
            assertEquals(emptyList<Any>(), container.storageMonitor.volumes.value.filter { it.isRemovable })
            rule.onAllNodesWithText("Nie można odczytać", substring = true).assertCountEquals(0)
        } finally {
            mountedCard()
        }
        rule.waitUntil(60_000) { container.storageMonitor.volumes.value.any { it.isRemovable && it.mounted } }
    }

    /** Runs a script like Pliko does (root or shell) and returns (exit code, output). */
    private fun execAs(su: Boolean): (String) -> Pair<Int, String> = { script ->
        val file = File("/sdcard/Download/pliko-cmd.sh")
        file.writeText("( $script\n) 2>&1\necho __EXIT:$?\n")
        val out = TestPrep.shell((if (su) "su 0 " else "") + "sh ${file.absolutePath}")
        val code = out.lines().lastOrNull { it.startsWith("__EXIT:") }?.removePrefix("__EXIT:")?.trim()?.toIntOrNull() ?: -1
        code to out.lines().filterNot { it.startsWith("__EXIT:") }.joinToString("\n")
    }

    private fun mountedCard(): PublicVolume {
        waitVolume(10_000) { it.mounted }?.let { return it }
        publicVolumes().forEach { TestPrep.shell("sm mount ${it.id}") }
        return waitVolume(30_000) { it.mounted } ?: error("no SD card: " + TestPrep.shell("sm list-volumes all"))
    }

    @Test
    fun b_formatAsRootWithChosenFileSystem() {
        assumeTrue("su available", TestPrep.shell("su 0 id").contains("uid=0"))
        val root = execAs(su = true)
        val formatter = app.pliko.core.storage.VolumeFormatter(root)
        var tested = 0
        for (fs in listOf(FileSystem.FAT32, FileSystem.EXFAT)) {
            val tool = fs.tool.firstNotNullOfOrNull { t -> root(VolumeTools.findToolScript(fs)).second.lines().firstOrNull { it.startsWith("/") }?.trim() } ?: continue
            val volume = mountedCard()
            val after = runCatching { formatter.format(volume, fs, tool, "PLIKO TEST") }
                .getOrElse { e -> mountedCard(); throw AssertionError("${fs.label}: ${e.message} / ${TestPrep.shell("sm list-volumes all")}", e) }
            val type = mountType(after)
            assertTrue("${fs.label}: mounted as $type", type == null || type == (if (fs == FileSystem.FAT32) "vfat" else "exfat"))
            tested++
        }
        assertTrue("no formatting tool found", tested > 0)
    }

    @Test
    fun c_formatLikeShizuku() {
        val volume = mountedCard()
        runCatching { File("/storage/${volume.uuid}/marker.txt").writeText("x") }
        // The same commands Pliko sends through Shizuku, run with shell rights.
        val after = app.pliko.core.storage.VolumeFormatter(execAs(su = false)).format(volume, null, null, "")
        assertTrue(!File("/storage/${after.uuid}/marker.txt").exists())
        File("/sdcard/Download/pliko-cmd.sh").delete()
    }
}
