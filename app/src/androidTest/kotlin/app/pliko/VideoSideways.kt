package app.pliko

import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick

/** Turns the open video with its own rotation button (the controls must be shown) and waits for the new layout. */
fun ComposeTestRule.turnVideo(sideways: Boolean) {
    onNodeWithTag("video_rotate").performClick()
    waitUntil(15_000) {
        onAllNodesWithTag("video_player").fetchSemanticsNodes().firstOrNull()?.size
            ?.let { (it.width > it.height) == sideways } == true
    }
    waitForIdle()
}
