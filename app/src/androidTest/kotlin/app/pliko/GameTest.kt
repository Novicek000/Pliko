package app.pliko

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/** Home logo: 20 taps open the hidden game, which starts, moves and shoots. */
@RunWith(AndroidJUnit4::class)
class GameTest {
    companion object {
        @JvmStatic
        @BeforeClass
        fun prepare() = TestPrep.skipStartup()
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private fun screenshot(name: String) {
        rule.waitForIdle()
        SystemClock.sleep(400)
        val bmp: Bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        val dir = File("/sdcard/Download/pliko-ci").apply { mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    @Test
    fun logoTapsOpenGame() {
        rule.waitUntil(15_000) { rule.onAllNodesWithTag("home_logo").fetchSemanticsNodes().isNotEmpty() }
        SystemClock.sleep(1500)
        screenshot("70-home-logo")
        repeat(14) { rule.onNodeWithTag("home_logo").performClick(); SystemClock.sleep(60) }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("logo_hint").fetchSemanticsNodes().isNotEmpty() }
        screenshot("71-logo-hint")
        repeat(6) { rule.onNodeWithTag("home_logo").performClick(); SystemClock.sleep(60) }
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("game_screen").fetchSemanticsNodes().isNotEmpty() }
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Plikowa inwazja").fetchSemanticsNodes().isNotEmpty() }
        screenshot("72-game-start")
        rule.onNodeWithTag("game_button").performClick()
        // Hold and sweep the finger: the ship follows and fires.
        rule.onNodeWithTag("game_screen").performTouchInput {
            down(Offset(width * 0.3f, height * 0.85f))
            repeat(40) { i -> moveTo(Offset(width * (0.3f + 0.4f * ((i % 20) / 20f)), height * 0.85f)); advanceEventTime(80) }
        }
        SystemClock.sleep(1500)
        screenshot("73-game-play")
        rule.onNodeWithTag("game_screen").performTouchInput { up() }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Wynik", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText("Wynik", substring = true).onFirst()
    }

    @Test
    fun bossLevel() {
        app.pliko.ui.game.GameDebug.startLevel = 10
        try {
            rule.waitUntil(15_000) { rule.onAllNodesWithTag("home_logo").fetchSemanticsNodes().isNotEmpty() }
            repeat(20) { rule.onNodeWithTag("home_logo").performClick(); SystemClock.sleep(60) }
            rule.waitUntil(10_000) { rule.onAllNodesWithTag("game_screen").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithTag("game_button").performClick()
            SystemClock.sleep(2500)
            screenshot("74-game-boss")
            rule.waitUntil(5_000) { rule.onAllNodesWithText("Poziom 10", substring = true).fetchSemanticsNodes().isNotEmpty() }
        } finally {
            app.pliko.ui.game.GameDebug.startLevel = 1
        }
    }
}
