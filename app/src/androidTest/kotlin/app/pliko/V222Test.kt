package app.pliko

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Environment
import android.os.SystemClock
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.convert.ConvertOptions
import app.pliko.convert.ConvertTarget
import app.pliko.convert.Converter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

/** Pliko 2.2.2: file conversion, compress options (test / delete), remaining time. */
@RunWith(AndroidJUnit4::class)
class V222Test {
    companion object {
        val DIR = File(Environment.getExternalStorageDirectory(), "AAC_Pliko222")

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

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun fixtures() {
        DIR.deleteRecursively()
        DIR.mkdirs()
    }

    private fun screenshot(name: String) {
        rule.waitForIdle()
        SystemClock.sleep(400)
        val bmp: Bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        val dir = File("/sdcard/Download/pliko-ci").apply { mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun waitText(t: String, ms: Long = 15_000) = rule.waitUntil(ms) { rule.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty() }

    private fun samplePng(name: String = "obraz.png", w: Int = 320, h: Int = 200): File {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(bmp).apply {
            drawColor(Color.TRANSPARENT)
            drawRect(0f, 0f, w / 2f, h.toFloat(), Paint().apply { color = Color.RED })
            drawCircle(w * 0.75f, h / 2f, h / 3f, Paint().apply { color = Color.BLUE })
        }
        val f = File(DIR, name)
        FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return f
    }

    /** 2 s stereo 44.1 kHz sine wave. */
    private fun sampleWav(name: String = "dzwiek.wav", seconds: Int = 2): File {
        val rate = 44100
        val frames = rate * seconds
        val f = File(DIR, name)
        RandomAccessFile(f, "rw").use { raf ->
            val data = ByteArray(frames * 4)
            for (i in 0 until frames) {
                val v = (Math.sin(i * 2 * Math.PI * 440 / rate) * 12000).toInt()
                data[i * 4] = v.toByte(); data[i * 4 + 1] = (v shr 8).toByte()
                data[i * 4 + 2] = v.toByte(); data[i * 4 + 3] = (v shr 8).toByte()
            }
            val h = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            h.put("RIFF".toByteArray()); h.putInt(36 + data.size); h.put("WAVE".toByteArray())
            h.put("fmt ".toByteArray()); h.putInt(16); h.putShort(1); h.putShort(2); h.putInt(rate); h.putInt(rate * 4); h.putShort(4); h.putShort(16)
            h.put("data".toByteArray()); h.putInt(data.size)
            raf.write(h.array()); raf.write(data)
        }
        return f
    }

    private fun run(files: List<File>, target: ConvertTarget, options: ConvertOptions = ConvertOptions()): Converter.Result = runBlocking {
        Converter.run(context, files.map { Converter.Input(it, it.name) }, target, options, DIR, { false }) { _, _ -> }
    }

    private fun audioDurationMs(f: File): Long {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(f.path)
            val t = (0 until ex.trackCount).first { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
            val fmt = ex.getTrackFormat(t)
            if (fmt.containsKey(MediaFormat.KEY_DURATION) && fmt.getLong(MediaFormat.KEY_DURATION) > 0) return fmt.getLong(MediaFormat.KEY_DURATION) / 1000
            // Raw streams without a duration header: count samples.
            ex.selectTrack(t)
            var last = 0L
            while (ex.sampleTime >= 0) { last = ex.sampleTime; ex.advance() }
            return last / 1000
        } finally {
            ex.release()
        }
    }

    @Test
    fun imagesConvertToEveryFormat() {
        val png = samplePng()
        for (t in listOf(ConvertTarget.JPG, ConvertTarget.WEBP, ConvertTarget.BMP)) {
            val r = run(listOf(png), t)
            assertTrue("$t: ${r.failed}", r.failed.isEmpty())
            val out = r.created.single()
            assertEquals("obraz.${t.extension}", out.name)
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(out.path, opts)
            assertEquals("$t width", 320, opts.outWidth)
            assertEquals("$t height", 200, opts.outHeight)
        }
        // JPG has no transparency: the transparent corner becomes white, not black.
        val jpg = BitmapFactory.decodeFile(File(DIR, "obraz.jpg").path)
        val corner = jpg.getPixel(310, 5)
        assertTrue("corner=${Integer.toHexString(corner)}", Color.red(corner) > 200 && Color.green(corner) > 200)
        // JPG back to PNG does not overwrite the original.
        val back = run(listOf(File(DIR, "obraz.jpg")), ConvertTarget.PNG).created.single()
        assertEquals("obraz (1).png", back.name)
        // HEIC needs a hardware HEVC encoder; the emulator may not have one.
        val heic = run(listOf(png), ConvertTarget.HEIC)
        if (heic.failed.isEmpty()) {
            assertNotNull(BitmapFactory.decodeFile(heic.created.single().path))
        } else {
            assertTrue(heic.failed.single().second, heic.failed.single().second.contains("HEIC"))
        }
        // Several images → one PDF with a page each.
        val second = samplePng("drugi.png", 100, 300)
        val pdf = run(listOf(png, second), ConvertTarget.PDF).created.single()
        android.graphics.pdf.PdfRenderer(android.os.ParcelFileDescriptor.open(pdf, android.os.ParcelFileDescriptor.MODE_READ_ONLY)).use {
            assertEquals(2, it.pageCount)
        }
    }

    @Test
    fun audioConvertsToEveryFormat() {
        val wav = sampleWav()
        for (t in listOf(ConvertTarget.MP3, ConvertTarget.M4A, ConvertTarget.FLAC, ConvertTarget.OPUS)) {
            val r = run(listOf(wav), t, ConvertOptions(bitrateKbps = 128))
            assertTrue("$t: ${r.failed}", r.failed.isEmpty())
            val out = r.created.single()
            assertEquals("dzwiek.${t.extension}", out.name)
            assertTrue("$t size ${out.length()}", out.length() > 1000)
            val ms = audioDurationMs(out)
            assertTrue("$t duration $ms", ms in 1500..2600)
        }
        // MP3 is smaller than WAV at 128 kbit/s.
        assertTrue(File(DIR, "dzwiek.mp3").length() < wav.length() / 4)
        // And back: MP3 → WAV.
        val back = run(listOf(File(DIR, "dzwiek.mp3")), ConvertTarget.WAV).created.single()
        assertEquals("dzwiek (1).wav", back.name)
        val ms = audioDurationMs(back)
        assertTrue("wav duration $ms", ms in 1500..2600)
    }

    @Test
    fun textAndPdf() {
        val txt = File(DIR, "notatki.txt").apply { writeText((1..400).joinToString("\n") { "Linia $it zażółć gęślą jaźń" }) }
        val pdf = run(listOf(txt), ConvertTarget.PDF).created.single()
        assertEquals("notatki.pdf", pdf.name)
        val pages = android.graphics.pdf.PdfRenderer(android.os.ParcelFileDescriptor.open(pdf, android.os.ParcelFileDescriptor.MODE_READ_ONLY)).use { it.pageCount }
        assertTrue("pages=$pages", pages >= 5)
        val dir = run(listOf(pdf), ConvertTarget.PNG).created.single()
        assertTrue(dir.isDirectory)
        assertEquals(pages, dir.listFiles()!!.count { it.name.endsWith(".png") })
        assertNotNull(BitmapFactory.decodeFile(dir.listFiles()!!.sorted().first().path))
    }

    @Test
    fun videoToMp4AndSound() {
        // A short video made from a WAV is not possible, so build one: image → 2 s MP4 with Media3.
        val png = samplePng("klatka.png", 640, 360)
        val video = File(DIR, "film.mp4")
        runBlocking { VideoFixture.fromImage(context, png, video) }
        assertTrue(video.length() > 0)
        val r = run(listOf(video), ConvertTarget.MP4, ConvertOptions(videoHeight = 240))
        assertTrue("${r.failed}", r.failed.isEmpty())
        val out = r.created.single()
        val mmr = android.media.MediaMetadataRetriever()
        try {
            mmr.setDataSource(out.path)
            val h = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)!!.toInt()
            val w = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)!!.toInt()
            assertEquals(240, minOf(w, h))
        } finally {
            mmr.release()
        }
        // That video has no sound: extracting it fails cleanly and leaves no file.
        val noSound = run(listOf(video), ConvertTarget.M4A)
        assertEquals(1, noSound.failed.size)
        assertFalse(File(DIR, "film.m4a").exists())
    }

    @Test
    fun convertFromMenu() {
        samplePng()
        rule.waitUntil(15_000) { rule.onAllNodesWithText("Pamięć urządzenia").fetchSemanticsNodes().isNotEmpty() }
        rule.runOnUiThread { MainActivity.debugNavigator?.push(app.pliko.ui.Screen.Browser(DIR.path, DIR.name)) }
        waitText("obraz.png", 20_000)
        rule.onAllNodesWithText("obraz.png").onFirst().performTouchInput { longClick() }
        waitText("1 wybrane")
        rule.onAllNodesWithText("Więcej").onFirst().performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("menu_convert").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("menu_convert").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("convert_dialog").fetchSemanticsNodes().isNotEmpty() }
        // PNG is not offered for a PNG file.
        assertTrue(rule.onAllNodesWithTag("convert_PNG").fetchSemanticsNodes().isEmpty())
        rule.onNodeWithTag("convert_JPG").performClick()
        screenshot("40-convert-dialog")
        rule.onNodeWithTag("convert_confirm").performClick()
        rule.waitUntil(20_000) { File(DIR, "obraz.jpg").exists() && File(DIR, "obraz.jpg").length() > 0 }
        waitText("obraz.jpg", 20_000)
    }

    @Test
    fun compressWithTestAndDelete() {
        File(DIR, "a.txt").writeText("aaa")
        File(DIR, "b.txt").writeText("bbbb")
        rule.waitUntil(15_000) { rule.onAllNodesWithText("Pamięć urządzenia").fetchSemanticsNodes().isNotEmpty() }
        rule.runOnUiThread { MainActivity.debugNavigator?.push(app.pliko.ui.Screen.Browser(DIR.path, DIR.name)) }
        waitText("a.txt", 20_000)
        rule.onAllNodesWithText("a.txt").onFirst().performTouchInput { longClick() }
        waitText("1 wybrane")
        rule.onAllNodesWithText("b.txt").onFirst().performClick()
        waitText("2 wybrane")
        rule.onAllNodesWithText("Więcej").onFirst().performClick()
        waitText("Kompresuj")
        rule.onAllNodesWithText("Kompresuj").onFirst().performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("compress_test").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("compress_test").performScrollTo().performClick()
        rule.onNodeWithTag("compress_delete").performScrollTo().performClick()
        screenshot("41-compress-options")
        rule.onNodeWithTag("compress_confirm").performClick()
        rule.waitUntil(20_000) { DIR.listFiles()!!.any { it.name.endsWith(".zip") } && !File(DIR, "a.txt").exists() && !File(DIR, "b.txt").exists() }
        val zip = DIR.listFiles()!!.single { it.name.endsWith(".zip") }
        java.util.zip.ZipFile(zip).use { z -> assertEquals(setOf("a.txt", "b.txt"), z.entries().toList().map { it.name }.toSet()) }
    }

    @Test
    fun remainingTimeText() {
        val context = rule.activity
        assertEquals("Zostało 2 min 10 s", app.pliko.util.Format.remaining(context, 125_000))
        assertEquals("Zostało 15 s", app.pliko.util.Format.remaining(context, 11_000))
        assertEquals("Zostało 1 godz. 5 min", app.pliko.util.Format.remaining(context, 65 * 60_000L))
        assertEquals(null, app.pliko.util.Format.remaining(context, null))
    }
}

/** Makes a 2 s silent MP4 from a picture with Media3, as a conversion source. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object VideoFixture {
    suspend fun fromImage(context: android.content.Context, image: File, out: File) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
        kotlinx.coroutines.suspendCancellableCoroutine<Unit> { cont ->
            val item = androidx.media3.common.MediaItem.Builder().setUri(android.net.Uri.fromFile(image)).setImageDurationMs(2000).build()
            val edited = androidx.media3.transformer.EditedMediaItem.Builder(item).setFrameRate(30).build()
            androidx.media3.transformer.Transformer.Builder(context)
                .setVideoMimeType(androidx.media3.common.MimeTypes.VIDEO_H264)
                .addListener(object : androidx.media3.transformer.Transformer.Listener {
                    override fun onCompleted(composition: androidx.media3.transformer.Composition, exportResult: androidx.media3.transformer.ExportResult) {
                        cont.resumeWith(Result.success(Unit))
                    }
                    override fun onError(composition: androidx.media3.transformer.Composition, exportResult: androidx.media3.transformer.ExportResult, exportException: androidx.media3.transformer.ExportException) {
                        cont.resumeWith(Result.failure(exportException))
                    }
                })
                .build()
                .start(edited, out.path)
        }
    }
}
