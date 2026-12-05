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
}
