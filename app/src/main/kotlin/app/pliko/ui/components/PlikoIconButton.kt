package app.pliko.ui.components

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.pliko.ui.tv.focusRing

/**
 * Material's IconButton with a clearly visible accent ring while it has focus (TV remote, keyboard).
 * Material itself only draws a faint grey focus layer, hard to see from the sofa (⋮, search, home, back).
 */
@Composable
fun PlikoIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: IconButtonColors = IconButtonDefaults.iconButtonColors(),
    interactionSource: MutableInteractionSource? = null,
    content: @Composable () -> Unit,
) = IconButton(onClick, modifier.focusRing(CircleShape), enabled, colors, interactionSource, content)
