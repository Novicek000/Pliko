package app.pliko

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.pliko.core.trash.Trash
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** 2.2: "Opróżnij" empties the list at once and deletes the files in the background. */
@RunWith(AndroidJUnit4::class)
class V22Test {
    companion object {
        // Real volume path: the trash only accepts files under a storage volume root, not /sdcard.
        val DIR: String get() = File(android.os.Environment.getExternalStorageDirectory(), "AAC_Pliko22").absolutePath

        @JvmStatic
        @BeforeClass
        fun prepare() {
            TestPrep.shell("appops set ${androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.packageName} MANAGE_EXTERNAL_STORAGE allow")
            TestPrep.skipStartup()
        }
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private fun waitText(t: String, ms: Long = 15_000) =
        rule.waitUntil(ms) { rule.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun emptyTrashInBackground() {
        val trash = TestPrep.container.trash
        runCatching { trash.empty() }
        val big = File(DIR, "Duzy").apply { deleteRecursively(); mkdirs() }
        repeat(3000) { File(big, "plik$it.txt").writeText("x".repeat(100)) }
        assertTrue(trash.moveToTrash(big.absolutePath))
        assertTrue(trash.moveToTrash(File(DIR, "maly.txt").apply { writeText("m") }.absolutePath))
        trash.refresh()

        waitText("Pamięć urządzenia")
        rule.runOnUiThread { MainActivity.debugNavigator?.push(app.pliko.ui.Screen.Trash) }
        try {
            waitText("Duzy")
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            // Failed once in CI without a trace: show what was on the screen and what the trash knew.
            TestPrep.screenshot("83-fail-trash")
            throw AssertionError(
                "screens ${MainActivity.debugNavigator?.stack?.toList()}, shown ${trash.items.value.map { it.name }}, " +
                    "listed ${trash.refresh().map { it.name + " " + File(it.trashPath).exists() }}", e,
            )
        }
        rule.onNodeWithText("Opróżnij").performClick()
        rule.onNodeWithText("Usuń").performClick()
        // The list is empty right away, no "Usunięto" message.
        waitText("Brak ostatnio usuniętych elementów", 3_000)
        TestPrep.screenshot("83-trash-emptied")
        assertTrue(trash.items.value.isEmpty())
        // The files go away in the background.
        rule.waitUntil(60_000) { trash.pendingPurge().isEmpty() }
        // The empty holding folder itself goes a moment after the last file in it.
        rule.waitUntil(5_000) {
            File(android.os.Environment.getExternalStorageDirectory(), Trash.TRASH_DIR).listFiles().orEmpty().none { it.name != ".nomedia" }
        }
        File(DIR).deleteRecursively()
    }
}
