package app.pliko

import android.os.ParcelFileDescriptor
import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.shizuku.FileService
import app.pliko.update.SilentUpdate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * A whole background update of Pliko with its own APK. Installing kills the app and this test with it, so it is left
 * out of the normal run: ci/emulator.sh starts it alone, then checks the installation and the notification.
 * The shell of UiAutomation stands in for Shizuku (same user, same command, same kind of pipe).
 */
@RunWith(AndroidJUnit4::class)
class SilentInstallTest {
    @Test
    fun updatesItself() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val updates = TestPrep.container.updates
        runBlocking { TestPrep.container.settings.setSilentUpdates(true) }
        updates.failedTag = null
        SilentUpdate.minVersionCode = BuildConfig.VERSION_CODE.toLong()
        FakeReleases(File(context.packageCodePath)).use { github ->
            updates.apiUrl = github.url
            val outcome = runBlocking {
                SilentUpdate.run(context) { apk ->
                    val command = FileService.installCommand(apk.length(), Process.myUid() / 100_000).joinToString(" ")
                    val (output, input) = instrumentation.uiAutomation.executeShellCommandRw(command)
                    SilentUpdate.feed(apk, input)
                    "1\n" + ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes().decodeToString() }
                }
            }
            fail("Still running after the installation: $outcome, ${updates.failedTag}")
        }
    }
}
