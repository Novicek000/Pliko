package app.pliko.ui.browser

import app.pliko.ui.components.PlikoMenu
import app.pliko.ui.tv.plikoClickable
import app.pliko.ui.tv.focusFirstOnTv
import androidx.compose.ui.focus.focusRequester
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.ui.platform.testTag
import app.pliko.core.fs.FileKind
import app.pliko.core.fs.FileTypes
import app.pliko.data.ViewMode
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowDropUp
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pliko.R
import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.PathUtils
import app.pliko.core.fs.SortField
import app.pliko.core.fs.SortOrder
import app.pliko.ui.components.EmptyState
import app.pliko.ui.components.FileIcon
import app.pliko.ui.theme.GlassMode
import app.pliko.ui.theme.LocalGlass
import app.pliko.ui.theme.LocalMotion
import app.pliko.ui.theme.Motion
import app.pliko.ui.theme.Pliko
import kotlinx.coroutines.flow.first
import app.pliko.util.Format

@Composable
fun PaneHeader(
    pane: PaneState,
    active: Boolean,
    showActiveMarker: Boolean,
    onSortChange: (SortOrder) -> Unit,
    onActivate: () -> Unit,
    onChangeLocation: (() -> Unit)? = null,
) {
    val colors = Pliko.colors
    Column(
        Modifier
            .fillMaxWidth()
            .background(
                when {
                    !showActiveMarker || !active -> Color.Transparent
                    // The dark theme's selection colour is solid and would cover the blur of the glass header.
                    LocalGlass.current != GlassMode.OFF -> colors.selection.copy(alpha = colors.selection.alpha.coerceAtMost(0.55f))
                    else -> colors.selection
                },
            ),
    ) {
        // Breadcrumb
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState(), reverseScrolling = false)
                .padding(horizontal = 24.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onChangeLocation != null) {
                Icon(
                    androidx.compose.material.icons.Icons.Default.SwapHoriz,
                    stringResource(R.string.change_location),
                    tint = colors.accent,
                    modifier = Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onChangeLocation).padding(2.dp),
                )
                Spacer(Modifier.width(8.dp))
            }
            Crumb(pane.rootLabel) { onActivate(); pane.navigateTo(pane.rootPath) }
            PathUtils.segmentsBelow(pane.rootPath, pane.path).forEach { (name, path) ->
                Crumb(name) { onActivate(); pane.navigateTo(path) }
            }
        }
        // Count + sort
        Row(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val count = if (pane.searchQuery != null) pane.searchResults.size else pane.entries.size
            Text(
                stringResource(R.string.items_total, Format.items(LocalContext.current, count)),
                color = colors.textSecondary,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            SortSelector(pane.sort, onSortChange)
        }
    }
}

@Composable
private fun Crumb(text: String, onClick: () -> Unit) {
    Text(
        text,
        color = Pliko.colors.accent,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onClick).padding(vertical = 4.dp, horizontal = 2.dp),
    )
    Text(" ▸ ", color = Pliko.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun SortSelector(sort: SortOrder, onChange: (SortOrder) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val label = sortLabel(sort.field)
    Box {
        Row(
            Modifier.clip(RoundedCornerShape(8.dp)).clickable { open = true }.padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if (sort.ascending) Icons.Default.ArrowDownward else Icons.Default.ArrowUpward,
                null, tint = Pliko.colors.text, modifier = Modifier.size(14.dp),
            )
            Text(label, color = Pliko.colors.text, style = MaterialTheme.typography.bodyMedium)
            Icon(if (open) Icons.Default.ArrowDropUp else Icons.Default.ArrowDropDown, null, tint = Pliko.colors.textSecondary)
        }
        PlikoMenu(expanded = open, onDismissRequest = { open = false }) {
            listOf(SortField.DATE, SortField.SIZE, SortField.NAME, SortField.TYPE).forEach { field ->
                val selected = field == sort.field
                DropdownMenuItem(
                    text = { Text(sortLabel(field), color = if (selected) Pliko.colors.accent else Pliko.colors.text) },
                    leadingIcon = {
                        if (selected) Icon(
                            if (sort.ascending) Icons.Default.ArrowDownward else Icons.Default.ArrowUpward,
                            null, tint = Pliko.colors.accent,
                        ) else Spacer(Modifier.size(24.dp))
                    },
                    onClick = {
                        open = false
                        onChange(if (selected) sort.copy(ascending = !sort.ascending) else SortOrder(field, ascending = field == SortField.NAME || field == SortField.TYPE))
                    },
                )
            }
        }
    }
}

@Composable
private fun sortLabel(field: SortField): String = stringResource(
    when (field) {
        SortField.NAME -> R.string.sort_name
        SortField.DATE -> R.string.sort_date
        SortField.SIZE -> R.string.sort_size
        SortField.TYPE -> R.string.sort_type
    }
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PaneContent(
    pane: PaneState,
    mode: ViewMode,
    sizeStep: Int,
    onOpen: (FileEntry) -> Unit,
    onActivate: () -> Unit,
    modifier: Modifier = Modifier,
    /** Items of the menu that a long press on an empty spot opens (paste, new folder...). */
    backgroundMenu: (@Composable (dismiss: () -> Unit) -> Unit)? = null,
    /** TV: the remote's focus goes to the first item when a folder opens (only in the active pane). */
    focusOnOpen: Boolean = true,
    /** Room taken by glass bars the list scrolls under. */
    insets: PaddingValues = PaddingValues(),
) {
    val above = insets.calculateTopPadding()
    val below = insets.calculateBottomPadding()
    val items = if (pane.searchQuery != null) pane.searchResults else pane.entries
    // Where the finger held an empty spot: the menu opens there.
    var menuAt by remember(pane) { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val selecting = pane.selectionMode
    val drag = LocalFileDrag.current
    val click: (FileEntry) -> Unit = { e ->
        when {
            // Lifting the finger after a drag isn't a tap.
            drag?.recentlyEnded() == true -> Unit
            // While another finger carries files, tapping a folder opens it.
            drag?.active == true -> if (e.isDirectory) onOpen(e)
            else -> {
                onActivate()
                if (selecting) pane.toggle(e) else onOpen(e)
            }
        }
    }
    val longClick: (FileEntry) -> Unit = { e ->
        onActivate()
        pane.toggle(e)
    }
    // Folder change animation (style and speed from Settings).
    val motion = LocalMotion.current
    var shownPath by remember(pane) { mutableStateOf(pane.path) }
    var forward by remember(pane) { mutableStateOf(true) }
    val enter = remember(pane) { Animatable(1f) }
    // TV: after going up, the remote's focus lands on the folder just left (else on the first item).
    var cameFrom by remember(pane) { mutableStateOf<String?>(null) }
    val cameFromFocus = remember(pane) { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(pane, pane.path) {
        if (pane.path == shownPath) return@LaunchedEffect
        forward = PathUtils.isSameOrDescendant(shownPath, pane.path)
        val parent = pane.path.trimEnd('/') + "/"
        cameFrom = if (shownPath.startsWith(parent)) parent + shownPath.removePrefix(parent).substringBefore('/') else null
        shownPath = pane.path
        if (!motion.enabled) { enter.snapTo(1f); return@LaunchedEffect }
        enter.snapTo(0f)
        snapshotFlow { pane.loading }.first { !it }
        enter.animateTo(1f, tween(motion.folderDuration(), easing = Motion.Emphasized))
    }
    Box(
        modifier.fillMaxSize().clipToBounds().graphicsLayer {
            if (!pane.loading && enter.value < 1f) with(motion) { folderEnter(enter.value, forward, size.width, size.height) }
        }.then(
            if (backgroundMenu == null) Modifier
            else Modifier.pointerInput(pane) {
                // Items handle their own presses first, so only a hold on an empty spot gets here.
                detectTapGestures(onLongPress = { at ->
                    if (drag?.active == true || pane.selectionMode) return@detectTapGestures
                    onActivate()
                    haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                    menuAt = at
                })
            }
        ).listArea(pane, above, below).testTag("pane_content"),
    ) {
        when {
            pane.searchQuery != null && pane.searching && items.isEmpty() ->
                CircularProgressIndicator(Modifier.align(Alignment.Center).padding(insets), color = Pliko.colors.accent)
            pane.loading && items.isEmpty() -> CircularProgressIndicator(Modifier.align(Alignment.Center).padding(insets), color = Pliko.colors.accent)
            pane.error -> EmptyState(stringResource(R.string.access_denied), Modifier.align(Alignment.Center).padding(insets))
            items.isEmpty() -> EmptyState(
                stringResource(if (pane.searchQuery != null && !pane.searchQuery.isNullOrBlank()) R.string.search_no_results else R.string.empty_folder),
                Modifier.align(Alignment.Center).padding(insets),
            )
            mode.isGrid -> {
                val gallery = mode == ViewMode.GALLERY
                val cell = (if (gallery) GALLERY_CELL else GRID_CELL)[sizeStep.coerceIn(0, ViewMode.MAX_SIZE)]
                val state = rememberLazyGridState()
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(cell),
                    state = state,
                    contentPadding = if (gallery) PaddingValues(start = 10.dp, end = 10.dp, top = 6.dp + above, bottom = 6.dp + below)
                        else PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp + above, bottom = 8.dp + below),
                    modifier = Modifier.fillMaxSize().focusFirstOnTv(
                        pane.path, focusOnOpen, ready = { !pane.loading && pane.entries.isNotEmpty() },
                        preferred = { focusCameFrom(cameFrom, pane.entries, cameFromFocus) { state.firstVisibleItemIndex until state.firstVisibleItemIndex + state.layoutInfo.visibleItemsInfo.size to state::scrollToItem } },
                    ).testTag("files_grid"),
                ) {
                    items(items, key = { it.path }) { e ->
                        val sel = pane.selection.containsKey(e.path)
                        val m = Modifier.dropTarget(pane, e).dragSource(pane, e, selecting && sel)
                            .let { if (e.path == cameFrom) it.focusRequester(cameFromFocus) else it }
                        val lc = { longClick(e) }.takeUnless { selecting && sel }
                        if (gallery) GalleryItem(e, selecting, sel, { click(e) }, lc, m)
                        else GridItem(e, selecting, sel, GRID_ICON[sizeStep.coerceIn(0, ViewMode.MAX_SIZE)], { click(e) }, lc, m)
                    }
                }
            }
            else -> {
                val memory = pane.scrollMemory[pane.path]
                val state = rememberLazyListState(memory?.first ?: 0, memory?.second ?: 0)
                val key = pane.path
                LaunchedEffect(key) {
                    snapshotFlow { state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset }
                        .collect { pane.scrollMemory[key] = it }
                }
                val step = sizeStep.coerceIn(0, ViewMode.MAX_SIZE)
                LazyColumn(
                    state = state,
                    modifier = Modifier.fillMaxSize().focusFirstOnTv(
                        pane.path, focusOnOpen, ready = { !pane.loading && pane.entries.isNotEmpty() },
                        preferred = { focusCameFrom(cameFrom, pane.entries, cameFromFocus) { state.firstVisibleItemIndex until state.firstVisibleItemIndex + state.layoutInfo.visibleItemsInfo.size to state::scrollToItem } },
                    ).testTag("files_list"),
                    contentPadding = PaddingValues(top = above, bottom = 16.dp + below),
                ) {
                    items(items, key = { it.path }) { e ->
                        val sel = pane.selection.containsKey(e.path)
                        val m = Modifier.dropTarget(pane, e).dragSource(pane, e, selecting && sel)
                            .let { if (e.path == cameFrom) it.focusRequester(cameFromFocus) else it }
                        val lc = { longClick(e) }.takeUnless { selecting && sel }
                        if (mode == ViewMode.COMPACT) CompactItemRow(e, selecting, sel, pane.searchQuery != null, step, { click(e) }, lc, m)
                        else ListItemRow(e, selecting, sel, pane.searchQuery != null, step, { click(e) }, lc, m)
                    }
                }
            }
        }
        val at = menuAt
        if (backgroundMenu != null && at != null) {
            // A tiny anchor under the finger, so the menu opens where the spot was held.
            Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(at.x.toInt(), at.y.toInt()) }.size(1.dp)) {
                PlikoMenu(
                    expanded = true,
                    onDismissRequest = { menuAt = null },
                    modifier = Modifier.testTag("pane_menu"),
                ) { backgroundMenu { menuAt = null } }
            }
        }
    }
}

/**
 * The folder just left, scrolled into view, for [focusFirstOnTv]: [list] gives the visible index range and a
 * scroll function of the list or grid.
 */
private suspend fun focusCameFrom(
    path: String?,
    entries: List<FileEntry>,
    requester: androidx.compose.ui.focus.FocusRequester,
    list: () -> Pair<IntRange, suspend (Int, Int) -> Unit>,
): androidx.compose.ui.focus.FocusRequester? {
    if (path == null) return null
    val index = entries.indexOfFirst { it.path == path }
    if (index < 0) return null
    val (visible, scroll) = list()
    if (index !in visible) {
        scroll(index, 0)
        kotlinx.coroutines.delay(60)
    }
    return requester
}

/** Sizes per slider step (0 = smallest, ViewMode.DEFAULT_SIZE = the look of earlier versions). */
private val LIST_ICON = listOf(40.dp, 46.dp, 52.dp, 60.dp, 70.dp)
private val LIST_PAD = listOf(6.dp, 8.dp, 10.dp, 12.dp, 14.dp)
private val COMPACT_ICON = listOf(22.dp, 26.dp, 30.dp, 36.dp, 42.dp)
private val COMPACT_PAD = listOf(3.dp, 5.dp, 6.dp, 7.dp, 8.dp)
private val GRID_CELL = listOf(80.dp, 92.dp, 104.dp, 124.dp, 150.dp)
private val GRID_ICON = listOf(52.dp, 62.dp, 72.dp, 88.dp, 110.dp)
private val GALLERY_CELL = listOf(84.dp, 104.dp, 128.dp, 150.dp, 180.dp)

@Composable
private fun SelectMark(selected: Boolean, modifier: Modifier = Modifier, size: androidx.compose.ui.unit.Dp = 24.dp) {
    val colors = Pliko.colors
    Icon(
        if (selected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
        null,
        tint = if (selected) colors.accent else colors.textSecondary,
        modifier = modifier.size(size),
    )
}

/** One line per item: name on the left, size or item count on the right. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CompactItemRow(
    e: FileEntry,
    selecting: Boolean,
    selected: Boolean,
    showPath: Boolean,
    step: Int,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = Pliko.colors
    val icon = COMPACT_ICON[step]
    Column(
        modifier
            .fillMaxWidth()
            .background(if (selected) colors.selection else Color.Transparent)
            .plikoClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, top = COMPACT_PAD[step], bottom = COMPACT_PAD[step]), verticalAlignment = Alignment.CenterVertically) {
            FileIcon(e, icon)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    e.name,
                    color = if (e.isHidden) colors.text.copy(alpha = 0.55f) else colors.text,
                    style = if (step >= 3) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (showPath) Text(e.parentPath ?: "", color = colors.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(10.dp))
            Text(
                if (e.isDirectory) (if (e.childCount >= 0) Format.items(context, e.childCount) else "") else Format.size(e.size),
                color = colors.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1,
            )
            if (selecting) {
                Spacer(Modifier.width(8.dp))
                SelectMark(selected, size = 20.dp)
            }
        }
        HorizontalDivider(Modifier.padding(start = 24.dp + icon + 14.dp, end = 24.dp), color = colors.divider.copy(alpha = colors.divider.alpha * 0.7f))
    }
}

/** Square tiles filled by the photo or video thumbnail; other files show their icon on a card. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GalleryItem(e: FileEntry, selecting: Boolean, selected: Boolean, onClick: () -> Unit, onLongClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    val colors = Pliko.colors
    val kind = FileTypes.kindOf(e)
    val thumb = kind == FileKind.IMAGE || kind == FileKind.VIDEO
    Column(
        modifier
            .padding(3.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) colors.selection else Color.Transparent)
            .plikoClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(3.dp),
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.search)
                .then(if (selected) Modifier.border(2.dp, colors.accent, RoundedCornerShape(12.dp)) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            if (thumb) FileIcon(e, maxWidth, thumbCorner = 0.dp)
            else FileIcon(e, (maxWidth * 0.45f).coerceAtMost(84.dp))
            if (kind == FileKind.VIDEO) {
                Icon(
                    Icons.Default.PlayCircle, null, tint = Color.White,
                    modifier = Modifier.align(Alignment.BottomStart).padding(6.dp).size((maxWidth * 0.2f).coerceIn(18.dp, 32.dp)),
                )
            }
            if (selecting) {
                Box(Modifier.align(Alignment.TopEnd).padding(6.dp).clip(CircleShape).background(colors.cardSolid.copy(alpha = 0.85f))) {
                    SelectMark(selected, size = 22.dp)
                }
            }
        }
        Text(
            e.name,
            color = if (e.isHidden) colors.text.copy(alpha = 0.55f) else colors.text,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 5.dp, start = 2.dp, end = 2.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ListItemRow(
    e: FileEntry,
    selecting: Boolean,
    selected: Boolean,
    showPath: Boolean,
    step: Int,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = Pliko.colors
    val icon = LIST_ICON[step]
    Column(
        modifier
            .fillMaxWidth()
            .background(if (selected) colors.selection else Color.Transparent)
            .plikoClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, top = LIST_PAD[step], bottom = LIST_PAD[step]), verticalAlignment = Alignment.CenterVertically) {
            FileIcon(e, icon)
            Spacer(Modifier.width(20.dp))
            Column(Modifier.weight(1f)) {
                Text(e.name, color = if (e.isHidden) colors.text.copy(alpha = 0.55f) else colors.text, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    if (showPath) (e.parentPath ?: "") else Format.subtitle(context, e),
                    color = colors.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (selecting) {
                Spacer(Modifier.width(8.dp))
                Icon(
                    if (selected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                    null,
                    tint = if (selected) colors.accent else colors.textSecondary,
                )
            }
        }
        HorizontalDivider(Modifier.padding(start = 24.dp + icon + 20.dp, end = 24.dp), color = colors.divider)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GridItem(e: FileEntry, selecting: Boolean, selected: Boolean, iconSize: androidx.compose.ui.unit.Dp, onClick: () -> Unit, onLongClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val colors = Pliko.colors
    Column(
        modifier
            .padding(4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) colors.selection else Color.Transparent)
            .plikoClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Top,
    ) {
        Box {
            FileIcon(e, iconSize)
            if (selecting) {
                Icon(
                    if (selected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                    null,
                    tint = if (selected) colors.accent else colors.textSecondary,
                    modifier = Modifier.align(Alignment.TopEnd).size(20.dp),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(e.name, color = if (e.isHidden) colors.text.copy(alpha = 0.55f) else colors.text, style = if (iconSize < 72.dp) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, fontWeight = FontWeight.Normal)
        // One line that shrinks to fit narrow tiles ("12 elementów" in the smallest grid, large fonts).
        val small = MaterialTheme.typography.bodySmall
        androidx.compose.foundation.text.BasicText(
            if (e.isDirectory) (if (e.childCount >= 0) Format.items(context, e.childCount) else "") else Format.size(e.size),
            style = small.copy(color = colors.textSecondary, textAlign = TextAlign.Center),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(
                minFontSize = 8.sp, maxFontSize = small.fontSize, stepSize = 0.5.sp,
            ),
            modifier = Modifier.fillMaxWidth().testTag("grid_subtitle"),
        )
    }
}
