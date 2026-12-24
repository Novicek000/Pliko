package app.pliko.ui.components

import app.pliko.ui.theme.glassOr
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.pliko.ui.theme.Pliko

/**
 * The app's dialog: a rounded card like the progress dialog, title, content and a row of
 * pill buttons ([DialogButton]). Same slots as Material's AlertDialog.
 */
@Composable
fun PlikoDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    properties: DialogProperties = DialogProperties(),
    /** Buttons one under another (confirm first), for long labels or three choices. */
    stacked: Boolean = false,
    /** For content with [SwitchingOptions]: keeps the card's top in place while its height changes, see [SwitchingOptions]. */
    room: DialogRoom? = null,
) {
    val colors = Pliko.colors
    Dialog(onDismissRequest = onDismissRequest, properties = properties) {
        SteadyTop(room, onDismissRequest) {
        Column(
            modifier.fillMaxWidth().glassOr(colors.card, 28.dp)
                .padding(start = 22.dp, end = 22.dp, top = 22.dp, bottom = 18.dp),
        ) {
            CompositionLocalProvider(LocalContentColor provides colors.text, LocalFieldContainer provides colors.search) {
                if (icon != null) {
                    // Same tinted tile as the progress dialog's icon.
                    Box(
                        Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(colors.accent.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) { icon() }
                    Spacer(Modifier.height(14.dp))
                }
                if (title != null) {
                    ProvideTextStyle(TextStyle(color = colors.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)) { title() }
                    Spacer(Modifier.height(12.dp))
                }
                if (text != null) {
                    Box(Modifier.weight(1f, fill = false)) {
                        ProvideTextStyle(TextStyle(color = colors.textSecondary, fontSize = 15.sp, lineHeight = 21.sp)) { text() }
                    }
                }
                Spacer(Modifier.height(18.dp))
                if (stacked) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        confirmButton()
                        dismissButton?.invoke()
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (dismissButton != null) Box(Modifier.weight(1f)) { dismissButton() }
                        Box(Modifier.weight(1f)) { confirmButton() }
                    }
                }
            }
        }
        }
    }
}

/**
 * The window stays as tall as the card can get, so it never resizes on the way. The card is in its middle, or rather
 * the tallest card with the same steady sets is, so its top stays put among them. A tap beside the card closes the dialog.
 */
@Composable
private fun SteadyTop(room: DialogRoom?, onDismiss: () -> Unit, card: @Composable () -> Unit) {
    if (room == null) return card()
    val dismiss by rememberUpdatedState(onDismiss)
    val edges = remember { IntArray(2) }
    Box(
        Modifier.pointerInput(Unit) { detectTapGestures { if (it.y < edges[0] || it.y > edges[1]) dismiss() } }
            .layout { measurable, constraints ->
                val p = measurable.measure(constraints)
                val window = (p.height + room.spare).coerceAtMost(maxOf(constraints.maxHeight, p.height))
                val top = ((window - p.height - room.steady) / 2).coerceAtLeast(0)
                edges[0] = top
                edges[1] = top + p.height
                layout(p.width, window) { p.place(0, top) }
            },
    ) { card() }
}

/** A pill button for [PlikoDialog]: grey, or accent when [primary] (red when [danger]). */
@Composable
fun DialogButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
    danger: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = Pliko.colors
    val container = when {
        !primary -> colors.search
        danger -> DangerRed
        else -> colors.accent
    }
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = container,
            contentColor = if (primary) colors.onAccent else colors.text,
            disabledContainerColor = colors.search,
            disabledContentColor = colors.textSecondary,
        ),
        elevation = null,
        contentPadding = PaddingValues(horizontal = 10.dp),
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) {
        ProvideTextStyle(TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium)) { content() }
    }
}

val DangerRed = Color(0xFFE5383B)

/** Round check mark like the selection circles in file lists. */
@Composable
fun PlikoCheck(checked: Boolean, modifier: Modifier = Modifier, size: androidx.compose.ui.unit.Dp = 24.dp) {
    Icon(
        if (checked) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
        contentDescription = null,
        tint = if (checked) Pliko.colors.accent else Pliko.colors.textSecondary,
        modifier = modifier.size(size),
    )
}

/** A whole tappable row with [PlikoCheck] and a label. */
@Composable
fun CheckRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(enabled = enabled) { onChange(!checked) }
            .padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlikoCheck(checked)
        Spacer(Modifier.width(12.dp))
        Text(text, color = if (enabled) Pliko.colors.text else Pliko.colors.textSecondary, fontSize = 15.sp, overflow = TextOverflow.Ellipsis)
    }
}

/** An on/off pill like the chips in Settings: accent fill when [selected]. */
@Composable
fun TogglePill(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Pliko.colors
    Row(
        modifier.clip(androidx.compose.foundation.shape.CircleShape)
            .background(if (selected) colors.accent else colors.search)
            .clickable(onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(
            text, color = if (selected) colors.onAccent else colors.text, fontSize = 14.sp,
            maxLines = 1, softWrap = false, overflow = TextOverflow.Visible,
        )
    }
}
