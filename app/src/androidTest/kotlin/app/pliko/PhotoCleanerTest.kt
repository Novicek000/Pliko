package app.pliko

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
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

/** "Usuń zdjęcia": swipe left = delete, right = keep, review, move to trash. */
@RunWith(AndroidJUnit4::class)
class PhotoCleanerTest {
    companion object {
        @JvmStatic
        @BeforeClass
        fun prepare() = TestPrep.skipStartup()
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File("/sdcard/Pictures/PlikoSwipe")
    private val photos = (0..2).map { File(dir, "swipe_$it.png") }
    private val shotsDir = File("/sdcard/Download/pliko-ci")

    @Before
    fun createPhotos() {
        dir.deleteRecursively()
        dir.mkdirs()
        val colors = listOf(Color.RED, Color.GREEN, Color.BLUE)
        val future = System.currentTimeMillis() + 24 * 3600 * 1000L
        photos.forEachIndexed { i, f ->
            val bmp = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888)
            Canvas(bmp).apply {
                drawColor(colors[i])
                drawText("Zdjęcie $i", 80f, 400f, Paint().apply { color = Color.WHITE; textSize = 90f })
            }
            FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
            f.setLastModified(future - i * 60_000L) // swipe_0 is the newest, so it comes first
        }
        android.media.MediaScannerConnection.scanFile(context, photos.map { it.absolutePath }.toTypedArray(), null, null)
        val end = SystemClock.uptimeMillis() + 30_000
        while (SystemClock.uptimeMillis() < end) {
            val first = runBlocking { TestPrep.container.media.files(Category.PHOTOS) }.take(3).map { it.name }
            if (first == photos.map { it.name }) return
            SystemClock.sleep(500)
        }
        error("photos not indexed")
    }

    @After
    fun cleanup() {
        dir.deleteRecursively()
        android.media.MediaScannerConnection.scanFile(context, photos.map { it.absolutePath }.toTypedArray(), null, null)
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
    fun swipeReviewAndTrash() {
        waitText("Zdjęcia")
        rule.onAllNodesWithText("Zdjęcia").onFirst().performClick()
        waitText("Usuń zdjęcia")
        rule.onAllNodesWithText("Usuń zdjęcia").onFirst().performClick()
        waitText("1 z ", substring = true)
        screenshot("55-photo-swipe")
        // Tap shows the whole photo; closing returns to the same card.
        rule.onAllNodesWithTag("swipe_card").onFirst().performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("media_viewer").fetchSemanticsNodes().isNotEmpty() }
        screenshot("55b-photo-full")
        rule.onAllNodesWithContentDescription("Zamknij").onFirst().performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("media_viewer").fetchSemanticsNodes().isEmpty() }
        waitText("1 z ", substring = true)
        // 1st photo: swipe left = delete.
        rule.onAllNodesWithTag("swipe_card").onFirst().performTouchInput { swipeLeft(startX = centerX, endX = left - 400f, durationMillis = 300) }
        waitText("2 z ", substring = true)
        // 2nd: keep (button), 3rd: delete (button).
        rule.onAllNodesWithContentDescription("ZOSTAW").onFirst().performClick()
        waitText("3 z ", substring = true)
        rule.onAllNodesWithContentDescription("USUŃ").onFirst().performClick()
        waitText("do usunięcia: 2", substring = true)
        rule.onAllNodesWithText("Zakończ").onFirst().performClick()
        waitText("Do usunięcia")
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("review_item").fetchSemanticsNodes().size == 2 }
        // Keep the first one after all.
        rule.onAllNodesWithTag("review_item").onFirst().performClick()
        waitText("Przenieś do kosza (1", substring = true)
        screenshot("56-photo-review")
        rule.onAllNodesWithText("Przenieś do kosza", substring = true).onFirst().performClick()
        // The file is gone a moment before the trash lists it: wait for the entry.
        rule.waitUntil(15_000) { TestPrep.container.trash.items.value.any { it.name == "swipe_2.png" } }
        assertTrue(photos[0].exists())
        assertTrue(photos[1].exists())
        assertFalse(photos[2].exists())
    }
}
