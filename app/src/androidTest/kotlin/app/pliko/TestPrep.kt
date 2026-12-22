package app.pliko

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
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

/**
 * With blur on, the home list scrolls under the tab bar, so "scrolled to" can still mean "behind the bar", where a
 * tap goes to the bar. Scrolls on like a person would, until [text] is above it.
 */
fun ComposeTestRule.liftAboveTabBar(text: String) {
    waitForIdle()
    val list = onAllNodesWithTag("home_list").onFirst()
    val bar = with(density) { 140.dp.toPx() }
    val hidden = onAllNodesWithText(text).onFirst().fetchSemanticsNode().boundsInRoot.bottom -
        (list.fetchSemanticsNode().boundsInRoot.bottom - bar)
    if (hidden <= 0f) return
    list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, hidden) }
    waitForIdle()
}

/** The copy of [text] furthest down the screen (split view shows the same names twice, and the bar's title again). */
fun ComposeTestRule.lowest(text: String): SemanticsNodeInteraction {
    val all = onAllNodesWithText(text)
    val tops = all.fetchSemanticsNodes().map { it.boundsInRoot.top }
    return all[tops.indices.maxBy { tops[it] }]
}
