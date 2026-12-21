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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawOutline
import kotlinx.coroutines.flow.first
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
 * Android TV support. Since 2.6 there is one APK for phones and TVs: on a TV (or when switched on in
 * Settings → Wygląd) these helpers make it usable with a remote: a clearly visible focus ring on everything
 * focusable, the Menu key opening the screen's ⋮ menu, and the arrow keys driving the players and viewers.
 */
object Tv {
    /** True when Android says this device is a TV (Android TV / Google TV). */
    fun detected(context: Context): Boolean {
        val ui = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        if (ui?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION) return true
        val pm = context.packageManager
        return pm.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK) &&
            !pm.hasSystemFeature(android.content.pm.PackageManager.FEATURE_TOUCHSCREEN)
    }

    /** The TV interface is on: [choice] from Settings (null = automatic, then [detected]). */
    fun isTv(context: Context, choice: Boolean?): Boolean = choice ?: detected(context)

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

/**
 * Text fields on a TV: focusing a field with the arrows must not pop up the keyboard (it covers half the
 * screen while the person only passes by). The keyboard opens on OK. Phones keep the usual behaviour.
 */
@Composable
fun androidx.compose.foundation.text.KeyboardOptions.forRemote(): androidx.compose.foundation.text.KeyboardOptions =
    if (LocalTv.current) copy(showKeyboardOnFocus = false) else this

/**
 * OK on a focused text field opens the keyboard (with [forRemote] it does not open on focus alone). Android
 * itself also pops the keyboard up when a window with a focused editor gets focus on a big screen, so on a TV
 * the window is set to keep it hidden and a keyboard that shows on focus alone is closed again.
 */
@Composable
fun Modifier.okOpensKeyboard(): Modifier {
    if (!LocalTv.current) return this
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(view) {
        val window = (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
            ?: (view.context as? android.app.Activity)?.window
            ?: generateSequence(view.context) { (it as? android.content.ContextWrapper)?.baseContext }
                .filterIsInstance<android.app.Activity>().firstOrNull()?.window
        window?.let { w ->
            val adjust = w.attributes.softInputMode and android.view.WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST
            w.setSoftInputMode(adjust or android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        }
        onDispose {}
    }
    // Focus gained without OK: hide whatever opened the keyboard right after (focus, window, input start).
    val okPressed = remember { BooleanArray(1) }
    val focused = remember { androidx.compose.runtime.mutableStateOf(false) }
    LaunchedEffect(focused.value) {
        if (!focused.value) { okPressed[0] = false; return@LaunchedEffect }
        for (wait in longArrayOf(0, 120, 300, 600)) {
            delay(wait)
            if (okPressed[0]) return@LaunchedEffect
            keyboard?.hide()
        }
    }
    return onFocusChanged { focused.value = it.isFocused }
        .onPreviewKeyEvent { e ->
            if (e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter) {
                okPressed[0] = true
                if (e.type == KeyEventType.KeyUp) keyboard?.show()
            }
            false
        }
}

/**
 * An accent ring (and light tint) in [shape] while this element or the focusable inside it has focus.
 * For Material buttons, which draw only a faint focus layer of their own, and for elements whose
 * rounded shape the default ring of [FocusRingIndication] would not match (the search pill).
 */
@Composable
fun Modifier.focusRing(shape: androidx.compose.ui.graphics.Shape, padding: androidx.compose.ui.unit.Dp = 0.dp): Modifier {
    val accent = app.pliko.ui.theme.Pliko.colors.accent
    val focused = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    return this
        .onFocusChanged { focused.value = it.hasFocus }
        .drawWithFocusRing(focused, shape, accent, padding)
}

private fun Modifier.drawWithFocusRing(
    focused: androidx.compose.runtime.State<Boolean>,
    shape: androidx.compose.ui.graphics.Shape,
    accent: Color,
    padding: androidx.compose.ui.unit.Dp,
): Modifier = drawWithContent {
    drawContent()
    if (!focused.value) return@drawWithContent
    val stroke = 3.dp.toPx()
    val inset = stroke / 2 - padding.toPx()
    val ringSize = Size(size.width - inset * 2, size.height - inset * 2)
    val outline = shape.createOutline(ringSize, layoutDirection, this)
    translate(inset, inset) {
        drawOutline(outline, accent.copy(alpha = 0.18f))
        drawOutline(outline, accent, style = Stroke(stroke))
    }
}

/**
 * Sliders with a remote: Left/Right move the value one step (and save it, like lifting a finger), Up/Down
 * always leave the slider for the row above/below. Material's slider either ignored the arrows or kept
 * Up/Down for itself, so on a TV it could not be moved (Settings → update frequency).
 */
@Composable
fun Modifier.remoteSlider(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: (() -> Unit)? = null,
): Modifier {
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val current = rememberUpdatedState(value)
    val change = rememberUpdatedState(onValueChange)
    val finished = rememberUpdatedState(onValueChangeFinished)
    return this
        .focusRing(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
        .onPreviewKeyEvent { e ->
            val dir = when (e.key) {
                Key.DirectionLeft, Key.MediaRewind -> -1
                Key.DirectionRight, Key.MediaFastForward -> 1
                Key.DirectionUp, Key.DirectionDown -> 0
                else -> return@onPreviewKeyEvent false
            }
            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent true
            if (dir == 0) {
                focus.moveFocus(if (e.key == Key.DirectionUp) androidx.compose.ui.focus.FocusDirection.Up else androidx.compose.ui.focus.FocusDirection.Down)
                return@onPreviewKeyEvent true
            }
            val span = range.endInclusive - range.start
            val step = if (steps > 0) span / (steps + 1) else span / 20f
            val next = (current.value + dir * step).coerceIn(range.start, range.endInclusive)
            if (next != current.value) {
                change.value(next)
                finished.value?.invoke()
            }
            true
        }
}

/**
 * On a TV, puts the remote's focus on the first item inside this list or form as soon as it shows (and again
 * whenever [key] changes, e.g. another folder), instead of on the buttons of the top bar: those are one
 * press of Up above the first item. [ready] says when the items are there (a folder still loading).
 */
@Composable
fun Modifier.focusFirstOnTv(
    key: Any? = Unit,
    enabled: Boolean = true,
    ready: () -> Boolean = { true },
    /** An item to focus instead of the first one (the folder just left); may scroll to it first. */
    preferred: (suspend () -> FocusRequester?)? = null,
): Modifier {
    if (!LocalTv.current || !enabled) return this
    val requester = remember { FocusRequester() }
    val hasFocus = remember { androidx.compose.runtime.mutableStateOf(false) }
    val isReady = rememberUpdatedState(ready)
    val target = rememberUpdatedState(preferred)
    LaunchedEffect(key) {
        kotlinx.coroutines.withTimeoutOrNull(8_000) {
            androidx.compose.runtime.snapshotFlow { isReady.value() }.first { it }
        } ?: return@LaunchedEffect
        val item = target.value?.invoke()
        if (item != null) {
            requestUntilFocused(item, tries = 10) { hasFocus.value }
            if (hasFocus.value) return@LaunchedEffect
        }
        requestUntilFocused(requester) { hasFocus.value }
    }
    return this
        .onFocusChanged { hasFocus.value = it.hasFocus }
        .focusRequester(requester)
        .focusGroup()
}

/** Asks [requester] for focus until [focused] says it worked (the element may be composed a moment later). */
suspend fun requestUntilFocused(requester: FocusRequester, tries: Int = 40, focused: () -> Boolean) {
    repeat(tries) {
        runCatching { requester.requestFocus() }
        delay(50)
        if (focused()) return
    }
}
