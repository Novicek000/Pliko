package app.pliko.ui.components

import app.pliko.ui.theme.screenBackground
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.pliko.ui.theme.Pliko

/** Width classes for phones in landscape and tablets. */
object Adaptive {
    /** Wider than tall (landscape phone, most tablets held sideways). */
    @Composable fun landscape(): Boolean = LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }

    /** Enough width for a side rail instead of a bottom bar. */
    @Composable fun wide(): Boolean = LocalConfiguration.current.screenWidthDp >= 600
}

/**
 * Keeps forms and lists readable on wide screens: the content is centred and at most [maxWidth]
 * wide, while the background still fills the screen.
 */
@Composable
fun ReadableWidth(maxWidth: Dp = 760.dp, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().screenBackground(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = maxWidth).fillMaxWidth().fillMaxHeight()) { content() }
    }
}
