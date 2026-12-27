package app.pliko.ui.browser

import app.pliko.ui.components.GlassPane
import app.pliko.ui.components.GlassScaffold
import app.pliko.ui.components.barBackground
import app.pliko.ui.theme.GlassMode
import app.pliko.ui.theme.LocalGlass
import app.pliko.ui.theme.cardSurface
import app.pliko.ui.components.PlikoMenu
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.focus.onFocusChanged
import app.pliko.ui.tv.arrowsLeaveField
import app.pliko.ui.tv.forRemote
import app.pliko.ui.tv.okOpensKeyboard
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import app.pliko.ui.components.PlikoIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.pliko.PlikoApplication
import androidx.compose.material.icons.filled.Home
import app.pliko.R
import app.pliko.core.archive.ArchiveFileSource
import app.pliko.core.archive.Archives
import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.FileSource
import app.pliko.core.fs.PathUtils
import app.pliko.data.Settings
import app.pliko.ui.ArchiveOrigin
import app.pliko.ui.LocalNavigator
import app.pliko.ui.Location
import app.pliko.ui.Screen
import app.pliko.ui.components.EmptyState
import app.pliko.ui.locations.LocationsList
import app.pliko.ui.theme.Pliko
import app.pliko.util.FileIntents
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Formats that are opened as a folder when tapped (apk/epub stay "open with"). */
fun opensAsArchive(name: String): Boolean {
    val ext = name.substringAfterLast('.', "").lowercase()
    return Archives.isArchive(name) && ext !in setOf("apk", "apks", "xapk", "epub", "jar", "deb")
}

@Composable
fun BrowserScreen(screen: Screen.Browser) {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val navigator = LocalNavigator.current
    val scope = app.pliko.ui.rememberRetainedScope()
    val settings by container.settings.flow.collectAsState(initial = Settings())
    val controller = app.pliko.ui.rememberRetained("controller") { BrowserController(context, container, scope) }
    val registry = container.sources

    val initialSource = app.pliko.ui.rememberRetained("source") { java.util.Optional.ofNullable(registry.get(screen.sourceId)) }.orElse(null)
    if (initialSource == null) {
        LaunchedEffect(Unit) {
            app.pliko.util.MainToast.makeText(context, R.string.location_unavailable, android.widget.Toast.LENGTH_SHORT).show()
            navigator.pop()
        }
        return
    }
    val title = if (screen.split) screen.rootLabel else registry.label(screen.sourceId) ?: screen.rootLabel
    val panes = app.pliko.ui.rememberRetained("panes") {
        if (screen.split) {
            // From the home screen's menu: two panes, each showing the home screen to pick a place from.
            mutableStateListOf(
                PaneState(null, "/", "", "/", scope).also { it.sort = settings.sort; it.showHidden = settings.showHidden },
                PaneState(null, "/", "", "/", scope).also { it.sort = settings.sort; it.showHidden = settings.showHidden },
            )
        } else {
            mutableStateListOf(PaneState(initialSource, screen.rootPath, screen.rootLabel, screen.startPath, scope))
        }
    }
    var activeIndex by app.pliko.ui.rememberRetained("active") { mutableIntStateOf(0) }
    val active = panes[activeIndex.coerceIn(0, panes.lastIndex)]
    val split = panes.size > 1
    val activeSource: FileSource? = active.source
    val readOnly = activeSource?.readOnly == true

    app.pliko.ui.rememberRetained("close") {
        app.pliko.ui.OnRemoved { if (screen.sourceId.startsWith("archive:")) registry.closeArchive(screen.sourceId) }
    }

    LaunchedEffect(settings.sort, settings.showHidden) {
        panes.forEach {
            it.sort = settings.sort
            it.showHidden = settings.showHidden
            if (!it.isPicker) { if (it.entries.isEmpty() && !it.loading) it.refresh() else it.applyView() }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        panes.forEach { if (!it.isPicker) it.refresh() }
        controller.syncBackEdits()
    }
    // A file operation finished somewhere (also on another screen, e.g. "Wypakuj tutaj" inside an
    // archive): list the folders again, also when coming back to this screen afterwards.
    val seenChanges = app.pliko.ui.rememberRetained("seenChanges") { java.util.concurrent.atomic.AtomicInteger(FileChanges.version) }
    val changes = FileChanges.version
    LaunchedEffect(changes) {
        if (seenChanges.getAndSet(changes) != changes) panes.forEach { if (!it.isPicker) it.refresh() }
    }

    var dialog by remember { mutableStateOf<BrowserDialog?>(null) }
    var searchOpen by remember { mutableStateOf(screen.startSearch) }
    val tags by container.tags.tags.collectAsState()

    fun refreshAll() = panes.forEach { if (!it.isPicker) it.refresh() }

    fun pickLocation(pane: PaneState, loc: Location) {
        val src = registry.get(loc.sourceId)
        if (src == null) {
            app.pliko.util.MainToast.makeText(context, R.string.location_unavailable, android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        pane.setLocation(src, loc.rootPath, loc.label, loc.startPath)
    }

    /** In split view, screens opened from a pane (Sieć, Ustawienia, the editor...) stay inside it. */
    fun paneNav(pane: PaneState): app.pliko.ui.PaneNavigator = pane.nav ?: app.pliko.ui.PaneNavigator(navigator) { b ->
        val index = panes.indexOf(pane)
        if (index >= 0) activeIndex = index
        pickLocation(pane, Location(b.sourceId, b.rootPath, b.rootLabel, b.startPath))
    }.also { pane.nav = it }

    fun navFor(pane: PaneState): app.pliko.ui.Navigator = if (split) paneNav(pane) else navigator

    // Split view geometry, used for the draggable divider and for "back" on the pane under the finger.
    var splitFraction by app.pliko.ui.rememberRetained("splitFraction") { androidx.compose.runtime.mutableFloatStateOf(0.5f) }
    var panesTop by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    var panesHeight by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }

    fun activate(index: Int) {
        // The other pane keeps its selection, so files picked above stay picked while choosing a folder below.
        if (activeIndex != index && index in panes.indices) activeIndex = index
    }

    /** Closes split view and keeps pane [keep] (0 = top, 1 = bottom), like dragging Android's split bar to an edge. */
    fun closeSplit(keep: Int) {
        if (!split) return
        // A pane still showing the location list can't stand alone, so the other one stays then.
        val k = if (panes[keep].isPicker) 1 - keep else keep
        if (panes[k].isPicker) {
            // Both panes still show the home screen: closing split view simply goes home.
            navigator.homeTab = 0
            navigator.crossFadeNext = true
            navigator.popToHome()
            return
        }
        panes.removeAt(1 - k)
        activeIndex = 0
        splitFraction = 0.5f
    }

    fun toggleSplit() {
        if (split) {
            closeSplit(0)
        } else {
            // The second window starts at the list of locations, so any place can be chosen.
            panes.add(PaneState(null, "/", "", "/", scope).also {
                it.sort = settings.sort
                it.showHidden = settings.showHidden
            })
            activeIndex = 1
        }
    }

    val motion = app.pliko.ui.theme.LocalMotion.current
    // Animations need the composition's frame clock, so they run in a UI scope (not the retained one).
    val uiScope = androidx.compose.runtime.rememberCoroutineScope()

    /** Animates the split bar to [target] (0 = top edge, 1 = bottom edge). */
    suspend fun animateSplit(target: Float, bouncy: Boolean = false) {
        val to = target.coerceIn(0.001f, 0.999f)
        if (!motion.enabled) { splitFraction = to; return }
        val spec: androidx.compose.animation.core.AnimationSpec<Float> = if (bouncy) {
            // Springy settle, a little faster or slower with the animation speed setting.
            androidx.compose.animation.core.spring(dampingRatio = 0.72f, stiffness = 420f * motion.speed * motion.speed)
        } else {
            androidx.compose.animation.core.tween(motion.ms(280), easing = app.pliko.ui.theme.Motion.Emphasized)
        }
        androidx.compose.animation.core.Animatable(splitFraction).animateTo(to, spec) { splitFraction = value }
    }

    fun finishSplitDrag() {
        uiScope.launch {
            when {
                // Dragged to the very bottom: the top pane grows over the whole screen and stays.
                splitFraction > 0.88f -> { animateSplit(1f); closeSplit(0) }
                // To the very top with the location list below: it grows, then the home screen takes over.
                splitFraction < 0.12f && panes.getOrNull(1)?.isPicker == true -> {
                    animateSplit(0f)
                    navigator.homeTab = 0
                    navigator.crossFadeNext = true
                    navigator.popToHome()
                }
                // To the very top: the bottom pane stays.
                splitFraction < 0.12f -> { animateSplit(0f); closeSplit(1) }
                else -> animateSplit(splitFraction.coerceIn(0.15f, 0.85f), bouncy = true)
            }
        }
    }

    fun handleBack() {
        val pane = panes[activeIndex.coerceIn(0, panes.lastIndex)]
        when {
            split && pane.nav?.showing == true -> pane.nav?.pop()
            searchOpen -> { searchOpen = false; pane.closeSearch() }
            pane.selectionMode -> pane.clearSelection()
            !pane.isPicker && pane.up() -> Unit
            split && activeIndex == 1 && !pane.isPicker -> pane.showPicker()
            else -> navigator.pop()
        }
    }

    val splitSideBySide = androidx.compose.ui.platform.LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }
    androidx.activity.compose.PredictiveBackHandler { progress ->
        var touchY = -1f
        try {
            progress.collect { e -> touchY = if (splitSideBySide) e.touchX else e.touchY }
            // A back swipe acts on the pane it was made over (top or bottom); the back button on the active one.
            if (split && touchY > 0f && panesHeight > 0f) {
                val dividerY = panesTop + panesHeight * splitFraction
                activate(if (touchY < dividerY) 0 else 1)
            }
            handleBack()
        } catch (e: kotlinx.coroutines.CancellationException) {
            // Gesture cancelled: nothing to do.
        }
    }

    /** Opens an archive like a folder; in split view inside the pane it was tapped in. */
    fun openArchive(source: FileSource, entry: FileEntry, pane: PaneState? = null) {
        val target = if (pane != null) navFor(pane) else navigator
        controller.openArchive(source, entry) { id ->
            target.push(Screen.Browser("/", entry.name, sourceId = id, archive = ArchiveOrigin(source.id, entry.path)))
        }
    }

    if (screen.autoOpen != null) {
        val opened = app.pliko.ui.rememberRetained("autoOpened") { java.util.concurrent.atomic.AtomicBoolean(false) }
        LaunchedEffect(Unit) {
            if (opened.compareAndSet(false, true)) {
                val entry = withContext(Dispatchers.IO) { initialSource.stat(screen.autoOpen) }
                if (entry != null) openArchive(initialSource, entry)
            }
        }
    }

    fun open(entry: FileEntry, pane: PaneState) {
        val src = pane.source ?: return
        when {
            entry.isDirectory -> {
                searchOpen = false
                pane.navigateTo(entry.path)
            }
            opensAsArchive(entry.name) -> openArchive(src, entry, pane)
            app.pliko.core.text.TextFiles.isText(entry.name) -> controller.whenReadable(src, entry) { navFor(pane).push(Screen.TextEditor(src.id, entry.path, entry.name)) }
            else -> controller.whenReadable(src, entry) { controller.openFile(src, entry, siblings = if (pane.searchQuery != null) pane.searchResults else pane.entries) }
        }
    }

    fun startExtract(items: List<FileEntry>?, archiveEntry: FileEntry?) {
        // From inside an archive: items are archive paths; from a list: archiveEntry is the file.
        dialog = BrowserDialog.Extract(items, archiveEntry)
    }

    // Carrying selected files with a finger (drop into a folder or the other pane).
    // The drag lives for the whole app (MainActivity hosts it), so files stay under the finger on other screens.
    // A screen shown inside a split pane (an archive) uses the drop handling of the split screen around it,
    // so files can be carried out of the archive into the other pane.
    val parentHandler = LocalDropHandler.current
    val nestedInPane = parentHandler != null
    val appDrag = LocalFileDrag.current
    val fileDrag = appDrag ?: remember { FileDrag() }
    // After the finger lifts, ask whether to move or copy.
    var pendingDrop by remember { mutableStateOf<FileDrag.Drop?>(null) }
    val onDropNow by androidx.compose.runtime.rememberUpdatedState<(FileDrag.Drop) -> Unit> { d ->
        val to = d.to.source
        when {
            d.from.source == null || to == null -> d.held?.let(fileDrag.releaseSource)
            to.readOnly -> {
                d.held?.let(fileDrag.releaseSource)
                app.pliko.util.MainToast.makeText(context, R.string.drop_read_only, android.widget.Toast.LENGTH_SHORT).show()
            }
            else -> pendingDrop = d
        }
    }
    val onSpringNow by androidx.compose.runtime.rememberUpdatedState<(PaneState, FileEntry) -> Unit> { pane, entry ->
        panes.indexOf(pane).takeIf { it >= 0 }?.let { activeIndex = it }
        pane.navigateTo(entry.path)
    }
    val dropHandler = parentHandler ?: remember {
        object : DropHandler {
            override fun onDrop(d: FileDrag.Drop) = onDropNow(d)
            override fun onSpringOpen(pane: PaneState, entry: FileEntry) = onSpringNow(pane, entry)
        }
    }
    pendingDrop?.let { d ->
        val canMove = d.from.source?.readOnly != true
        // An archive the files came from stays open until the transfer has taken it over (or the question is closed).
        DisposableEffect(d) { onDispose { d.held?.let(fileDrag.releaseSource) } }
        DropChoiceDialog(d, onDismiss = { pendingDrop = null }, canMove = canMove) { move ->
            pendingDrop = null
            val from = d.from.source
            val to = d.to.source
            if (from != null && to != null) {
                d.from.clearSelection()
                controller.transfer(d.items, from, to, d.dir, move = move && canMove) { refreshAll() }
            }
        }
    }
    /** Pastes (or moves) the clipboard's files into [pane]'s current folder. */
    fun pasteInto(pane: PaneState) {
        val clip = controller.clipboard ?: return
        val target = pane.source ?: return
        if (target.readOnly) return
        controller.clipboard = null
        controller.transfer(clip.items, clip.source, target, pane.path, clip.move) { refreshAll() }
    }
    // "Dodaj pliki" in an archive: the system's file picker, whose files are copied into the folder it was opened from.
    var addTo by remember { mutableStateOf<Pair<FileSource, String>?>(null) }
    val filePicker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val (target, dir) = addTo ?: return@rememberLauncherForActivityResult
        addTo = null
        if (uris.isNotEmpty()) controller.addPicked(uris, target, dir) { refreshAll() }
    }
    fun pickFiles(pane: PaneState) {
        addTo = (pane.source ?: return) to pane.path
        runCatching { filePicker.launch(arrayOf("*/*")) }.onFailure {
            app.pliko.util.MainToast.makeText(context, R.string.no_app_to_open, android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    val dragHost: @Composable (@Composable () -> Unit) -> Unit = { body ->
        // Normally the app-wide host in MainActivity follows the finger; a screen shown on its own (tests) hosts its own.
        if (appDrag != null) body() else FileDragHost(fileDrag, Modifier.fillMaxSize()) { body() }
    }
    androidx.compose.runtime.CompositionLocalProvider(LocalFileDrag provides fileDrag, LocalDropHandler provides dropHandler) {
    dragHost {
        // With a glass effect on, lists scroll under the bars. One folder open: the path row joins the top bar;
        // split view: every pane has its own path row, glass over its list (GlassPane).
        val glass = LocalGlass.current != GlassMode.OFF
        val headerInBar = glass && !split && !active.isPicker
        // Bars at the bottom: actions for the selection, or paste. A screen open inside the active pane shows its own.
        val clip = controller.clipboard
        val paneScreenShown = split && active.nav?.showing == true
        val showBottom = !paneScreenShown && activeSource != null && (active.selectionMode || (clip != null && !readOnly))
        GlassScaffold(
        topEstimate = if (headerInBar) 146.dp else 64.dp,
        top = {
        // ---------- Top bar ----------
        if (searchOpen && !active.isPicker) {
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
                PlikoIconButton(onClick = { active.selectAll() }) {
                    Icon(
                        if (active.selection.size == list.size && list.isNotEmpty()) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                        stringResource(R.string.select_all),
                        tint = if (active.selection.size == list.size && list.isNotEmpty()) Pliko.colors.accent else Pliko.colors.textSecondary,
                    )
                }
            }
        } else {
            var menu by remember { mutableStateOf(false) }
            // Remote's Menu key: the ⋮ menu (in selection mode the bottom bar's "More" opens instead).
            app.pliko.ui.tv.OnMenuKey(enabled = !active.selectionMode) { menu = true }
            TopRow(
                navIcon = Icons.AutoMirrored.Filled.ArrowBack,
                onNav = { handleBack() },
                title = title,
                extraNav = {
                    PlikoIconButton(onClick = {
                        navigator.homeTab = 0
                        navigator.popToHome()
                    }, modifier = Modifier.testTag("browser_home")) {
                        Icon(Icons.Default.Home, stringResource(R.string.home), tint = Pliko.colors.text)
                    }
                },
            ) {
                if (screen.archive != null) {
                    PlikoIconButton(onClick = { startExtract(null, null) }) {
                        Icon(Icons.Default.Unarchive, stringResource(R.string.extract_all), tint = Pliko.colors.text)
                    }
                }
                ViewModeButton(settings, container.settings)
                PlikoIconButton(onClick = { if (!active.isPicker) searchOpen = true }, enabled = !active.isPicker) {
                    Icon(Icons.Default.Search, stringResource(R.string.search), tint = Pliko.colors.text)
                }
                Box {
                    PlikoIconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.more), tint = Pliko.colors.text) }
                    PlikoMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        val clipboard = controller.clipboard
                        if (clipboard != null && !active.isPicker && !readOnly && !(split && active.nav?.showing == true)) {
                            // Files copied in another window (or the other pane) can be pasted here.
                            DropdownMenuItem(
                                text = { Text(stringResource(if (clipboard.move) R.string.move_here_count else R.string.paste_here_count, clipboard.items.size)) },
                                leadingIcon = { Icon(if (clipboard.move) Icons.AutoMirrored.Filled.DriveFileMove else Icons.Default.ContentPaste, null, tint = Pliko.colors.accent) },
                                modifier = Modifier.testTag("menu_paste"),
                                onClick = { menu = false; pasteInto(active) },
                            )
                            HorizontalDivider(color = Pliko.colors.divider)
                        }
                        if (!active.isPicker) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.menu_edit)) }, onClick = { menu = false; active.forcedSelectionMode = true })
                            if (!readOnly) {
                                if (activeSource is ArchiveFileSource) {
                                    DropdownMenuItem(text = { Text(stringResource(R.string.archive_add_files)) }, modifier = Modifier.testTag("menu_add_files"), onClick = { menu = false; pickFiles(active) })
                                }
                                DropdownMenuItem(text = { Text(stringResource(R.string.menu_new_folder)) }, onClick = { menu = false; dialog = BrowserDialog.NewFolder })
                            }
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(if (split) R.string.menu_close_split else R.string.menu_split_view)) },
                            onClick = {
                                menu = false
                                uiScope.launch {
                                    if (split) { animateSplit(1f); closeSplit(0) }
                                    else {
                                        // The new pane slides up from the bottom edge.
                                        splitFraction = 0.999f
                                        toggleSplit()
                                        animateSplit(0.5f, bouncy = true)
                                    }
                                }
                            },
                        )
                        if (split && !active.isPicker) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.change_location)) }, onClick = { menu = false; active.showPicker() })
                        }
                        DropdownMenuItem(text = { Text(stringResource(R.string.settings)) }, onClick = { menu = false; navFor(active).push(Screen.Settings) })
                    }
                }
            }
        }

        if (headerInBar) {
            PaneHeader(
                pane = active,
                active = true,
                showActiveMarker = false,
                onSortChange = { scope.launch { container.settings.setSort(it) } },
                onActivate = { activeIndex = 0 },
            )
            if (activeSource != null && activeSource.id == "local" && container.localSource.needsShizuku(active.path)) {
                ShizukuHint { navigator.push(Screen.SettingsPage(app.pliko.ui.settings.SettingsSection.ACCESS, R.string.shizuku)) }
            }
        }
        },
        bottom = if (glass && !showBottom) null else ({
        // ---------- Bottom bars ----------
        when {
            paneScreenShown -> Spacer(Modifier.navigationBarsPadding())
            active.selectionMode && activeSource != null -> {
                val selected = active.selection.values.toList()
                var more by remember { mutableStateOf(false) }
                app.pliko.ui.tv.OnMenuKey(enabled = selected.isNotEmpty()) { more = true }
                val isArchive = screen.archive != null && activeSource.id == screen.sourceId
                @Composable
                fun androidx.compose.foundation.layout.RowScope.MoveAndDelete(selected: List<FileEntry>) {
                    BottomAction(Icons.AutoMirrored.Filled.DriveFileMove, stringResource(R.string.act_move), Modifier.weight(1f), enabled = selected.isNotEmpty()) {
                        controller.clipboard = Clipboard(activeSource, selected, move = true)
                        active.clearSelection()
                    }
                    BottomAction(Icons.Default.Delete, stringResource(R.string.act_delete), Modifier.weight(1f), enabled = selected.isNotEmpty()) {
                        dialog = BrowserDialog.Delete(selected)
                    }
                }
                BottomActions {
                    if (isArchive) {
                        BottomAction(Icons.Default.Unarchive, stringResource(R.string.extract), Modifier.weight(1f), enabled = selected.isNotEmpty()) {
                            startExtract(selected, null)
                        }
                        if (!readOnly) MoveAndDelete(selected)
                    } else {
                        BottomAction(Icons.Default.Share, stringResource(R.string.act_share), Modifier.weight(1f), enabled = selected.any { !it.isDirectory }) {
                            if (activeSource.id == "local") FileIntents.share(context, selected)
                            else selected.firstOrNull { !it.isDirectory }?.let { f -> controller.withLocalCopy(activeSource, f) { FileIntents.shareFiles(context, listOf(it)) } }
                        }
                        if (activeSource.id == "local") {
                            BottomAction(Icons.Default.BookmarkBorder, stringResource(R.string.act_tag), Modifier.weight(1f), enabled = selected.isNotEmpty()) {
                                dialog = BrowserDialog.PickTag(selected)
                            }
                        }
                        if (!readOnly) MoveAndDelete(selected)
                    }
                    Box(Modifier.weight(1f)) {
                        BottomAction(Icons.Default.MoreVert, stringResource(R.string.act_more), Modifier.fillMaxWidth(), enabled = selected.isNotEmpty()) { more = true }
                        PlikoMenu(expanded = more, onDismissRequest = { more = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.act_copy)) }, onClick = {
                                more = false
                                controller.clipboard = Clipboard(activeSource, selected, move = false)
                                active.clearSelection()
                            })
                            val other = if (split) panes[1 - activeIndex] else null
                            val otherSource = other?.source
                            if (other != null && otherSource != null && !otherSource.readOnly) {
                                DropdownMenuItem(text = { Text(stringResource(R.string.act_copy_other)) }, onClick = {
                                    more = false
                                    active.clearSelection()
                                    controller.transfer(selected, activeSource, otherSource, other.path, move = false) { refreshAll() }
                                })
                                if (!readOnly) {
                                    DropdownMenuItem(text = { Text(stringResource(R.string.act_move_other)) }, onClick = {
                                        more = false
                                        active.clearSelection()
                                        controller.transfer(selected, activeSource, otherSource, other.path, move = true) { refreshAll() }
                                    })
                                }
                            }
                            if (!readOnly && !isArchive) {
                                DropdownMenuItem(text = { Text(stringResource(R.string.compress)) }, onClick = {
                                    more = false
                                    dialog = BrowserDialog.Compress(selected)
                                })
                            }
                            if (!readOnly && !isArchive && activeSource?.supportsPermissions == true) {
                                DropdownMenuItem(text = { Text(stringResource(R.string.act_permissions)) }, modifier = Modifier.testTag("menu_permissions"), onClick = {
                                    more = false
                                    dialog = BrowserDialog.Permissions(selected)
                                })
                            }
                            val convertKind = if (!readOnly && !isArchive && selected.none { it.isDirectory }) app.pliko.convert.ConvertFormats.commonKind(selected.map { it.name }) else null
                            if (convertKind != null) {
                                DropdownMenuItem(text = { Text(stringResource(R.string.act_convert)) }, modifier = Modifier.testTag("menu_convert"), onClick = {
                                    more = false
                                    dialog = BrowserDialog.Convert(selected, convertKind)
                                })
                            }
                            if (selected.size == 1 && !selected.first().isDirectory && Archives.isArchive(selected.first().name) && !isArchive) {
                                DropdownMenuItem(text = { Text(stringResource(R.string.extract)) }, onClick = {
                                    more = false
                                    startExtract(null, selected.first())
                                })
                            }
                            if (activeSource.id == "local" && selected.any { !it.isDirectory } && !readOnly) {
                                DropdownMenuItem(text = { Text(stringResource(R.string.move_to_vault)) }, onClick = {
                                    more = false
                                    if (!container.vault.isSetUp) {
                                        app.pliko.util.MainToast.makeText(context, R.string.vault_setup_first, android.widget.Toast.LENGTH_LONG).show()
                                        navFor(active).push(Screen.Vault)
                                    } else {
                                        dialog = BrowserDialog.ToVault(selected)
                                    }
                                })
                            }
                            if (selected.size == 1) {
                                if (!readOnly) {
                                    DropdownMenuItem(text = { Text(stringResource(R.string.act_rename)) }, onClick = {
                                        more = false
                                        dialog = BrowserDialog.Rename(selected.first())
                                    })
                                }
                                DropdownMenuItem(text = { Text(stringResource(R.string.act_details)) }, onClick = {
                                    more = false
                                    dialog = BrowserDialog.Details(selected.first())
                                })
                                if (!selected.first().isDirectory) {
                                    DropdownMenuItem(text = { Text(stringResource(R.string.act_open_with)) }, onClick = {
                                        more = false
                                        controller.openFile(activeSource, selected.first(), chooser = true)
                                    })
                                }
                            }
                        }
                    }
                }
            }
            clip != null && activeSource != null && !readOnly -> {
                Row(
                    Modifier.fillMaxWidth().barBackground(Pliko.colors.card).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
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
                            .clickable { pasteInto(active) }
                            .padding(horizontal = 18.dp, vertical = 12.dp),
                    )
                }
            }
            else -> Spacer(Modifier.navigationBarsPadding())
        }
        }),
        ) { insets ->
        // ---------- Panes ----------
        // Side by side when the screen is wider than tall (landscape, tablets), stacked otherwise;
        // rotating the device switches between the two.
        val density = androidx.compose.ui.platform.LocalDensity.current
        val configuration = androidx.compose.ui.platform.LocalConfiguration.current
        val sideBySide = configuration.screenWidthDp > configuration.screenHeightDp
        // Room the screen's bars take over a pane: with panes on top of each other each bar covers only one of them.
        val barTop = insets.calculateTopPadding()
        val barBottom = insets.calculateBottomPadding()
        val paneBody: @Composable (Int, PaneState) -> Unit = { index, pane ->
            val paneInsets = PaddingValues(
                top = if (sideBySide || index == 0) barTop else 0.dp,
                bottom = if (sideBySide || index == panes.lastIndex) barBottom else 0.dp,
            )
            Column(
                Modifier.fillMaxSize().graphicsLayer {
                    // The pane about to close fades and shrinks a little as the bar nears its edge.
                    if (split) {
                        val closing = if (index == 1) ((splitFraction - 0.72f) / 0.18f) else ((0.28f - splitFraction) / 0.18f)
                        val p = closing.coerceIn(0f, 1f)
                        alpha = 1f - 0.55f * p
                        val sc = 1f - 0.05f * p
                        scaleX = sc; scaleY = sc
                    }
                }.paneDropTarget(index, pane, nestedInPane)
                    // Remote: moving focus into a pane makes it the active one too.
                    .onFocusChanged { if (it.hasFocus) activate(index) }
                    .pointerInput(index) {
                    // Any touch inside a pane makes it the active one (back, menu and actions follow it).
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        activate(index)
                    }
                },
            ) {
            val inPane = if (split) paneNav(pane) else null
            if (inPane != null && inPane.showing) {
                // A screen opened from this pane (Sieć, Chmura, Ustawienia, Kosz...) shows inside it.
                val depth = inPane.stack.lastIndex
                val shown = inPane.stack.last()
                androidx.compose.runtime.CompositionLocalProvider(
                    app.pliko.ui.LocalNavigator provides inPane,
                    app.pliko.ui.LocalScreenDepth provides depth,
                ) {
                    Box(
                        Modifier.weight(1f).fillMaxWidth().padding(paneInsets)
                            .consumeWindowInsets(androidx.compose.foundation.layout.WindowInsets.systemBars)
                            .testTag("pane_screen"),
                    ) {
                        androidx.compose.runtime.key(depth, shown) { app.pliko.ScreenContent(shown) }
                    }
                }
            } else if (pane.isPicker) {
                // The second window shows Pliko's home screen; storage places open inside this pane.
                androidx.compose.runtime.CompositionLocalProvider(app.pliko.ui.LocalNavigator provides (inPane ?: navigator)) {
                    Box(Modifier.testTag("pane_home")) {
                        app.pliko.ui.home.FilesTab(
                            picker = { activeIndex = index; pickLocation(pane, it) },
                            // A tap on an empty spot activates the pane. Not a clickable: the remote must not focus the whole pane.
                            modifier = Modifier.pointerInput(index) { detectTapGestures { activeIndex = index } },
                            insets = paneInsets,
                        )
                    }
                }
            } else {
                val list: @Composable (PaddingValues) -> Unit = { room -> PaneContent(
                    pane = pane,
                    mode = settings.viewMode,
                    sizeStep = settings.viewSize(),
                    onOpen = { open(it, pane) },
                    onActivate = {
                        if (activeIndex != index) {
                            panes[activeIndex].clearSelection()
                            activeIndex = index
                        }
                    },
                    backgroundMenu = { dismiss -> PaneBackgroundMenu(pane, dismiss, onPaste = { pasteInto(pane) }, onNewFolder = { activeIndex = index; dialog = BrowserDialog.NewFolder }, onAddFiles = { activeIndex = index; pickFiles(pane) }) },
                    modifier = Modifier.fillMaxSize(),
                    focusOnOpen = index == activeIndex,
                    insets = room,
                ) }
                if (headerInBar) list(insets) else GlassPane(paneInsets, header = {
                    PaneHeader(
                        pane = pane,
                        active = index == activeIndex,
                        showActiveMarker = split,
                        onSortChange = { scope.launch { container.settings.setSort(it) } },
                        onActivate = { activeIndex = index },
                        onChangeLocation = if (split) ({ activeIndex = index; pane.showPicker() }) else null,
                    )
                    val src = pane.source
                    if (src != null && src.id == "local" && container.localSource.needsShizuku(pane.path)) {
                        ShizukuHint { navFor(pane).push(Screen.SettingsPage(app.pliko.ui.settings.SettingsSection.ACCESS, R.string.shizuku)) }
                    }
                }, content = list)
            }

            }
        }
        val divider: @Composable () -> Unit = {
            SplitDivider(
                vertical = sideBySide,
                nearEdge = splitFraction > 0.88f || splitFraction < 0.12f,
                onDrag = { delta ->
                    if (panesHeight > 0f) splitFraction = (splitFraction + delta / panesHeight).coerceIn(0.04f, 0.96f)
                },
                onDragEnd = { finishSplitDrag() },
            )
        }
        val measure = Modifier.onGloballyPositioned { c ->
            // Along the split axis: start and length of the area the panes share (without the bars over it).
            val before = if (sideBySide) 0f else with(density) { barTop.toPx() }
            val after = if (sideBySide) 0f else with(density) { barBottom.toPx() }
            panesTop = before + if (sideBySide) c.positionInWindow().x else c.positionInWindow().y
            panesHeight = (if (sideBySide) c.size.width.toFloat() else c.size.height.toFloat()) - before - after
        }
        SplitLayout(sideBySide, { splitFraction }, barTop, barBottom, Modifier.fillMaxSize().then(measure)) {
            panes.forEachIndexed { index, pane ->
                if (index > 0) divider()
                paneBody(index, pane)
            }
        }

        }
    }
    }

    // ---------- Dialogs ----------
    // The progress dialog and the questions of an operation are shown app-wide (TransferDialogHost).
    val src = activeSource
    if (src != null) when (val d = dialog) {
        null -> Unit
        BrowserDialog.NewFolder -> NameDialog(
            title = stringResource(R.string.menu_new_folder),
            label = stringResource(R.string.folder_name),
            initial = "",
            isDirectory = true,
            validate = { controller.validateName(it, active.path, src, known = active.entries) },
            onConfirm = { name -> dialog = null; controller.createFolder(src, active.path, name) { active.refresh() } },
            onDismiss = { dialog = null },
        )
        is BrowserDialog.Rename -> NameDialog(
            title = stringResource(R.string.rename_title),
            label = stringResource(if (d.entry.isDirectory) R.string.folder_name else R.string.file_name),
            initial = d.entry.name,
            isDirectory = d.entry.isDirectory,
            validate = { controller.validateName(it, d.entry.parentPath ?: "/", src, d.entry.name, known = active.entries) },
            onConfirm = { name ->
                dialog = null
                active.clearSelection()
                controller.rename(src, d.entry, name) { refreshAll() }
            },
            onDismiss = { dialog = null },
        )
        is BrowserDialog.Delete -> DeleteDialog(d.items, onConfirm = {
            dialog = null
            active.clearSelection()
            controller.delete(d.items, src) { refreshAll() }
        }, onDismiss = { dialog = null }, toTrash = controller.usesTrash(src, d.items))
        is BrowserDialog.Details -> DetailsDialog(d.entry) { dialog = null }
        is BrowserDialog.PickTag -> TagPickerDialog(
            tags = tags,
            onPick = { tag ->
                dialog = null
                active.clearSelection()
                scope.launch {
                    container.tags.addFiles(tag.id, d.items.map { it.path })
                    app.pliko.util.MainToast.makeText(context, context.getString(R.string.tag_added, app.pliko.ui.tags.tagDisplayName(context, tag)), android.widget.Toast.LENGTH_SHORT).show()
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
                    app.pliko.util.MainToast.makeText(context, context.getString(R.string.tag_added, name.trim()), android.widget.Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { dialog = null },
        )
        is BrowserDialog.Compress -> {
            val names = remember(active.entries) { active.entries.map { it.name.lowercase() }.toSet() }
            CompressDialog(
                defaultName = if (d.items.size == 1) archiveBaseName(d.items.first().name) else PathUtils.name(active.path).ifEmpty { "Archiwum" },
                exists = { it.lowercase() in names },
                onConfirm = { name, format, password, options ->
                    dialog = null
                    active.clearSelection()
                    controller.compress(src, d.items, active.path, name, format, password, options) { refreshAll() }
                },
                onDismiss = { dialog = null },
            )
        }
        is BrowserDialog.Permissions -> PermissionsDialog(
            items = d.items,
            onConfirm = { mode, recursive, target ->
                dialog = null
                active.clearSelection()
                controller.setPermissions(src, d.items, mode, recursive, target) { refreshAll() }
            },
            onDismiss = { dialog = null },
        )
        is BrowserDialog.Convert -> ConvertDialog(
            names = d.items.map { it.name },
            kind = d.kind,
            onConfirm = { target, options ->
                dialog = null
                active.clearSelection()
                controller.convert(src, d.items, active.path, target, options) { refreshAll() }
            },
            onDismiss = { dialog = null },
        )
        is BrowserDialog.ToVault -> ToVaultDialog(
            onConfirm = {
                dialog = null
                active.clearSelection()
                controller.moveToVault(src, d.items) { refreshAll() }
            },
            onDismiss = { dialog = null },
        )
        is BrowserDialog.Extract -> {
            // Destination defaults: next to the archive file.
            val origin = screen.archive
            val archiveEntry = d.archiveEntry
            val baseSource: FileSource? = if (archiveEntry != null) src else origin?.let { registry.get(it.sourceId) }
            val baseDir: String = if (archiveEntry != null) active.path else (origin?.path?.let { PathUtils.parent(it) } ?: "/")
            val archiveName = archiveEntry?.name ?: origin?.path?.let { PathUtils.name(it) } ?: screen.rootLabel
            val folder = archiveBaseName(archiveName)
            ExtractDialog(
                archiveName = archiveName,
                folderName = folder,
                onConfirm = { target ->
                    dialog = null
                    active.clearSelection()
                    fun run(targetSource: FileSource, dir: String) {
                        if (archiveEntry != null) controller.extractFile(src, archiveEntry, targetSource, dir) { refreshAll() }
                        else controller.extract(screen.sourceId, d.items?.map { it.path }, targetSource, dir) { refreshAll() }
                    }
                    when (target) {
                        ExtractTarget.NEW_FOLDER -> if (baseSource != null && !baseSource.readOnly) run(baseSource, PathUtils.join(baseDir, folder))
                        ExtractTarget.HERE -> if (baseSource != null && !baseSource.readOnly) run(baseSource, baseDir)
                        ExtractTarget.PICK -> navFor(active).pickFolder(context.getString(R.string.extract_pick)) { loc ->
                            registry.get(loc.sourceId)?.let { run(it, loc.startPath) }
                        }
                    }
                },
                onDismiss = { dialog = null },
            )
        }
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
    data class Compress(val items: List<FileEntry>) : BrowserDialog
    data class ToVault(val items: List<FileEntry>) : BrowserDialog
    data class Permissions(val items: List<FileEntry>) : BrowserDialog
    data class Convert(val items: List<FileEntry>, val kind: app.pliko.convert.ConvertKind) : BrowserDialog
    /** [items] = selected entries inside an opened archive (null = all); [archiveEntry] = an archive file in a normal folder. */
    data class Extract(val items: List<FileEntry>?, val archiveEntry: FileEntry?) : BrowserDialog
}

@Composable
private fun ShizukuHint(onClick: () -> Unit) {
    Row(
        Modifier
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .fillMaxWidth()
            .cardSurface(14.dp)
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.shizuku_hint), color = Pliko.colors.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(stringResource(R.string.settings), color = Pliko.colors.accent, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun TopRow(
    navIcon: ImageVector,
    onNav: () -> Unit,
    title: String,
    extraNav: (@Composable () -> Unit)? = null,
    actions: @Composable () -> Unit = {},
) {
    Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        PlikoIconButton(onClick = onNav) { Icon(navIcon, stringResource(R.string.back), tint = Pliko.colors.text) }
        extraNav?.invoke()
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
        PlikoIconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back), tint = Pliko.colors.text) }
        TextField(
            value = text,
            onValueChange = { text = it; onQuery(it) },
            placeholder = { Text(stringResource(R.string.search_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search).forRemote(),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Pliko.colors.search,
                unfocusedContainerColor = Pliko.colors.search,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                cursorColor = Pliko.colors.accent,
            ),
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.weight(1f).padding(end = 12.dp).focusRequester(focus).okOpensKeyboard().arrowsLeaveField(),
        )
    }
}

@Composable
private fun BottomActions(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().barBackground(Pliko.colors.background).navigationBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp),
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
        // With a large system font a long word shrinks instead of touching its neighbour or the screen's edge.
        val style = MaterialTheme.typography.labelSmall
        androidx.compose.foundation.text.BasicText(
            label, Modifier.padding(horizontal = 4.dp), style = style.copy(color = tint), maxLines = 1,
            autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = style.fontSize, stepSize = 0.5.sp),
        )
    }
}


/** Confirms "move to vault"; asks for the vault password when the vault is locked. */
@Composable
private fun ToVaultDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val locked = remember { !container.vault.vault.isUnlocked }
    var pw by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    app.pliko.ui.components.PlikoDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.move_to_vault)) },
        text = {
            Column {
                Text(stringResource(R.string.move_to_vault_message))
                if (locked) {
                    Spacer(Modifier.height(12.dp))
                    PasswordField(pw, { pw = it; wrong = false }, stringResource(R.string.vault_password), isError = wrong, supporting = if (wrong) stringResource(R.string.vault_wrong_password) else null)
                }
            }
        },
        confirmButton = {
            app.pliko.ui.components.DialogButton(primary = true, enabled = !locked || pw.isNotEmpty(), onClick = {
                if (locked && !container.vault.unlock(pw)) wrong = true else onConfirm()
            }) { Text(stringResource(R.string.move)) }
        },
        dismissButton = { app.pliko.ui.components.DialogButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}


/**
 * One pane, or two with the bar between them. [fraction] divides the area between the screen's bars ([before] at the
 * top, [after] at the bottom), so the middle looks like the middle; the outer panes then reach under those bars.
 */
@Composable
private fun SplitLayout(sideBySide: Boolean, fraction: () -> Float, before: Dp, after: Dp, modifier: Modifier, content: @Composable () -> Unit) {
    androidx.compose.ui.layout.Layout(content, modifier) { parts, constraints ->
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        if (parts.size < 3) {
            val only = parts.map { it.measure(androidx.compose.ui.unit.Constraints.fixed(w, h)) }
            return@Layout layout(w, h) { only.forEach { it.place(0, 0) } }
        }
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        // An upright bar starts below the top bar: seen through it, it would be a grey smudge.
        val barY = if (sideBySide) before.roundToPx().coerceAtMost(h) else 0
        val bar = parts[1].measure(loose.copy(maxHeight = h - barY))
        val length = if (sideBySide) w else h
        val thick = if (sideBySide) bar.width else bar.height
        val start = if (sideBySide) 0 else before.roundToPx()
        val end = if (sideBySide) 0 else after.roundToPx()
        val shared = (length - thick - start - end).coerceAtLeast(0)
        val first = (start + (shared * fraction()).roundToInt()).coerceIn(0, (length - thick).coerceAtLeast(0))
        val second = (length - thick - first).coerceAtLeast(0)
        fun fixed(size: Int) = if (sideBySide) androidx.compose.ui.unit.Constraints.fixed(size, h) else androidx.compose.ui.unit.Constraints.fixed(w, size)
        val a = parts[0].measure(fixed(first))
        val b = parts[2].measure(fixed(second))
        layout(w, h) {
            a.placeRelative(0, 0)
            if (sideBySide) { bar.placeRelative(first, barY); b.placeRelative(first + thick, 0) } else { bar.place(0, first); b.place(0, first + thick) }
        }
    }
}

/**
 * Bar between the split panes; drag it to resize them, or to the top/bottom edge to close split view.
 * While dragged the handle widens and takes the accent colour; past the closing point it pulses and gives a tick.
 */
@Composable
private fun SplitDivider(vertical: Boolean, nearEdge: Boolean, onDrag: (Float) -> Unit, onDragEnd: () -> Unit) {
    val colors = Pliko.colors
    var dragging by remember { mutableStateOf(false) }
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    LaunchedEffect(nearEdge) {
        if (nearEdge && dragging) haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
    }
    val handleWidth by androidx.compose.animation.core.animateDpAsState(
        when { nearEdge && dragging -> 96.dp; dragging -> 68.dp; else -> 44.dp },
        androidx.compose.animation.core.spring(dampingRatio = 0.6f, stiffness = 500f), label = "handleW",
    )
    val handleHeight by androidx.compose.animation.core.animateDpAsState(if (dragging) 6.dp else 5.dp, label = "handleH")
    val handleColor by androidx.compose.animation.animateColorAsState(
        if (dragging) colors.accent else colors.textSecondary.copy(alpha = 0.6f), label = "handleC",
    )
    val barColor by androidx.compose.animation.animateColorAsState(
        if (dragging) androidx.compose.ui.graphics.lerp(colors.divider, colors.accent, 0.18f) else colors.divider, label = "barC",
    )
    val state = androidx.compose.foundation.gestures.rememberDraggableState(onDrag)
    Box(
        Modifier
            .let { if (vertical) it.fillMaxHeight().width(22.dp) else it.fillMaxWidth().height(22.dp) }
            .background(barColor)
            .testTag("split_divider")
            .draggable(
                state, if (vertical) androidx.compose.foundation.gestures.Orientation.Horizontal else androidx.compose.foundation.gestures.Orientation.Vertical,
                onDragStarted = { dragging = true },
                onDragStopped = { dragging = false; onDragEnd() },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.let { if (vertical) it.width(handleHeight).height(handleWidth) else it.width(handleWidth).height(handleHeight) }
                .background(handleColor, androidx.compose.foundation.shape.RoundedCornerShape(3.dp)),
        )
    }
}

/** Menu of a long press on an empty spot of a folder: paste what was copied, new folder, select all. */
@Composable
private fun PaneBackgroundMenu(pane: PaneState, dismiss: () -> Unit, onPaste: () -> Unit, onNewFolder: () -> Unit, onAddFiles: () -> Unit) {
    val clip = FileClipboard.current
    val writable = pane.source?.readOnly == false
    if (clip != null && writable) {
        DropdownMenuItem(
            text = { Text(stringResource(if (clip.move) R.string.move_here_count else R.string.paste_here_count, clip.items.size)) },
            leadingIcon = { Icon(if (clip.move) Icons.AutoMirrored.Filled.DriveFileMove else Icons.Default.ContentPaste, null, tint = Pliko.colors.accent) },
            modifier = Modifier.testTag("pane_menu_paste"),
            onClick = { dismiss(); onPaste() },
        )
    }
    if (writable && pane.source is ArchiveFileSource) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.archive_add_files)) },
            leadingIcon = { Icon(Icons.AutoMirrored.Filled.NoteAdd, null, tint = Pliko.colors.text) },
            onClick = { dismiss(); onAddFiles() },
        )
    }
    if (writable) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.menu_new_folder)) },
            leadingIcon = { Icon(Icons.Default.CreateNewFolder, null, tint = Pliko.colors.text) },
            onClick = { dismiss(); onNewFolder() },
        )
    }
    DropdownMenuItem(
        text = { Text(stringResource(R.string.select_all)) },
        leadingIcon = { Icon(Icons.Default.CheckBox, null, tint = Pliko.colors.text) },
        onClick = { dismiss(); pane.selectAll() },
    )
}
