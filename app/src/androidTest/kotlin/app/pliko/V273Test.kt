package app.pliko

import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.SystemClock
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import app.pliko.data.SharedItems
import app.pliko.transfer.Transfers
import app.pliko.util.FileIntents
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Pliko 2.7.3: "Zapisz jako…" in Android's share window. */
@RunWith(AndroidJUnit4::class)
class V273Test {
    companion object {
        val DIR = File(Environment.getExternalStorageDirectory(), "AA0_Pliko273")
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
    private val target = File(DIR, "Cel")
    private lateinit var firstIntent: Intent

    private fun hasText(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(shot: String, cond: () -> Boolean) {
        try {
            rule.waitUntil(20_000) { cond() }
        } catch (e: Throwable) {
            TestPrep.screenshot("273-fail-$shot")
            throw AssertionError("$shot: timed out", e)
        }
    }

    /** Without Compose: the app goes to the background when a file is saved. */
    private fun poll(what: String, cond: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 20_000
        while (!cond()) {
            if (SystemClock.elapsedRealtime() > end) {
                TestPrep.screenshot("273-fail-$what")
                throw AssertionError("$what: timed out")
            }
            SystemClock.sleep(100)
        }
    }

    @Before
    fun fixture() {
        DIR.deleteRecursively()
        target.mkdirs()
        firstIntent = rule.activity.intent
        waitFor("home") { hasText("Pamięć urządzenia") }
    }

    @After
    fun reset() {
        while (Transfers.busy) { Transfers.cancel(); SystemClock.sleep(200) }
        // The rule finds its activity by the intent it was started with.
        rule.activity.intent = firstIntent
    }

    private fun source(name: String, text: String) = File(DIR, "zrodlo").let { it.mkdirs(); File(it, name).apply { writeText(text) } }

    private fun send(type: String, vararg files: File) = Intent(if (files.size > 1) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND).apply {
        this.type = type
        val uris = files.map { FileIntents.uriFor(context, it) }
        if (uris.size > 1) putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris)) else uris.firstOrNull()?.let { putExtra(Intent.EXTRA_STREAM, it) }
    }

    private fun share(intent: Intent) {
        context.startActivity(Intent(intent).setComponent(SharedItems.component(context)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        poll("in-front") { rule.activity.lifecycle.currentState == Lifecycle.State.RESUMED }
        waitFor("save-as") { rule.onAllNodesWithTag("save_as_name").fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
    }

    private fun openTarget() {
        for (name in listOf("Pamięć urządzenia", DIR.name, target.name)) {
            waitFor("folder-$name") { hasText(name) }
            rule.onAllNodesWithText(name).onLast().performClick()
            rule.waitForIdle()
        }
        waitFor("target") { hasText("Brak podfolderów") || hasText("Zapisz") }
    }

    private fun waitUntilBack() = poll("back-in-the-other-app") { !rule.activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }

    @Test
    fun shareWindowOffersSaveAs() {
        @Suppress("DEPRECATION")
        val found = context.packageManager.queryIntentActivities(send("application/vnd.openxmlformats-officedocument.wordprocessingml.document", source("a.docx", "a")), 0)
            .filter { it.activityInfo.packageName == context.packageName }
        assertEquals(listOf("app.pliko.SaveAs"), found.map { it.activityInfo.name })
        // How it looks in Android's own window (the emulator is in English).
        context.startActivity(Intent.createChooser(send("image/png", source("zdjecie.png", "x")), null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val label = device.wait(Until.findObject(By.textStartsWith("Save as")), 15_000)
        TestPrep.screenshot("273-01-share-window")
        device.pressBack()
        assertTrue("\"Save as\" is not in the share window", label != null)
    }

    @Test
    fun savesUnderANewNameAndAsksAboutAnExistingOne() {
        val file = source("Raport.docx", "tresc raportu")
        share(send("application/msword", file))
        assertTrue(hasText("Raport.docx"))
        TestPrep.screenshot("273-02-places")
        openTarget()
        rule.onAllNodesWithTag("save_as_name").onLast().performClick()
        waitFor("rename") { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodes(hasSetTextAction()).onLast().performTextReplacement("Umowa.docx")
        rule.onAllNodesWithText("Zapisz").onLast().performClick()
        waitFor("renamed") { hasText("Umowa.docx") && rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty() }
        TestPrep.screenshot("273-03-folder")
        rule.onAllNodesWithText("Zapisz").onLast().performClick()
        waitUntilBack()
        assertEquals("tresc raportu", File(target, "Umowa.docx").readText())

        // The same name once more: nothing is overwritten without asking.
        File(target, "Raport.docx").writeText("stary")
        share(send("application/msword", file))
        openTarget()
        rule.onAllNodesWithText("Zapisz").onLast().performClick()
        waitFor("conflict") { rule.onAllNodesWithTag("conflict_dialog", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("stary", File(target, "Raport.docx").readText())
        TestPrep.screenshot("273-04-conflict")
        rule.onAllNodesWithTag("conflict_replace", useUnmergedTree = true).onLast().performClick()
        waitUntilBack()
        assertEquals("tresc raportu", File(target, "Raport.docx").readText())
        assertEquals(setOf("Raport.docx", "Umowa.docx"), target.list()!!.toSet())
    }

    @Test
    fun savesSeveralFilesAndText() {
        share(send("*/*", source("jeden.txt", "1"), source("dwa.pdf", "2")))
        assertTrue(hasText("2 elementy"))
        openTarget()
        rule.onAllNodesWithText("Zapisz").onLast().performClick()
        waitUntilBack()
        assertEquals("1", File(target, "jeden.txt").readText())
        assertEquals("2", File(target, "dwa.pdf").readText())

        share(send("text/plain").putExtra(Intent.EXTRA_TEXT, "https://example.com/strona").putExtra(Intent.EXTRA_SUBJECT, "Strona: przykład"))
        openTarget()
        rule.onAllNodesWithText("Zapisz").onLast().performClick()
        waitUntilBack()
        assertEquals("https://example.com/strona", File(target, "Strona_ przykład.txt").readText())
    }

    @Test
    fun backReturnsToTheOtherApp() {
        share(send("text/plain", source("nie.txt", "nie")))
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        waitUntilBack()
        assertEquals(0, target.list()!!.size)
    }

    @Test
    fun namesAndPrivateFiles() {
        fun names(intent: Intent) = SharedItems.from(intent).files(context).list("/").map { it.name }
        assertEquals(listOf("Umowa.pdf"), names(send("application/pdf", source("Umowa", "x"))))
        assertEquals(listOf("notatki.kt"), names(send("text/plain", source("notatki.kt", "x"))))
        assertEquals(emptyList<String>(), names(Intent(Intent.ACTION_SEND).setType("*/*")))
        // Pliko's own settings and keys can't be taken out with a share, whichever way they are named.
        val secret = File(context.filesDir, "273-tajne.txt").apply { writeText("haslo") }
        try {
            val own = FileIntents.uriFor(context, secret)
            for (uri in listOf(own, Uri.fromFile(secret), Uri.parse(own.toString().replace("content://", "content://0@")))) {
                assertEquals("$uri", emptyList<String>(), names(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)))
            }
        } finally {
            secret.delete()
        }
    }
}
