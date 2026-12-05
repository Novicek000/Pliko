package app.pliko

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.data.Settings
import app.pliko.data.ThemeMode
import app.pliko.ui.intro.IntroScreen
import app.pliko.ui.intro.OnboardingScreen
import app.pliko.ui.intro.ReleaseNotesRepository
import app.pliko.ui.intro.WhatsNewScreen
import app.pliko.ui.theme.PlikoTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/** Intro animation, first setup and "What's new", rendered on their own (with screenshots). */
@RunWith(AndroidJUnit4::class)
class StartupScreensTest {
    @get:Rule
    val rule = createComposeRule()

    private val shotsDir = File("/sdcard/Download/pliko-ci")

    private fun screenshot(name: String) {
        SystemClock.sleep(300)
        val bmp: Bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        shotsDir.mkdirs()
        FileOutputStream(File(shotsDir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    @Test
    fun introAnimationFinishes() {
        var finished = false
        rule.mainClock.autoAdvance = false
        rule.setContent {
            PlikoTheme(Color(Settings.DEFAULT_ACCENT), ThemeMode.LIGHT) { IntroScreen { finished = true } }
        }
        rule.mainClock.advanceTimeBy(350)
        screenshot("46-intro-1")
        rule.mainClock.advanceTimeBy(450)
        screenshot("47-intro-2")
        rule.mainClock.advanceTimeBy(2500)
        rule.mainClock.autoAdvance = true
        rule.waitUntil(5_000) { finished }
    }

    @Test
    fun onboardingSteps() {
        var done = false
        rule.setContent {
            PlikoTheme(Color(Settings.DEFAULT_ACCENT), ThemeMode.LIGHT) { OnboardingScreen(demo = true) { done = true } }
        }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Dostęp do plików").fetchSemanticsNodes().isNotEmpty() }
        screenshot("48-onboarding-files")
        rule.onAllNodesWithText("Zezwól").onFirst().performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Powiadomienia").fetchSemanticsNodes().isNotEmpty() }
        screenshot("49-onboarding-notifications")
        rule.onAllNodesWithText("Nie teraz").onFirst().performClick()
        rule.waitUntil(5_000) { done }
    }

    @Test
    fun whatsNewAfterUpdate() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val notes = ReleaseNotesRepository.sinceLastSeen(context, "0.2.0")
        assertTrue(notes.map { it.version }.toString(), notes.size >= 2 && notes.first().version == BuildConfig.VERSION_NAME.substringBefore('-'))
        var closed = false
        rule.setContent {
            PlikoTheme(Color(Settings.DEFAULT_ACCENT), ThemeMode.DARK) { WhatsNewScreen(notes) { closed = true } }
        }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Zaczynamy").fetchSemanticsNodes().isNotEmpty() }
        SystemClock.sleep(1800)
        screenshot("50-whats-new-dark")
        // A whole release (2.0) celebrates with fireworks.
        if (app.pliko.ui.intro.isMajorRelease(notes.first().version)) {
            assertTrue(rule.onAllNodesWithTag("fireworks").fetchSemanticsNodes().isNotEmpty())
        }
        rule.onAllNodesWithText("Zaczynamy").onFirst().performClick()
        rule.waitUntil(5_000) { closed }
    }
}
