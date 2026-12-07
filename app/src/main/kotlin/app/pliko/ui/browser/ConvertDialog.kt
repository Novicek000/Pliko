package app.pliko.ui.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pliko.R
import app.pliko.convert.ConvertFormats
import app.pliko.convert.ConvertKind
import app.pliko.convert.ConvertOptions
import app.pliko.convert.ConvertTarget
import app.pliko.ui.theme.Pliko

/** "Konwertuj": pick the target format and its quality. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConvertDialog(
    names: List<String>,
    kind: ConvertKind,
    onConfirm: (ConvertTarget, ConvertOptions) -> Unit,
    onDismiss: () -> Unit,
) {
    // Formats every chosen file already has are not offered ("JPG → JPG").
    val targets = remember(names, kind) {
        ConvertFormats.targets(kind).filter { t -> !names.all { ConvertFormats.sameFormat(it, t) } }
    }
    var target by remember { mutableStateOf(targets.first()) }
    var quality by remember { mutableIntStateOf(90) }
    var bitrate by remember { mutableIntStateOf(192) }
    var height by remember { mutableIntStateOf(0) }
    val colors = Pliko.colors

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.convert_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("convert_dialog")) {
                Text(
                    if (names.size == 1) names.first() else stringResource(R.string.selected_count, names.size),
                    color = colors.textSecondary, fontSize = 14.sp, maxLines = 1,
                    modifier = Modifier.padding(start = 4.dp, bottom = 10.dp),
                )
                targets.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        pair.forEach { t ->
                            ChoiceTile(
                                selected = target == t,
                                title = t.label,
                                subtitle = subtitle(kind, t),
                                onClick = { target = t },
                                modifier = Modifier.weight(1f).testTag("convert_${t.name}"),
                            )
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                if (target.hasQuality || (kind == ConvertKind.PDF && target == ConvertTarget.JPG)) {
                    Label(stringResource(R.string.convert_quality) + ": $quality")
                    Slider(
                        value = quality.toFloat(), onValueChange = { quality = it.toInt() }, valueRange = 40f..100f,
                        colors = SliderDefaults.colors(thumbColor = colors.accent, activeTrackColor = colors.accent),
                    )
                }
                if (target.hasBitrate) {
                    Label(stringResource(R.string.convert_bitrate))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ConvertFormats.BITRATES.filter { target != ConvertTarget.OPUS || it <= 256 }.forEach { b ->
                            Chip("$b kb/s", bitrate == b) { bitrate = b }
                        }
                    }
                }
                if (target == ConvertTarget.MP4) {
                    Label(stringResource(R.string.convert_resolution))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ConvertFormats.VIDEO_HEIGHTS.forEach { h ->
                            Chip(if (h == 0) stringResource(R.string.convert_original) else "${h}p", height == h) { height = h }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val br = if (target == ConvertTarget.OPUS) bitrate.coerceAtMost(256) else bitrate
                    onConfirm(target, ConvertOptions(quality = quality, bitrateKbps = br, videoHeight = height))
                },
                modifier = Modifier.testTag("convert_confirm"),
            ) { Text(stringResource(R.string.act_convert)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun subtitle(kind: ConvertKind, t: ConvertTarget): String? = when {
    kind == ConvertKind.IMAGE && t == ConvertTarget.PDF -> stringResource(R.string.convert_pdf_one)
    kind == ConvertKind.PDF -> stringResource(R.string.convert_pdf_pages)
    kind == ConvertKind.VIDEO && t.isAudio -> stringResource(R.string.convert_audio_only)
    else -> null
}

@Composable
private fun Label(text: String) {
    Text(text, color = Pliko.colors.textSecondary, fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 2.dp))
}

@Composable
private fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected, onClick = onClick, label = { Text(text) },
        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Pliko.colors.accent.copy(alpha = 0.18f)),
    )
}
