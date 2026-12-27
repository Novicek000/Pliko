package app.pliko.ui.photos

import app.pliko.ui.theme.screenBackground
import app.pliko.ui.tv.plikoClickable
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import app.pliko.ui.components.PlikoIconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.focusable
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.focus.focusRequester
import app.pliko.ui.tv.remoteKeys
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pliko.PlikoApplication
import app.pliko.R
import app.pliko.core.fs.FileEntry
import app.pliko.data.Category
import app.pliko.ui.LocalNavigator
import app.pliko.ui.rememberRetained
import app.pliko.ui.theme.Pliko
import app.pliko.util.Format
import app.pliko.util.MainToast
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val KeepGreen = Color(0xFF2EB84F)
private val DeleteRed = Color(0xFFE5383B)

/** Swipe session kept while the screen is on the stack. */
private class CleanerState {
    var photos by mutableStateOf<List<FileEntry>?>(null)
    var index by mutableStateOf(0)
    /** Decisions in order, for undo: path to "delete?". */
    val decisions = mutableStateListOf<Pair<FileEntry, Boolean>>()
    var reviewing by mutableStateOf(false)
    /** In the review: photos still marked for the trash. */
    val selected = mutableStateListOf<String>()
}

/**
 * "Usuń zdjęcia" / "Usuń filmy": swipe right keeps a photo or video, swipe left marks it for deletion.
 * Tapping the card shows it whole (zoomable photo, playing video).
 * At the end the marked items are shown, can be unmarked, and go to the trash.
 */
@Composable
fun PhotoCleanerScreen(videos: Boolean = false) {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val state = rememberRetained(if (videos) "cleaner_videos" else "cleaner") { CleanerState() }
    var moving by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<FileEntry?>(null) }

    LaunchedEffect(Unit) {
        if (state.photos == null) state.photos = container.media.files(if (videos) Category.VIDEOS else Category.PHOTOS)
            // This screen moves things to the trash, which USB drives do not have.
            .filterNot { container.storageMonitor.isOnUsb(it.path) }
    }
    val photos = state.photos
    val toDelete = state.decisions.filter { it.second }.map { it.first }

    fun startReview() {
        state.selected.clear()
        state.selected.addAll(toDelete.map { it.path })
        state.reviewing = true
    }

    fun decide(delete: Boolean) {
        val list = photos ?: return
        if (state.index >= list.size) return
        state.decisions += list[state.index] to delete
        state.index++
        if (state.index >= list.size) startReview()
    }

    fun undo() {
        if (state.decisions.isEmpty()) return
        state.decisions.removeAt(state.decisions.lastIndex)
        state.index = (state.index - 1).coerceAtLeast(0)
    }

    BackHandler(enabled = state.reviewing) { state.reviewing = false; if (photos != null && state.index >= photos.size) undo() }

    fun moveToTrash() {
        val paths = state.selected.toList()
        if (paths.isEmpty() || moving) return
        moving = true
        scope.launch {
            val moved = withContext(Dispatchers.IO) {
                val ok = paths.filter { runCatching { container.trash.moveToTrash(it) }.getOrDefault(false) }
                // Let the gallery forget the moved files.
                if (ok.isNotEmpty()) android.media.MediaScannerConnection.scanFile(context, ok.toTypedArray(), null, null)
                ok.forEach { container.tags.pathRemoved(it) }
                ok.size
            }
            moving = false
            MainToast.makeText(context, context.getString(R.string.cleaner_moved, moved), Toast.LENGTH_LONG).show()
            navigator.pop()
        }
    }

    Column(Modifier.fillMaxSize().screenBackground().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            PlikoIconButton(onClick = { if (state.reviewing) { state.reviewing = false; if (photos != null && state.index >= photos.size) undo() } else navigator.pop() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back), tint = Pliko.colors.text)
            }
            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                Text(
                    stringResource(if (state.reviewing) R.string.cleaner_review_title else if (videos) R.string.cleaner_title_videos else R.string.cleaner_title),
                    color = Pliko.colors.text, fontSize = 21.sp,
                )
                if (photos != null && !state.reviewing && photos.isNotEmpty()) {
                    Text(
                        stringResource(R.string.cleaner_progress, (state.index + 1).coerceAtMost(photos.size), photos.size, toDelete.size),
                        color = Pliko.colors.textSecondary, fontSize = 13.sp,
                    )
                }
            }
            if (!state.reviewing && photos != null && photos.isNotEmpty()) {
                TextButton(onClick = { startReview() }) { Text(stringResource(R.string.cleaner_finish), color = Pliko.colors.accent) }
            }
        }

        when {
            photos == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Pliko.colors.accent) }
            photos.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(stringResource(if (videos) R.string.cleaner_no_videos else R.string.cleaner_no_photos), color = Pliko.colors.textSecondary)
            }
            state.reviewing -> Review(state, videos, onTrash = { moveToTrash() }, moving = moving, onOpen = { viewing = it })
            else -> SwipeDeck(photos, state.index, videos, onDecide = { decide(it) }, onUndo = { undo() }, canUndo = state.decisions.isNotEmpty(), onOpen = { viewing = it })
        }
    }
    viewing?.let { MediaViewer(it, videos) { viewing = null } }
}

@Composable
private fun SwipeDeck(photos: List<FileEntry>, index: Int, videos: Boolean, onDecide: (Boolean) -> Unit, onUndo: () -> Unit, canUndo: Boolean, onOpen: (FileEntry) -> Unit) {
    val scope = rememberCoroutineScope()
    val flinger = remember { mutableStateOf<((Boolean) -> Unit)?>(null) }
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        LinearProgressIndicator(
            progress = { index.toFloat() / photos.size }, color = Pliko.colors.accent, trackColor = Pliko.colors.divider,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(4.dp).clip(CircleShape),
        )
        val landscape = app.pliko.ui.components.Adaptive.landscape()
        val buttons: @Composable (Boolean) -> Unit = { vertical ->
            val content: @Composable () -> Unit = {
                RoundButton(Icons.Default.Close, stringResource(R.string.cleaner_delete), DeleteRed, 68.dp) {
                    if (photos.getOrNull(index) != null) flinger.value?.invoke(true) ?: onDecide(true)
                }
                RoundButton(Icons.AutoMirrored.Filled.Undo, stringResource(R.string.editor_undo), Pliko.colors.textSecondary, 50.dp, enabled = canUndo) { onUndo() }
                RoundButton(Icons.Default.Favorite, stringResource(R.string.cleaner_keep), KeepGreen, 68.dp) {
                    if (photos.getOrNull(index) != null) flinger.value?.invoke(false) ?: onDecide(false)
                }
            }
            if (vertical) Column(
                Modifier.fillMaxHeight().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.SpaceEvenly, horizontalAlignment = Alignment.CenterHorizontally,
            ) { content() } else Row(
                Modifier.fillMaxWidth().padding(vertical = 18.dp),
                horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically,
            ) { content() }
        }
        // Landscape: the card on the left, the buttons in a column on the right.
        Row(Modifier.weight(1f).fillMaxWidth()) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight().padding(if (landscape) 12.dp else 20.dp), contentAlignment = Alignment.Center) {
            val widthPx = with(LocalDensity.current) { maxWidth.toPx() }
            val offset = remember(index) { Animatable(0f) }
            val vertical = remember(index) { Animatable(0f) }
            fun fling(delete: Boolean) {
                scope.launch {
                    offset.animateTo(if (delete) -widthPx * 1.6f else widthPx * 1.6f, tween(220))
                    onDecide(delete)
                }
            }
            flinger.value = { delete -> fling(delete) }
            // Next photo underneath.
            photos.getOrNull(index + 1)?.let { next ->
                val progress = (kotlin.math.abs(offset.value) / (widthPx * 0.4f)).coerceIn(0f, 1f)
                PhotoCard(next, videos, Modifier.graphicsLayer { val s = 0.92f + 0.08f * progress; scaleX = s; scaleY = s; alpha = 0.6f + 0.4f * progress })
            }
            photos.getOrNull(index)?.let { photo ->
                val cardFocus = app.pliko.ui.tv.rememberInitialFocus(index)
                val threshold = widthPx * 0.28f
                Box(
                    Modifier
                        .testTag("swipe_card")
                        .graphicsLayer {
                            translationX = offset.value
                            translationY = vertical.value
                            rotationZ = offset.value / widthPx * 14f
                        }
                        .pointerInput(index) { detectTapGestures(onTap = { onOpen(photo) }) }
                        // Remote: Left = delete, Right = keep (like the swipe), OK = full view.
                        .remoteKeys(
                            onLeft = { fling(true); true },
                            onRight = { fling(false); true },
                            onCenter = { onOpen(photo); true },
                        )
                        .focusRequester(cardFocus)
                        .focusable()
                        .semantics { onClick { onOpen(photo); true } }
                        .pointerInput(index) {
                            detectDragGestures(
                                onDragEnd = {
                                    when {
                                        offset.value > threshold -> fling(false)
                                        offset.value < -threshold -> fling(true)
                                        else -> scope.launch {
                                            launch { offset.animateTo(0f, tween(200)) }
                                            vertical.animateTo(0f, tween(200))
                                        }
                                    }
                                },
                                onDragCancel = { scope.launch { offset.animateTo(0f); vertical.animateTo(0f) } },
                            ) { change, drag ->
                                change.consume()
                                scope.launch {
                                    offset.snapTo(offset.value + drag.x)
                                    vertical.snapTo(vertical.value + drag.y * 0.3f)
                                }
                            }
                        },
                ) {
                    PhotoCard(photo, videos, Modifier)
                    val keep = (offset.value / threshold).coerceIn(0f, 1f)
                    val del = (-offset.value / threshold).coerceIn(0f, 1f)
                    if (keep > 0f) Stamp(stringResource(R.string.cleaner_keep), KeepGreen, keep, Modifier.align(Alignment.TopStart).padding(24.dp).graphicsLayer { rotationZ = -14f })
                    if (del > 0f) Stamp(stringResource(R.string.cleaner_delete), DeleteRed, del, Modifier.align(Alignment.TopEnd).padding(24.dp).graphicsLayer { rotationZ = 14f })
                }
            }
        }
        if (landscape) buttons(true)
        }
        photos.getOrNull(index)?.let { photo ->
            Text(
                photo.name + " · " + Format.size(photo.size),
                color = Pliko.colors.textSecondary, fontSize = 13.sp, maxLines = 1,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(horizontal = 24.dp),
            )
            Text(
                stringResource(if (videos) R.string.cleaner_tap_hint_video else R.string.cleaner_tap_hint),
                color = Pliko.colors.textSecondary.copy(alpha = 0.7f), fontSize = 12.sp, maxLines = 1,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(horizontal = 24.dp, vertical = 2.dp),
            )
        }
        if (!landscape) buttons(false) else Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun PhotoCard(photo: FileEntry, video: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    Box(
        modifier.fillMaxSize().shadow(10.dp, RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp)).background(Pliko.colors.cardSolid),
    ) {
        AsyncImage(
            model = ImageRequest.Builder(context).data(File(photo.path)).size(1440).crossfade(true).build(),
            contentDescription = photo.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        if (video) {
            Box(
                Modifier.align(Alignment.Center).size(72.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.size(44.dp)) }
        }
    }
}

@Composable
private fun Stamp(text: String, color: Color, alpha: Float, modifier: Modifier) {
    Text(
        text, color = color, fontSize = 28.sp, fontWeight = FontWeight.Bold,
        modifier = modifier.graphicsLayer { this.alpha = alpha }
            .border(4.dp, color, RoundedCornerShape(10.dp))
            .background(Color.White.copy(alpha = 0.75f), RoundedCornerShape(10.dp))
            .padding(horizontal = 14.dp, vertical = 4.dp),
    )
}

@Composable
private fun RoundButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, color: Color, size: androidx.compose.ui.unit.Dp, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.size(size).shadow(6.dp, CircleShape).clip(CircleShape).background(Pliko.colors.cardSolid)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = if (enabled) color else color.copy(alpha = 0.35f), modifier = Modifier.size(size * 0.45f))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Review(state: CleanerState, videos: Boolean, onTrash: () -> Unit, moving: Boolean, onOpen: (FileEntry) -> Unit) {
    val marked = state.decisions.filter { it.second }.map { it.first }
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        if (marked.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(stringResource(if (videos) R.string.cleaner_nothing_videos else R.string.cleaner_nothing), color = Pliko.colors.textSecondary)
            }
            return@Column
        }
        Text(
            stringResource(R.string.cleaner_review_hint, app.pliko.util.Format.duringDays(androidx.compose.ui.platform.LocalContext.current, (androidx.compose.ui.platform.LocalContext.current.applicationContext as app.pliko.PlikoApplication).container.settings.current.trashDays)),
            color = Pliko.colors.textSecondary, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        )
        LazyVerticalGrid(
            GridCells.Adaptive(110.dp),
            contentPadding = PaddingValues(8.dp),
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            items(marked, key = { it.path }) { photo ->
                val selected = photo.path in state.selected
                Box(
                    Modifier.padding(3.dp).aspectRatio(1f).clip(RoundedCornerShape(12.dp))
                        .plikoClickable(
                            onClick = { if (selected) state.selected.remove(photo.path) else state.selected.add(photo.path) },
                            onLongClick = { onOpen(photo) },
                        )
                        .testTag("review_item"),
                ) {
                    AsyncImage(
                        model = ImageRequest.Builder(LocalContext.current).data(File(photo.path)).size(360).build(),
                        contentDescription = photo.name, contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().graphicsLayer { alpha = if (selected) 1f else 0.45f },
                    )
                    if (videos) Icon(
                        Icons.Default.PlayArrow, null, tint = Color.White,
                        modifier = Modifier.align(Alignment.Center).size(34.dp).background(Color.Black.copy(alpha = 0.4f), CircleShape),
                    )
                    Icon(
                        if (selected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                        stringResource(if (selected) R.string.cleaner_selected else R.string.cleaner_unselected),
                        tint = if (selected) DeleteRed else Color.White,
                        modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(26.dp).background(Color.White.copy(alpha = if (selected) 0.9f else 0.2f), CircleShape),
                    )
                }
            }
        }
        val total = marked.filter { it.path in state.selected }.sumOf { it.size }
        Button(
            onClick = onTrash,
            enabled = state.selected.isNotEmpty() && !moving,
            colors = ButtonDefaults.buttonColors(containerColor = DeleteRed, contentColor = Color.White),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp).height(54.dp),
        ) {
            Icon(Icons.Default.Delete, null)
            Spacer(Modifier.size(8.dp))
            Text(stringResource(R.string.cleaner_trash_button, state.selected.size, Format.size(total)), fontSize = 16.sp)
        }
    }
}
