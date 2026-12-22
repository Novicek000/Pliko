package app.pliko

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.data.Category
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/** "Usuń filmy": tap plays the video, swipe left marks it, review moves it to the trash. */
@RunWith(AndroidJUnit4::class)
class VideoCleanerTest {
    companion object {
        @JvmStatic
        @BeforeClass
        fun prepare() = TestPrep.skipStartup()
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File("/sdcard/Movies/PlikoSwipe")
    private val videos = (0..1).map { File(dir, "swipe_video_$it.mp4") }
    private val shotsDir = File("/sdcard/Download/pliko-ci")

    @Before
    fun createVideos() {
        dir.deleteRecursively()
        dir.mkdirs()
        val future = System.currentTimeMillis() + 24 * 3600 * 1000L
        videos.forEachIndexed { i, f ->
            InstrumentationRegistry.getInstrumentation().context.assets.open("sample.mp4").use { input ->
                FileOutputStream(f).use { input.copyTo(it) }
            }
            f.setLastModified(future - i * 60_000L)
        }
        android.media.MediaScannerConnection.scanFile(context, videos.map { it.absolutePath }.toTypedArray(), null, null)
        val end = SystemClock.uptimeMillis() + 30_000
        while (SystemClock.uptimeMillis() < end) {
            val first = runBlocking { TestPrep.container.media.files(Category.VIDEOS) }.take(2).map { it.name }
            if (first == videos.map { it.name }) return
            SystemClock.sleep(500)
        }
        error("videos not indexed")
    }

    @After
    fun cleanup() {
        dir.deleteRecursively()
        android.media.MediaScannerConnection.scanFile(context, videos.map { it.absolutePath }.toTypedArray(), null, null)
        runCatching { TestPrep.container.trash.empty() }
    }

    private fun screenshot(name: String) {
        rule.waitForIdle()
        SystemClock.sleep(500)
        val bmp: Bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        shotsDir.mkdirs()
        FileOutputStream(File(shotsDir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun waitText(text: String, timeout: Long = 15_000, substring: Boolean = false) {
        try {
            rule.waitUntil(timeout) { rule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: Throwable) {
            screenshot("fail-" + text.filter { it.isLetterOrDigit() }.take(30))
            val visible = runCatching {
                rule.onAllNodes(SemanticsMatcher("has text") { it.config.contains(SemanticsProperties.Text) })
                    .fetchSemanticsNodes().joinToString(" | ") { n -> n.config.getOrElseNullable(SemanticsProperties.Text) { null }?.joinToString().orEmpty() }
            }.getOrDefault("")
            throw AssertionError("Text '$text' not found. Visible: $visible".take(3000), e)
        }
    }

    @Test
    fun playSwipeAndTrash() {
        waitText("Filmy")
        rule.onAllNodesWithText("Filmy").onFirst().performClick()
        waitText("Usuń filmy")
        rule.onAllNodesWithText("Usuń filmy").onFirst().performClick()
        waitText("1 z ", substring = true)
        screenshot("57-video-swipe")
        rule.onAllNodesWithTag("swipe_card").onFirst().performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("video_player").fetchSemanticsNodes().isNotEmpty() }
        SystemClock.sleep(1500)
        screenshot("58-video-play")
        rule.onAllNodesWithContentDescription("Zamknij").onFirst().performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("media_viewer").fetchSemanticsNodes().isEmpty() }
        // 1st: delete by swipe, 2nd: keep by button -> review opens by itself.
        rule.onAllNodesWithTag("swipe_card").onFirst().performTouchInput { swipeLeft(startX = centerX, endX = left - 400f, durationMillis = 300) }
        waitText("2 z ", substring = true)
        rule.onAllNodesWithContentDescription("ZOSTAW").onFirst().performClick()
        waitText("Do usunięcia")
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("review_item").fetchSemanticsNodes().size == 1 }
        rule.onAllNodesWithText("Przenieś do kosza", substring = true).onFirst().performClick()
        // exists() alone can be false for a moment while Android is still renaming the file: wait until it is in the trash.
        rule.waitUntil(15_000) { TestPrep.container.trash.items.value.any { it.name == videos[0].name } }
        assertFalse(videos[0].exists())
        assertTrue(videos[1].exists())
    }
}
