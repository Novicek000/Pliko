package app.pliko.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pliko.ui.theme.LocalMotion
import app.pliko.ui.theme.Motion
import app.pliko.ui.theme.Pliko
import app.pliko.ui.tv.remoteSlider
import kotlin.math.roundToInt

/** A few values on a scale (bitrate, resolution...): label on the left, the chosen value on the right, a slider below. */
@Composable
fun <T> StepSlider(
    title: String,
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    tag: String = "",
) {
    val index = options.indexOf(selected).coerceAtLeast(0)
    val last = options.lastIndex.toFloat()
    ValueSlider(
        title, label(options[index]), index.toFloat(), 0f..last, options.size - 2,
        { onSelect(options[it.roundToInt().coerceIn(0, options.lastIndex)]) }, modifier, tag,
    )
}

/** A labelled slider with its value on the right. [steps] as in Material's Slider (0 = continuous). */
@Composable
fun ValueSlider(
    title: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    tag: String = "",
    /** One press of an arrow on a remote moves by the range divided by this + 1. */
    remoteSteps: Int = steps,
) {
    val colors = Pliko.colors
    Column(modifier.fillMaxWidth().padding(top = 12.dp)) {
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = colors.textSecondary, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Text(
                valueText, color = colors.accent, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1,
                modifier = Modifier.padding(start = 8.dp).testTag(tag + "_value"),
            )
        }
        Slider(
            value = value, onValueChange = onChange, valueRange = range, steps = steps.coerceAtLeast(0),
            colors = SliderDefaults.colors(
                thumbColor = colors.accent, activeTrackColor = colors.accent, inactiveTrackColor = colors.search,
                activeTickColor = colors.onAccent.copy(alpha = 0.6f), inactiveTickColor = colors.textSecondary.copy(alpha = 0.5f),
            ),
            modifier = Modifier.remoteSlider(value, range, remoteSteps, onChange).testTag(tag),
        )
    }
}

/**
 * Single choice as pills of equal width that always fill the whole row, so nothing hangs at one side. As many per
 * row as fit; labels get a little smaller first if that keeps one more in the row. A shorter last row is stretched.
 */
@Composable
fun <T> EqualPills(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    if (options.isEmpty()) return
    val colors = Pliko.colors
    val measurer = rememberTextMeasurer()
    val style = LocalTextStyle.current.merge(TextStyle(fontSize = 15.sp, lineHeight = 20.sp, letterSpacing = 0.sp))
    val density = LocalDensity.current
    val labels = options.map { it.second }
    val widest = remember(labels, style, density) { with(density) { labels.maxOf { measurer.measure(it, style, softWrap = false).size.width }.toDp() } }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        /** Room for the text in a pill with [n] in a row. */
        fun room(n: Int): Dp = (maxWidth - PILL_GAP * (n - 1)) / n - PILL_PADDING * 2
        val fit = (options.size downTo 1).firstOrNull { room(it) >= widest * PILL_MIN_SCALE } ?: 1
        val rows = (options.size + fit - 1) / fit
        val columns = (options.size + rows - 1) / rows
        // Slightly less than exactly fitting, against rounding.
        val scale = (room(columns) / widest * 0.98f).coerceIn(PILL_MIN_SCALE * 0.95f, 1f)
        Column(verticalArrangement = Arrangement.spacedBy(PILL_GAP)) {
            options.chunked(columns).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(PILL_GAP)) {
                    row.forEach { (value, label) ->
                        val sel = value == selected
                        val bg by animateColorAsState(if (sel) colors.accent else colors.search, label = "pill")
                        val fg by animateColorAsState(if (sel) colors.onAccent else colors.text, label = "pill-text")
                        Box(
                            Modifier.weight(1f).clip(CircleShape).background(bg).clickable { onSelect(value) }
                                .semantics { this.selected = sel }
                                .heightIn(min = 40.dp).padding(horizontal = PILL_PADDING, vertical = 9.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text(label, color = fg, style = style, fontSize = style.fontSize * scale, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                    }
                }
            }
        }
    }
}

private val PILL_GAP = 8.dp
private val PILL_PADDING = 10.dp
private const val PILL_MIN_SCALE = 0.8f

/**
 * One full-width switch between a few options (built-in player / other app, video / audio): the parts always stay
 * side by side, even with big system fonts. [tag] names each part for the tests.
 */
@Composable
fun <T> SegmentedSwitch(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier, tag: (T) -> String = { "" }) {
    val colors = Pliko.colors
    Row(
        modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(CircleShape).background(colors.search).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { (value, label) ->
            val sel = value == selected
            val bg by animateColorAsState(if (sel) colors.accent else Color.Transparent, label = "seg_bg")
            val fg by animateColorAsState(if (sel) colors.onAccent else colors.text, label = "seg_fg")
            Box(
                Modifier.weight(1f).fillMaxHeight().clip(CircleShape).background(bg)
                    .clickable { if (!sel) onSelect(value) }
                    .semantics { this.selected = sel }
                    .padding(horizontal = 10.dp, vertical = 9.dp)
                    .testTag(tag(value)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label, color = fg, style = MaterialTheme.typography.labelLarge, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** Room a dialog keeps below its card for the tallest sets of options; every [SwitchingOptions] in it adds its own. */
class DialogRoom {
    private val parts = mutableListOf<MutableIntState>()
    internal val spare get() = parts.sumOf { it.intValue }
    internal fun part() = mutableIntStateOf(0).also { parts += it }
}

/**
 * Options that depend on a choice above them (the format in "Convert to"). The new set fades in while the height
 * glides to its size, and [room] tells the dialog how much taller it can still get: the dialog keeps its window that
 * tall from the start, so its top, the title and the choices never move when another one is picked. A choice may sit
 * in such a set itself (the formats behind the video / audio switch), with a second one below for its options.
 */
@Composable
fun <K> SwitchingOptions(all: List<K>, current: K, room: DialogRoom, content: @Composable (K) -> Unit) {
    val motion = LocalMotion.current
    val spare = remember(room) { room.part() }
    var shown by remember { mutableStateOf(current) }
    var previous by remember { mutableStateOf<K?>(null) }
    val progress = remember { Animatable(1f) }
    // Heights in pixels: where the running change started, and what is on the screen now.
    val heights = remember { IntArray(2) { -1 } }
    LaunchedEffect(current) {
        if (current == shown) return@LaunchedEffect
        progress.snapTo(0f)
        heights[0] = heights[1]
        previous = shown
        shown = current
        progress.animateTo(1f, tween(motion.ms(240), easing = Motion.Emphasized))
    }
    Layout(
        content = {
            all.forEach { k ->
                val visible = k == shown
                Box(
                    Modifier.fillMaxWidth().graphicsLayer {
                        alpha = if (visible) progress.value else (1f - 2f * progress.value).coerceAtLeast(0f)
                    }.then(
                        // The other sets are only measured: nobody may reach them, neither with a remote nor a screen reader.
                        if (visible) Modifier else Modifier.focusProperties { canFocus = false }.clearAndSetSemantics {},
                    ),
                ) { content(k) }
            }
        },
        modifier = Modifier.fillMaxWidth().clipToBounds(),
    ) { sets, constraints ->
        val p = progress.value
        val measured = sets.map { it.measure(constraints.copy(minHeight = 0)) }
        val target = measured.getOrNull(all.indexOf(shown))?.height ?: 0
        val from = heights[0].takeIf { it >= 0 } ?: target
        val height = from + ((target - from) * p).roundToInt()
        heights[1] = height
        spare.intValue = ((measured.maxOfOrNull { it.height } ?: 0) - height).coerceAtLeast(0)
        layout(constraints.maxWidth, height) {
            if (p < 0.5f) measured.getOrNull(all.indexOf(previous))?.place(0, 0)
            measured.getOrNull(all.indexOf(shown))?.place(0, 0, zIndex = 1f)
        }
    }
}
