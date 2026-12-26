package app.pliko

import android.os.Environment
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.transfer.Transfers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZOutputStream
import java.io.ByteArrayOutputStream
import java.io.File

/** Pliko 2.6.8: a .img.xz shows its real size, and unpacking says how much is done ("Wypakowano 350 MB z 1,07 GB"). */
@RunWith(AndroidJUnit4::class)
class V268Test {
    companion object {
        val DIR = File(Environment.getExternalStorageDirectory(), "AA0_Pliko268")
        const val PART = 16 * 1024 * 1024
        const val PARTS = 64

        @JvmStatic
        @BeforeClass
        fun prepare() {
            TestPrep.shell("appops set ${InstrumentationRegistry.getInstrumentation().targetContext.packageName} MANAGE_EXTERNAL_STORAGE allow")
            TestPrep.skipStartup()
        }
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @Before
    fun fixture() {
        DIR.deleteRecursively()
        DIR.mkdirs()
        // Mostly empty, like a system image. The same packed part many times over makes a valid .xz of 1,07 GB.
        val part = ByteArray(PART)
        val random = java.util.Random(1)
        val noise = ByteArray(64)
        for (at in 0 until PART step 4096) { random.nextBytes(noise); noise.copyInto(part, at) }
        val packed = ByteArrayOutputStream()
        XZOutputStream(packed, LZMA2Options(1)).use { it.write(part) }
        File(DIR, "system.img.xz").outputStream().use { out -> repeat(PARTS) { packed.writeTo(out) } }
    }

    @After
    fun clean() {
        Transfers.cancel()
        runCatching { rule.waitUntil(20_000) { !Transfers.busy } }
        DIR.deleteRecursively()
    }

    private fun waitText(t: String, ms: Long = 20_000) =
        rule.waitUntil(ms) { rule.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty() }

    private fun textOf(tag: String): String? = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes()
        .firstOrNull()?.config?.getOrNull(SemanticsProperties.Text)?.joinToString("")

    @Test
    fun xzShowsItsSizeAndTheUnpackedBytes() {
        waitText("Pamięć urządzenia")
        rule.runOnUiThread { MainActivity.debugNavigator?.push(app.pliko.ui.Screen.Browser(DIR.path, DIR.name)) }
        waitText("system.img.xz")
        rule.onAllNodesWithText("system.img.xz").onLast().performClick()
        rule.waitUntil(30_000) { rule.onAllNodesWithContentDescription("Wypakuj wszystko").fetchSemanticsNodes().isNotEmpty() }
        waitText("1,1 GB")
        TestPrep.screenshot("268-01-rozmiar")

        rule.onNodeWithContentDescription("Wypakuj wszystko").performClick()
        waitText("Do folderu")
        rule.onAllNodesWithText("Wypakuj").onLast().performClick()
        val megabytes = Regex("Wypakowano \\d+(,\\d)? MB z 1,07 GB")
        rule.waitUntil(30_000) { (Transfers.state.value?.bytes?.done ?: 0L) > 0L }
        rule.waitUntil(30_000) { textOf("extracted_bytes")?.matches(megabytes) == true }
        TestPrep.screenshot("268-02-postep")
        rule.onAllNodesWithText("W tle").onLast().performClick()
        rule.waitUntil(30_000) { textOf("background_bytes")?.startsWith("Wypakowano ") == true }
        TestPrep.screenshot("268-03-w-tle")
        val total = PART.toLong() * PARTS
        rule.waitUntil(300_000) { !Transfers.busy }
        val end = Transfers.state.value!!
        assertEquals("Wypakowano", end.result)
        assertEquals(total, end.bytes?.done)
        assertEquals(total, end.bytes?.total)
        val out = DIR.walkTopDown().first { it.isFile && it.name == "system.img" }
        assertTrue("${out.length()} of $total", out.length() == total)
    }
}
