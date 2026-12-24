package app.pliko.ui.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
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
import app.pliko.ui.components.DialogRoom
import app.pliko.ui.components.EqualPills
import app.pliko.ui.components.SegmentedSwitch
import app.pliko.ui.components.StepSlider
import app.pliko.ui.components.SwitchingOptions
import app.pliko.ui.components.ValueSlider
import app.pliko.ui.theme.Pliko

/** "Konwertuj": pick the target format and its quality. */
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
    // A film can become another film or only its sound: two groups behind a switch, each remembers its own format.
    val groups = remember(targets, kind) {
        if (kind == ConvertKind.VIDEO) targets.partition { it.isVideo }.toList().filter { it.isNotEmpty() } else listOf(targets)
    }
    var group by remember { mutableIntStateOf(0) }
    val picked = remember(groups) { groups.map { it.first() }.toMutableStateList() }
    val target = picked[group]
    var quality by remember { mutableIntStateOf(90) }
    var bitrate by remember { mutableIntStateOf(192) }
    var height by remember { mutableIntStateOf(0) }
    var hevc by remember { mutableStateOf(false) }
    var gifSeconds by remember { mutableIntStateOf(10) }
    val colors = Pliko.colors
    val optionSets = remember(targets, kind) { targets.map { optionsFor(kind, it) }.distinct() }
    val groupOptions = remember(groups, kind) { groups.map { g -> g.map { optionsFor(kind, it) }.distinct() } }
    val room = remember { DialogRoom() }

    app.pliko.ui.components.PlikoDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("convert_card"),
        room = room,
        title = { Text(stringResource(R.string.convert_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("convert_dialog")) {
                // The name of a single file would only repeat what was just tapped.
                if (names.size > 1) {
                    Text(
                        stringResource(R.string.selected_count, names.size), color = colors.textSecondary, fontSize = 14.sp, maxLines = 1,
                        modifier = Modifier.padding(start = 4.dp, bottom = 10.dp),
                    )
                }
                if (groups.size > 1) {
                    SegmentedSwitch(
                        listOf(0 to stringResource(R.string.convert_group_video), 1 to stringResource(R.string.convert_group_audio)),
                        group, { group = it }, Modifier.padding(bottom = 9.dp), tag = { if (it == 0) "convert_group_video" else "convert_group_audio" },
                    )
                }
                SwitchingOptions(groups.indices.toList(), group, room, steady = listOf(group)) { g ->
                    FormatTiles(kind, groups[g], picked[g]) { picked[g] = it }
                }
                SwitchingOptions(optionSets, optionsFor(kind, target), room, steady = groupOptions[group]) { o ->
                    Column {
                        if (o.quality) {
                            ValueSlider(
                                stringResource(R.string.convert_quality), "$quality", quality.toFloat(), 40f..100f, 0,
                                { quality = it.toInt() }, tag = "convert_quality", remoteSteps = 11,
                            )
                        }
                        if (o.bitrates.isNotEmpty()) {
                            StepSlider(
                                stringResource(R.string.convert_bitrate), o.bitrates, bitrate.coerceAtMost(o.bitrates.last()),
                                { "$it kb/s" }, { bitrate = it }, tag = "convert_bitrate",
                            )
                        }
                        if (o.hevc) {
                            Label(stringResource(R.string.convert_codec))
                            EqualPills(
                                listOf(false to stringResource(R.string.convert_h264), true to stringResource(R.string.convert_h265)),
                                hevc, { hevc = it },
                            )
                        }
                        // Scales go from the smallest picture to the largest (the original size).
                        if (o.gif) {
                            StepSlider(
                                stringResource(R.string.convert_resolution), ConvertFormats.GIF_HEIGHTS.sorted(),
                                height.takeIf { it in ConvertFormats.GIF_HEIGHTS } ?: 480, { "${it}p" }, { height = it }, tag = "convert_gif_height",
                            )
                            StepSlider(
                                stringResource(R.string.convert_gif_length), ConvertFormats.GIF_SECONDS, gifSeconds,
                                { "$it s" }, { gifSeconds = it }, tag = "convert_gif_length",
                            )
                        }
                        if (o.resolution) {
                            StepSlider(
                                stringResource(R.string.convert_resolution), ConvertFormats.VIDEO_HEIGHTS.sortedBy { if (it == 0) Int.MAX_VALUE else it },
                                height, { if (it == 0) stringResource(R.string.convert_original) else "${it}p" }, { height = it }, tag = "convert_resolution",
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            app.pliko.ui.components.DialogButton(primary = true, 
                onClick = {
                    val br = if (target == ConvertTarget.OPUS) bitrate.coerceAtMost(256) else bitrate
                    val h = if (target == ConvertTarget.GIF) height.takeIf { it in ConvertFormats.GIF_HEIGHTS } ?: 480 else height
                    onConfirm(target, ConvertOptions(quality = quality, bitrateKbps = br, videoHeight = h, hevc = hevc && target.hasHevc, gifSeconds = gifSeconds))
                },
                modifier = Modifier.testTag("convert_confirm"),
            ) { Text(stringResource(R.string.act_convert)) }
        },
        dismissButton = { app.pliko.ui.components.DialogButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** The formats of one group: three in a row for films, which have the most (all must fit without scrolling), else two. A shorter last row is stretched. */
@Composable
private fun FormatTiles(kind: ConvertKind, targets: List<ConvertTarget>, selected: ConvertTarget, onSelect: (ConvertTarget) -> Unit) {
    val columns = if (kind == ConvertKind.VIDEO) 3 else 2
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val titleSize = tileTitleSize(targets.map { it.label }, (maxWidth - 6.dp * (columns - 1)) / columns)
        Column {
            targets.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max).padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { t ->
                        ChoiceTile(
                            selected = selected == t,
                            title = t.label,
                            titleSize = titleSize,
                            subtitle = subtitle(kind, t),
                            onClick = { onSelect(t) },
                            modifier = Modifier.weight(1f).fillMaxHeight().testTag("convert_${t.name}"),
                        )
                    }
                }
            }
        }
    }
}

/** What can be set for a target; formats with the same settings share one set. */
private data class OptionSet(val quality: Boolean, val bitrates: List<Int>, val hevc: Boolean, val gif: Boolean, val resolution: Boolean)

private fun optionsFor(kind: ConvertKind, t: ConvertTarget) = OptionSet(
    quality = t.hasQuality || (kind == ConvertKind.PDF && t == ConvertTarget.JPG),
    bitrates = if (t.hasBitrate) ConvertFormats.BITRATES.filter { t != ConvertTarget.OPUS || it <= 256 } else emptyList(),
    hevc = t.hasHevc,
    gif = t == ConvertTarget.GIF,
    resolution = t.isVideo && t != ConvertTarget.GIF,
)

@Composable
private fun subtitle(kind: ConvertKind, t: ConvertTarget): String? = when {
    kind == ConvertKind.IMAGE && t == ConvertTarget.PDF -> stringResource(R.string.convert_pdf_one)
    kind == ConvertKind.PDF && t == ConvertTarget.DOCX -> stringResource(R.string.convert_docx_text)
    kind == ConvertKind.PDF && t == ConvertTarget.PPTX -> stringResource(R.string.convert_pptx_pages)
    kind == ConvertKind.PDF -> stringResource(R.string.convert_pdf_pages)
    kind == ConvertKind.OFFICE -> stringResource(R.string.convert_office_pdf)
    kind == ConvertKind.VIDEO && t == ConvertTarget.GIF -> stringResource(R.string.convert_gif_sub)
    else -> null
}

@Composable
private fun Label(text: String) {
    Text(text, color = Pliko.colors.textSecondary, fontSize = 14.sp, modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 8.dp))
}
