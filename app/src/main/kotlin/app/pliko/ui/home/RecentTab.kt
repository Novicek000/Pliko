package app.pliko.ui.home

import app.pliko.ui.theme.cardSurface
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.pliko.PlikoApplication
import app.pliko.R
import app.pliko.core.fs.FileKind
import app.pliko.core.fs.FileTypes
import app.pliko.data.RecentFile
import app.pliko.ui.LocalNavigator
import app.pliko.ui.Screen
import app.pliko.ui.components.EmptyState
import app.pliko.ui.components.FileIcon
import app.pliko.ui.components.LargeTitle
import app.pliko.ui.components.SearchPill
import app.pliko.ui.theme.Pliko
import app.pliko.util.FileIntents
import app.pliko.util.Format
import java.io.File
import java.time.LocalDate

/** Files of one folder added close together, shown as one card like in the original. */
private data class RecentGroup(val folder: String, val folderPath: String, val newest: Long, val files: List<RecentFile>)

private fun group(files: List<RecentFile>): Map<LocalDate, List<RecentGroup>> {
    val byDay = files.groupBy { Format.dayOf(it.addedMillis) }
    return byDay.mapValues { (_, dayFiles) ->
        val groups = mutableListOf<RecentGroup>()
        var current = mutableListOf<RecentFile>()
        for (f in dayFiles) { // already newest first
            val last = current.lastOrNull()
            if (last != null && (File(last.entry.path).parent != File(f.entry.path).parent || last.addedMillis - f.addedMillis > 30 * 60_000)) {
                groups += current.toGroup()
                current = mutableListOf()
            }
            current += f
        }
        if (current.isNotEmpty()) groups += current.toGroup()
        groups
    }
}

private fun List<RecentFile>.toGroup(): RecentGroup {
    val parent = File(first().entry.path).parentFile
    return RecentGroup(parent?.name ?: "/", parent?.absolutePath ?: "/", first().addedMillis, this)
}

@Composable
fun RecentTab() {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val navigator = LocalNavigator.current
    var files by remember { mutableStateOf<List<RecentFile>?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val collapsed = remember { mutableStateMapOf<LocalDate, Boolean>() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { reload++ }
    LaunchedEffect(reload) { files = container.media.recent() }
    val deviceLabel = stringResource(R.string.device_storage)
    val groups = remember(files) { group(files.orEmpty()) }

    LazyColumn(Modifier.fillMaxWidth()) {
        item { HomeTopActions() }
        item { LargeTitle(stringResource(R.string.tab_recent)) }
        item {
            SearchPill(onClick = { navigator.push(Screen.Browser(container.storage.primaryRoot, deviceLabel, startSearch = true)) })
            Spacer(Modifier.height(12.dp))
        }
        if (files != null && groups.isEmpty()) {
            item { EmptyState(stringResource(R.string.recent_hint)) }
        }
        groups.forEach { (day, dayGroups) ->
            item(key = "day:$day") {
                val isCollapsed = collapsed[day] == true
                Row(
                    Modifier.fillMaxWidth().clickable { collapsed[day] = !isCollapsed }.padding(start = 28.dp, end = 24.dp, top = 16.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(Format.dayHeader(context, day), color = Pliko.colors.textSecondary, modifier = Modifier.weight(1f))
                    Icon(if (isCollapsed) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp, null, tint = Pliko.colors.textSecondary)
                }
            }
            if (collapsed[day] != true) {
                dayGroups.forEachIndexed { index, g ->
                    item(key = "g:$day:$index") {
                        RecentCard(g,
                            onFolder = { navigator.push(Screen.Browser(container.storage.primaryRoot, deviceLabel, g.folderPath)) },
                            onFile = { FileIntents.openLocal(context, navigator, it.entry) },
                        )
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp + LocalHomeBarInset.current)) }
    }
}

@Composable
private fun RecentCard(g: RecentGroup, onFolder: () -> Unit, onFile: (RecentFile) -> Unit) {
    val context = LocalContext.current
    val media = g.files.all { FileTypes.kindOf(it.entry).let { k -> k == FileKind.IMAGE || k == FileKind.VIDEO } }
    Column(
        Modifier
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .fillMaxWidth()
            .cardSurface(18.dp)
            .padding(vertical = 14.dp),
    ) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onFolder).padding(horizontal = 20.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(g.folder, color = Pliko.colors.text, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(8.dp))
            Text(Format.relative(context, g.newest), color = Pliko.colors.textSecondary, style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(10.dp))
        if (media) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp),
            ) {
                items(g.files.take(30), key = { it.entry.path }) { f ->
                    Column(Modifier.clickable { onFile(f) }) { FileIcon(f.entry, 88.dp) }
                }
            }
        } else {
            g.files.take(5).forEach { f ->
                Row(
                    Modifier.fillMaxWidth().clickable { onFile(f) }.padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FileIcon(f.entry, 44.dp)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(f.entry.name, color = Pliko.colors.text, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            Format.size(f.entry.size) + "  |  " + Format.time(f.addedMillis),
                            color = Pliko.colors.textSecondary, style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
            if (g.files.size > 5) {
                Text(
                    "+${g.files.size - 5}",
                    color = Pliko.colors.accent,
                    modifier = Modifier.clickable(onClick = onFolder).padding(horizontal = 20.dp, vertical = 6.dp),
                )
            }
        }
    }
}
