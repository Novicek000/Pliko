package app.pliko

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.performSemanticsAction
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/** Pliko 2.0: split view from home, back vs. home, dragging files, APK icons, new settings. */
@RunWith(AndroidJUnit4::class)
class V2Test {
    companion object {
        const val DIR = "/sdcard/AAB_Pliko2"

        @JvmStatic
        @BeforeClass
        fun prepare() {
            val pkg = InstrumentationRegistry.getInstrumentation().targetContext.packageName
            val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("appops set $pkg MANAGE_EXTERNAL_STORAGE allow")
            android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes() }
            TestPrep.skipStartup()
        }
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @Before
    fun fixtures() {
        File(DIR).deleteRecursively()
        File(DIR, "Cel/Głębiej").mkdirs()
        File(DIR, "przenies.txt").writeText("ruch")
        File(DIR, "zostaje.txt").writeText("x")
        // The app's own APK, to show its icon.
        val apk = InstrumentationRegistry.getInstrumentation().targetContext.applicationInfo.sourceDir
        File(apk).copyTo(File(DIR, "aplikacja.apk"), overwrite = true)
    }

    private fun screenshot(name: String) {
        rule.waitForIdle()
        SystemClock.sleep(400)
        val bmp: Bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        val dir = File("/sdcard/Download/pliko-ci").apply { mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun waitText(t: String) = rule.waitUntil(15_000) { rule.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty() }
    private fun waitTag(t: String) = rule.waitUntil(15_000) { rule.onAllNodesWithTag(t).fetchSemanticsNodes().isNotEmpty() }

    private fun openDir() {
        waitText("Pamięć urządzenia")
        rule.onAllNodesWithText("Pamięć urządzenia").onFirst().performClick()
        waitText("AAB_Pliko2")
        rule.onAllNodesWithText("AAB_Pliko2").onFirst().performClick()
        waitText("przenies.txt")
    }

    @Test
    fun homeMenuOpensSplitWithHomeInBothPanes() {
        waitText("Pamięć urządzenia")
        rule.onNodeWithContentDescription("Więcej").performClick()
        waitText("Podziel widok")
        rule.onAllNodesWithText("Podziel widok").onFirst().performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("pane_home").fetchSemanticsNodes().size == 2 }
        screenshot("80-split-from-home")
        // A storage place picked in the lower pane opens there.
        rule.onAllNodesWithText("Pamięć urządzenia").let { it[it.fetchSemanticsNodes().size - 1].performClick() }
        waitText("AAB_Pliko2")
        assertEquals(1, rule.onAllNodesWithTag("pane_home").fetchSemanticsNodes().size)
        screenshot("81-split-home-and-folder")
    }

    @Test
    fun backGoesUpAndHomeIconGoesHome() {
        openDir()
        rule.onAllNodesWithText("Cel").onFirst().performClick()
        waitText("Głębiej")
        // The arrow goes back one folder…
        rule.onAllNodesWithContentDescription("Wstecz").onFirst().performClick()
        waitText("przenies.txt")
        screenshot("82-back-one-folder")
        // …and the house goes straight home.
        rule.onNodeWithTag("browser_home").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("browser_home").fetchSemanticsNodes().isEmpty() }
        waitText("Pamięć urządzenia")
    }

    @Test
    fun selectedFilesCanBeDraggedIntoAFolder() {
        openDir()
        rule.onAllNodesWithText("przenies.txt").onFirst().performTouchInput { longClick() }
        waitText("1 wybrane")
        val from = rule.onAllNodesWithText("przenies.txt").onFirst().fetchSemanticsNode().boundsInRoot.center
        val to = rule.onAllNodesWithText("Cel").onFirst().fetchSemanticsNode().boundsInRoot.center
        rule.onRoot().performTouchInput {
            down(from)
            advanceEventTime(900) // long press picks the selection up
            move()
            val steps = 12
            for (i in 1..steps) {
                moveTo(Offset(from.x + (to.x - from.x) * i / steps, from.y + (to.y - from.y) * i / steps))
                advanceEventTime(25)
            }
        }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("drag_stack").fetchSemanticsNodes().isNotEmpty() }
        screenshot("83-drag-files")
        rule.onRoot().performTouchInput { up() }
        // Lifting the finger asks: move or copy?
        waitTag("drop_choice")
        screenshot("90-drop-choice")
        rule.onNodeWithTag("drop_move").performClick()
        rule.waitUntil(15_000) { File(DIR, "Cel/przenies.txt").exists() && !File(DIR, "przenies.txt").exists() }
    }

    @Test
    fun apkShowsItsAppIcon() {
        openDir()
        rule.waitUntil(15_000) { rule.onAllNodesWithTag("apk_icon", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        screenshot("84-apk-icon")
    }

    @Test
    fun newSettingsAndNetworkDrivePassword() {
        waitText("Pamięć urządzenia")
        rule.onNodeWithContentDescription("Więcej").performClick()
        waitText("Ustawienia")
        rule.onAllNodesWithText("Ustawienia").onFirst().performClick()
        rule.openSettingsSection(app.pliko.ui.settings.SettingsSection.FILES)
        rule.onNodeWithTag("trash_days").performScrollTo()
        // A slider over 1, 2, 7, 15, 30, 60, 90 days: position 2 = 7 days.
        rule.onNodeWithTag("trash_days").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(2f) }
        val container = (InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PlikoApplication).container
        rule.waitUntil(5_000) { container.settings.current.trashDays == 7 }
        rule.onNodeWithTag("trash_days_value").assertTextEquals("7 dniach")
        screenshot("85-settings-trash-days")
        rule.onNodeWithTag("trash_days").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(4f) }
        rule.waitUntil(5_000) { container.settings.current.trashDays == 30 }
        // Trash and vault live on the home screen only.
        assertTrue(rule.onAllNodesWithText("Prywatny sejf").fetchSemanticsNodes().isEmpty())
        rule.onAllNodesWithContentDescription("Wstecz").onFirst().performClick()
        rule.openSettingsSection(app.pliko.ui.settings.SettingsSection.ACCESS)
        rule.onNodeWithTag("shizuku_switch").performScrollTo()
        screenshot("86-settings-access")
        rule.runOnUiThread { MainActivity.debugNavigator?.popToHome() }
        // Network drive: own password field in the card style.
        waitText("Pamięć urządzenia")
        rule.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction()).onFirst()
            .performScrollToNode(androidx.compose.ui.test.hasText("Telefon jako dysk sieciowy"))
        rule.liftAboveTabBar("Telefon jako dysk sieciowy")
        rule.onAllNodesWithText("Telefon jako dysk sieciowy").onFirst().performClick()
        waitTag("drive_password")
        rule.onNodeWithTag("drive_password").performScrollTo()
        screenshot("87-network-drive-form")
    }

    @Test
    fun compressShowsNewProgress() {
        // A big file so packing takes a moment.
        File(DIR, "duzy.bin").outputStream().use { out -> val b = ByteArray(1 shl 20) { (it * 31).toByte() }; repeat(120) { out.write(b) } }
        openDir()
        rule.onAllNodesWithText("duzy.bin").onFirst().performTouchInput { longClick() }
        waitText("1 wybrane")
        rule.onAllNodesWithText("Więcej").onFirst().performClick()
        waitText("Kompresuj")
        rule.onAllNodesWithText("Kompresuj").onFirst().performClick()
        waitText("Format")
        screenshot("88-compress-dialog")
        rule.onAllNodesWithText("Kompresuj").let { it[it.fetchSemanticsNodes().size - 1] }.performClick()
        rule.waitUntil(15_000) {
            rule.onAllNodesWithTag("operation_dialog").fetchSemanticsNodes().isNotEmpty() || File(DIR).list()!!.any { it.endsWith(".zip") }
        }
        if (rule.onAllNodesWithTag("operation_dialog").fetchSemanticsNodes().isNotEmpty()) screenshot("89-operation-progress")
        rule.waitUntil(60_000) { rule.onAllNodesWithTag("operation_dialog").fetchSemanticsNodes().isEmpty() }
        assertTrue(File(DIR).list()!!.any { it.endsWith(".zip") })
    }
}
