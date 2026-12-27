package app.pliko

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.pliko.data.GithubToken
import app.pliko.data.TokenCheck
import app.pliko.data.UpdateResult
import app.pliko.ui.Screen
import app.pliko.ui.settings.SettingsSection
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Collections
import kotlin.concurrent.thread

/** Pliko 2.7: a GitHub token for update checks, and Settings in sections with a search. */
@RunWith(AndroidJUnit4::class)
class V27Test {
    companion object {
        private const val GOOD = "github_pat_11TESTTESTTESTTESTTEST_good"
        private const val BAD = "github_pat_11TESTTESTTESTTESTTEST_bad"

        @JvmStatic
        @BeforeClass
        fun prepare() = TestPrep.skipStartup()
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val updates get() = TestPrep.container.updates
    private lateinit var github: FakeGithub

    /** Answers like api.github.com: 403 without a token (when [limited]), 401 for a bad one. */
    private class FakeGithub : AutoCloseable {
        @Volatile var limited = true
        /** Path and Authorization header of every request. */
        val seen: MutableList<Pair<String, String?>> = Collections.synchronizedList(mutableListOf())
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val url = "http://127.0.0.1:${socket.localPort}"
        private val worker = thread {
            while (!socket.isClosed) runCatching {
                socket.accept().use { s ->
                    val lines = s.getInputStream().bufferedReader().let { r -> generateSequence { r.readLine()?.takeIf(String::isNotEmpty) }.toList() }
                    val path = lines.first().split(' ')[1]
                    val auth = lines.firstOrNull { it.startsWith("Authorization:", true) }?.substringAfter(':')?.trim()
                    seen += path to auth
                    val (code, body) = when {
                        auth != null && auth != "Bearer $GOOD" -> "401 Unauthorized" to "{}"
                        path == "/rate_limit" -> "200 OK" to """{"resources":{},"rate":{"limit":5000,"used":13,"remaining":4987,"reset":1}}"""
                        auth == null && limited -> "403 Forbidden" to "{}"
                        else -> "200 OK" to "[]"
                    }
                    s.getOutputStream().write("HTTP/1.1 $code\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray())
                }
            }
        }

        override fun close() {
            socket.close()
            worker.join(2_000)
        }
    }

    @Before
    fun setUp() {
        github = FakeGithub()
        updates.token.remove()
        updates.apiUrl = github.url
    }

    @After
    fun tearDown() {
        updates.apiUrl = "https://api.github.com"
        updates.token.remove()
        github.close()
    }

    private fun shown(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun hasText(t: String, part: Boolean = false) = rule.onAllNodesWithText(t, substring = part).fetchSemanticsNodes().isNotEmpty()
    private fun wait(cond: () -> Boolean) = rule.waitUntil(15_000) { cond() }

    private fun open(screen: Screen) {
        wait { hasText("Pamięć urządzenia") }
        rule.runOnUiThread { MainActivity.debugNavigator!!.push(screen) }
        rule.waitForIdle()
    }

    @Test
    fun checkUsesTheTokenAndSurvivesADeadOne() = runBlocking {
        val refused = updates.check()
        assertTrue("$refused", refused is UpdateResult.Error && refused.limited)

        assertEquals(TokenCheck.Invalid, updates.saveToken(BAD))
        assertEquals(TokenCheck.Invalid, updates.saveToken("not a token"))
        assertEquals(GithubToken.State.NONE, updates.token.state.value)

        assertEquals(TokenCheck.Works(4987, 5000), updates.saveToken(GOOD))
        assertEquals(UpdateResult.UpToDate, updates.check())
        assertEquals("Bearer $GOOD", github.seen.last().second)
        // Only an encrypted copy is on the disk.
        val stored = java.io.File(rule.activity.applicationInfo.dataDir, "shared_prefs/updates.xml")
        wait { stored.exists() && stored.readText().contains("github_token") }
        assertFalse(stored.readText().contains(GOOD))

        // Expired: the check still works without it (when the network isn't over the limit), and Settings know.
        updates.token.save(BAD)
        github.limited = false
        assertEquals(UpdateResult.UpToDate, updates.check())
        assertEquals(null, github.seen.last().second)
        assertEquals(GithubToken.State.REJECTED, updates.token.state.value)
    }

    @Test
    fun refusedCheckOffersATokenAndTriesAgain() {
        open(Screen.SettingsPage(SettingsSection.UPDATES))
        wait { shown("github_token_row") }
        TestPrep.screenshot("27-10-updates")
        rule.onNodeWithTag("check_updates").performClick()
        wait { hasText("GitHub odrzucił", part = true) }
        rule.onNodeWithTag("github_token_create").assertIsDisplayed()
        rule.onNodeWithTag("github_token_guide").assertIsDisplayed()
        rule.onNodeWithTag("github_token_save").assertIsNotEnabled()
        TestPrep.screenshot("27-11-token-limited")

        rule.onNodeWithTag("github_token_field").assertExists()
        val field = androidx.compose.ui.test.hasSetTextAction()
        rule.onNode(field).performTextInput(BAD)
        rule.onNodeWithTag("github_token_save").assertIsEnabled().performClick()
        wait { hasText("GitHub nie przyjął", part = true) }
        TestPrep.screenshot("27-12-token-wrong")

        rule.onNode(field).performTextClearance()
        // Pasted from the clipboard, with a line break around it.
        rule.runOnUiThread {
            rule.activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("token", " $GOOD\n"))
        }
        rule.onNodeWithContentDescription("Wklej").performClick()
        rule.onNodeWithTag("github_token_save").performClick()
        wait { updates.token.state.value == GithubToken.State.ACTIVE && !shown("github_token_save") }
        // The refused check runs again by itself, now with the token.
        wait { github.seen.last() == ("/repos/${BuildConfig.GITHUB_REPO}/releases?per_page=20" to "Bearer $GOOD") }

        wait { hasText("Dodany.", part = true) }
        TestPrep.screenshot("27-13-updates-with-token")
        rule.onNodeWithTag("github_token_row").performClick()
        wait { hasText("Zostało 4987 z 5000", part = true) }
        TestPrep.screenshot("27-14-token-works")
        rule.onNodeWithTag("github_token_remove").performClick()
        wait { updates.token.state.value == GithubToken.State.NONE }
    }

    @Test
    fun sectionsAndSearch() {
        open(Screen.Settings)
        wait { shown("settings_section_ABOUT") }
        SettingsSection.entries.forEach { assertTrue(it.name, shown("settings_section_${it.name}")) }
        TestPrep.screenshot("27-01-settings")

        // Without accents and in any case.
        rule.onNodeWithTag("settings_search").performTextInput("POLACZENIE xyz")
        wait { shown("settings_search_empty") }
        rule.onNodeWithTag("settings_search").performTextClearance()
        rule.onNodeWithTag("settings_search").performTextInput("PAMIEC")
        wait { hasText("Wyczyść pamięć podręczną") }
        assertFalse(shown("settings_section_FILES"))
        TestPrep.screenshot("27-02-search")
        rule.onNodeWithText("Wyczyść pamięć podręczną").performClick()
        wait { shown("settings_page_FILES") }
        // The found row scrolls into view after the screen has slid in.
        wait { runCatching { rule.onNodeWithText("Wyczyść pamięć podręczną").assertIsDisplayed() }.isSuccess }
        TestPrep.screenshot("27-03-found")

        // Back to the results, then to the sections, then home.
        val back = { rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() } }
        back()
        wait { shown("settings_results") }
        back()
        wait { shown("settings_section_FILES") }
        back()
        wait { hasText("Pamięć urządzenia") }
    }

    /** Every option of the index leads to a row that exists in its section. */
    @Test
    fun everyIndexedOptionHasItsRow() {
        wait { hasText("Pamięć urządzenia") }
        SettingsSection.entries.forEach { section ->
            rule.runOnUiThread { MainActivity.debugNavigator!!.push(Screen.SettingsPage(section)) }
            wait { shown("settings_page_${section.name}") }
            section.options.forEach { o ->
                val title = rule.activity.getString(o.row)
                assertTrue("$section: $title", runCatching { wait { hasText(title) } }.isSuccess)
            }
            TestPrep.screenshot("27-2${section.ordinal}-${section.name.lowercase()}")
            rule.runOnUiThread { MainActivity.debugNavigator!!.popToHome() }
            rule.waitForIdle()
        }
        rule.onAllNodesWithText("Pamięć urządzenia").onFirst().assertExists()
    }
}
