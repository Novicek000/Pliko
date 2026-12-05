package app.pliko

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.data.GithubAsset
import app.pliko.data.GithubRelease
import app.pliko.data.UpdateResult
import app.pliko.ui.theme.PlikoTheme
import app.pliko.data.ThemeMode
import app.pliko.ui.update.UpdateDialog
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/** The "update available" screen shows notes of every newer release and closes with "Później". */
@RunWith(AndroidJUnit4::class)
class UpdateScreenTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun showsNotesAndCloses() {
        val newest = GithubRelease(
            tag = "v9.1.0", body = "Opis.\n\n**Nowe**\n- Pierwsza zmiana testowa",
            assets = listOf(GithubAsset("Pliko-9.1.0.apk", "https://example.invalid/a.apk", 12_345_678)),
        )
        val older = GithubRelease(tag = "v9.0.0", body = "- Druga zmiana testowa")
        var closed = false
        rule.setContent {
            PlikoTheme(Color(0xFF2F7BF6), ThemeMode.LIGHT) {
                UpdateDialog(UpdateResult.Available(newest, listOf(newest, older))) { closed = true }
            }
        }
        rule.onNodeWithTag("update_screen").assertIsDisplayed()
        rule.onNodeWithText("Dostępna aktualizacja").assertIsDisplayed()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Pierwsza zmiana testowa").fetchSemanticsNodes().isNotEmpty() }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Druga zmiana testowa").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("9.1.0").assertIsDisplayed()
        rule.onNodeWithText("Pobierz i zainstaluj").assertIsDisplayed()
        SystemClock.sleep(1500)
        rule.waitForIdle()
        InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?.let { bmp ->
            val dir = File("/sdcard/Download/pliko-ci").apply { mkdirs() }
            FileOutputStream(File(dir, "update_screen.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
        }
        rule.onNodeWithText("Później").performClick()
        rule.waitForIdle()
        assertTrue(closed)
    }

    @Test
    fun cometProgressAnimates() {
        var p by androidx.compose.runtime.mutableStateOf(0.2f)
        rule.setContent {
            PlikoTheme(Color(0xFF2F7BF6), ThemeMode.DARK) {
                androidx.compose.foundation.layout.Box(
                    androidx.compose.ui.Modifier.fillMaxSize().background(app.pliko.ui.theme.Pliko.colors.background),
                    contentAlignment = androidx.compose.ui.Alignment.Center,
                ) {
                    app.pliko.ui.update.CometProgress(
                        p, Color(0xFF2F7BF6), Color(0xFF2F7BF6).copy(alpha = 0.14f),
                        androidx.compose.ui.Modifier.fillMaxWidth().padding(24.dp).height(26.dp).testTag("comet"),
                    )
                }
            }
        }
        rule.onNodeWithTag("comet").assertIsDisplayed()
        p = 0.64f
        SystemClock.sleep(1200)
        rule.waitForIdle()
        InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?.let { bmp ->
            val dir = File("/sdcard/Download/pliko-ci").apply { mkdirs() }
            FileOutputStream(File(dir, "update_comet.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
        }
    }
}
