package app.pliko

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.core.net.NetworkSources
import app.pliko.core.net.ServerConfig
import app.pliko.core.net.ServerType
import app.pliko.core.sync.SyncJob
import app.pliko.core.sync.SyncMode
import app.pliko.sync.SyncRunner
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** End-to-end tests of the features added after 0.1: trash, vault, archives, network, servers, sync, analysis. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class FeaturesTest {
    companion object {
        @JvmStatic
        @org.junit.BeforeClass
        fun prepare() = TestPrep.skipStartup()
    }

    private val root = "/sdcard"
    private val testDir = "$root/AAA_PlikoTest"
    private val shotsDir = File("$root/Download/pliko-ci")
    private val container get() = (InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PlikoApplication).container

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @Before
    fun fixtures() {
        File(testDir).deleteRecursively()
        File(testDir, "Folder").mkdirs()
        File(testDir, "plik1.txt").writeText("Hello Pliko")
        File(testDir, "notatki.md").writeText("# Pliko")
        File(testDir, "Folder/w_srodku.txt").writeText("x")
        runCatching { container.trash.empty() }
        runCatching { container.vault.destroy() }
    }

    @After
    fun cleanup() {
        runCatching { container.localServers.stopAll() }
        container.servers.items.value.forEach { container.servers.remove(it.id) }
        container.syncJobs.items.value.forEach { container.syncJobs.remove(it.id) }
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

    private fun lastText(t: String): SemanticsNodeInteraction = rule.onAllNodesWithText(t).let { it[it.fetchSemanticsNodes().size - 1] }

    private fun field(index: Int): SemanticsNodeInteraction = rule.onAllNodes(hasSetTextAction())[index]

    private fun home() {
        repeat(12) {
            rule.waitForIdle()
            val back = rule.onAllNodesWithContentDescription("Wstecz").fetchSemanticsNodes()
            if (back.isEmpty()) return
            rule.onAllNodesWithContentDescription("Wstecz").onFirst().performClick()
        }
    }

    /** Scrolls the home list to [label] and opens it. */
    private fun openFromHome(label: String) {
        home()
        waitText("Pamięć urządzenia")
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(label))
        rule.liftAboveTabBar(label)
        text(label).performClick()
    }

    private fun openTestFolder() {
        home()
        waitText("Pamięć urządzenia")
        text("Pamięć urządzenia").performClick()
        waitText("AAA_PlikoTest")
        text("AAA_PlikoTest").performClick()
        waitText("plik1.txt")
    }

    private fun selectionMenu(item: String) {
        rule.onAllNodesWithText("Więcej").onFirst().performClick()
        waitText(item)
        text(item).performClick()
    }

    // ---------------------------------------------------------------- tests

    @Test
    fun trashDeleteAndRestore() {
        openTestFolder()
        text("plik1.txt").performTouchInput { longClick() }
        waitText("1 wybrane")
        text("Usuń").performClick()
        waitText("Ostatnio usuniętych", substring = true)
        lastText("Usuń").performClick()
        waitFor("file moved to trash") { !File(testDir, "plik1.txt").exists() }

        openFromHome("Ostatnio usunięte")
        waitText("plik1.txt")
        screenshot("20-trash")
        text("plik1.txt").performClick()
        waitText("Przywróć")
        text("Przywróć").performClick()
        waitFor("file restored") { File(testDir, "plik1.txt").exists() }
        assertEquals("Hello Pliko", File(testDir, "plik1.txt").readText())
        waitText("Brak ostatnio usuniętych elementów")
    }

    @Test
    fun vaultMoveInAndOut() {
        openFromHome("Prywatny sejf")
        waitText("Utwórz sejf")
        field(0).performTextReplacement("1234")
        field(1).performTextReplacement("1234")
        screenshot("21-vault-setup")
        text("Utwórz sejf").performClick()
        waitText("Sejf jest pusty")

        openTestFolder()
        text("plik1.txt").performTouchInput { longClick() }
        waitText("1 wybrane")
        selectionMenu("Przenieś do sejfu")
        waitText("Pliki zostaną zaszyfrowane", substring = true)
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("1234")
        lastText("Przenieś").performClick()
        waitFor("file moved into vault") { !File(testDir, "plik1.txt").exists() }
        assertTrue(container.vault.vault.isSetUp)

        openFromHome("Prywatny sejf")
        waitText("Otwórz")
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("1234")
        text("Otwórz").performClick()
        waitText("plik1.txt")
        screenshot("22-vault-content")
        text("plik1.txt").performTouchInput { longClick() }
        waitText("Przenieś z sejfu")
        text("Przenieś z sejfu").performClick()
        // The file appears before decryption finishes writing it, so wait for its content too.
        waitFor("file moved out of vault") { File(testDir, "plik1.txt").let { it.exists() && runCatching { it.readText() }.getOrNull() == "Hello Pliko" } }
        assertEquals("Hello Pliko", File(testDir, "plik1.txt").readText())
    }

    @Test
    fun archiveCompressOpenExtract() {
        openTestFolder()
        text("plik1.txt").performTouchInput { longClick() }
        waitText("1 wybrane")
        text("notatki.md").performClick()
        waitText("2 wybrane")
        selectionMenu("Kompresuj")
        waitText("Nazwa archiwum")
        text("7Z", substring = true).performClick()
        rule.onAllNodes(hasSetTextAction()).let { it[it.fetchSemanticsNodes().size - 1] }.performTextReplacement("tajne")
        screenshot("23-compress-dialog")
        lastText("Kompresuj").performClick()
        waitFor("7z created", 30_000) { File(testDir, "AAA_PlikoTest.7z").let { it.exists() && it.length() > 0 } }

        waitText("AAA_PlikoTest.7z")
        text("AAA_PlikoTest.7z").performClick()
        waitFor("password prompt or archive", 20_000) {
            rule.onAllNodesWithText("Archiwum chronione hasłem").fetchSemanticsNodes().isNotEmpty() ||
                rule.onAllNodesWithContentDescription("Wypakuj wszystko").fetchSemanticsNodes().isNotEmpty()
        }
        if (rule.onAllNodesWithText("Archiwum chronione hasłem").fetchSemanticsNodes().isNotEmpty()) {
            rule.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("tajne")
            text("OK").performClick()
        }
        waitFor("archive opened", 20_000) { rule.onAllNodesWithContentDescription("Wypakuj wszystko").fetchSemanticsNodes().isNotEmpty() }
        waitText("plik1.txt")
        screenshot("24-archive-browse")
        rule.onNodeWithContentDescription("Wypakuj wszystko").performClick()
        waitText("Do folderu", substring = true)
        lastText("Wypakuj").performClick()
        if (runCatching { waitText("Archiwum chronione hasłem", 3_000) }.isSuccess) {
            rule.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("tajne")
            text("OK").performClick()
        }
        val out = File(testDir, "AAA_PlikoTest/plik1.txt")
        waitFor("extracted", 30_000) { out.exists() && out.length() > 0 }
        assertEquals("Hello Pliko", out.readText())
        assertEquals("# Pliko", File(testDir, "AAA_PlikoTest/notatki.md").readText())
    }

    @Test
    fun compressToIso() {
        openTestFolder()
        text("Folder").performTouchInput { longClick() }
        waitText("1 wybrane")
        selectionMenu("Kompresuj")
        waitText("Nazwa archiwum")
        text("ISO").performClick()
        lastText("Kompresuj").performClick()
        val iso = File(testDir, "Folder.iso")
        waitFor("iso created", 30_000) { iso.exists() && iso.length() >= 18 * 2048 }
        waitText("Folder.iso")
        text("Folder.iso").performClick()
        waitFor("iso opened", 20_000) { rule.onAllNodesWithContentDescription("Wypakuj wszystko").fetchSemanticsNodes().isNotEmpty() }
        text("Folder").performClick()
        waitText("w_srodku.txt", 20_000)
        screenshot("39-iso-browse")
    }

    @Test
    fun phoneAsDriveAndWebDavClient() {
        openFromHome("Telefon jako dysk sieciowy")
        waitText("Udostępniaj pamięć telefonu")
        text("Udostępniaj pamięć telefonu").performClick()
        waitFor("servers running", 20_000) { container.localServers.state.value.let { it.davRunning && it.ftpRunning } }
        screenshot("25-network-drive")
        val password = container.localServers.state.value.serverPassword

        // FTP server answers too (checked directly).
        val ftp = NetworkSources.create(ServerConfig("t", ServerType.FTP, "ftp", "127.0.0.1", 2121, "pliko", password), File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "t"))
        try {
            assertTrue(ftp.list("/AAA_PlikoTest").any { it.name == "plik1.txt" })
        } finally {
            ftp.close()
        }

        // Add the phone's own WebDAV server as a network location through the UI.
        openFromHome("Sieć")
        waitText("Dodaj serwer")
        lastText("Dodaj serwer").performClick()
        waitText("Wykryte w sieci")
        // Servers found during the search push the form down under the finger: fill it in once the search is over.
        waitText("Szukaj ponownie", 60_000)
        waitText("Adres serwera")
        text("WebDAV").performClick()
        field(0).performTextReplacement("127.0.0.1")
        field(1).performTextReplacement("8081")
        field(2).performTextReplacement("Telefon WebDAV")
        field(4).performTextReplacement("pliko")
        field(5).performTextReplacement(password)
        text("Testuj połączenie").performScrollTo().performClick()
        waitText("Połączono", 20_000, substring = true)
        screenshot("26-server-edit")
        text("Zapisz").performScrollTo().performClick()
        waitText("Telefon WebDAV")
        screenshot("27-network-list")
        text("Telefon WebDAV").performClick()
        waitText("Download", 20_000)
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("AAA_PlikoTest"))
        waitText("AAA_PlikoTest")
        text("AAA_PlikoTest").performClick()
        waitText("plik1.txt", 20_000)
        screenshot("28-webdav-browse")

        // Create a folder on the server: it must appear in local storage.
        rule.onNodeWithContentDescription("Więcej").performClick()
        waitText("Nowy folder")
        text("Nowy folder").performClick()
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("Zdalny")
        text("Zapisz").performClick()
        waitFor("remote folder created", 20_000) { File(testDir, "Zdalny").isDirectory }
    }

    @Test
    fun webAccessLogin() {
        openFromHome("Web Access")
        waitText("Włącz Web Access")
        text("Włącz Web Access").performClick()
        waitFor("web access running", 20_000) { container.localServers.state.value.webRunning }
        screenshot("29-web-access")
        val pw = container.localServers.state.value.webPassword
        val port = container.settings.current.webPort

        fun post(body: String): Pair<Int, String?> {
            val c = URL("http://127.0.0.1:$port/api/login").openConnection() as HttpURLConnection
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toByteArray()) }
            return c.responseCode to c.getHeaderField("Set-Cookie")
        }
        assertEquals(403, post("{\"password\":\"000000x\"}").first)
        val (code, cookie) = post("{\"password\":\"$pw\"}")
        assertEquals(200, code)
        val c = URL("http://127.0.0.1:$port/api/list?path=${container.storage.primaryRoot}/AAA_PlikoTest").openConnection() as HttpURLConnection
        c.setRequestProperty("Cookie", cookie!!.substringBefore(';'))
        val listing = c.inputStream.bufferedReader().readText()
        assertTrue(listing, listing.contains("plik1.txt"))
        val page = (URL("http://127.0.0.1:$port/").openConnection() as HttpURLConnection).inputStream.bufferedReader().readText()
        assertTrue(page.contains("Pliko"))
    }

    @Test
    fun syncFolderToServer() {
        assertTrue(container.localServers.startDrive())
        val pw = container.localServers.state.value.serverPassword
        val server = ServerConfig("sync-test", ServerType.WEBDAV, "Serwer testowy", "127.0.0.1", 8081, "pliko", pw)
        container.servers.save(server)
        val job = SyncJob("job-test", "Kopia folderu", "$testDir/Folder", server.sourceId, "/AAA_PlikoTest/Kopia", SyncMode.UPLOAD, intervalMinutes = 0)
        container.syncJobs.save(job)
        runBlocking { assertTrue(SyncRunner.run(InstrumentationRegistry.getInstrumentation().targetContext, job)) }
        assertEquals("x", File(testDir, "Kopia/w_srodku.txt").readText())
        assertTrue(container.syncJobs.items.value.first().lastResult, container.syncJobs.items.value.first().lastResult.startsWith("ok:"))

        openFromHome("Synchronizacja folderów")
        waitText("Kopia folderu")
        waitText("wysłano", substring = true)
        screenshot("30-sync")
        text("Kopia folderu").performClick()
        waitText("Kierunek")
        screenshot("31-sync-edit")
    }

    @Test
    fun storageAnalysisAndDuplicates() {
        val data = ByteArray(8192) { (it % 251).toByte() }
        File(testDir, "dup_a.bin").writeBytes(data)
        File(testDir, "Folder/dup_b.bin").writeBytes(data)
        openFromHome("Analiza pamięci")
        waitText("Analizuj")
        text("Analizuj").performClick()
        waitText("Największe foldery", 180_000)
        screenshot("32-analysis")
        text("Znajdź duplikaty").performScrollTo().performClick()
        waitText("Grupy duplikatów", 180_000, substring = true)
        rule.onAllNodesWithText("dup_a.bin").onFirst().performScrollTo()
        screenshot("33-duplicates")
        assertTrue(rule.onAllNodesWithText("dup_b.bin").fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun cloudSettingsAndPickerScreens() {
        openFromHome("Chmura")
        waitText("Dropbox")
        waitText("ownCloud / Nextcloud")
        screenshot("34-cloud")
        text("ownCloud / Nextcloud").performClick()
        waitText("Połącz")
        screenshot("35-owncloud-dialog")
        text("Anuluj").performClick()

        home()
        rule.onNodeWithContentDescription("Więcej").performClick()
        waitText("Ustawienia")
        text("Ustawienia").performClick()
        rule.openSettingsSection(app.pliko.ui.settings.SettingsSection.ACCESS)
        text("Shizuku nie jest zainstalowane", substring = true).performScrollTo()
        screenshot("36-settings-advanced")
        assertTrue(rule.onAllNodesWithText("Klucze aplikacji chmury").fetchSemanticsNodes().isEmpty())
        rule.onNodeWithContentDescription("Wstecz").performClick()
        rule.openSettingsSection(app.pliko.ui.settings.SettingsSection.APPEARANCE)
        text("Ciemny").performScrollTo()
        screenshot("37-settings-theme")
    }

    @Test
    fun systemFilesBrowse() {
        openFromHome("System")
        // The list can be longer than the screen, in any order: scroll to the folders.
        waitFor("system folder", 20_000) {
            runCatching { rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("system")) }.isSuccess
        }
        waitText("system")
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("vendor"))
        waitText("vendor")
        screenshot("38-system")
        assertFalse(rule.onAllNodesWithText("Ta lokalizacja jest niedostępna").fetchSemanticsNodes().isNotEmpty())
    }
}
