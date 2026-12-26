package app.pliko

import android.os.SystemClock
import android.provider.DocumentsContract
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.core.storage.PublicVolume
import app.pliko.core.storage.VolumeTools
import app.pliko.storage.UsbDrives
import app.pliko.transfer.Transfers
import app.pliko.ui.Screen
import org.junit.After
import org.junit.Assert.assertEquals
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

/**
 * Pliko 2.6.9: "Wysuń bezpiecznie" must not close the app. While unmounting a drive Android kills every
 * process that has a file open on it, so a mistake here ends the whole test run ("Process crashed").
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class V269Test {
    companion object {
        @JvmStatic
        @BeforeClass
        fun prepare() = TestPrep.skipStartup()
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val container get() = TestPrep.container
    private val monitor get() = container.storageMonitor
    private lateinit var card: PublicVolume
    private val root get() = File("/storage/${card.uuid}")

    private fun volumes() = VolumeTools.parseVolumes(TestPrep.shell("sm list-volumes public"))

    @Before
    fun setUp() {
        val vol = volumes().firstOrNull { it.mounted && it.uuid != null }
        assumeTrue("mounted SD card", vol != null)
        card = vol!!
        container.volumeAdmin.debugShell = { script -> runScript(script) }
        waitFor("home") { rule.onAllNodesWithText("Pamięć urządzenia").fetchSemanticsNodes().isNotEmpty() }
    }

    @After
    fun mountAgain() {
        if (!::card.isInitialized) return
        container.volumeAdmin.debugShell = null
        UsbDrives.debugHiddenUuids = emptySet()
        UsbDrives.debugPlugged = null
        UsbDrives.debugInitialUri = null
        if (volumes().none { it.id == card.id && it.mounted }) TestPrep.shell("sm mount ${card.id}")
        waitFor("card mounted again") { volumes().any { it.id == card.id && it.mounted } }
        monitor.refresh()
        waitFor("card listed again") { monitor.volumes.value.any { it.uuid == card.uuid && it.mounted } }
    }

    /** Runs a whole script with shell rights, as Shizuku would. */
    private fun runScript(script: String): Pair<Int, String> {
        val file = File("/sdcard/Download/pliko-269.sh")
        file.writeText("( $script\n) 2>&1\necho __EXIT:$?\n")
        val out = TestPrep.shell("sh ${file.absolutePath}").lines()
        val code = out.lastOrNull { it.startsWith("__EXIT:") }?.removePrefix("__EXIT:")?.trim()?.toIntOrNull() ?: -1
        return code to out.filterNot { it.startsWith("__EXIT:") }.joinToString("\n")
    }

    private fun waitFor(what: String, timeout: Long = 30_000, cond: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < end) {
            if (cond()) return
            SystemClock.sleep(200)
        }
        TestPrep.screenshot("269-fail-" + what.replace(' ', '-'))
        throw AssertionError("Timed out: $what")
    }

    private fun texts(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().size

    private fun navigator() = MainActivity.debugNavigator!!

    private fun ejectAndExpectHome() {
        waitFor("eject button") { texts("Wysuń bezpiecznie") > 0 }
        rule.waitForIdle()
        SystemClock.sleep(1_000) // the button works once Shizuku / root was checked
        rule.onAllNodesWithText("Wysuń bezpiecznie").onFirst().performClick()
        waitFor("unmounted", 60_000) { volumes().none { it.id == card.id && it.mounted } }
        waitFor("home screen") { navigator().current == Screen.Home && texts("Pamięć urządzenia") > 0 }
        SystemClock.sleep(3_000) // late broadcasts, and Android ending the processes that still use the drive
        TestPrep.screenshot("269-home-after-eject")
        assertEquals(1, navigator().stack.size)
        assertTrue(monitor.volumes.value.none { it.isRemovable })
    }

    /** A pendrive on a Pixel: hidden from apps, read through the system's documents provider. */
    @Test
    fun a_ejectingHiddenDriveGoesHome() {
        val uuid = card.uuid!!
        File(root, "AAC_Pliko234").mkdirs()
        File(root, "AAC_Pliko234/hello.txt").writeText("Pliko")
        UsbDrives.debugHiddenUuids = setOf(uuid)
        UsbDrives.debugPlugged = 1
        if (uuid !in UsbDrives.grantedTrees(rule.activity)) {
            UsbDrives.debugInitialUri = DocumentsContract.buildDocumentUri(UsbDrives.AUTHORITY, "$uuid:AAC_Pliko234")
            monitor.refresh()
            waitFor("access card") { rule.onAllNodesWithTag("usb_access_card").fetchSemanticsNodes().isNotEmpty() }
            rule.onAllNodesWithTag("usb_access_card").onFirst().performClick()
            HiddenDrive.allowInPicker()
        }
        monitor.refresh()
        waitFor("hidden drive") { monitor.volumes.value.any { it.sourceId == UsbDrives.sourceId(uuid) } }
        waitFor("manage button") { rule.onAllNodesWithContentDescription("Zarządzaj nośnikiem").fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithContentDescription("Zarządzaj nośnikiem").onFirst().performClick()
        // Android reports every step of unmounting, and each report makes Pliko look at the drives again. A real
        // drive is slow and those looks take long; here many quick ones do the same. In 2.6.8 this ended the app.
        val stop = java.util.concurrent.atomic.AtomicBoolean()
        val looks = List(4) { Thread { while (!stop.get()) runCatching { container.storage.volumes(includeUnmounted = true) } }.apply { start() } }
        try {
            ejectAndExpectHome()
        } finally {
            stop.set(true)
            looks.forEach { it.join() }
        }
    }

    /**
     * An ISO from the drive is still open underneath the drive's own screen: Pliko keeps such a file open while
     * it is browsed, and in 2.6.8 Android closed the app for it.
     */
    @Test
    fun b_ejectingDriveWithOpenArchiveGoesHome() {
        val iso = File(root, "AAC_open.iso")
        app.pliko.core.archive.IsoWriter("open").apply {
            add("in-iso.txt", false, 1, 0) { "x".byteInputStream() }
        }.write(iso)
        monitor.refresh()
        waitFor("card") { monitor.volumes.value.any { it.uuid == card.uuid && it.mounted } }
        val volume = monitor.volumes.value.first { it.uuid == card.uuid }
        rule.runOnUiThread { navigator().push(Screen.Browser(volume.path, "Karta", autoOpen = iso.path)) }
        waitFor("open archive") { texts("in-iso.txt") > 0 }
        rule.runOnUiThread { navigator().push(Screen.Volume(volume.key, "Karta")) }
        ejectAndExpectHome()
    }

    /** While files are being copied from the drive, ejecting it is refused and nothing is broken off. */
    @Test
    fun c_driveInUseIsNotEjected() {
        val file = File(root, "AAC_used.txt").apply { writeText("used") }
        monitor.refresh()
        waitFor("card") { monitor.volumes.value.any { it.uuid == card.uuid && it.mounted } }
        val volume = monitor.volumes.value.first { it.uuid == card.uuid }
        rule.runOnUiThread { navigator().push(Screen.Volume(volume.key, "Karta")) }
        waitFor("eject button") { texts("Wysuń bezpiecznie") > 0 }
        SystemClock.sleep(1_000)
        file.inputStream().use {
            Transfers.update(rule.activity, "Kopiowanie", "AAC_used.txt", 0.5f) {}
            Transfers.sendToBackground()
            try {
                rule.waitForIdle()
                rule.onAllNodesWithText("Wysuń bezpiecznie").onFirst().performClick()
                SystemClock.sleep(3_000)
                assertTrue("still mounted", volumes().any { v -> v.id == card.id && v.mounted })
                assertTrue(navigator().current is Screen.Volume)
                assertTrue(UsbDrives.ejecting.isEmpty())
            } finally {
                Transfers.finish()
            }
        }
        // The copy has ended: now it works.
        ejectAndExpectHome()
    }

    /** The safety net of the eject script: an app that Android ended is started again, a living one is left alone. */
    @Test
    fun d_endedAppIsStartedAgain() {
        val device = androidx.test.uiautomator.UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val other = "com.android.settings/.Settings"
        assertEquals(0 to "done", runScript(VolumeTools.keepAppOpen("echo done", android.os.Process.myPid(), other)).let { it.first to it.second.trim() })
        SystemClock.sleep(6_000)
        assertEquals(rule.activity.packageName, device.currentPackageName)
        runScript(VolumeTools.keepAppOpen("echo done", 999_999_999, other))
        try {
            waitFor("started app") { device.currentPackageName == "com.android.settings" }
        } finally {
            TestPrep.shell("am force-stop com.android.settings")
            waitFor("Pliko on top") { device.currentPackageName == rule.activity.packageName || run { TestPrep.shell("am start -n ${rule.activity.packageName}/app.pliko.MainActivity"); SystemClock.sleep(1_000); false } }
        }
    }
}
