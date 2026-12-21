package app.pliko.ui.tags

import app.pliko.ui.tv.focusFirstOnTv
import app.pliko.ui.tv.plikoClickable
import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.pliko.PlikoApplication
import app.pliko.R
import app.pliko.core.fs.FileEntry
import app.pliko.data.Tag
import app.pliko.ui.LocalNavigator
import app.pliko.ui.Screen
import app.pliko.ui.browser.NameDialog
import app.pliko.ui.browser.TopRow
import app.pliko.ui.components.Chevron
import app.pliko.ui.components.EmptyState
import app.pliko.ui.components.FileIcon
import app.pliko.ui.theme.Pliko
import app.pliko.util.FileIntents
import app.pliko.util.Format
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

fun tagDisplayName(context: Context, tag: Tag): String = when (tag.builtInKey) {
    "important" -> context.getString(R.string.tag_important)
    "work" -> context.getString(R.string.tag_work)
    "study" -> context.getString(R.string.tag_study)
    "private" -> context.getString(R.string.tag_private)
    else -> tag.name
}

@Composable
fun tagDisplayName(tag: Tag): String = tagDisplayName(LocalContext.current, tag)

fun sortedTags(tags: List<Tag>): List<Tag> = tags.sortedByDescending { it.pinned }

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TagCard(tag: Tag, onOpen: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit, onPin: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box(Modifier.padding(horizontal = 16.dp, vertical = 5.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Pliko.colors.card)
                .plikoClickable(onClick = onOpen, onLongClick = { menu = true })
                .padding(horizontal = 20.dp, vertical = 22.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (tag.pinned) {
                Icon(Icons.Default.PushPin, null, tint = Pliko.colors.textSecondary, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(tagDisplayName(tag), color = Pliko.colors.text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(tag.files.size.toString(), color = Pliko.colors.textSecondary)
            Spacer(Modifier.width(8.dp))
            Chevron()
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp), containerColor = app.pliko.ui.theme.Pliko.colors.card, modifier = Modifier.padding(horizontal = 6.dp)) {
            DropdownMenuItem(text = { Text(stringResource(if (tag.pinned) R.string.tag_unpin else R.string.tag_pin)) }, onClick = { menu = false; onPin() })
            DropdownMenuItem(text = { Text(stringResource(R.string.tag_rename)) }, onClick = { menu = false; onRename() })
            DropdownMenuItem(text = { Text(stringResource(R.string.tag_delete)) }, onClick = { menu = false; onDelete() })
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TagFilesScreen(screen: Screen.TagFiles) {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val tags by container.tags.tags.collectAsState()
    val tag = tags.firstOrNull { it.id == screen.tagId }
    var entries by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    var menuFor by remember { mutableStateOf<FileEntry?>(null) }
    var renaming by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { container.tags.load() }
    LaunchedEffect(tag?.files) {
        val files = tag?.files.orEmpty()
        entries = withContext(Dispatchers.IO) { files.mapNotNull { container.localSource.stat(it) } }
    }

    Column(Modifier.fillMaxSize().background(Pliko.colors.background).statusBarsPadding()) {
        TopRow(Icons.AutoMirrored.Filled.ArrowBack, { navigator.pop() }, tag?.let { tagDisplayName(it) } ?: "")
        if (entries.isEmpty()) {
            EmptyState(stringResource(R.string.tag_empty))
        } else {
            LazyColumn(Modifier.weight(1f).focusFirstOnTv()) {
                items(entries, key = { it.path }) { e ->
                    Box {
                        Column(Modifier.fillMaxWidth().plikoClickable(
                            onClick = {
                                if (e.isDirectory) navigator.push(Screen.Browser(e.path, e.name)) else FileIntents.openLocal(context, navigator, e)
                            },
                            onLongClick = { menuFor = e },
                        )) {
                            Row(Modifier.padding(start = 24.dp, end = 16.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                FileIcon(e, 52.dp)
                                Spacer(Modifier.width(20.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(e.name, color = Pliko.colors.text, style = MaterialTheme.typography.bodyLarge, maxLines = 2)
                                    Text(Format.subtitle(context, e), color = Pliko.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            HorizontalDivider(Modifier.padding(start = 96.dp, end = 24.dp), color = Pliko.colors.divider)
                        }
                        DropdownMenu(expanded = menuFor == e, onDismissRequest = { menuFor = null }, shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp), containerColor = app.pliko.ui.theme.Pliko.colors.card, modifier = Modifier.padding(horizontal = 6.dp)) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.tag_remove_file)) }, onClick = {
                                menuFor = null
                                scope.launch { container.tags.removeFiles(screen.tagId, listOf(e.path)) }
                            })
                            DropdownMenuItem(text = { Text(stringResource(R.string.details_location)) }, onClick = {
                                menuFor = null
                                val parent = File(e.path).parent
                                if (parent != null) navigator.push(Screen.Browser(container.storage.primaryRoot, context.getString(R.string.device_storage), parent))
                            })
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp).navigationBarsPadding())
    }
    if (renaming && tag != null) {
        NameDialog(
            title = stringResource(R.string.tag_rename), label = stringResource(R.string.tag_name), initial = tagDisplayName(tag),
            isDirectory = true, validate = { if (it.isBlank()) R.string.name_empty else null },
            onConfirm = { renaming = false; scope.launch { container.tags.rename(tag.id, it) } },
            onDismiss = { renaming = false },
        )
    }
}
