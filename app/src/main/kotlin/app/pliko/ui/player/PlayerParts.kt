package app.pliko.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.Player
import kotlinx.coroutines.delay

/** What the player UIs show, read from the [Player] a few times a second. */
@Stable
class PlaybackUi {
    var position by mutableStateOf(0L)
    var duration by mutableStateOf(0L)
    var buffered by mutableStateOf(0L)
    var playing by mutableStateOf(false)
    /** Playing or about to (buffering); false when paused. */
    var wantsPlay by mutableStateOf(false)
    var buffering by mutableStateOf(false)
    var ended by mutableStateOf(false)
    var index by mutableStateOf(0)
    var count by mutableStateOf(0)
    var title by mutableStateOf("")
}

@Composable
fun rememberPlaybackUi(player: Player?): PlaybackUi {
    val ui = remember { PlaybackUi() }
    LaunchedEffect(player) {
        val p = player ?: return@LaunchedEffect
        while (true) {
            ui.position = p.currentPosition.coerceAtLeast(0)
            ui.duration = p.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
            ui.buffered = p.bufferedPosition.coerceAtLeast(0)
            ui.playing = p.isPlaying
            ui.wantsPlay = p.playWhenReady
            ui.buffering = p.playbackState == Player.STATE_BUFFERING && p.playWhenReady
            ui.ended = p.playbackState == Player.STATE_ENDED
            ui.index = p.currentMediaItemIndex
            ui.count = p.mediaItemCount
            ui.title = p.mediaMetadata.displayTitle?.toString() ?: p.currentMediaItem?.mediaMetadata?.displayTitle?.toString() ?: ""
            delay(200)
        }
    }
    return ui
}

/** "4:05", "1:02:33". */
fun formatTime(ms: Long): String {
    val s = (ms.coerceAtLeast(0) / 1000)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

/**
 * Seek bar in Pliko's style: rounded track, what is already buffered (network shares, clouds) a
 * lighter accent, the played part and a round thumb in the accent color. Tap or drag to seek.
 */
/** How far the remote's Left/Right jump in a seek bar or player. */
const val SEEK_STEP_MS = 10_000L

@Composable
fun SeekBar(
    position: Long,
    duration: Long,
    buffered: Long,
    accent: Color,
    track: Color,
    thumbRing: Color,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    onDragging: (Long?) -> Unit = {},
) {
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val dims = remember { floatArrayOf(1f, 0f) } // width, side padding (px); not state: read only by gestures
    val enabled = duration > 0
    fun fractionAt(x: Float) = ((x - dims[1]) / (dims[0] - 2 * dims[1]).coerceAtLeast(1f)).coerceIn(0f, 1f)
    val shown = dragFraction ?: if (enabled) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val bufferedFraction = if (enabled) (buffered.toFloat() / duration).coerceIn(0f, 1f) else 0f
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier.fillMaxWidth().height(36.dp)
            // Remote / keyboard: Left and Right jump 10 s.
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent { e ->
                if (!enabled || e.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onKeyEvent false
                val step = when (e.key) {
                    androidx.compose.ui.input.key.Key.DirectionLeft -> -SEEK_STEP_MS
                    androidx.compose.ui.input.key.Key.DirectionRight -> SEEK_STEP_MS
                    else -> return@onKeyEvent false
                }
                onSeek((position + step).coerceIn(0L, duration))
                true
            }
            .focusable(enabled)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(shown, 0f..1f)
                if (enabled) setProgress { v -> onSeek((v.coerceIn(0f, 1f) * duration).toLong()); true }
            }
            .testTag("seek_bar")
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures { o -> onSeek((fractionAt(o.x) * duration).toLong()) }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { o -> dragFraction = fractionAt(o.x); onDragging((dragFraction!! * duration).toLong()) },
                    onDragEnd = {
                        dragFraction?.let { onSeek((it * duration).toLong()) }
                        dragFraction = null
                        onDragging(null)
                    },
                    onDragCancel = { dragFraction = null; onDragging(null) },
                ) { change, _ ->
                    change.consume()
                    dragFraction = fractionAt(change.position.x)
                    onDragging((dragFraction!! * duration).toLong())
                }
            },
    ) {
        Canvas(Modifier.fillMaxWidth().height(36.dp)) {
            dims[0] = size.width
            val thumbR = 11.dp.toPx()
            dims[1] = thumbR
            val h = 8.dp.toPx()
            val left = thumbR
            val usable = size.width - 2 * thumbR
            val y = size.height / 2
            val r = CornerRadius(h / 2, h / 2)
            drawRoundRect(track, Offset(left, y - h / 2), Size(usable, h), r)
            if (bufferedFraction > 0f) drawRoundRect(accent.copy(alpha = 0.32f), Offset(left, y - h / 2), Size(usable * bufferedFraction, h), r)
            drawRoundRect(accent, Offset(left, y - h / 2), Size((usable * shown).coerceAtLeast(h), h), r)
            val cx = left + usable * shown
            if (focused) drawCircle(accent.copy(alpha = 0.3f), thumbR * 1.8f, Offset(cx, y))
            drawCircle(accent, thumbR, Offset(cx, y))
            drawCircle(thumbRing, thumbR * 0.45f, Offset(cx, y))
        }
    }
}
