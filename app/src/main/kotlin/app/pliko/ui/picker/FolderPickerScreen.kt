package app.pliko.ui.picker

import app.pliko.ui.components.GlassScaffold
import app.pliko.ui.tv.focusFirstOnTv
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import app.pliko.ui.components.PlikoIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pliko.PlikoApplication
import app.pliko.R
import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.FileSource
import app.pliko.core.fs.FileNames
import app.pliko.core.fs.PathUtils
import app.pliko.ui.Location
import app.pliko.ui.LocalNavigator
import app.pliko.ui.Screen
import app.pliko.ui.browser.NameDialog
import app.pliko.ui.browser.TopRow
import app.pliko.ui.components.EmptyState
import app.pliko.ui.components.FolderGlyph
import app.pliko.ui.components.PrimaryButton
import app.pliko.ui.locations.LocationsList
import app.pliko.ui.rememberRetained
import app.pliko.ui.theme.Pliko
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class PickerState {
    var location by mutableStateOf<Location?>(null)
    var source by mutableStateOf<FileSource?>(null)
    var path by mutableStateOf("/")
}

@Composable
fun FolderPickerScreen(screen: Screen.FolderPicker) {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val state = rememberRetained("picker") { PickerState() }
    var folders by remember { mutableStateOf<List<FileEntry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var newFolder by remember { mutableStateOf(false) }
    val loc = state.location
    val src = state.source

    LaunchedEffect(src, state.path, reload) {
        if (src == null) return@LaunchedEffect
        folders = null
        error = null
        val res = withContext(Dispatchers.IO) { runCatching { src.list(state.path).filter { it.isDirectory && !it.isHidden } } }
        res.fold({ list -> folders = list.sortedBy { it.name.lowercase() } }, { e -> error = e.message ?: e.javaClass.simpleName; folders = emptyList() })
    }

    fun up(): Boolean {
        val l = loc ?: return false
        if (PathUtils.normalize(state.path) == PathUtils.normalize(l.rootPath)) {
            state.location = null
            state.source = null
            return true
        }
        state.path = PathUtils.parent(state.path) ?: l.rootPath
        return true
    }
    fun back() {
        if (up()) return
        navigator.pop()
        screen.save?.onCancel?.invoke()
    }
    BackHandler { back() }

    GlassScaffold(
        top = {
        TopRow(Icons.AutoMirrored.Filled.ArrowBack, { back() }, screen.title) {
            if (src != null && !src.readOnly) {
                PlikoIconButton(onClick = { newFolder = true }) { Icon(Icons.Default.CreateNewFolder, stringResource(R.string.menu_new_folder), tint = Pliko.colors.text) }
            }
        }
        screen.save?.let { SaveNameRow(it) }
        if (loc != null && src != null) {
            // Breadcrumb
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(loc.label, color = Pliko.colors.accent, modifier = Modifier.clickable { state.path = loc.rootPath })
                PathUtils.segmentsBelow(loc.rootPath, state.path).forEach { (name, path) ->
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Pliko.colors.textSecondary, modifier = Modifier.size(18.dp))
                    Text(name, color = Pliko.colors.accent, modifier = Modifier.clickable { state.path = path })
                }
            }
        }
        },
        bottom = if (loc == null || src == null) null else ({
            Column(Modifier.navigationBarsPadding().padding(vertical = 8.dp)) {
                PrimaryButton(stringResource(if (screen.save != null) R.string.save else R.string.pick_this_folder), {
                    navigator.deliverPick(screen.requestId, loc.copy(startPath = state.path))
                })
            }
        }),
        topEstimate = (if (loc == null) 64.dp else 102.dp) + if (screen.save != null) 72.dp else 0.dp,
    ) { insets ->
        if (loc == null || src == null) {
            LocationsList(onPick = { l ->
                val s = container.sources.get(l.sourceId)
                if (s != null) {
                    state.source = s
                    state.location = l
                    state.path = l.startPath
                }
            }, insets = insets)
            return@GlassScaffold
        }
        Box(Modifier.fillMaxSize()) {
            val list = folders
            when {
                list == null -> CircularProgressIndicator(color = Pliko.colors.accent, modifier = Modifier.align(Alignment.Center))
                error != null -> EmptyState(stringResource(R.string.load_failed) + "\n" + error, Modifier.padding(insets))
                list.isEmpty() -> EmptyState(stringResource(R.string.no_subfolders), Modifier.padding(insets))
                else -> LazyColumn(Modifier.fillMaxSize().focusFirstOnTv(state.path), contentPadding = insets) {
                    items(list, key = { it.path }) { f ->
                        Row(
                            Modifier.fillMaxWidth().clickable { state.path = f.path }.padding(horizontal = 20.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FolderGlyph(Pliko.colors.accent, Modifier.size(40.dp))
                            Spacer(Modifier.width(14.dp))
                            Text(f.name, color = Pliko.colors.text, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }

    if (newFolder && src != null) {
        NameDialog(
            title = stringResource(R.string.menu_new_folder),
            label = stringResource(R.string.folder_name),
            initial = "",
            isDirectory = true,
            validate = { name -> if (FileNames.validate(name) != null) R.string.name_illegal else null },
            onConfirm = { name ->
                newFolder = false
                scope.launch {
                    val target = PathUtils.join(state.path, name.trim())
                    val ok = withContext(Dispatchers.IO) { runCatching { src.createDirectory(target) }.isSuccess }
                    if (ok) state.path = target else reload++
                }
            },
            onDismiss = { newFolder = false },
        )
    }
}
