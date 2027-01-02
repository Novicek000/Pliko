package app.pliko

import android.os.Environment
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.data.ViewMode
import app.pliko.shizuku.FileService
import app.pliko.ui.Screen
import app.pliko.ui.settings.SettingsSection
import app.pliko.update.SilentUpdate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Pliko 2.7.4: an icon for each sort of document, and updates in the background through Shizuku. */
@RunWith(AndroidJUnit4::class)
class V274Test {
    companion object {
        private val DIR = File(Environment.getExternalStorageDirectory(), "AA0_Pliko274")
        private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
        private val FILES = mapOf(
            "Umowa.pdf" to "PDF", "List.docx" to "W", "Budżet.xlsx" to "X", "Prezentacja.pptx" to "P",
            "Notatki.odt" to "ODT", "Tabela.ods" to "ODS", "Slajdy.odp" to "ODP", "Dane.csv" to "CSV", "Książka.epub" to "EPUB",
        )

        @JvmStatic
        @BeforeClass
        fun prepare() {
            TestPrep.shell("appops set ${context.packageName} MANAGE_EXTERNAL_STORAGE allow")
            TestPrep.skipStartup()
            DIR.deleteRecursively()
            DIR.mkdirs()
            FILES.keys.forEach { File(DIR, it).writeText("x") }
        }

        @JvmStatic
        @org.junit.AfterClass
        fun cleanUp() {
            DIR.deleteRecursively()
        }
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val settings get() = TestPrep.container.settings
    private val updates get() = TestPrep.container.updates
    private val before = runBlocking { settings.flow.first() }

    @Before
    fun setUp() {
        updates.failedTag = null
        updates.installing = null
    }

    @After
    fun tearDown() {
        runBlocking {
            settings.setSilentUpdates(false)
            settings.setViewMode(before.viewMode)
        }
        updates.apiUrl = "https://api.github.com"
        updates.failedTag = null
        updates.installing = null
    }

    private fun open(screen: Screen) {
        rule.waitUntil(15_000) { rule.onAllNodesWithText("Pamięć urządzenia").fetchSemanticsNodes().isNotEmpty() }
        rule.runOnUiThread { MainActivity.debugNavigator!!.push(screen) }
        rule.waitForIdle()
    }

    @Test
    fun everyDocumentHasItsOwnIcon() {
        runBlocking { settings.setViewMode(ViewMode.GRID) }
        open(Screen.Browser(DIR.path, DIR.name))
        for (label in FILES.values) rule.waitUntil(10_000) {
            rule.onAllNodesWithTag("document_$label", useUnmergedTree = true).fetchSemanticsNodes().size == 1
        }
        TestPrep.screenshot("274-01-ikony-siatka")
        runBlocking { settings.setViewMode(ViewMode.LIST) }
        rule.waitForIdle()
        TestPrep.screenshot("274-02-ikony-lista")
    }

    @Test
    fun backgroundUpdateSwitch() {
        runBlocking { settings.setSilentUpdates(true) }
        open(Screen.SettingsPage(SettingsSection.UPDATES))
        // The emulator has no Shizuku: the switch says that Pliko will ask meanwhile.
        rule.onNodeWithTag("silent_updates").performScrollTo()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Shizuku nie działa.", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, runBlocking { SilentUpdate.graceHours(TestPrep.container, settings.flow.first()) })
        TestPrep.screenshot("274-03-aktualizacje")
        rule.onNodeWithTag("silent_updates").performClick()
        rule.waitUntil(5_000) { !runBlocking { settings.flow.first() }.silentUpdates }
    }

    @Test
    fun installsOnlyANewerPlikoWhileIdle() {
        val installed = mutableListOf<File>()
        fun run(apk: File, answer: String = "0\nSuccess"): SilentUpdate.Outcome = FakeReleases(apk).use { github ->
            updates.apiUrl = github.url
            runBlocking { SilentUpdate.run(context) { installed += it; answer } }
        }
        val own = File(context.packageCodePath)
        assertEquals(SilentUpdate.Outcome.OFF, run(own))
        runBlocking { settings.setSilentUpdates(true) }
        assertEquals(SilentUpdate.Outcome.BUSY, run(own))

        rule.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        // Hidden only a moment ago.
        assertEquals(SilentUpdate.Outcome.BUSY, run(own))
        try {
            SilentUpdate.idleMs = 0
            // The same version, and the APK of another app.
            assertEquals(SilentUpdate.Outcome.FAILED, run(own))
            assertEquals("v99.0.0", updates.failedTag)
            updates.failedTag = null
            SilentUpdate.minVersionCode = 0
            assertEquals(SilentUpdate.Outcome.FAILED, run(File(InstrumentationRegistry.getInstrumentation().context.packageCodePath)))
            assertTrue(installed.isEmpty())

            // Android refuses: the version is left to the usual update screen, and nothing will announce it.
            updates.failedTag = null
            assertEquals(SilentUpdate.Outcome.FAILED, run(own, "1\nFailure"))
            assertEquals("v99.0.0", updates.failedTag)
            assertNull(updates.installing)
            assertEquals(1, installed.size)

            updates.failedTag = null
            assertEquals(SilentUpdate.Outcome.INSTALLED, run(own))
            assertEquals("v99.0.0", updates.installing)
        } finally {
            SilentUpdate.idleMs = app.pliko.core.session.IdleReset.IDLE_MS
            SilentUpdate.minVersionCode = BuildConfig.VERSION_CODE + 1L
            rule.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        }
    }

    @Test
    fun serviceFeedsTheInstaller() {
        val file = File(context.packageCodePath)
        val service = FileService()
        SilentUpdate.feed(file, service.startPiped(listOf("wc", "-c")))
        val (code, out) = service.installResult().split("\n", limit = 2)
        assertEquals("0", code)
        assertEquals(file.length().toString(), out.trim())
    }
}
