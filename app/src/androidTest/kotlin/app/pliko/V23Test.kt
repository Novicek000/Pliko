package app.pliko

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.convert.ConvertOptions
import app.pliko.convert.ConvertTarget
import app.pliko.convert.Converter
import app.pliko.convert.FFmpeg
import app.pliko.core.office.Block
import app.pliko.core.office.DocxReader
import app.pliko.core.office.PptxReader
import app.pliko.core.season.Season
import app.pliko.transfer.Transfers
import app.pliko.ui.home.SeasonState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/** Pliko 2.3: video any → any (FFmpeg), Office ↔ PDF, conflict question above progress, seasonal home. */
@RunWith(AndroidJUnit4::class)
class V23Test {
    companion object {
        val DIR = File(Environment.getExternalStorageDirectory(), "AAC_Pliko23")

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

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun fixtures() {
        DIR.deleteRecursively()
        DIR.mkdirs()
    }

    private fun asset(name: String, as_: String = name): File {
        val f = File(DIR, as_)
        InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { input -> f.outputStream().use { input.copyTo(it) } }
        return f
    }

    private fun screenshot(name: String) {
        rule.waitForIdle()
        SystemClock.sleep(400)
        val bmp: Bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        val dir = File("/sdcard/Download/pliko-ci").apply { mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun run(files: List<File>, target: ConvertTarget, options: ConvertOptions = ConvertOptions()): Converter.Result = runBlocking {
        Converter.run(context, files.map { Converter.Input(it, it.name) }, target, options, DIR, { false }) { _, _ -> }
    }

    private fun head(f: File, n: Int) = f.inputStream().use { s -> ByteArray(n).also { s.read(it) } }

    private fun tracks(f: File): List<String> {
        val ex = MediaExtractor()
        return try {
            ex.setDataSource(f.path)
            (0 until ex.trackCount).map { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME) ?: "" }
        } finally {
            ex.release()
        }
    }

    private fun pdfPages(f: File) = PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)).use { it.pageCount }

    @Test
    fun ffmpegIsPackaged() {
        assertTrue("FFmpeg missing in ${context.applicationInfo.nativeLibraryDir}", FFmpeg.available(context))
        val p = ProcessBuilder(FFmpeg.binary(context)!!.path, "-hide_banner", "-encoders").redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor()
        for (e in listOf("libvpx-vp9", "wmv2", "mpeg2video", "libtheora", "libmp3lame", "libvorbis", "gif")) assertTrue("$e in\n$out", out.contains(e))
    }

    @Test
    fun videoToEveryFormat() {
        val src = asset("sample_av.mp4", "film.m4v")
        val magic = mapOf(
            ConvertTarget.AVI to "RIFF",
            ConvertTarget.FLV to "FLV",
            ConvertTarget.OGV to "OggS",
            ConvertTarget.GIF to "GIF8",
        )
        for (t in ConvertTarget.VIDEO_TARGETS) {
            val r = run(listOf(src), t, ConvertOptions(videoHeight = if (t == ConvertTarget.GIF) 240 else 0, gifSeconds = 1))
            assertTrue("$t: ${r.failed}", r.failed.isEmpty())
            val out = r.created.single()
            assertEquals("film.${t.extension}", out.name)
            assertTrue("$t size ${out.length()}", out.length() > 1000)
            magic[t]?.let { m -> assertEquals("$t header", m, String(head(out, m.length), Charsets.ISO_8859_1)) }
            when (t) {
                ConvertTarget.MP4, ConvertTarget.MOV, ConvertTarget.MKV, ConvertTarget.GP3 -> {
                    val tr = tracks(out)
                    assertTrue("$t tracks $tr", tr.any { it == "video/avc" } && tr.any { it.startsWith("audio/") })
                }
                ConvertTarget.WEBM -> {
                    val tr = tracks(out)
                    assertTrue("webm tracks $tr", tr.any { it == "video/x-vnd.on2.vp9" } && tr.any { it == "audio/vorbis" })
                }
                ConvertTarget.WMV -> assertEquals(0x30.toByte(), head(out, 1)[0]) // ASF GUID
                ConvertTarget.MPG -> assertTrue(head(out, 4).contentEquals(byteArrayOf(0, 0, 1, 0xBA.toByte())))
                else -> {}
            }
        }
    }

    @Test
    fun videoFromFormatsAndroidCannotRead() {
        val wmv = asset("sample.wmv", "stary.wmv")
        val mp4 = run(listOf(wmv), ConvertTarget.MP4)
        assertTrue("${mp4.failed}", mp4.failed.isEmpty())
        assertTrue(tracks(mp4.created.single()).contains("video/avc"))
        val mp3 = run(listOf(wmv), ConvertTarget.MP3, ConvertOptions(bitrateKbps = 128))
        assertTrue("${mp3.failed}", mp3.failed.isEmpty())
        assertTrue(mp3.created.single().length() > 5000)
        // H.265 when the phone has an encoder for it (else the converter falls back to H.264).
        val hevc = run(listOf(asset("sample_av.mp4", "hevc.mp4")), ConvertTarget.MKV, ConvertOptions(hevc = true, videoHeight = 240))
        assertTrue("${hevc.failed}", hevc.failed.isEmpty())
    }

    @Test
    fun officeToPdfAndBack() {
        val docx = asset("sample.docx", "raport.docx")
        val pdf = run(listOf(docx), ConvertTarget.PDF).created.single()
        assertEquals("raport.pdf", pdf.name)
        assertEquals(2, pdfPages(pdf))
        val xlsx = run(listOf(asset("sample.xlsx", "tabela.xlsx")), ConvertTarget.PDF)
        assertTrue("${xlsx.failed}", xlsx.failed.isEmpty())
        assertTrue(pdfPages(xlsx.created.single()) >= 2)
        val pptx = run(listOf(asset("sample.pptx", "slajdy.pptx")), ConvertTarget.PDF)
        assertTrue("${pptx.failed}", pptx.failed.isEmpty())
        assertEquals(2, pdfPages(pptx.created.single()))

        // PDF → Word: the text comes back editable.
        val word = run(listOf(pdf), ConvertTarget.DOCX)
        assertTrue("${word.failed}", word.failed.isEmpty())
        assertEquals("raport (1).docx", word.created.single().name)
        val text = DocxReader.read(word.created.single()).filterIsInstance<Block.Para>().joinToString("\n") { it.paragraph.text }
        assertTrue(text, text.contains("Raport roczny") && text.contains("Druga strona"))
        // PDF → PowerPoint: one slide per page.
        val slides = run(listOf(pdf), ConvertTarget.PPTX)
        assertTrue("${slides.failed}", slides.failed.isEmpty())
        assertEquals(2, PptxReader.read(slides.created.single()).slides.size)
    }

    @Test
    fun conflictQuestionIsNotHiddenByProgress() {
        rule.waitUntil(15_000) { rule.onAllNodesWithText("Pamięć urządzenia").fetchSemanticsNodes().isNotEmpty() }
        rule.runOnUiThread { Transfers.update(context, "Przenoszenie…", "lab8a.docx", 0f, R.string.moving) {} }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("operation_dialog").fetchSemanticsNodes().isNotEmpty() }
        rule.runOnUiThread { Transfers.setAsking(true) }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("operation_dialog").fetchSemanticsNodes().isEmpty() }
        rule.runOnUiThread { Transfers.setAsking(false) }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("operation_dialog").fetchSemanticsNodes().isNotEmpty() }
        rule.runOnUiThread { Transfers.finish() }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("operation_dialog").fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun seasonalHomeAndTestMenu() {
        rule.waitUntil(15_000) { rule.onAllNodesWithText("Pamięć urządzenia").fetchSemanticsNodes().isNotEmpty() }
        rule.runOnUiThread { SeasonState.force(context, null) }
        val expected = app.pliko.core.season.Seasons.byDate(java.time.LocalDate.now())
        if (expected != Season.NONE) {
            rule.waitUntil(5_000) { rule.onAllNodesWithTag("season_${expected.name.lowercase()}").fetchSemanticsNodes().isNotEmpty() }
        }
        // Settings: 10 taps on the version, hold on the 11th.
        rule.runOnUiThread { MainActivity.debugNavigator?.push(app.pliko.ui.Screen.SettingsPage(app.pliko.ui.settings.SettingsSection.ABOUT)) }
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("settings_version").fetchSemanticsNodes().isNotEmpty() }
        val version = rule.onNodeWithTag("settings_version").performScrollTo()
        repeat(10) { version.performClick() }
        version.performTouchInput { longClick() }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("season_test_menu").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("season_test_menu").performScrollTo()
        rule.onAllNodesWithText("Dynie")[0].performClick()
        screenshot("50-season-test-menu")
        rule.runOnUiThread { MainActivity.debugNavigator?.pop() }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("season_pumpkins").fetchSemanticsNodes().isNotEmpty() }
        screenshot("51-home-pumpkins")
        rule.runOnUiThread { SeasonState.force(context, Season.EGGS) }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("season_eggs").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(rule.onAllNodesWithTag("santa_hat", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        screenshot("52-home-eggs")
        rule.runOnUiThread { SeasonState.force(context, Season.SNOW) }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("season_snow").fetchSemanticsNodes().isNotEmpty() }
        // The logo wears a Santa hat with the snow, and only then.
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("santa_hat", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        screenshot("53-home-snow")
        // Back to normal: the menu lasts only a day.
        context.getSharedPreferences("season", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        rule.runOnUiThread { SeasonState.refresh(context) }
        assertTrue(!SeasonState.testMenuVisible)
        // The switch in Settings turns the decorations off.
        val settings = (context.applicationContext as PlikoApplication).container.settings
        runBlocking { settings.setSeasonalThemes(false) }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("season_snow").fetchSemanticsNodes().isEmpty() && rule.onAllNodesWithTag("season_eggs").fetchSemanticsNodes().isEmpty() }
        runBlocking { settings.setSeasonalThemes(true) }
    }

    @Test
    fun convertDialogForVideo() {
        asset("sample_av.mp4", "film.mp4")
        rule.waitUntil(15_000) { rule.onAllNodesWithText("Pamięć urządzenia").fetchSemanticsNodes().isNotEmpty() }
        rule.runOnUiThread { MainActivity.debugNavigator?.push(app.pliko.ui.Screen.Browser(DIR.path, DIR.name)) }
        rule.waitUntil(20_000) { rule.onAllNodesWithText("film.mp4").fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText("film.mp4")[0].performTouchInput { longClick() }
        rule.waitUntil(10_000) { rule.onAllNodesWithText("1 wybrane").fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText("Więcej")[0].performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("menu_convert").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("menu_convert").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("convert_dialog").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(rule.onAllNodesWithTag("convert_MP4").fetchSemanticsNodes().isEmpty())
        rule.onNodeWithTag("convert_MKV").performScrollTo().performClick()
        screenshot("54-convert-video-mkv")
        rule.onNodeWithTag("convert_GIF").performScrollTo().performClick()
        screenshot("55-convert-video-gif")
        rule.onNodeWithTag("convert_confirm").performClick()
        rule.waitUntil(60_000) { File(DIR, "film.gif").exists() && File(DIR, "film.gif").length() > 0 && !Transfers.busy }
    }
}
