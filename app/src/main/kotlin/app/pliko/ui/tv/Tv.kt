package app.pliko.ui.tv

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import kotlinx.coroutines.delay
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.unit.dp
import app.pliko.BuildConfig
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch

/**
 * Android TV support. The TV APK (flavor "tv") is the same app; these helpers make it usable with a remote:
 * a clearly visible focus ring on everything focusable, the Menu key opening the screen's ⋮ menu, and the
 * arrow keys driving the players and viewers.
 */
object Tv {
    /** True in the TV build, and also when the phone build runs on a TV. */
    fun isTv(context: Context): Boolean {
        if (BuildConfig.TV) return true
        val ui = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        return ui?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    }

    private val menuEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 4)

    /** Presses of the remote's Menu key (the screen on top opens its ⋮ menu). */
    val menuKey: SharedFlow<Unit> get() = menuEvents

    /** Called by MainActivity for KEYCODE_MENU. */
    fun onMenuKey() {
        menuEvents.tryEmit(Unit)
    }

    fun isMenuKey(code: Int) = code == AndroidKeyEvent.KEYCODE_MENU
}

/** True on a TV: screens use it for remote-only touches (bigger focus targets, key hints). */
val LocalTv = staticCompositionLocalOf { false }

/**
 * A [FocusRequester] that takes focus as soon as its element is laid out, so a full-screen viewer or player
 * reacts to the remote right away. Call it inside the window (Dialog) that holds the element.
 */
@Composable
fun rememberInitialFocus(key: Any? = Unit): FocusRequester {
    val requester = remember { FocusRequester() }
    LaunchedEffect(key) {
        repeat(20) {
            if (runCatching { requester.requestFocus() }.isSuccess) return@LaunchedEffect
            delay(50)
        }
    }
    return requester
}

/** Opens this screen's menu when the remote's Menu key is pressed while [enabled]. */
@Composable
fun OnMenuKey(enabled: Boolean = true, action: () -> Unit) {
    val current = rememberUpdatedState(action)
    val on = rememberUpdatedState(enabled)
    LaunchedEffect(Unit) {
        Tv.menuKey.collect { if (on.value) current.value() }
    }
}

/**
 * Arrow/OK keys for a screen without list focus (players, viewers). Each lambda returns true when it used the key.
 * Runs before focus moves, so a screen can turn Left/Right into "previous/next" instead.
 */
fun Modifier.remoteKeys(
    onLeft: (() -> Boolean)? = null,
    onRight: (() -> Boolean)? = null,
    onUp: (() -> Boolean)? = null,
    onDown: (() -> Boolean)? = null,
    onCenter: (() -> Boolean)? = null,
    onPlayPause: (() -> Boolean)? = null,
): Modifier = onPreviewKeyEvent { e ->
    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
    if (BuildConfig.DEBUG) android.util.Log.d("PlikoTv", "remoteKeys ${e.key}")
    when (e.key) {
        Key.DirectionLeft -> onLeft?.invoke() ?: false
        Key.DirectionRight -> onRight?.invoke() ?: false
        Key.DirectionUp -> onUp?.invoke() ?: false
        Key.DirectionDown -> onDown?.invoke() ?: false
        Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> onCenter?.invoke() ?: false
        Key.MediaPlayPause, Key.MediaPlay, Key.MediaPause, Key.Spacebar -> onPlayPause?.invoke() ?: false
        Key.MediaFastForward -> onRight?.invoke() ?: false
        Key.MediaRewind -> onLeft?.invoke() ?: false
        else -> false
    }
}

/**
 * A single-line text field keeps Up/Down for itself; on a remote they must move to the next control
 * (the dialog's buttons), like on a TV keyboard-less form.
 */
@Composable
fun Modifier.arrowsLeaveField(): Modifier {
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    return onPreviewKeyEvent { e ->
        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (e.key) {
            Key.DirectionDown -> focus.moveFocus(androidx.compose.ui.focus.FocusDirection.Down)
            Key.DirectionUp -> focus.moveFocus(androidx.compose.ui.focus.FocusDirection.Up)
            else -> false
        }
    }
}

/** How long OK must be held on the remote for a long press. */
private const val REMOTE_LONG_PRESS_MS = 550L

/**
 * [combinedClickable] that also understands a held OK on a TV remote as a long press (select a file,
 * open a menu). Compose itself treats a held OK as a click.
 */
fun Modifier.plikoClickable(
    enabled: Boolean = true,
    onClickLabel: String? = null,
    role: androidx.compose.ui.semantics.Role? = null,
    onLongClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier = remoteLongPress(enabled, onClick, onLongClick).combinedClickable(
    enabled = enabled, onClickLabel = onClickLabel, role = role,
    onLongClickLabel = onLongClickLabel, onLongClick = onLongClick, onClick = onClick,
)

private fun Modifier.remoteLongPress(enabled: Boolean, onClick: () -> Unit, onLongClick: (() -> Unit)?): Modifier =
    if (!enabled || onLongClick == null) this else composed {
        val click = rememberUpdatedState(onClick)
        val long = rememberUpdatedState(onLongClick)
        // [0] = OK is down, [1] = the long press already fired for this press
        val state = remember { BooleanArray(2) }
        onPreviewKeyEvent { e ->
            if (e.key != Key.DirectionCenter && e.key != Key.Enter && e.key != Key.NumPadEnter) return@onPreviewKeyEvent false
            val n = e.nativeKeyEvent
            val held = n.isLongPress || n.eventTime - n.downTime >= REMOTE_LONG_PRESS_MS
            when (e.type) {
                KeyEventType.KeyDown -> {
                    if (n.repeatCount == 0) {
                        state[0] = true
                        state[1] = false
                    } else if (state[0] && !state[1] && held) {
                        state[1] = true
                        long.value?.invoke()
                    }
                    true
                }
                KeyEventType.KeyUp -> {
                    if (state[0] && !state[1]) {
                        if (held) long.value?.invoke() else click.value()
                    }
                    state[0] = false
                    true
                }
                else -> false
            }
        }
    }

/**
 * The default click indication: the usual ripple plus, while the element has focus (remote or keyboard),
 * a tinted fill and an accent outline, so it is obvious from the sofa what OK will press. Touch input never
 * focuses clickable elements, so phones look exactly as before.
 */
class FocusRingIndication(private val accent: Color) : IndicationNodeFactory {
    private val ripple = ripple()

    override fun create(interactionSource: InteractionSource): DelegatableNode =
        FocusRingNode(interactionSource, accent, ripple.create(interactionSource))

    override fun equals(other: Any?) = other is FocusRingIndication && other.accent == accent
    override fun hashCode() = accent.hashCode()
}

private class FocusRingNode(
    private val source: InteractionSource,
    private val accent: Color,
    rippleNode: DelegatableNode,
) : DelegatingNode(), DrawModifierNode {
    private var focused = false

    init {
        delegate(rippleNode)
    }

    override fun onAttach() {
        coroutineScope.launch {
            var count = 0
            source.interactions.collect { i ->
                when (i) {
                    is FocusInteraction.Focus -> count++
                    is FocusInteraction.Unfocus -> count--
                }
                val now = count > 0
                if (now != focused) {
                    focused = now
                    invalidateDraw()
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (!focused) return
        val stroke = 3.dp.toPx()
        // Round buttons get a round ring (a rounded square would be cut off by their circle clip).
        val round = kotlin.math.abs(size.width - size.height) < 2.dp.toPx()
        val radius = CornerRadius(if (round) size.minDimension / 2 else 14.dp.toPx())
        drawRoundRect(accent.copy(alpha = 0.16f), cornerRadius = radius)
        drawRoundRect(
            accent,
            topLeft = Offset(stroke / 2, stroke / 2),
            size = Size(size.width - stroke, size.height - stroke),
            cornerRadius = radius,
            style = Stroke(stroke),
        )
    }
}
