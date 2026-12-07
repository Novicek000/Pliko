package app.pliko

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking

/** Puts the app past the first setup so tests start on the home screen. */
object TestPrep {
    val container get() = (InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PlikoApplication).container

    fun skipStartup() {
        runBlocking {
            container.settings.setOnboardingDone(true)
            container.settings.setIntroEveryLaunch(false)
            container.settings.setLastSeenVersion(BuildConfig.VERSION_NAME)
        }
    }

    fun shell(cmd: String): String {
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(cmd)
        return android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes().decodeToString() }
    }

    /** Screenshot for the CI artifacts (pulled from /sdcard/Download/pliko-ci). */
    fun screenshot(name: String) {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        android.os.SystemClock.sleep(400)
        val bmp = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        val dir = java.io.File("/sdcard/Download/pliko-ci").apply { mkdirs() }
        java.io.FileOutputStream(java.io.File(dir, "$name.png")).use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }
    }
}
