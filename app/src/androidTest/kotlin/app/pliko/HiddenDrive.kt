package app.pliko

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertTrue
import java.util.regex.Pattern

/** Steps shared by the tests in which the emulator's SD card plays a USB drive hidden from apps. */
object HiddenDrive {
    /** Taps "Use this folder" and "Allow" in the system folder picker that is opening. */
    fun allowInPicker() {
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
    }
}
