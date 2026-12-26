package app.pliko

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.data.GithubAsset
import app.pliko.data.GithubRelease
import app.pliko.ui.Screen
import app.pliko.ui.tv.Tv
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Pliko 2.6: one APK for phones and TVs, the TV interface switch in Settings. */
@RunWith(AndroidJUnit4::class)
class V26Test {
    companion object {
        @JvmStatic
        @BeforeClass
        fun prepare() {
            TestPrep.skipStartup()
        }
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private fun s(id: Int) = rule.activity.getString(id)

    @After
    fun restore() {
        runBlocking { TestPrep.container.settings.setTvInterface(null) }
    }

    @Test
    fun updateTakesTheCommonApk() {
        val rel = GithubRelease(
            tag = "v2.6.0",
            assets = listOf(GithubAsset("Pliko-2.6.0.apk", "a"), GithubAsset("Pliko-TV-2.6.0.apk", "b")),
        )
        assertEquals("Pliko-2.6.0.apk", rel.apk?.name)
        // The old TV app (2.5.x) still finds its file.
        assertEquals("Pliko-TV-2.6.0.apk", rel.apkFor(true)?.name)
    }

    @Test
    fun tvSwitchInSettings() {
        // The phone emulator is not a TV.
        assertFalse(Tv.detected(InstrumentationRegistry.getInstrumentation().targetContext))
        rule.waitUntil(20_000) { rule.onAllNodesWithText(s(R.string.device_storage)).fetchSemanticsNodes().isNotEmpty() }
        rule.runOnUiThread { MainActivity.debugNavigator?.push(Screen.SettingsPage(app.pliko.ui.settings.SettingsSection.APPEARANCE)) }
        rule.waitUntil(10_000) { rule.onAllNodesWithText(s(R.string.tv_interface)).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("settings_tv", useUnmergedTree = true).performScrollTo()
        rule.waitUntil(5_000) { rule.onAllNodesWithText(s(R.string.tv_interface_auto_off)).fetchSemanticsNodes().isNotEmpty() }
        TestPrep.screenshot("v26-01-tv-switch-off")
        rule.onNodeWithTag("settings_tv", useUnmergedTree = true).performClick()
        rule.waitUntil(5_000) { runBlocking { TestPrep.container.settings.flow.first() }.tvInterface == true }
        rule.waitUntil(5_000) { rule.onAllNodesWithText(s(R.string.tv_interface_manual_on)).fetchSemanticsNodes().isNotEmpty() }
        TestPrep.screenshot("v26-02-tv-switch-on")
        // Off again = back to automatic (this is not a TV). Turning the TV interface on put the focus on the
        // first setting, which scrolled the screen up: scroll back to the row first.
        Thread.sleep(800)
        rule.onNodeWithTag("settings_tv", useUnmergedTree = true).performScrollTo().performClick()
        rule.waitUntil(5_000) { runBlocking { TestPrep.container.settings.flow.first() }.tvInterface == null }
        rule.runOnUiThread { MainActivity.debugNavigator?.popToHome() }
    }
}
