package app.pliko.ui.browser

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.pliko.PlikoApplication
import app.pliko.R
import app.pliko.core.fs.FileEntry
import app.pliko.data.Settings
import app.pliko.ui.LocalNavigator
import app.pliko.ui.Screen
import app.pliko.ui.theme.Pliko
import app.pliko.util.FileIntents
import kotlinx.coroutines.launch

@Composable
fun BrowserScreen(screen: Screen.Browser) {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val settings by container.settings.flow.collectAsState(initial = Settings())
    val controller = remember { BrowserController(context, container, scope) }

    val panes = remember {
        mutableStateListOf(PaneState(container.localSource, screen.rootPath, screen.rootLabel, screen.startPath, scope))
    }
    var activeIndex by remember { mutableIntStateOf(0) }
    val active = panes[activeIndex.coerceIn(0, panes.lastIndex)]
    val split = panes.size > 1

    LaunchedEffect(settings.sort, settings.showHidden) {
        panes.forEach {
            it.sort = settings.sort
            it.showHidden = settings.showHidden
            if (it.entries.isEmpty() && !it.loading) it.refresh() else it.applyView()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { panes.forEach { it.refresh() } }

    var dialog by remember { mutableStateOf<BrowserDialog?>(null) }
    var searchOpen by remember { mutableStateOf(screen.startSearch) }
    val tags by container.tags.tags.collectAsState()

    fun refreshAll() = panes.forEach { it.refresh() }

    fun toggleSplit() {
        if (split) {
            panes.removeAt(1)
            activeIndex = 0
        } else {
            panes.add(PaneState(container.localSource, screen.rootPath, screen.rootLabel, active.path, scope).also {
                it.sort = settings.sort
                it.showHidden = settings.showHidden
                it.refresh()
            })
        }
    }

    BackHandler {
        when {
            searchOpen -> { searchOpen = false; active.closeSearch() }
            active.selectionMode -> active.clearSelection()
            active.up() -> Unit
            controller.clipboard != null && !split -> controller.clipboard = null
            else -> navigator.pop()
        }
    }

    fun open(entry: FileEntry, pane: PaneState) {
        if (entry.isDirectory) {
            searchOpen = false
            pane.navigateTo(entry.path)
        } else {
            FileIntents.open(context, entry)
        }
    }

    Column(Modifier.fillMaxSize().background(Pliko.colors.background).statusBarsPadding()) {
        // ---------- Top bar ----------
        if (searchOpen) {
            SearchBar(
                onQuery = { active.search(it) },
                onClose = { searchOpen = false; active.closeSearch() },
            )
        } else if (active.selectionMode) {
            val list = if (active.searchQuery != null) active.searchResults else active.entries
            TopRow(
                navIcon = Icons.Default.Close,
                onNav = { active.clearSelection() },
                title = if (active.selection.isEmpty()) stringResource(R.string.select_items) else stringResource(R.string.selected_count, active.selection.size),
            ) {
                IconButton(onClick = { active.selectAll() }) {
                    Icon(
                        if (active.selection.size == list.size && list.isNotEmpty()) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                        stringResource(R.string.select_all),
                        tint = if (active.selection.size == list.size && list.isNotEmpty()) Pliko.colors.accent else Pliko.colors.textSecondary,
                    )
                }
            }
        } else {
            var menu by remember { mutableStateOf(false) }
            TopRow(
                navIcon = Icons.AutoMirrored.Filled.ArrowBack,
                onNav = { navigator.pop() },
                title = screen.rootLabel,
            ) {
                IconButton(onClick = { scope.launch { container.settings.setGrid(!settings.gridView) } }) {
                    Icon(
                        if (settings.gridView) Icons.AutoMirrored.Filled.List else Icons.Default.GridView,
                        stringResource(if (settings.gridView) R.string.list_view else R.string.grid_view),
                        tint = Pliko.colors.text,
                    )
                }
                IconButton(onClick = { searchOpen = true }) { Icon(Icons.Default.Search, stringResource(R.string.search), tint = Pliko.colors.text) }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.more), tint = Pliko.colors.text) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.menu_edit)) }, onClick = { menu = false; active.forcedSelectionMode = true })
                        DropdownMenuItem(text = { Text(stringResource(R.string.menu_new_folder)) }, onClick = { menu = false; dialog = BrowserDialog.NewFolder })
                        DropdownMenuItem(
                            text = { Text(stringResource(if (split) R.string.menu_close_split else R.string.menu_split_view)) },
                            onClick = { menu = false; toggleSplit() },
                        )
                        DropdownMenuItem(text = { Text(stringResource(R.string.settings)) }, onClick = { menu = false; navigator.push(Screen.Settings) })
                    }
                }
            }
        }

        // ---------- Panes ----------
        Column(Modifier.weight(1f)) {
            panes.forEachIndexed { index, pane ->
                if (index > 0) HorizontalDivider(thickness = 6.dp, color = Pliko.colors.divider)
                Column(Modifier.weight(1f)) {
                    PaneHeader(
                        pane = pane,
                        active = index == activeIndex,
                        showActiveMarker = split,
                        onSortChange = { scope.launch { container.settings.setSort(it) } },
                        onActivate = { activeIndex = index },
                    )
                    PaneContent(
                        pane = pane,
                        grid = settings.gridView,
                        onOpen = { open(it, pane) },
                        onActivate = {
                            if (activeIndex != index) {
                                panes[activeIndex].clearSelection()
                                activeIndex = index
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // ---------- Bottom bars ----------
        val clip = controller.clipboard
        when {
            active.selectionMode -> {
                val selected = active.selection.values.toList()
                var more by remember { mutableStateOf(false) }
                BottomActions {
                    BottomAction(Icons.Default.Share, stringResource(R.string.act_share), Modifier.weight(1f), enabled = selected.any { !it.isDirectory }) {
                        FileIntents.share(context, selected)
                    }
                    BottomAction(Icons.Default.BookmarkBorder, stringResource(R.string.act_tag), Modifier.weight(1f), enabled = selected.isNotEmpty()) {
                        dialog = BrowserDialog.PickTag(selected)
                    }
                    BottomAction(Icons.AutoMirrored.Filled.DriveFileMove, stringResource(R.string.act_move), Modifier.weight(1f), enabled = selected.isNotEmpty()) {
                        controller.clipboard = Clipboard(active.source, selected, move = true)
                        active.clearSelection()
                    }
                    BottomAction(Icons.Default.Delete, stringResource(R.string.act_delete), Modifier.weight(1f), enabled = selected.isNotEmpty()) {
                        dialog = BrowserDialog.Delete(selected)
                    }
                    Box(Modifier.weight(1f)) {
                        BottomAction(Icons.Default.MoreVert, stringResource(R.string.act_more), Modifier.fillMaxWidth(), enabled = selected.isNotEmpty()) { more = true }
                        DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.act_copy)) }, onClick = {
                                more = false
                                controller.clipboard = Clipboard(active.source, selected, move = false)
                                active.clearSelection()
                            })
                            if (split) {
                                val other = panes[1 - activeIndex]
                                DropdownMenuItem(text = { Text(stringResource(R.string.act_copy_other)) }, onClick = {
                                    more = false
                                    active.clearSelection()
                                    controller.transfer(selected, active.source, other.source, other.path, move = false) { refreshAll() }
                                })
                                DropdownMenuItem(text = { Text(stringResource(R.string.act_move_other)) }, onClick = {
                                    more = false
                                    active.clearSelection()
                                    controller.transfer(selected, active.source, other.source, other.path, move = true) { refreshAll() }
                                })
                            }
                            if (selected.size == 1) {
                                DropdownMenuItem(text = { Text(stringResource(R.string.act_rename)) }, onClick = {
                                    more = false
                                    dialog = BrowserDialog.Rename(selected.first())
                                })
                                DropdownMenuItem(text = { Text(stringResource(R.string.act_details)) }, onClick = {
                                    more = false
                                    dialog = BrowserDialog.Details(selected.first())
                                })
                                if (!selected.first().isDirectory) {
                                    DropdownMenuItem(text = { Text(stringResource(R.string.act_open_with)) }, onClick = {
                                        more = false
                                        FileIntents.open(context, selected.first(), chooser = true)
                                    })
                                }
                            }
                        }
                    }
                }
            }
            clip != null -> {
                Row(
                    Modifier.fillMaxWidth().background(Pliko.colors.card).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(if (clip.move) R.string.clipboard_move else R.string.clipboard_copy, clip.items.size),
                        color = Pliko.colors.textSecondary, modifier = Modifier.weight(1f),
                    )
                    Text(
                        stringResource(R.string.cancel),
                        color = Pliko.colors.text,
                        modifier = Modifier.clip(RoundedCornerShape(20.dp)).clickable { controller.clipboard = null }.padding(12.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(if (clip.move) R.string.move_here else R.string.paste_here),
                        color = Pliko.colors.onAccent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(Pliko.colors.accent)
                            .clickable {
                                controller.clipboard = null
                                controller.transfer(clip.items, clip.source, active.source, active.path, clip.move) { refreshAll() }
                            }
                            .padding(horizontal = 18.dp, vertical = 12.dp),
                    )
                }
            }
            else -> Spacer(Modifier.navigationBarsPadding())
        }
    }

    // ---------- Dialogs ----------
    controller.operation?.let { OperationDialog(it, onCancel = { controller.cancel() }) }
    controller.conflict?.let { ConflictDialog(it) }
    when (val d = dialog) {
        null -> Unit
        BrowserDialog.NewFolder -> NameDialog(
            title = stringResource(R.string.menu_new_folder),
            label = stringResource(R.string.folder_name),
            initial = "",
            isDirectory = true,
            validate = { controller.validateName(it, active.path, active.source) },
            onConfirm = { name -> dialog = null; controller.createFolder(active.source, active.path, name) { active.refresh() } },
            onDismiss = { dialog = null },
        )
        is BrowserDialog.Rename -> NameDialog(
            title = stringResource(R.string.rename_title),
            label = stringResource(if (d.entry.isDirectory) R.string.folder_name else R.string.file_name),
            initial = d.entry.name,
            isDirectory = d.entry.isDirectory,
            validate = { controller.validateName(it, d.entry.parentPath ?: "/", active.source, d.entry.name) },
            onConfirm = { name ->
                dialog = null
                active.clearSelection()
                controller.rename(active.source, d.entry, name) { refreshAll() }
            },
            onDismiss = { dialog = null },
        )
        is BrowserDialog.Delete -> DeleteDialog(d.items, onConfirm = {
            dialog = null
            active.clearSelection()
            controller.delete(d.items, active.source) { refreshAll() }
        }, onDismiss = { dialog = null })
        is BrowserDialog.Details -> DetailsDialog(d.entry) { dialog = null }
        is BrowserDialog.PickTag -> TagPickerDialog(
            tags = tags,
            onPick = { tag ->
                dialog = null
                active.clearSelection()
                scope.launch {
                    container.tags.addFiles(tag.id, d.items.map { it.path })
                    Toast.makeText(context, context.getString(R.string.tag_added, app.pliko.ui.tags.tagDisplayName(context, tag)), Toast.LENGTH_SHORT).show()
                }
            },
            onCreate = { dialog = BrowserDialog.NewTag(d.items) },
            onDismiss = { dialog = null },
        )
        is BrowserDialog.NewTag -> NameDialog(
            title = stringResource(R.string.new_tag),
            label = stringResource(R.string.tag_name),
            initial = "",
            isDirectory = true,
            validate = { if (it.isBlank()) R.string.name_empty else null },
            onConfirm = { name ->
                dialog = null
                active.clearSelection()
                scope.launch {
                    container.tags.create(name)
                    container.tags.tags.value.lastOrNull()?.let { container.tags.addFiles(it.id, d.items.map { e -> e.path }) }
                    Toast.makeText(context, context.getString(R.string.tag_added, name.trim()), Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { dialog = null },
        )
    }
    LaunchedEffect(Unit) { container.tags.load() }
}

sealed interface BrowserDialog {
    data object NewFolder : BrowserDialog
    data class Rename(val entry: FileEntry) : BrowserDialog
    data class Delete(val items: List<FileEntry>) : BrowserDialog
    data class Details(val entry: FileEntry) : BrowserDialog
    data class PickTag(val items: List<FileEntry>) : BrowserDialog
    data class NewTag(val items: List<FileEntry>) : BrowserDialog
}

@Composable
fun TopRow(
    navIcon: ImageVector,
    onNav: () -> Unit,
    title: String,
    actions: @Composable () -> Unit = {},
) {
    Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onNav) { Icon(navIcon, stringResource(R.string.back), tint = Pliko.colors.text) }
        Text(
            title,
            color = Pliko.colors.text,
            fontSize = 21.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 8.dp),
        )
        actions()
    }
}

@Composable
private fun SearchBar(onQuery: (String) -> Unit, onClose: () -> Unit) {
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { requestFocusSafely(focus) }
    Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back), tint = Pliko.colors.text) }
        TextField(
            value = text,
            onValueChange = { text = it; onQuery(it) },
            placeholder = { Text(stringResource(R.string.search_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Pliko.colors.search,
                unfocusedContainerColor = Pliko.colors.search,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                cursorColor = Pliko.colors.accent,
            ),
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.weight(1f).padding(end = 12.dp).focusRequester(focus),
        )
    }
}

@Composable
private fun BottomActions(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Pliko.colors.background).navigationBarsPadding().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun BottomAction(icon: ImageVector, label: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).clickable(enabled = enabled, onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val tint = if (enabled) Pliko.colors.text else Pliko.colors.textSecondary.copy(alpha = 0.5f)
        Icon(icon, label, tint = tint, modifier = Modifier.size(24.dp))
        Text(label, color = tint, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}
