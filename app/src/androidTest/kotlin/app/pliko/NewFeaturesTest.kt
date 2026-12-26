package app.pliko

import android.app.NotificationManager
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.transfer.Transfers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Features of 0.4: text editor, notifications, Web Access password and tile, root row, what's new. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class NewFeaturesTest {
    companion object {
        @JvmStatic
        @BeforeClass
        fun prepare() = TestPrep.skipStartup()
    }

    private val root = "/sdcard"
    private val testDir = "$root/AAA_PlikoTest"
    private val shotsDir = File("$root/Download/pliko-ci")
    private val container get() = TestPrep.container
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @Before
    fun fixtures() {
        File(testDir).deleteRecursively()
        File(testDir, "Folder").mkdirs()
        File(testDir, "plik1.txt").writeText("Hello Pliko")
        File(testDir, "notatki.md").writeText("# Nagłówek\n\nTekst **pogrubiony** i `kod`.\n\n- punkt pierwszy\n- punkt drugi\n")
        File(testDir, "skrypt.sh").writeBytes("#!/bin/sh\r\necho zażółć\r\n".toByteArray(charset("windows-1250")))
    }

    @After
    fun cleanup() {
        runCatching { container.localServers.stopAll() }
        runBlocking {
            container.settings.setWebCustomPassword("")
            container.settings.setRootEnabled(false)
            container.settings.setShowHidden(false)
            container.settings.setAnimationsEnabled(true)
            container.settings.setAnimationStyle(app.pliko.data.AnimationStyle.SLIDE)
            container.settings.setAnimationSpeed(1f)
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun screenshot(name: String) {
        rule.waitForIdle()
        SystemClock.sleep(400)
        val bmp: Bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        shotsDir.mkdirs()
        FileOutputStream(File(shotsDir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun visibleTexts(): String = runCatching {
        rule.onAllNodes(SemanticsMatcher("has text") { it.config.contains(SemanticsProperties.Text) })
            .fetchSemanticsNodes().joinToString(" | ") { n -> n.config.getOrElseNullable(SemanticsProperties.Text) { null }?.joinToString().orEmpty() }
    }.getOrDefault("")

    private fun waitText(text: String, timeout: Long = 15_000, substring: Boolean = false) {
        try {
            rule.waitUntil(timeout) { rule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: Throwable) {
            screenshot("fail-" + text.filter { it.isLetterOrDigit() }.take(30))
            throw AssertionError("Text '$text' not found. Visible: ${visibleTexts()}".take(3000), e)
        }
    }

    private fun waitFor(what: String, timeout: Long = 15_000, condition: () -> Boolean) {
        try {
            rule.waitUntil(timeout) { condition() }
        } catch (e: Throwable) {
            screenshot("fail-" + what.filter { it.isLetterOrDigit() }.take(30))
            throw AssertionError("Timed out: $what. Visible: ${visibleTexts()}".take(3000), e)
        }
    }

    private fun text(t: String, substring: Boolean = false): SemanticsNodeInteraction = rule.onAllNodesWithText(t, substring = substring).onFirst()

    private fun home() {
        repeat(12) {
            rule.waitForIdle()
            val back = rule.onAllNodesWithContentDescription("Wstecz").fetchSemanticsNodes()
            if (back.isEmpty()) return
            rule.onAllNodesWithContentDescription("Wstecz").onFirst().performClick()
        }
    }

    private fun openTestFolder() {
        home()
        waitText("Pamięć urządzenia")
        text("Pamięć urządzenia").performClick()
        waitText("AAA_PlikoTest")
        text("AAA_PlikoTest").performClick()
        waitText("plik1.txt")
    }

    private fun notifications() = context.getSystemService(NotificationManager::class.java).activeNotifications.toList()

    private fun notificationText(id: Int): String? = notifications().firstOrNull { it.id == id }?.notification?.extras?.let { e ->
        listOfNotNull(e.getCharSequence("android.title"), e.getCharSequence("android.text"), e.getCharSequence("android.bigText")).joinToString("\n")
    }

    // ---------------------------------------------------------------- tests

    @Test
    fun textEditorEditAndSave() {
        openTestFolder()
        text("plik1.txt").performClick()
        waitText("Hello Pliko")
        // Opens in view mode first.
        waitText("Podgląd")
        screenshot("40-editor-view")
        rule.onNodeWithTag("editor_edit_fab").performClick()
        waitText("Edycja")
        screenshot("40-editor")
        rule.onNodeWithTag("editor_text").performTextReplacement("Hello Pliko\nNowa linia")
        waitFor("save button") { rule.onAllNodesWithContentDescription("Zapisz").fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithContentDescription("Zapisz").onFirst().performClick()
        waitFor("file saved") { File(testDir, "plik1.txt").readText() == "Hello Pliko\nNowa linia" }
        // Unsaved changes ask before leaving.
        rule.onNodeWithTag("editor_text").performTextReplacement("zmiana")
        rule.onAllNodesWithContentDescription("Wstecz").onFirst().performClick()
        waitText("Zapisać zmiany?")
        text("Odrzuć").performClick()
        waitText("notatki.md")
        assertEquals("Hello Pliko\nNowa linia", File(testDir, "plik1.txt").readText())
    }

    @Test
    fun textEditorKeepsEncodingAndSearches() {
        openTestFolder()
        text("skrypt.sh").performClick()
        waitText("echo zażółć", substring = true)
        waitText("CRLF", substring = true)
        rule.onAllNodesWithContentDescription("Szukaj").onFirst().performClick()
        rule.onNodeWithTag("editor_find").performTextReplacement("echo")
        rule.onAllNodesWithContentDescription("Następny").onFirst().performClick()
        screenshot("41-editor-search")
        rule.onAllNodesWithContentDescription("Zamknij").onFirst().performClick()
        rule.onNodeWithTag("editor_edit_fab").performClick()
        waitText("Edycja")
        rule.onNodeWithTag("editor_text").performTextReplacement("#!/bin/sh\necho Łódź\n")
        rule.onAllNodesWithContentDescription("Zapisz").onFirst().performClick()
        waitFor("saved in cp1250 with CRLF") {
            File(testDir, "skrypt.sh").readBytes().contentEquals("#!/bin/sh\r\necho Łódź\r\n".toByteArray(charset("windows-1250")))
        }
    }

    @Test
    fun markdownPreview() {
        openTestFolder()
        text("notatki.md").performClick()
        waitText("Nagłówek")
        waitText("punkt pierwszy")
        screenshot("42-markdown-preview")
        // Switch to the source text and back.
        rule.onAllNodesWithContentDescription("Więcej").onFirst().performClick()
        waitText("Pokaż tekst źródłowy")
        text("Pokaż tekst źródłowy").performClick()
        waitText("# Nagłówek", substring = true)
    }

    @Test
    fun rootRowOnlyWhenEnabled() {
        home()
        waitText("Pamięć urządzenia")
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("Web Access"))
        assertTrue(rule.onAllNodesWithText("System (Root)").fetchSemanticsNodes().isEmpty())
        runBlocking { container.settings.setRootEnabled(true) }
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("System (Root)"))
        waitText("System (Root)")
    }

    @Test
    fun transferNotification() {
        Transfers.update(context, "Kopiowanie", "duzy_plik.bin", 0.4f) {}
        waitFor("progress notification", 10_000) { notificationText(10)?.contains("Kopiowanie") == true }
        // Operations shorter than 2 s in the open app end with a toast only.
        SystemClock.sleep(2_500)
        Transfers.message("Skopiowano")
        Transfers.finish()
        waitFor("done notification", 10_000) { notificationText(11)?.contains("Skopiowano") == true && notificationText(10) == null }
    }

    @Test
    fun webAccessCustomPasswordNotificationAndTile() {
        runBlocking { container.settings.setWebCustomPassword("tajne123") }
        waitFor("settings loaded") { container.settings.current.webCustomPassword == "tajne123" }
        assertTrue(container.localServers.startWeb())
        assertEquals("tajne123", container.localServers.state.value.webPassword)
        waitFor("web notification with password", 10_000) { notificationText(1)?.contains("tajne123") == true }
        assertTrue(notificationText(1)!!.contains("Adres"))
        val port = container.settings.current.webPort
        val c = URL("http://127.0.0.1:$port/api/login").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write("{\"password\":\"tajne123\"}".toByteArray()) }
        assertEquals(200, c.responseCode)

        // Quick Settings tile toggles Web Access.
        val tile = "${context.packageName}/app.pliko.server.WebAccessTileService"
        TestPrep.shell("cmd statusbar add-tile $tile")
        SystemClock.sleep(1500)
        fun clickUntil(what: String, want: Boolean) {
            // The tile may not be bound yet right after adding it: click again if nothing happened.
            repeat(4) {
                TestPrep.shell("cmd statusbar click-tile $tile")
                val end = SystemClock.uptimeMillis() + 8_000
                while (SystemClock.uptimeMillis() < end) {
                    if (container.localServers.state.value.webRunning == want) return
                    SystemClock.sleep(250)
                }
            }
            waitFor(what, 1_000) { container.localServers.state.value.webRunning == want }
        }
        clickUntil("tile turned web access off", false)
        clickUntil("tile turned web access on", true)
        TestPrep.shell("cmd statusbar expand-settings")
        SystemClock.sleep(1500)
        screenshot("43-quick-settings-tile")
        TestPrep.shell("cmd statusbar collapse")
        TestPrep.shell("cmd statusbar remove-tile $tile")
    }

    @Test
    fun webAccessScreenShowsPasswordOptions() {
        home()
        waitText("Pamięć urządzenia")
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("Web Access"))
        rule.liftAboveTabBar("Web Access")
        text("Web Access").performClick()
        waitText("Własne hasło")
        text("Własne hasło").performClick()
        waitText("Co najmniej 4 znaki, bez spacji")
        screenshot("44-web-access-options")
    }

    @Test
    fun whatsNewFromSettings() {
        home()
        rule.onAllNodesWithContentDescription("Więcej").onFirst().performClick()
        waitText("Ustawienia")
        text("Ustawienia").performClick()
        rule.openSettingsSection(app.pliko.ui.settings.SettingsSection.ABOUT)
        waitText("Co nowego")
        text("Co nowego").performScrollTo()
        text("Co nowego").performClick()
        waitText("Zaczynamy")
        waitText("Wersja ${BuildConfig.VERSION_NAME.substringBefore('-')}")
        screenshot("45-whats-new")
        text("Zaczynamy").performClick()
        waitText("Otwórz na GitHubie")
    }

    @Test
    fun cacheCleanupScheduledAndClears() {
        val infos = androidx.work.WorkManager.getInstance(context).getWorkInfosForUniqueWork("cache-clean").get()
        assertTrue(infos.toString(), infos.any { it.state == androidx.work.WorkInfo.State.ENQUEUED })
        val old = File(context.cacheDir, "open/test/old.txt").apply { parentFile!!.mkdirs(); writeText("x"); setLastModified(System.currentTimeMillis() - 5L * 24 * 3600 * 1000) }
        val fresh = File(context.cacheDir, "open/test/fresh.txt").apply { writeText("y") }
        app.pliko.cache.AppCache.clean(context)
        assertTrue(!old.exists() && fresh.exists())
        home()
        rule.onAllNodesWithContentDescription("Więcej").onFirst().performClick()
        waitText("Ustawienia")
        text("Ustawienia").performClick()
        rule.openSettingsSection(app.pliko.ui.settings.SettingsSection.FILES)
        waitText("Wyczyść pamięć podręczną")
        text("Wyczyść pamięć podręczną").performScrollTo()
        screenshot("51-cache-settings")
        // Files used in the last minutes survive a manual clear.
        val tenMinutes = File(context.cacheDir, "open/test/ten.txt").apply { writeText("z"); setLastModified(System.currentTimeMillis() - 10L * 60 * 1000) }
        text("Wyczyść pamięć podręczną").performClick()
        waitFor("manual clear removed older files") { !tenMinutes.exists() }
        assertTrue(fresh.exists())
        fresh.delete()
    }

    @Test
    fun animationSettingsAndHiddenFiles() {
        File(testDir, ".ukryty_folder").mkdirs()
        File(testDir, ".ukryty.txt").writeText("x")
        home()
        rule.onAllNodesWithContentDescription("Więcej").onFirst().performClick()
        waitText("Ustawienia")
        text("Ustawienia").performClick()
        rule.openSettingsSection(app.pliko.ui.settings.SettingsSection.ANIMATIONS)
        waitText("Styl animacji")
        text("Styl animacji").performScrollTo()
        waitText("Cała strona przesuwa się", substring = true)
        text("Zoom").performScrollTo().performClick()
        waitFor("style saved") { runBlocking { container.settings.flow.first().animationStyle } == app.pliko.data.AnimationStyle.ZOOM }
        waitText("Nowy ekran wyrasta", substring = true)
        rule.onNodeWithTag("anim_preview").performScrollTo()
        screenshot("60-animation-settings")
        text("Classic").performScrollTo().performClick()
        waitFor("classic saved") { runBlocking { container.settings.flow.first().animationStyle } == app.pliko.data.AnimationStyle.CLASSIC }
        runBlocking {
            container.settings.setAnimationStyle(app.pliko.data.AnimationStyle.SLIDE)
            container.settings.setShowHidden(true)
        }
        // Back home and into the test folder with hidden files shown (greyed out).
        rule.runOnUiThread { MainActivity.debugNavigator?.popToHome() }
        openTestFolder()
        waitText(".ukryty_folder")
        waitText(".ukryty.txt")
        screenshot("61-hidden-files")
        // Animations off: folders still open.
        runBlocking { container.settings.setAnimationsEnabled(false) }
        text(".ukryty_folder").performClick()
        waitText("Brak plików")
    }

    /** Long txt/html files (taller than the old fixed-size line-number column could be) open, scroll and edit. */
    @Test
    fun longTextAndHtmlFilesOpen() {
        val html = buildString {
            append("<!DOCTYPE html>\n<html><head><meta charset=\"utf-8\"><title>Test</title></head><body>\n")
            repeat(3000) { i -> append("  <p class=\"row\">Wiersz $i: zażółć gęślą jaźń — Lorem ipsum dolor sit amet, consectetur adipiscing elit, sed do eiusmod tempor.</p>\n") }
            append("</body></html>\n")
        }
        File(testDir, "duzy.html").writeText(html)
        File(testDir, "dlugi.txt").writeText((1..6000).joinToString("\n") { "Linia numer $it\twartość\t" + "x".repeat(it % 70) })
        for (name in listOf("duzy.html", "dlugi.txt")) {
            openTestFolder()
            waitText(name)
            text(name).performClick()
            waitText("Podgląd")
            waitFor("editor shown") { rule.onAllNodesWithTag("editor_text").fetchSemanticsNodes().isNotEmpty() }
            repeat(3) { rule.onRoot().performTouchInput { swipeUp() } }
            screenshot("62-long-" + name.substringBefore('.'))
            rule.onNodeWithTag("editor_edit_fab").performClick()
            waitText("Edycja")
            rule.onAllNodesWithContentDescription("Wstecz").onFirst().performClick()
        }
    }
}
