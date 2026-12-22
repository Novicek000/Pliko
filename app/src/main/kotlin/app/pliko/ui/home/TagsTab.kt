package app.pliko.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.CircleShape
import app.pliko.PlikoApplication
import app.pliko.R
import app.pliko.data.Tag
import app.pliko.ui.LocalNavigator
import app.pliko.ui.Screen
import app.pliko.ui.browser.NameDialog
import app.pliko.ui.components.LargeTitle
import app.pliko.ui.components.SearchPill
import app.pliko.ui.tags.TagCard
import app.pliko.ui.tags.sortedTags
import app.pliko.ui.tags.tagDisplayName
import app.pliko.ui.theme.Pliko
import kotlinx.coroutines.launch

@Composable
fun TagsTab() {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val tags by container.tags.tags.collectAsState()
    var creating by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Tag?>(null) }
    LaunchedEffect(Unit) { container.tags.load() }
    val deviceLabel = stringResource(R.string.device_storage)

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize()) {
            item { HomeTopActions() }
            item { LargeTitle(stringResource(R.string.tab_tags)) }
            item {
                SearchPill(onClick = { navigator.push(Screen.Browser(container.storage.primaryRoot, deviceLabel, startSearch = true)) })
                Spacer(Modifier.height(16.dp))
            }
            items(sortedTags(tags), key = { it.id }) { tag ->
                TagCard(
                    tag = tag,
                    onOpen = { navigator.push(Screen.TagFiles(tag.id)) },
                    onRename = { renaming = tag },
                    onDelete = { scope.launch { container.tags.delete(tag.id) } },
                    onPin = { scope.launch { container.tags.togglePin(tag.id) } },
                )
            }
            item { Spacer(Modifier.height(96.dp + LocalHomeBarInset.current)) }
        }
        FloatingActionButton(
            onClick = { creating = true },
            containerColor = Pliko.colors.accent,
            contentColor = Pliko.colors.onAccent,
            shape = CircleShape,
            modifier = Modifier.align(Alignment.BottomEnd).padding(bottom = LocalHomeBarInset.current).padding(24.dp),
        ) { Icon(Icons.Default.Add, stringResource(R.string.new_tag)) }
    }
    if (creating) {
        NameDialog(
            title = stringResource(R.string.new_tag), label = stringResource(R.string.tag_name), initial = "", isDirectory = true,
            validate = { name -> if (name.isBlank()) R.string.name_empty else if (tags.any { tagDisplayName(context, it).equals(name.trim(), true) }) R.string.name_exists else null },
            onConfirm = { creating = false; scope.launch { container.tags.create(it) } },
            onDismiss = { creating = false },
        )
    }
    renaming?.let { t ->
        NameDialog(
            title = stringResource(R.string.tag_rename), label = stringResource(R.string.tag_name), initial = tagDisplayName(t), isDirectory = true,
            validate = { if (it.isBlank()) R.string.name_empty else null },
            onConfirm = { renaming = null; scope.launch { container.tags.rename(t.id, it) } },
            onDismiss = { renaming = null },
        )
    }
}
