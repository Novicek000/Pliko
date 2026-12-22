package app.pliko

import android.os.Environment
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.core.archive.ArchiveFormat
import app.pliko.core.archive.ArchiveTools
import app.pliko.transfer.Transfers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Pliko 2.3.3: extracting "W tle" keeps going after Back closes the archive screen. */
@RunWith(AndroidJUnit4::class)
class V233Test {
    companion object {
        val DIR = File(Environment.getExternalStorageDirectory(), "AAC_Pliko233")
        const val FILES = 12
        const val SIZE = 4 * 1024 * 1024
        /** Tiny files take a moment to create, so unpacking lasts a few seconds on any emulator without packing gigabytes. */
        const val TINY = 3000
        /** ZIP unpacks so fast that 48 MB can be done before the progress dialog is drawn. */
        const val ZIP_SIZE = 4 * SIZE

        @JvmStatic
        @BeforeClass
        fun prepare() {
            val pkg = InstrumentationRegistry.getInstrumentation().targetContext.packageName
            val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("appops set $pkg MANAGE_EXTERNAL_STORAGE allow")
            ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes() }
            TestPrep.skipStartup()
        }
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @Before
    fun fixtures() {
        DIR.deleteRecursively()
        DIR.mkdirs()
    }

    private fun data(i: Int, size: Int = SIZE) = ByteArray(size).also { java.util.Random(i.toLong()).nextBytes(it) }

    /** A RAR 4 archive with stored (uncompressed) files, written by hand. */
    private fun writeRar(out: File, files: List<Pair<String, ByteArray>>) {
        fun le(size: Int) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        fun block(type: Int, flags: Int, body: ByteArray): ByteArray {
            val h = le(5 + body.size).put(type.toByte()).putShort(flags.toShort()).putShort((7 + body.size).toShort()).put(body).array()
            val crc = CRC32().apply { update(h) }.value.toInt() and 0xffff
            return le(2).putShort(crc.toShort()).array() + h
        }
        out.outputStream().buffered().use { o ->
            o.write(byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1a, 0x07, 0x00))
            o.write(block(0x73, 0, ByteArray(6)))
            for ((name, bytes) in files) {
                val n = name.toByteArray()
                val crc = CRC32().apply { update(bytes) }.value.toInt()
                val body = le(25 + n.size).putInt(bytes.size).putInt(bytes.size).put(2).putInt(crc).putInt(0x5A000000)
                    .put(20).put(0x30).putShort(n.size.toShort()).putInt(0x20).put(n).array()
                o.write(block(0x74, 0x8000, body))
                o.write(bytes)
            }
            o.write(block(0x7b, 0x4000, ByteArray(0)))
        }
    }

    private fun makeArchive(format: ArchiveFormat): File {
        val tiny = (1..TINY).map { "maly$it.txt" to byteArrayOf(1) }
        // One file at a time for ZIP: all of them would not fit in memory.
        val files = if (format == ArchiveFormat.ZIP) emptyList() else (1..FILES).map { "plik$it.bin" to data(it) } + tiny
        return when (format) {
            ArchiveFormat.RAR -> File(DIR, "duze.rar").also { writeRar(it, files) }
            ArchiveFormat.ZIP -> File(DIR, "duze.zip").also { f ->
                ZipOutputStream(f.outputStream().buffered()).use { z -> (1..FILES).forEach { z.putNextEntry(ZipEntry("plik$it.bin")); z.write(data(it, ZIP_SIZE)); z.closeEntry() }
                    tiny.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() }
                }
            }
            else -> {
                val src = File(DIR, "src").apply { mkdirs() }
                files.forEach { (n, b) -> File(src, n).writeBytes(b) }
                val local = TestPrep.container.localSource
                val out = File(DIR, "duze." + format.extension)
                runBlocking { ArchiveTools.create(format, local, local.list(src.path), out, null) }
                src.deleteRecursively()
                out
            }
        }
    }

    private fun waitText(t: String, ms: Long = 15_000) = rule.waitUntil(ms) { rule.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty() }

    private fun extractInBackgroundThenBack(format: ArchiveFormat) {
        val archive = makeArchive(format)
        waitText("Pamięć urządzenia")
        rule.runOnUiThread { MainActivity.debugNavigator?.push(app.pliko.ui.Screen.Browser(DIR.path, DIR.name)) }
        waitText(archive.name)
        rule.onAllNodesWithText(archive.name).onLast().performClick()
        rule.waitUntil(30_000) { rule.onAllNodesWithContentDescription("Wypakuj wszystko").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("Wypakuj wszystko").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Do folderu", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText("Wypakuj").onLast().performClick()
        val dialog = runCatching { waitText("W tle", 10_000) }.isSuccess
        assertTrue("$format: no progress dialog, ${Transfers.state.value}", dialog)
        rule.onAllNodesWithText("W tle").onLast().performClick()
        // Leave the archive screen while extraction is still running.
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        assertTrue("$format: extraction already finished before Back, test is too fast", Transfers.busy)
        rule.waitUntil(120_000) { !Transfers.busy }
        val result = Transfers.state.value?.result
        assertEquals("$format: $result", "Wypakowano", result)
        val outDir = File(DIR, archive.name.substringBefore('.'))
        for (i in 1..FILES) {
            val f = File(outDir, "plik$i.bin")
            assertTrue("$format: missing ${f.name}", f.exists())
            assertArrayEquals("$format: ${f.name}", data(i, if (format == ArchiveFormat.ZIP) ZIP_SIZE else SIZE), f.readBytes())
        }
    }

    @Test fun rarInBackgroundSurvivesBack() = extractInBackgroundThenBack(ArchiveFormat.RAR)
    @Test fun zipInBackgroundSurvivesBack() = extractInBackgroundThenBack(ArchiveFormat.ZIP)
    @Test fun sevenZInBackgroundSurvivesBack() = extractInBackgroundThenBack(ArchiveFormat.SEVEN_Z)

    @Test
    fun archiveClosesOnlyAfterLastOperation() {
        val archive = makeArchive(ArchiveFormat.RAR)
        val sources = TestPrep.container.sources
        val id = sources.newArchiveId()
        val reader = app.pliko.core.archive.Archives.open(archive)
        sources.registerArchive(app.pliko.core.archive.ArchiveFileSource(id, reader))
        sources.holdArchive(id)
        sources.closeArchive(id) // the screen goes away
        val src = sources.get(id)!!
        assertArrayEquals(data(1), src.openInput("/plik1.bin").use { it.readBytes() })
        sources.releaseArchive(id) // the operation ends
        assertEquals(null, sources.get(id))
    }
}
