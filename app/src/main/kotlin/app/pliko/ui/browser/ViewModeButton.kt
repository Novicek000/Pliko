package app.pliko.ui.browser

import app.pliko.ui.tv.remoteSlider
import app.pliko.ui.tv.plikoClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.ViewHeadline
import androidx.compose.material.icons.filled.ViewModule
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import app.pliko.R
import app.pliko.data.AppSettings
import app.pliko.data.Settings
import app.pliko.data.ViewMode
import app.pliko.ui.theme.Pliko
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

fun ViewMode.icon(): ImageVector = when (this) {
    ViewMode.LIST -> Icons.AutoMirrored.Filled.List
    ViewMode.COMPACT -> Icons.Default.ViewHeadline
    ViewMode.GRID -> Icons.Default.GridView
    ViewMode.GALLERY -> Icons.Default.ViewModule
}

@Composable
fun ViewMode.label(): String = stringResource(
    when (this) {
        ViewMode.LIST -> R.string.view_mode_list
        ViewMode.COMPACT -> R.string.view_mode_compact
        ViewMode.GRID -> R.string.view_mode_grid
        ViewMode.GALLERY -> R.string.view_mode_gallery
    }
)

/**
 * The toolbar's view button. A tap moves to the next layout (List → Compact → Grid → Gallery);
 * a long press opens a small panel under it with all layouts and an item size slider.
 * The icon shows the layout a tap switches to.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ViewModeButton(settings: Settings, store: AppSettings) {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    var panel by remember { mutableStateOf(false) }
    val colors = Pliko.colors
    Box {
        Box(
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .plikoClickable(
                    role = Role.Button,
                    onLongClickLabel = stringResource(R.string.view_options),
                    onLongClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        panel = true
                    },
                    onClick = { scope.launch { store.cycleViewMode() } },
                )
                .testTag("view_mode_button"),
            contentAlignment = Alignment.Center,
        ) {
            val next = settings.viewMode.next()
            Icon(next.icon(), stringResource(R.string.view_switch_to, next.label()), tint = colors.text)
        }
        DropdownMenu(
            expanded = panel,
            onDismissRequest = { panel = false },
            shape = RoundedCornerShape(18.dp),
            containerColor = colors.card,
            offset = DpOffset((-8).dp, 0.dp),
            modifier = Modifier.padding(horizontal = 6.dp).testTag("view_panel"),
        ) {
            ViewPanel(settings, store)
        }
    }
}

@Composable
private fun ViewPanel(settings: Settings, store: AppSettings) {
    val scope = rememberCoroutineScope()
    val colors = Pliko.colors
    val mode = settings.viewMode
    Column(Modifier.width(288.dp).padding(horizontal = 14.dp, vertical = 6.dp)) {
        Text(
            stringResource(R.string.view_layout),
            color = colors.textSecondary,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ViewMode.entries.forEach { m ->
                val selected = m == mode
                Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (selected) colors.accent.copy(alpha = 0.14f) else colors.search)
                        .clickable(role = Role.RadioButton) { scope.launch { store.setViewMode(m) } }
                        .padding(vertical = 10.dp, horizontal = 2.dp)
                        .testTag("view_mode_" + m.name.lowercase()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(m.icon(), null, tint = if (selected) colors.accent else colors.text, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.height(4.dp))
                    Text(
                        m.label(),
                        color = if (selected) colors.accent else colors.text,
                        style = MaterialTheme.typography.labelSmall,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Text(
            stringResource(R.string.view_item_size),
            color = colors.textSecondary,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(start = 4.dp),
        )
        // Keyed on the layout: each one remembers its own size.
        var step by remember(mode) { mutableIntStateOf(settings.viewSize(mode)) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Image, null, tint = colors.textSecondary, modifier = Modifier.size(16.dp))
            Slider(
                value = step.toFloat(),
                onValueChange = {
                    val v = it.roundToInt().coerceIn(0, ViewMode.MAX_SIZE)
                    if (v != step) {
                        step = v
                        // Applied live, so the list behind the panel shows the new size while dragging.
                        scope.launch { store.setViewSize(mode, v) }
                    }
                },
                valueRange = 0f..ViewMode.MAX_SIZE.toFloat(),
                steps = ViewMode.MAX_SIZE - 1,
                colors = SliderDefaults.colors(
                    thumbColor = colors.accent, activeTrackColor = colors.accent,
                    inactiveTrackColor = colors.search,
                    activeTickColor = colors.onAccent.copy(alpha = 0.6f), inactiveTickColor = colors.textSecondary.copy(alpha = 0.5f),
                ),
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                    .remoteSlider(step.toFloat(), 0f..ViewMode.MAX_SIZE.toFloat(), ViewMode.MAX_SIZE - 1, {
                        val v = it.roundToInt().coerceIn(0, ViewMode.MAX_SIZE)
                        if (v != step) {
                            step = v
                            scope.launch { store.setViewSize(mode, v) }
                        }
                    }).testTag("view_size_slider"),
            )
            Icon(Icons.Default.Image, null, tint = colors.textSecondary, modifier = Modifier.size(26.dp))
        }
    }
}
