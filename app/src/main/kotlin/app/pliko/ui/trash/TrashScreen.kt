package app.pliko.ui.trash

import app.pliko.ui.components.barBackground
import app.pliko.ui.components.GlassScaffold
import app.pliko.ui.tv.focusFirstOnTv
import app.pliko.ui.tv.plikoClickable
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.material3.IconButton
import app.pliko.PlikoApplication
import app.pliko.R
import app.pliko.core.fs.FileEntry
import app.pliko.core.trash.TrashItem
import app.pliko.ui.LocalNavigator
import app.pliko.ui.browser.TopRow
import app.pliko.ui.components.EmptyState
import app.pliko.ui.components.FileIcon
import app.pliko.ui.components.HelpText
import app.pliko.ui.theme.Pliko
import app.pliko.util.Format
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Red = Color(0xFFE5383B)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrashScreen() {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val items by container.trash.items.collectAsState()
    val selected = remember { mutableStateListOf<String>() }
    var confirm by remember { mutableStateOf<(() -> Unit)?>(null) }
    var confirmText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { container.trash.purgeExpired() } }

    val selection = items.filter { it.id in selected }
    val selecting = selected.isNotEmpty()
    BackHandler(enabled = selecting) { selected.clear() }

    fun run(action: (TrashItem) -> Unit, targets: List<TrashItem>, @androidx.annotation.StringRes done: Int) {
        busy = true
        scope.launch {
            val failed = withContext(Dispatchers.IO) { targets.count { runCatching { action(it) }.isFailure } }
            busy = false
            selected.clear()
            app.pliko.util.MainToast.makeText(context, if (failed == 0) context.getString(done) else context.getString(R.string.op_failed, failed.toString()), android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun restore(targets: List<TrashItem>) = run({ container.trash.restore(it) ?: error("restore") }, targets, R.string.trash_restored)
    fun deleteForever(targets: List<TrashItem>) {
        confirmText = context.resources.getQuantityString(R.plurals.trash_delete_confirm, targets.size, targets.size)
        confirm = { run({ container.trash.deleteForever(it) }, targets, R.string.trash_deleted) }
    }

    GlassScaffold(
        top = {
        if (selecting) {
            TopRow(Icons.Default.Close, { selected.clear() }, stringResource(R.string.selected_count, selected.size)) {
                TextButton(onClick = { if (selected.size == items.size) selected.clear() else { selected.clear(); selected.addAll(items.map { it.id }) } }) {
                    Text(stringResource(R.string.select_all), color = Pliko.colors.accent)
                }
            }
        } else {
            TopRow(Icons.AutoMirrored.Filled.ArrowBack, { navigator.pop() }, stringResource(R.string.recently_deleted)) {
                if (items.isNotEmpty()) {
                    TextButton(onClick = {
                        confirmText = context.getString(R.string.trash_empty_confirm)
                        // The list empties right away; the files are deleted in the background
                        // (progress bar in the notification, no message at the end).
                        confirm = {
                            selected.clear()
                            container.trash.emptyInBackground(context)
                        }
                    }) { Text(stringResource(R.string.trash_empty), color = Red) }
                }
            }
        }
        HelpText(stringResource(R.string.trash_help, app.pliko.util.Format.afterDays(androidx.compose.ui.platform.LocalContext.current, (androidx.compose.ui.platform.LocalContext.current.applicationContext as app.pliko.PlikoApplication).container.settings.current.trashDays)))
        },
        bottom = if (!selecting) null else ({
            Row(
                Modifier.fillMaxWidth().barBackground(Pliko.colors.card).navigationBarsPadding().padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                BarAction(Icons.Default.Restore, stringResource(R.string.trash_restore), enabled = !busy) { restore(selection) }
                BarAction(Icons.Default.DeleteForever, stringResource(R.string.delete_forever), enabled = !busy, tint = Red) { deleteForever(selection) }
            }
        }),
        topEstimate = 130.dp,
    ) { insets ->
        if (items.isEmpty()) {
            EmptyState(stringResource(R.string.trash_none), Modifier.fillMaxSize().padding(insets))
        } else {
            LazyColumn(Modifier.fillMaxSize().focusFirstOnTv(), contentPadding = insets) {
                items(items, key = { it.id }) { item ->
                    val isSel = item.id in selected
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(if (isSel) Pliko.colors.selection else Color.Transparent)
                            .plikoClickable(
                                onClick = { if (selecting) { if (isSel) selected.remove(item.id) else selected.add(item.id) } else { selected.add(item.id) } },
                                onLongClick = { if (!isSel) selected.add(item.id) },
                            )
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FileIcon(FileEntry(item.name, item.trashPath, item.isDirectory, item.size, item.deletedAt), size = 44.dp)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(item.name, color = Pliko.colors.text, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val days = container.trash.daysLeft(item)
                            Text(
                                (if (item.isDirectory) "" else Format.size(item.size) + " · ") + pluralStringResource(R.plurals.trash_days_left, days, days),
                                color = Pliko.colors.textSecondary,
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(item.originalPath, color = Pliko.colors.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (selecting) {
                            Icon(
                                if (isSel) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                null,
                                tint = if (isSel) Pliko.colors.accent else Pliko.colors.textSecondary,
                            )
                        }
                    }
                }
            }
        }
    }

    confirm?.let { action ->
        app.pliko.ui.components.PlikoDialog(
            onDismissRequest = { confirm = null },
            text = { Text(confirmText) },
            confirmButton = { app.pliko.ui.components.DialogButton(primary = true, danger = true, onClick = { confirm = null; action() }) { Text(stringResource(R.string.delete)) } },
            dismissButton = { app.pliko.ui.components.DialogButton(onClick = { confirm = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun BarAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean, tint: Color = Pliko.colors.text, onClick: () -> Unit) {
    Column(
        Modifier.clickable(enabled = enabled, onClick = onClick).padding(horizontal = 24.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = if (enabled) tint else Pliko.colors.textSecondary)
        Text(label, color = if (enabled) tint else Pliko.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
    }
}
