package app.pliko.ui.browser

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pliko.core.fs.FileEntry
import app.pliko.ui.components.FileIcon
import app.pliko.ui.theme.Pliko
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Dragging selected files: hold a selected item and the whole selection sticks to the finger.
 * Holding it over a folder for a moment opens that folder (also in the other pane of split view),
 * and lifting the finger asks whether to move or copy the items into the folder under it or into the pane's current folder.
 *
 * There is one drag for the whole app (hosted around all screens in MainActivity), so the files stay under the finger
 * while the user goes back to the home screen, opens another location (e.g. a USB drive) or even visits Settings.
 * Every drop target carries the [DropHandler] of the browser screen it belongs to, so a drop is handled by
 * the screen it lands on, not by the (maybe already closed) screen the files came from.
 */
class FileDrag {
    var items by mutableStateOf<List<FileEntry>>(emptyList())
        private set
    var fromPane by mutableStateOf<PaneState?>(null)
        private set
    /** Finger position in root coordinates. */
    var pointer by mutableStateOf(Offset.Zero)
        private set
    val active: Boolean get() = items.isNotEmpty()

    internal var pointerId: PointerId? = null
    private var moved = false
    private var startPos = Offset.Zero
    /** Set right after a drag ends, so the release isn't also taken as a tap on the item. */
    private var endedAt = 0L

    internal val folders = mutableStateMapOf<Any, DropTarget>()
    internal val panes = mutableStateMapOf<Any, PaneTarget>()
    /** The part of each pane's list that isn't under a glass bar: a folder hidden there must not take the files. */
    internal val visible = mutableStateMapOf<PaneState, Rect>()

    var hover by mutableStateOf<DropTarget?>(null)
        private set

    class DropTarget(val pane: PaneState, val entry: FileEntry, val bounds: Rect, val handler: DropHandler)
    /** [nested]: a pane of a screen shown inside a split pane (an archive); it covers that pane, so it wins. */
    class PaneTarget(val pane: PaneState, val bounds: Rect, val nested: Boolean = false, val handler: DropHandler)
    /** Something outside a file list (a storage card on the home screen...) that opens when the files rest on it. */
    class SpringTarget(val bounds: Rect, val open: () -> Unit)

    internal val springs = mutableStateMapOf<Any, SpringTarget>()
    var hoverSpring by mutableStateOf<Any?>(null)
        private set

    /** Keeps an archive open while its files are carried, even after its screen closes. */
    var holdSource: (String) -> Unit = {}
    var releaseSource: (String) -> Unit = {}
    private var heldSource: String? = null

    /** Where a drop happens: a folder, or a pane's current folder. */
    /** [held]: an archive kept open for this drop; the screen handling it gives it back with [releaseSource]. */
    data class Drop(val items: List<FileEntry>, val from: PaneState, val to: PaneState, val dir: String, val held: String? = null)


    fun recentlyEnded() = SystemClock.uptimeMillis() - endedAt < 400

    fun start(pane: PaneState, at: Offset) {
        val sel = pane.selection.values.toList()
        if (sel.isEmpty()) return
        fromPane = pane
        items = sel
        pointer = at
        startPos = at
        moved = false
        pointerId = null
        heldSource = pane.source?.id?.also(holdSource)
    }

    fun move(to: Offset) {
        if (!active) return
        pointer = to
        if ((to - startPos).getDistance() > 12f) moved = true
        val dragged = items.map { it.path }.toSet()
        hover = folders.values.firstOrNull { it.bounds.contains(to) && visible[it.pane]?.contains(to) != false && it.entry.path !in dragged }
        hoverSpring = if (hover == null) springs.entries.firstOrNull { it.value.bounds.contains(to) }?.key else null
    }

    fun end(drop: Boolean) {
        if (!active) return
        val from = fromPane
        val list = items
        val target = hover
        items = emptyList()
        fromPane = null
        hover = null
        hoverSpring = null
        pointerId = null
        val held = heldSource
        heldSource = null
        endedAt = SystemClock.uptimeMillis()
        val (d, handler) = (if (!drop || !moved || from == null) null else when {
            target != null -> Drop(list, from, target.pane, target.entry.path, held) to target.handler
            else -> panes.values.filter { it.bounds.contains(pointer) }.maxByOrNull { if (it.nested) 1 else 0 }
                ?.takeIf { !it.pane.isPicker && it.pane.source != null }
                ?.let { Drop(list, from, it.pane, it.pane.path, held) to it.handler }
        })
            // Dropping where the items already are does nothing.
            ?.takeUnless { (d, _) -> d.to === d.from && list.all { (it.parentPath ?: "") == d.dir } }
            ?: run { held?.let(releaseSource); return }
        handler.onDrop(d)
    }

    internal fun springOpen() {
        val key = hoverSpring ?: return
        val t = springs[key] ?: return
        hoverSpring = null
        t.open()
    }
}

/** What a browser screen does with files dropped on it, and how it opens a folder the files rest on. */
interface DropHandler {
    fun onDrop(d: FileDrag.Drop)
    fun onSpringOpen(pane: PaneState, entry: FileEntry)
}

val LocalFileDrag = staticCompositionLocalOf<FileDrag?> { null }

/** The [DropHandler] of the browser screen around; set also inside a screen shown in a split pane (an archive). */
val LocalDropHandler = staticCompositionLocalOf<DropHandler?> { null }

/** Lets a selected item start a drag with a long press. */
fun Modifier.dragSource(pane: PaneState, entry: FileEntry, enabled: Boolean): Modifier = composed {
    val drag = LocalFileDrag.current ?: return@composed this
    if (!enabled) return@composed this
    val haptics = LocalHapticFeedback.current
    var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    this
        .onGloballyPositioned { coords = it }
        .pointerInput(pane, entry.path) {
            detectDragGesturesAfterLongPress(
                onDragStart = { local ->
                    val root = coords?.takeIf { it.isAttached }?.localToRoot(local) ?: return@detectDragGesturesAfterLongPress
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    drag.start(pane, root)
                },
                onDrag = { change, _ -> change.consume() },
                // The drag itself is followed by [FileDragHost], which outlives this row.
                onDragEnd = {},
                onDragCancel = {},
            )
        }
}

/** Registers a folder row as a drop target. */
fun Modifier.dropTarget(pane: PaneState, entry: FileEntry): Modifier = composed {
    val drag = LocalFileDrag.current ?: return@composed this
    val handler = LocalDropHandler.current ?: return@composed this
    if (!entry.isDirectory) return@composed this
    val key = remember(pane, entry.path) { Any() }
    DisposableEffect(key) { onDispose { drag.folders.remove(key) } }
    this.onGloballyPositioned { drag.folders[key] = FileDrag.DropTarget(pane, entry, it.boundsInRoot(), handler) }
}

/** Tells the drag which part of a pane's list is really in sight: without [above] and [below], covered by bars. */
fun Modifier.listArea(pane: PaneState, above: Dp, below: Dp): Modifier = composed {
    val drag = LocalFileDrag.current ?: return@composed this
    val density = LocalDensity.current
    DisposableEffect(pane) { onDispose { drag.visible.remove(pane) } }
    this.onGloballyPositioned {
        val b = it.boundsInRoot()
        drag.visible[pane] = with(density) { Rect(b.left, b.top + above.toPx(), b.right, b.bottom - below.toPx()) }
    }
}

/** Registers a whole pane as a drop target (drops into its current folder). */
fun Modifier.paneDropTarget(index: Int, pane: PaneState, nested: Boolean = false): Modifier = composed {
    val drag = LocalFileDrag.current ?: return@composed this
    val handler = LocalDropHandler.current ?: return@composed this
    val key = remember(index, nested) { Any() }
    DisposableEffect(key) { onDispose { drag.panes.remove(key) } }
    this.onGloballyPositioned { drag.panes[key] = FileDrag.PaneTarget(pane, it.boundsInRoot(), nested, handler) }
}

/**
 * Opens [onOpen] when carried files rest on this element for a moment (a storage card or a location
 * on the home screen), so files can be taken anywhere without letting go of them.
 */
fun Modifier.springOpenTarget(onOpen: () -> Unit): Modifier = composed {
    val drag = LocalFileDrag.current ?: return@composed this
    val key = remember { Any() }
    val open = androidx.compose.runtime.rememberUpdatedState(onOpen)
    DisposableEffect(key) { onDispose { drag.springs.remove(key) } }
    val highlight = drag.active && drag.hoverSpring === key
    this
        .onGloballyPositioned { drag.springs[key] = FileDrag.SpringTarget(it.boundsInRoot()) { open.value() } }
        .then(if (highlight) Modifier.border(2.dp, Pliko.colors.accent, RoundedCornerShape(20.dp)) else Modifier)
}

/**
 * Follows the finger for the whole drag (rows may leave the screen when a folder opens),
 * draws the floating stack of files and opens a folder the stack rests on.
 */
@Composable
fun FileDragHost(drag: FileDrag, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    var hostCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val haptics = LocalHapticFeedback.current
    // Spring-loaded folders: resting over a folder opens it.
    val hover = drag.hover
    LaunchedEffect(hover?.entry?.path, hover?.pane) {
        val h = hover ?: return@LaunchedEffect
        delay(900)
        if (drag.active && drag.hover?.entry?.path == h.entry.path) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            h.handler.onSpringOpen(h.pane, h.entry)
        }
    }
    val spring = drag.hoverSpring
    LaunchedEffect(spring) {
        spring ?: return@LaunchedEffect
        delay(900)
        if (drag.active && drag.hoverSpring === spring) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            drag.springOpen()
        }
    }
    Box(
        modifier
            .onGloballyPositioned { hostCoords = it }
            .pointerInput(drag) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (!drag.active) continue
                        val host = hostCoords ?: continue
                        val change = drag.pointerId?.let { id -> event.changes.firstOrNull { it.id == id } }
                            ?: event.changes.minByOrNull { (host.localToRoot(it.position) - drag.pointer).getDistance() }
                            ?: continue
                        if (drag.pointerId == null) drag.pointerId = change.id
                        drag.move(host.localToRoot(change.position))
                        // The list under the finger must not scroll while files are being carried.
                        change.consume()
                        if (!change.pressed) drag.end(drop = true)
                    }
                }
            },
    ) {
        content()
        if (drag.active) DragStack(drag, hostCoords)
    }
}

/** A card of the floating stack: a little spring that chases the card in front of it (the first one chases the finger). */
private class Follower(var pos: Offset) {
    var vel = Offset.Zero
}

@Composable
private fun DragStack(drag: FileDrag, host: LayoutCoordinates?) {
    val density = LocalDensity.current
    val origin = host?.takeIf { it.isAttached }?.localToRoot(Offset.Zero) ?: Offset.Zero
    val originState = androidx.compose.runtime.rememberUpdatedState(origin)
    val pop = remember { Animatable(0.6f) }
    LaunchedEffect(Unit) { pop.animateTo(1.06f, spring(dampingRatio = 0.45f, stiffness = 420f)) }
    val sizePx = with(density) { 64.dp.toPx() }
    val shown = drag.items.take(3)
    if (shown.isEmpty()) return
    // Each card follows the one in front with a soft spring, so the stack stretches and sways
    // behind the finger and settles back into a pile when the finger stops.
    val cards = remember { List(3) { Follower(drag.pointer - origin) } }
    var frame by remember { mutableStateOf(0L) }
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            androidx.compose.animation.core.withInfiniteAnimationFrameNanos { now ->
                val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceIn(0.001f, 0.04f)
                last = now
                var target = drag.pointer - originState.value
                cards.forEachIndexed { i, c ->
                    val k = if (i == 0) 900f else 420f
                    val damping = 2f * kotlin.math.sqrt(k) * (if (i == 0) 0.72f else 0.62f)
                    val acc = (target - c.pos) * k - c.vel * damping
                    c.vel += acc * dt
                    c.pos += c.vel * dt
                    target = c.pos
                }
                frame = now
            }
        }
    }
    fun tilt(c: Follower) = (c.vel.x * 0.012f).coerceIn(-18f, 18f)
    // Back cards first, so the lead card is drawn on top.
    for (i in shown.indices.reversed()) {
        val c = cards[i]
        val entry = shown[i]
        val lead = i == 0
        Box(
            Modifier
                .offset {
                    frame // re-place on every animation frame
                    IntOffset((c.pos.x - sizePx * 0.5f).roundToInt(), (c.pos.y - sizePx * 1.1f).roundToInt())
                }
                .graphicsLayer {
                    frame
                    val sc = pop.value * (if (lead) 1f else 0.94f - 0.04f * i)
                    scaleX = sc; scaleY = sc
                    rotationZ = tilt(c) + (if (lead) -4f else 6f * i)
                    alpha = if (lead) 1f else 0.92f
                }
                .then(if (lead) Modifier.testTag("drag_stack") else Modifier),
        ) {
            Box(
                Modifier.size(64.dp).shadow(if (lead) 14.dp else 6.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp))
                    .background(Pliko.colors.cardSolid)
                    .then(if (lead) Modifier.border(2.dp, Pliko.colors.accent, RoundedCornerShape(16.dp)) else Modifier),
                contentAlignment = Alignment.Center,
            ) { FileIcon(entry, 44.dp) }
            if (lead) {
                Box(
                    Modifier.align(Alignment.TopEnd).offset(x = 8.dp, y = (-8).dp).size(26.dp).clip(CircleShape).background(Pliko.colors.accent),
                    contentAlignment = Alignment.Center,
                ) { Text(drag.items.size.toString(), color = Color.White, fontSize = 13.sp) }
            }
        }
    }
    // Highlight of the folder the stack would drop into.
    drag.hover?.let { h ->
        val b = h.bounds.translate(-origin)
        Box(
            Modifier
                .offset { IntOffset(b.left.roundToInt(), b.top.roundToInt()) }
                .size(with(density) { b.width.toDp() }, with(density) { b.height.toDp() })
                .padding(2.dp)
                .border(2.dp, Pliko.colors.accent, RoundedCornerShape(14.dp)),
        )
    }
}
