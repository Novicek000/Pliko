package app.pliko

import android.os.Environment
import android.os.SystemClock
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.core.archive.ArchiveFileSource
import app.pliko.core.archive.ArchiveFormat
import app.pliko.core.archive.ArchiveLocation
import app.pliko.core.archive.ArchiveTools
import app.pliko.core.archive.Archives
import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.LocalFileSource
import app.pliko.storage.UsbDrives
import app.pliko.transfer.Transfers
import app.pliko.ui.browser.BrowserController
import app.pliko.ui.browser.Clipboard
import app.pliko.ui.browser.FileClipboard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Pliko 2.7.1: changing files inside archives, operations in the background staying there while others run,
 * and no trash for USB drives.
 */
@RunWith(AndroidJUnit4::class)
class V271Test {
    companion object {
        val DIR = File(Environment.getExternalStorageDirectory(), "AA0_Pliko271")
        private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

        @JvmStatic
        @BeforeClass
        fun prepare() {
            TestPrep.shell("appops set ${context.packageName} MANAGE_EXTERNAL_STORAGE allow")
            TestPrep.skipStartup()
        }

        @JvmStatic
        @org.junit.AfterClass
        fun cleanUp() {
            DIR.deleteRecursively()
        }
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()
    private val container get() = TestPrep.container
    private val local = LocalFileSource()
    private var sortBefore: app.pliko.core.fs.SortOrder? = null

    private fun exists(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun hasText(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(shot: String, ms: Long = 20_000, cond: () -> Boolean) {
        try {
            rule.waitUntil(ms) { cond() }
        } catch (e: Throwable) {
            TestPrep.screenshot("271-fail-$shot")
            throw AssertionError("$shot: timed out", e)
        }
    }

    @Before
    fun fixture() {
        DIR.deleteRecursively()
        DIR.mkdirs()
        runBlocking {
            sortBefore = container.settings.flow.first().sort
            container.settings.setSort(app.pliko.core.fs.SortOrder(app.pliko.core.fs.SortField.NAME, ascending = true))
            container.settings.setViewMode(app.pliko.data.ViewMode.LIST)
        }
        rule.runOnUiThread { FileClipboard.set(container.sources, null) }
        waitFor("home") { hasText("Pamięć urządzenia") }
    }

    @After
    fun reset() {
        while (Transfers.busy) { Transfers.cancel(); SystemClock.sleep(200) }
        UsbDrives.debugUsbUuids = emptySet()
        container.storageMonitor.refresh()
        rule.runOnUiThread { FileClipboard.set(container.sources, null) }
        runBlocking { sortBefore?.let { container.settings.setSort(it) } }
    }

    private fun pack(name: String, format: ArchiveFormat, password: String? = null, big: Int = 0): File {
        val src = File(DIR, "src-$name").apply { mkdirs() }
        File(src, "Folder").mkdirs()
        File(src, "Folder/gleboko.txt").writeText("w folderze")
        File(src, "do usuniecia.txt").writeText("zbedny")
        File(src, "notatka.txt").writeText("pierwsza wersja")
        if (big > 0) noise(File(src, "wielki.bin"), big)
        val out = File(DIR, name)
        runBlocking { ArchiveTools.create(format, local, src.listFiles()!!.map { local.stat(it.path)!! }, out, password) }
        src.deleteRecursively()
        return out
    }

    /** Data that takes a while to pack. */
    private fun noise(file: File, megabytes: Int) = file.outputStream().use { out ->
        val r = java.util.Random(5)
        val b = ByteArray(1 shl 20)
        repeat(megabytes) { r.nextBytes(b); for (i in b.indices step 3) b[i] = 0; out.write(b) }
    }

    private fun text(archive: File, path: String, password: String? = null): String? = Archives.open(archive, password = password).use { r ->
        r.items.firstOrNull { it.path == path }?.let { i -> r.open(i).use { it.readBytes().decodeToString() } }
    }

    private fun openFolder() {
        rule.runOnUiThread { MainActivity.debugNavigator?.push(app.pliko.ui.Screen.Browser(DIR.path, DIR.name)) }
        waitFor("folder") { exists("browser_home") }
    }

    private fun select(name: String) {
        rule.onAllNodesWithText(name).onLast().performTouchInput { longClick() }
        waitFor("selected-$name") { hasText("1 wybrane") }
    }

    private fun changeInApp(format: ArchiveFormat) {
        val archive = pack("paczka.${format.extension}", format)
        File(DIR, "z telefonu.txt").writeText("dodany")
        openFolder()
        waitFor("listed") { hasText(archive.name) }
        // Copy a file from the phone's folder...
        select("z telefonu.txt")
        rule.onAllNodesWithText("Więcej").onLast().performClick()
        waitFor("more") { hasText("Kopiuj") }
        rule.onAllNodesWithText("Kopiuj").onFirst().performClick()
        // ...and paste it in the archive.
        rule.onAllNodesWithText(archive.name).onLast().performClick()
        waitFor("opened") { hasText("do usuniecia.txt") }
        rule.onAllNodesWithText("Wklej tutaj").onLast().performClick()
        waitFor("pasted") { text(archive, "/z telefonu.txt") == "dodany" && hasText("z telefonu.txt") && !Transfers.busy }
        TestPrep.screenshot("271-01-wklejony-${format.extension}")

        select("do usuniecia.txt")
        TestPrep.screenshot("271-02-pasek-${format.extension}")
        rule.onAllNodesWithText("Usuń").onLast().performClick()
        waitFor("delete-dialog") { hasText("Elementy zostaną usunięte na stałe. Tej operacji nie można cofnąć.") }
        rule.onAllNodesWithText("Usuń").onLast().performClick()
        waitFor("deleted") { text(archive, "/do usuniecia.txt") == null && !hasText("do usuniecia.txt") && !Transfers.busy }

        select("Folder")
        rule.onAllNodesWithText("Więcej").onLast().performClick()
        waitFor("more-rename") { hasText("Zmień nazwę") }
        rule.onAllNodesWithText("Zmień nazwę").onLast().performClick()
        waitFor("rename-dialog") { hasText("Zapisz") }
        rule.onAllNodes(androidx.compose.ui.test.hasSetTextAction()).onLast().performTextReplacement("Łąka")
        rule.onAllNodesWithText("Zapisz").onLast().performClick()
        waitFor("renamed") { text(archive, "/Łąka/gleboko.txt") == "w folderze" && hasText("Łąka") && !Transfers.busy }

        // A text file opened from the archive is edited like any other.
        rule.onAllNodesWithText("notatka.txt").onLast().performClick()
        waitFor("editor") { exists("editor_edit_fab") }
        rule.onNodeWithTag("editor_edit_fab").performClick()
        waitFor("editing") { exists("editor_text") }
        rule.onNodeWithTag("editor_text").performTextReplacement("druga wersja")
        rule.onAllNodesWithContentDescription("Zapisz").onFirst().performClick()
        waitFor("saved") { runCatching { text(archive, "/notatka.txt") }.getOrNull() == "druga wersja" }
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        waitFor("back") { hasText("Łąka") }
        TestPrep.screenshot("271-03-po-zmianach-${format.extension}")

        rule.onAllNodesWithContentDescription("Więcej").onFirst().performClick()
        waitFor("menu-add") { hasText("Dodaj pliki") }
        TestPrep.screenshot("271-04-menu-${format.extension}")
        assertTrue(DIR.list()!!.none { it.startsWith(".pliko") })
    }

    @Test fun zipIsChangedInPlace() = changeInApp(ArchiveFormat.ZIP)
    @Test fun sevenZIsChangedInPlace() = changeInApp(ArchiveFormat.SEVEN_Z)
    @Test fun tarGzIsChangedInPlace() = changeInApp(ArchiveFormat.TAR_GZ)

    @Test
    fun protectedArchiveAsksForItsPassword() {
        val archive = pack("tajne.zip", ArchiveFormat.ZIP, "haslo")
        File(DIR, "nowy.txt").writeText("n")
        openFolder()
        waitFor("listed") { hasText(archive.name) }
        rule.onAllNodesWithText(archive.name).onLast().performClick()
        waitFor("opened") { hasText("notatka.txt") }
        rule.runOnUiThread { FileClipboard.set(container.sources, Clipboard(container.localSource, listOf(local.stat(File(DIR, "nowy.txt").path)!!), move = true)) }
        waitFor("paste-bar") { hasText("Przenieś tutaj") }
        rule.onAllNodesWithText("Przenieś tutaj").onLast().performClick()
        for (pw in listOf("zle", "haslo")) {
            waitFor("password-$pw") { hasText("Archiwum chronione hasłem") }
            if (pw == "haslo") waitFor("wrong") { hasText("Nieprawidłowe hasło") }
            TestPrep.screenshot("271-05-haslo-$pw")
            rule.onAllNodes(androidx.compose.ui.test.hasSetTextAction()).onLast().performTextReplacement(pw)
            rule.onAllNodesWithText("OK").onLast().performClick()
            if (pw == "zle") assertTrue("moved before it was written", File(DIR, "nowy.txt").exists())
        }
        waitFor("added") { !Transfers.busy && !File(DIR, "nowy.txt").exists() }
        assertEquals("n", text(archive, "/nowy.txt", "haslo"))
        assertEquals("pierwsza wersja", text(archive, "/notatka.txt", "haslo"))
        // Now the password is known: a text file opens straight away.
        rule.onAllNodesWithText("notatka.txt").onLast().performClick()
        waitFor("editor") { exists("editor_edit_fab") }
    }

    @Test
    fun fileChangedInAnotherAppGoesBackIntoTheArchive() {
        val archive = pack("dokumenty.zip", ArchiveFormat.ZIP)
        val source = ArchiveFileSource("archive:test271", Archives.open(archive), ArchiveLocation(archive, archive.name, true, container.localSource))
        val controller = BrowserController(rule.activity, container, CoroutineScope(Dispatchers.Main))
        var copy: File? = null
        // What "open with another app" does, without the other app.
        rule.runOnUiThread { controller.editCopy(source, source.stat("/notatka.txt")!!) { copy = it } }
        waitFor("copy") { copy != null && !Transfers.busy }
        rule.runOnUiThread { controller.syncBackEdits() }
        SystemClock.sleep(500)
        assertFalse("nothing changed yet", Transfers.busy)
        copy!!.writeText("zmienione w innej aplikacji")
        copy!!.setLastModified(System.currentTimeMillis() + 5_000)
        rule.runOnUiThread { controller.syncBackEdits() }
        waitFor("saved") { runCatching { text(archive, "/notatka.txt") }.getOrNull() == "zmienione w innej aplikacji" }
        source.close()
    }

    @Test
    fun movingBetweenTwoArchivesAndOut() {
        val a = pack("a.zip", ArchiveFormat.ZIP)
        val b = File(DIR, "b.7z").also { out -> val f = File(DIR, "b.txt").apply { writeText("b") }; runBlocking { ArchiveTools.create(ArchiveFormat.SEVEN_Z, local, listOf(local.stat(f.path)!!), out, null) } }
        fun source(f: File) = ArchiveFileSource("archive:" + f.name, Archives.open(f), ArchiveLocation(f, f.name, true, container.localSource))
        val sa = source(a); val sa2 = ArchiveFileSource("archive:a-again", Archives.open(a), ArchiveLocation(a, a.name, true, container.localSource)); val sb = source(b)
        val controller = BrowserController(rule.activity, container, CoroutineScope(Dispatchers.Main))
        fun move(from: app.pliko.core.fs.FileSource, path: String, to: app.pliko.core.fs.FileSource, dir: String) {
            var done = false
            val item = from.stat(path)!!
            rule.runOnUiThread { controller.transfer(listOf(item), from, to, dir, move = true) { done = true } }
            waitFor("moved " + path.substringAfterLast('/')) { done }
        }
        move(sa, "/Folder", sb, "/")
        assertEquals("w folderze", text(b, "/Folder/gleboko.txt"))
        assertEquals(null, text(a, "/Folder/gleboko.txt"))
        move(sb, "/Folder/gleboko.txt", container.localSource, DIR.path)
        assertEquals("w folderze", File(DIR, "gleboko.txt").readText())
        assertEquals(null, text(b, "/Folder/gleboko.txt"))
        // The same archive opened in both panes.
        runBlocking { sa.createDirectory("/x") }
        move(sa, "/notatka.txt", sa2, "/x")
        assertEquals("pierwsza wersja", text(a, "/x/notatka.txt"))
        assertEquals(null, text(a, "/notatka.txt"))
        // An archive can't be moved into itself.
        move(container.localSource, a.path, sa, "/")
        assertTrue(a.exists())
        listOf(sa, sa2, sb).forEach { it.close() }
    }

    @Test
    fun operationsInTheBackgroundStayThere() {
        noise(File(DIR, "duzy.bin"), 60)
        val zip = pack("inne.zip", ArchiveFormat.ZIP)
        File(DIR, "usun mnie.txt").writeText("x")
        openFolder()
        waitFor("listed") { hasText("duzy.bin") }
        val controller = BrowserController(rule.activity, container, CoroutineScope(Dispatchers.Main))
        fun compress(name: String) = rule.runOnUiThread { controller.compress(container.localSource, listOf(local.stat(File(DIR, "duzy.bin").path)!!), DIR.path, name, ArchiveFormat.SEVEN_Z, null) {} }
        compress("pierwsze.7z")
        waitFor("dialog") { exists("operation_background") }
        rule.onNodeWithTag("operation_background").performClick()
        waitFor("bar") { exists("background_operation") && !exists("operation_dialog") }
        val first = Transfers.bars.value.single().id
        fun firstStaysInBackground(what: String) {
            val end = SystemClock.uptimeMillis() + 1_500
            while (SystemClock.uptimeMillis() < end) {
                rule.waitForIdle()
                assertTrue("$what: packing ended too soon for this test", Transfers.busy)
                assertTrue("$what: ${Transfers.front.value} came to the front", Transfers.front.value?.id != first)
                assertTrue(what, Transfers.bars.value.any { it.id == first })
                SystemClock.sleep(50)
            }
        }

        // Deleting something else.
        select("usun mnie.txt")
        rule.onAllNodesWithText("Usuń").onLast().performClick()
        waitFor("delete-dialog") { rule.onAllNodesWithText("Usuń").fetchSemanticsNodes().size >= 2 }
        rule.onAllNodesWithText("Usuń").onLast().performClick()
        waitFor("deleted") { !File(DIR, "usun mnie.txt").exists() }
        firstStaysInBackground("delete")
        assertFalse(exists("operation_dialog"))

        // Unpacking and copying.
        val source = ArchiveFileSource(container.sources.newArchiveId(), Archives.open(zip), ArchiveLocation(zip, zip.name, true, container.localSource))
        container.sources.registerArchive(source)
        rule.runOnUiThread { controller.extract(source.id, null, container.localSource, File(DIR, "wypakowane").path) {} }
        waitFor("extracted") { File(DIR, "wypakowane/notatka.txt").exists() }
        firstStaysInBackground("extract")
        rule.runOnUiThread { controller.transfer(listOf(local.stat(zip.path)!!), container.localSource, container.localSource, File(DIR, "wypakowane").path, move = false) {} }
        waitFor("copied") { File(DIR, "wypakowane/inne.zip").exists() }
        firstStaysInBackground("copy")

        // Packing something more: a dialog of its own, then two bars.
        compress("drugie.7z")
        waitFor("second-dialog") { exists("operation_dialog") }
        firstStaysInBackground("second packing")
        rule.onNodeWithTag("operation_background").performClick()
        waitFor("two-bars") { rule.onAllNodesWithTag("background_operation", useUnmergedTree = true).fetchSemanticsNodes().size == 2 }
        TestPrep.screenshot("271-06-dwie-w-tle")
        // Cancelling one leaves the other alone.
        val second = Transfers.bars.value.first { it.id != first }.id
        Transfers.cancel(second)
        waitFor("second-cancelled") { Transfers.bars.value.none { it.id == second } }
        firstStaysInBackground("cancel")
        Transfers.cancel(first)
        waitFor("all-ended") { !Transfers.busy && !exists("background_operation") }
        container.sources.closeArchive(source.id)
    }

    @Test
    fun deletingFromUsbSkipsTheTrash() {
        val card = container.storage.volumes().firstOrNull { !it.isPrimary && it.mounted && it.uuid != null }
        assumeTrue("mounted SD card", card != null)
        assertFalse("a memory card is not a USB drive", card!!.isUsb)
        val dir = File(card.path, "AAA_Pliko271").apply { mkdirs() }
        try {
            val f = File(dir, "plik.txt").apply { writeText("x") }
            assertTrue("the card has a trash", container.trash.moveToTrash(f.path))
            container.trash.items.value.first { it.originalPath == f.path }.let { container.trash.deleteForever(it) }

            UsbDrives.debugUsbUuids = setOf(card.uuid!!)
            container.storageMonitor.refresh()
            waitFor("usb") { container.storageMonitor.isOnUsb(f.path) }
            f.writeText("x")
            assertFalse(container.trash.moveToTrash(f.path))
            rule.runOnUiThread { MainActivity.debugNavigator?.push(app.pliko.ui.Screen.Browser(dir.path, dir.name)) }
            waitFor("listed") { hasText("plik.txt") }
            select("plik.txt")
            rule.onAllNodesWithText("Usuń").onLast().performClick()
            waitFor("warning") { hasText("Elementy zostaną usunięte na stałe. Tej operacji nie można cofnąć.") }
            TestPrep.screenshot("271-07-usuwanie-z-usb")
            rule.onAllNodesWithText("Usuń").onLast().performClick()
            waitFor("gone") { !f.exists() }
            assertTrue(container.trash.refresh().none { it.originalPath == f.path })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun formatsThatCannotBeWrittenStayReadOnly() {
        val f = File(DIR, "a.txt").apply { writeText("a") }
        runBlocking { ArchiveTools.create(ArchiveFormat.ISO, local, listOf<FileEntry>(local.stat(f.path)!!), File(DIR, "plyta.iso"), null) }
        f.delete()
        openFolder()
        waitFor("listed") { hasText("plyta.iso") }
        rule.onAllNodesWithText("plyta.iso").onLast().performClick()
        waitFor("opened") { hasText("a.txt") }
        select("a.txt")
        assertFalse(hasText("Usuń"))
        assertTrue(hasText("Wypakuj"))
    }
}
