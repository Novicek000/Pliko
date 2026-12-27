package app.pliko

import android.content.res.Configuration
import android.os.SystemClock
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.i18n.AppLanguage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

/** 2.2: UI languages, the picker in Settings, "System default" following the phone (English on CI). */
@RunWith(AndroidJUnit4::class)
class LanguageTest {
    companion object {
        @JvmStatic
        @BeforeClass
        fun prepare() {
            TestPrep.skipStartup()
        }
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun localized(tag: String) = ctx.createConfigurationContext(
        Configuration(ctx.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) },
    )

    private fun waitText(t: String, ms: Long = 15_000) =
        rule.waitUntil(ms) { rule.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty() }

    @After
    fun backToPolish() {
        rule.runOnUiThread { AppLanguage.set(ctx, "pl") }
        SystemClock.sleep(500)
    }

    @Test
    fun everyLanguageHasItsTexts() {
        val english = localized("en").getString(R.string.settings)
        assertEquals("Settings", english)
        for ((tag, _) in AppLanguage.SUPPORTED) {
            val c = localized(tag)
            val settings = c.getString(R.string.settings)
            if (tag != "en") assertNotEquals("No translation for $tag", english, settings)
            // Plurals and placeholders must format in every language.
            for (n in listOf(0, 1, 2, 3, 5, 11, 22, 101)) {
                c.resources.getQuantityString(R.plurals.items_count, n, n)
                c.resources.getQuantityString(R.plurals.days_after, n, n)
            }
            c.getString(R.string.sync_result_ok, "x", 1, 2, 3)
            c.getString(R.string.storage_free, "1 GB", "2 GB")
        }
        assertEquals("Ustawienia", localized("pl").getString(R.string.settings))
        assertEquals("Einstellungen", localized("de").getString(R.string.settings))
    }

    @Test
    fun pickerChangesLanguageAndSystemFollowsPhone() {
        waitText("Pamięć urządzenia")
        rule.runOnUiThread { MainActivity.debugNavigator?.push(app.pliko.ui.Screen.SettingsPage(app.pliko.ui.settings.SettingsSection.APPEARANCE)) }
        rule.onNodeWithTag("settings_language").performScrollTo().performClick()
        rule.onNodeWithTag("language_de").performScrollTo().performClick()
        waitText("Sprache")
        TestPrep.screenshot("80-language-de")
        rule.onNodeWithTag("language_ar").performScrollTo().performClick()
        waitText(localized("ar").getString(R.string.language))
        TestPrep.screenshot("81-language-ar")
        rule.onNodeWithTag("language_system").performScrollTo().performClick()
        // The CI emulator is English, so "System default" means English.
        waitText("Language")
        TestPrep.screenshot("82-language-system")
        assertTrue(AppLanguage.current(ctx).isEmpty())
        rule.runOnUiThread { MainActivity.debugNavigator?.pop() }
        waitText("Appearance")
    }
}
