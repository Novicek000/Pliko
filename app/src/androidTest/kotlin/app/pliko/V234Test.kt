package app.pliko

import android.content.Intent
import android.os.SystemClock
import android.provider.DocumentsContract
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import app.pliko.core.storage.VolumeTools
import app.pliko.storage.SafFileSource
import app.pliko.storage.UsbDrives
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File
import java.util.regex.Pattern

/**
 * Pliko 2.3.4: USB drives that Android hides from apps (Pixel, Android 17). The emulator's SD card
 * plays the hidden drive: it is left out of the visible volumes and reached through the system picker.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class V234Test {
    companion object {
        @JvmStatic
        @BeforeClass
        fun prepare() {
            TestPrep.shell("appops set ${InstrumentationRegistry.getInstrumentation().targetContext.packageName} MANAGE_EXTERNAL_STORAGE allow")
            TestPrep.skipStartup()
        }
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val container get() = TestPrep.container
    private lateinit var uuid: String
    private val root get() = File("/storage/$uuid")
    private val dir get() = File(root, "AAC_Pliko234")

    @Before
    fun hideCard() {
        val vol = VolumeTools.parseVolumes(TestPrep.shell("sm list-volumes public")).firstOrNull { it.mounted && it.uuid != null }
        assumeTrue("mounted SD card", vol != null)
        uuid = vol!!.uuid!!
        if (!dir.isDirectory) {
            dir.mkdirs()
            File(dir, "hello.txt").writeText("Pliko 2.3.4")
        }
        UsbDrives.debugHiddenUuids = setOf(uuid)
        UsbDrives.debugPlugged = 1
        // The picker refuses the root of an SD card ("Can't use this folder"); on a real USB drive the
        // root is allowed. A folder on the card stands in for the drive here.
        UsbDrives.debugInitialUri = DocumentsContract.buildDocumentUri(UsbDrives.AUTHORITY, "$uuid:AAC_Pliko234")
    }

    @After
    fun reset() {
        // If the system folder picker (or its "Allow" dialog) is still open after a failure, close it: left on
        // top, it took every later test's taps and Back presses (V235, V255 failed after this one did).
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        repeat(4) {
            if (device.currentPackageName == context.packageName) return@repeat
            device.pressBack()
            device.waitForIdle(1_000)
        }
        UsbDrives.debugHiddenUuids = emptySet()
        UsbDrives.debugPlugged = null
        UsbDrives.debugInitialUri = null
        container.storageMonitor.refresh()
    }

    private fun waitFor(timeout: Long = 20_000, what: String, cond: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < end) {
            if (cond()) return
            SystemClock.sleep(300)
        }
        TestPrep.screenshot("234-fail-" + what.replace(' ', '-'))
        throw AssertionError("Timed out: $what")
    }

    private fun usbVolume() = container.storageMonitor.volumes.value.firstOrNull { it.sourceId == UsbDrives.sourceId(uuid) }

    @Test
    fun a_hiddenDriveAsksForAccessThenAppearsLikeInternalStorage() {
        // Start without access, as on a phone where the drive was never granted.
        context.contentResolver.persistedUriPermissions.forEach {
            runCatching { context.contentResolver.releasePersistableUriPermission(it.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        }
        container.storageMonitor.refresh()
        waitFor(what = "access card") { rule.onAllNodesWithTag("usb_access_card").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(container.storageMonitor.volumes.value.none { it.uuid == uuid })
        TestPrep.screenshot("234-usb-access")

        rule.onAllNodesWithTag("usb_access_card").onFirst().performClick()
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val useSel = By.res(Pattern.compile(".*:id/action_menu_select")).enabled(true)
        val allowSel = By.res("android:id/button1")
        // The picker redraws while it loads: look the buttons up again on each try (no stale objects).
        val end = SystemClock.uptimeMillis() + 40_000
        var pickerShot = false
        while (SystemClock.uptimeMillis() < end && !device.hasObject(allowSel)) {
            if (device.hasObject(useSel) && !pickerShot) { TestPrep.screenshot("234-picker"); pickerShot = true }
            runCatching { device.findObject(useSel)?.click() }
            device.wait(Until.hasObject(allowSel), 2_000)
        }
        assertTrue("'Allow' after 'Use this folder' in the system picker", device.hasObject(allowSel))
        val end2 = SystemClock.uptimeMillis() + 15_000
        while (SystemClock.uptimeMillis() < end2 && device.hasObject(allowSel)) {
            runCatching { device.findObject(allowSel)?.click() }
            device.wait(Until.gone(allowSel), 2_000)
        }

        waitFor(what = "usb volume") { usbVolume() != null }
        val v = usbVolume()!!
        assertTrue("drive size measured: ${v.totalBytes}", v.totalBytes > 0)
        assertTrue(v.isUsb && v.mounted && !v.needsAccess)
        waitFor(what = "access card gone") { rule.onAllNodesWithTag("usb_access_card").fetchSemanticsNodes().isEmpty() }
        rule.waitForIdle()
        TestPrep.screenshot("234-usb-drive")

        // Opens like the internal storage button.
        rule.onAllNodesWithText(v.label).onFirst().performClick()
        waitFor(what = "file on drive") { rule.onAllNodesWithText("hello.txt").fetchSemanticsNodes().isNotEmpty() }
        TestPrep.screenshot("234-usb-browser")
    }

    @Test
    fun b_fileOperationsOnHiddenDrive() {
        assumeTrue("access granted in a_", UsbDrives.grantedTrees(context).containsKey(uuid))
        val src = container.sources.get(UsbDrives.sourceId(uuid)) as SafFileSource
        assertTrue(src.list("/").any { it.name == "hello.txt" && !it.isDirectory })
        assertEquals("Pliko 2.3.4", src.openInput("/hello.txt").use { it.readBytes().decodeToString() })
        assertEquals("o 2.3.4", src.openInput("/hello.txt", 4).use { it.readBytes().decodeToString() })

        File(dir, "sub").deleteRecursively()
        File(dir, "moved.txt").delete()
        src.createDirectory("/sub")
        src.openOutput("/sub/a.txt").use { it.write("abc".toByteArray()) }
        assertEquals("abc", File(dir, "sub/a.txt").readText())
        src.openOutput("/sub/a.txt").use { it.write("x".toByteArray()) }
        assertEquals("overwrite truncates", "x", File(dir, "sub/a.txt").readText())
        assertEquals(1L, src.stat("/sub/a.txt")!!.size)

        val renamed = src.rename("/sub/a.txt", "b.txt")
        assertEquals("/sub/b.txt", renamed.path)
        assertTrue(src.moveWithin("/sub/b.txt", "/", "moved.txt"))
        assertTrue(File(dir, "moved.txt").isFile)
        src.delete("/moved.txt")
        src.delete("/sub")
        assertTrue(!File(dir, "moved.txt").exists() && !File(dir, "sub").exists())
        assertNotNull(src.space(probe = false))
    }
}
