package app.pliko

import android.app.NotificationManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Environment
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.convert.FFmpeg
import app.pliko.media.MediaOpener
import app.pliko.media.MediaRef
import app.pliko.media.MusicPlayer
import app.pliko.media.ViewerRequest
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
import java.io.FileOutputStream
import java.io.RandomAccessFile

/** Pliko 2.4: built-in photo viewer, video player and music player (also streamed and converted by FFmpeg). */
@RunWith(AndroidJUnit4::class)
class V24Test {
    companion object {
        val DIR = File(Environment.getExternalStorageDirectory(), "AAF_Pliko24")
        private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

        @JvmStatic
        @BeforeClass
        fun prepare() {
            TestPrep.shell("appops set ${context.packageName} MANAGE_EXTERNAL_STORAGE allow")
            TestPrep.shell("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
            TestPrep.skipStartup()
            DIR.deleteRecursively()
            DIR.mkdirs()
            // Keep these files out of the media library (the photo/video cleaner tests count videos).
            File(DIR, ".nomedia").writeText("")
            listOf(0f, 140f, 220f).forEachIndexed { i, h ->
                val bmp = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
                val c = Canvas(bmp)
                c.drawColor(android.graphics.Color.HSVToColor(floatArrayOf(h, 0.5f, 0.95f)))
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.HSVToColor(floatArrayOf((h + 60) % 360, 0.85f, 0.75f)) }
                c.drawCircle(220f + i * 90, 240f, 150f, p)
                FileOutputStream(File(DIR, "zdjecie_${i + 1}.jpg")).use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            }
            tga(File(DIR, "grafika.tga"))
            wav(File(DIR, "utwor_1 - bardzo długi tytuł piosenki do przewijania.wav"), 40, 440.0)
            wav(File(DIR, "utwor_2.wav"), 30, 660.0)
            asset("sample_av.mp4", "film.mp4")
            asset("sample.wmv", "stary_film.wmv")
            java.util.zip.ZipOutputStream(File(DIR, "paczka.zip").outputStream()).use { z ->
                z.putNextEntry(java.util.zip.ZipEntry("w_srodku.txt")); z.write("Pliko 2.4".toByteArray()); z.closeEntry()
            }
        }

        @JvmStatic
        @org.junit.AfterClass
        fun cleanUp() {
            DIR.deleteRecursively()
        }

        private fun asset(name: String, as_: String): File {
            val f = File(DIR, as_)
            InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { input -> f.outputStream().use { input.copyTo(it) } }
            return f
        }

        private fun wav(f: File, seconds: Int, hz: Double) {
            val rate = 44100
            val frames = rate * seconds
            RandomAccessFile(f, "rw").use { raf ->
                val data = ByteArray(frames * 4)
                for (i in 0 until frames) {
                    val v = (Math.sin(i * 2 * Math.PI * hz / rate) * 9000).toInt()
                    data[i * 4] = v.toByte(); data[i * 4 + 1] = (v shr 8).toByte()
                    data[i * 4 + 2] = v.toByte(); data[i * 4 + 3] = (v shr 8).toByte()
                }
                val h = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                h.put("RIFF".toByteArray()); h.putInt(36 + data.size); h.put("WAVE".toByteArray())
                h.put("fmt ".toByteArray()); h.putInt(16); h.putShort(1); h.putShort(2); h.putInt(rate); h.putInt(rate * 4); h.putShort(4); h.putShort(16)
                h.put("data".toByteArray()); h.putInt(data.size)
                raf.write(h.array()); raf.write(data)
            }
        }

        /** Uncompressed 24-bit TGA (Android cannot decode TGA: FFmpeg converts it for the viewer). */
        private fun tga(f: File) {
            val w = 200; val h = 120
            val header = ByteArray(18)
            header[2] = 2
            header[12] = (w and 0xff).toByte(); header[13] = (w shr 8).toByte()
            header[14] = (h and 0xff).toByte(); header[15] = (h shr 8).toByte()
            header[16] = 24
            val px = ByteArray(w * h * 3)
            for (y in 0 until h) for (x in 0 until w) {
                val o = (y * w + x) * 3
                px[o] = (x * 255 / w).toByte(); px[o + 1] = (y * 255 / h).toByte(); px[o + 2] = 0x80.toByte()
            }
            f.writeBytes(header + px)
        }
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private fun textOf(tag: String): String? =
        rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
            ?.config?.getOrElseNullable(SemanticsProperties.Text) { null }?.joinToString { it.text }

    private fun exists(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun waitTag(tag: String, ms: Long = 15_000, shot: String) {
        try {
            rule.waitUntil(ms) { exists(tag) }
        } catch (e: Throwable) {
            TestPrep.screenshot("24-fail-$shot")
            throw e
        }
    }

    /** Waits until the time shown under [tag] is past 0:00 (the player really plays). */
    private fun waitPlaying(tag: String, shot: String, ms: Long = 30_000) {
        try {
            rule.waitUntil(ms) { textOf(tag)?.let { it != "0:00" && it.isNotEmpty() } == true }
        } catch (e: Throwable) {
            TestPrep.screenshot("24-fail-$shot")
            throw AssertionError("$shot: still ${textOf(tag)}", e)
        }
    }

    private var sortBefore: app.pliko.core.fs.SortOrder? = null

    /** Reads the player on the main thread (ExoPlayer refuses other threads). */
    private fun <T> onMain(block: () -> T): T {
        var result: T? = null
        rule.runOnUiThread { result = block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    @Before
    fun open() {
        runBlocking {
            val s = TestPrep.container.settings
            sortBefore = s.flow.first().sort
            s.setBuiltInImages(true); s.setBuiltInVideo(true); s.setBuiltInAudio(true)
            s.setSort(app.pliko.core.fs.SortOrder(app.pliko.core.fs.SortField.NAME, ascending = true))
            s.setViewMode(app.pliko.data.ViewMode.LIST)
        }
        rule.waitUntil(15_000) { rule.onAllNodesWithText("Pamięć urządzenia").fetchSemanticsNodes().isNotEmpty() }
        rule.runOnUiThread { MainActivity.debugNavigator?.push(app.pliko.ui.Screen.Browser(DIR.path, DIR.name)) }
        try {
            rule.waitUntil(20_000) { rule.onAllNodesWithText("zdjecie_1.jpg").fetchSemanticsNodes().isNotEmpty() }
        } catch (e: Throwable) {
            TestPrep.screenshot("24-fail-open")
            throw e
        }
    }

    @After
    fun close() {
        rule.runOnUiThread {
            MediaOpener.closeViewer()
            MusicPlayer.close(context)
        }
        runBlocking {
            TestPrep.container.settings.setViewMode(app.pliko.data.ViewMode.LIST)
            sortBefore?.let { TestPrep.container.settings.setSort(it) }
        }
    }

    @Test
    fun photoViewerSwipesThroughFolder() {
        rule.onAllNodesWithText("zdjecie_1.jpg")[0].performClick()
        waitTag("image_viewer", shot = "image")
        // grafika.tga is a photo too and comes first by name.
        rule.waitUntil(5_000) { textOf("viewer_counter") == "2 / 4" }
        waitTag("viewer_image_ready", 10_000, shot = "photo-not-shown")
        SystemClock.sleep(800)
        TestPrep.screenshot("24-01-photo")
        rule.onNodeWithTag("image_viewer").performTouchInput { swipeLeft() }
        rule.waitUntil(5_000) { textOf("viewer_counter") == "3 / 4" }
        assertEquals("zdjecie_2.jpg", textOf("viewer_title"))
        rule.onNodeWithTag("viewer_close").performClick()
        rule.waitUntil(5_000) { !exists("image_viewer") }
    }

    @Test
    fun tgaShownThroughFfmpeg() {
        if (!FFmpeg.available(context)) return
        rule.runOnUiThread { MediaOpener.show(ViewerRequest.Images(listOf(MediaRef.local(File(DIR, "grafika.tga"))), 0)) }
        waitTag("image_viewer", shot = "tga")
        val converted = File(context.cacheDir, "viewer").walkTopDown().filter { it.name == "image.bmp" }
        rule.waitUntil(20_000) { converted.any { it.length() > 1000 } }
        rule.waitForIdle()
        assertFalse("TGA failed", exists("image_failed"))
        waitTag("viewer_image_ready", 10_000, shot = "tga-not-shown")
        TestPrep.screenshot("24-02-tga")
    }

    @Test
    fun videoPlaysWithControls() {
        rule.onAllNodesWithText("film.mp4")[0].performClick()
        waitTag("video_player", shot = "video")
        waitPlaying("video_position", "video-play")
        assertFalse(exists("video_error"))
        // Pause so the controls stay on screen for the screenshot.
        rule.onNodeWithTag("video_play").performClick()
        SystemClock.sleep(600)
        TestPrep.screenshot("24-03-video")
        rule.onNodeWithTag("viewer_close").performClick()
        rule.waitUntil(5_000) { !exists("video_player") }
    }

    @Test
    fun wmvVideoConvertedWhilePlaying() {
        if (!FFmpeg.available(context)) return
        rule.onAllNodesWithText("stary_film.wmv")[0].performClick()
        waitTag("video_player", shot = "wmv")
        waitPlaying("video_position", "wmv-play", 45_000)
        assertFalse(exists("video_error"))
        TestPrep.screenshot("24-04-wmv")
    }

    @Test
    fun musicCardBackgroundBarAndQueue() {
        rule.onAllNodesWithText("utwor_1 - bardzo długi tytuł piosenki do przewijania.wav")[0].performClick()
        waitTag("music_card", shot = "music")
        waitPlaying("music_position", "music-play")
        assertTrue(textOf("music_title")!!.startsWith("utwor_1"))
        SystemClock.sleep(1500)
        TestPrep.screenshot("24-05-music")

        // Media notification while playing.
        val nm = context.getSystemService(NotificationManager::class.java)
        rule.waitUntil(10_000) { nm.activeNotifications.any { it.notification.extras.getString("android.template")?.contains("MediaStyle") == true } }

        // "W tle": a small bar, the music keeps playing.
        rule.onNodeWithTag("music_background").performClick()
        waitTag("music_bar", shot = "music-bar")
        rule.waitUntil(5_000) { !exists("music_card") }
        SystemClock.sleep(800)
        TestPrep.screenshot("24-06-music-bar")
        assertTrue(onMain { MusicPlayer.current()!!.exo.playWhenReady })

        // Back to the card, next song of the folder.
        rule.onNodeWithTag("music_bar").performClick()
        waitTag("music_card", shot = "music-again")
        rule.onNodeWithTag("music_next").performClick()
        rule.waitUntil(10_000) { textOf("music_title")?.startsWith("utwor_2") == true }

        rule.onNodeWithTag("music_close").performClick()
        rule.waitUntil(5_000) { !exists("music_card") && !exists("music_bar") }
        assertFalse(MusicPlayer.active.value)
    }

    @Test
    fun musicStreamedThroughLocalServer() {
        // No local path: played over Pliko's 127.0.0.1 stream server, like a file on SMB or in the cloud.
        val f = File(DIR, "utwor_2.wav")
        rule.runOnUiThread { MusicPlayer.play(context, listOf(MediaRef(f.name, "local", f.path, f.length(), localPath = null)), 0) }
        waitTag("music_card", shot = "stream")
        waitPlaying("music_position", "stream-play")
        assertTrue(onMain { MusicPlayer.current()!!.exo.bufferedPosition } > 0)
    }

    @Test
    fun wmaMusicConvertedWhilePlaying() {
        if (!FFmpeg.available(context)) return
        val wma = File(DIR, "piosenka.wma")
        runBlocking {
            FFmpeg.run(context, listOf("-i", FFmpeg.path(File(DIR, "utwor_2.wav")), "-t", "20", "-c:a", "wmav2", "-b:a", "128k", FFmpeg.path(wma)))
        }
        assertTrue(wma.length() > 10_000)
        rule.runOnUiThread { MusicPlayer.play(context, listOf(MediaRef(wma.name, "local", wma.path, wma.length(), localPath = null)), 0) }
        waitTag("music_card", shot = "wma")
        waitPlaying("music_position", "wma-play", 45_000)
        assertTrue(onMain { MusicPlayer.current()!!.isConverting })
        assertFalse(exists("music_error"))
    }

    @Test
    fun archiveOpensInsideSplitPane() {
        rule.onAllNodesWithContentDescription("Więcej")[0].performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Podziel widok").fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText("Podziel widok")[0].performClick()
        rule.waitUntil(10_000) { exists("split_divider") }
        rule.onAllNodesWithText("paczka.zip")[0].performClick()
        try {
            rule.waitUntil(15_000) { rule.onAllNodesWithText("w_srodku.txt").fetchSemanticsNodes().isNotEmpty() }
        } catch (e: Throwable) {
            TestPrep.screenshot("24-fail-zip-split")
            throw e
        }
        // The archive is inside the upper pane: the split bar and the other pane stay.
        assertEquals(1, rule.onAllNodesWithTag("pane_screen").fetchSemanticsNodes().size)
        assertTrue(exists("split_divider"))
        TestPrep.screenshot("24-08-zip-in-split")
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("pane_screen").fetchSemanticsNodes().isEmpty() }
        assertTrue(exists("split_divider"))
    }

    @Test
    fun settingsChooseExternalApp() {
        rule.runOnUiThread { MainActivity.debugNavigator?.push(app.pliko.ui.Screen.SettingsPage(app.pliko.ui.settings.SettingsSection.PLAYERS)) }
        rule.waitUntil(10_000) { exists("player_choice_video") }
        rule.onNodeWithTag("player_choice_video", useUnmergedTree = true).performScrollTo()
        SystemClock.sleep(500)
        TestPrep.screenshot("24-07-settings")
        rule.onNodeWithTag("player_choice_video_external", useUnmergedTree = true).performClick()
        rule.waitUntil(5_000) { runBlocking { !TestPrep.container.settings.flow.first().builtInVideo } }
        rule.waitUntil(5_000) { !MediaOpener.builtIn(context, app.pliko.media.MediaKind.VIDEO) }
        assertTrue(MediaOpener.builtIn(context, app.pliko.media.MediaKind.IMAGE))
        rule.onNodeWithTag("player_choice_video_builtin", useUnmergedTree = true).performClick()
        rule.waitUntil(5_000) { runBlocking { TestPrep.container.settings.flow.first().builtInVideo } }
    }
}
