package app.pliko.ui.picker

import android.app.Activity
import androidx.activity.compose.LocalActivity
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.pliko.PlikoApplication
import app.pliko.R
import app.pliko.core.fs.FileNames
import app.pliko.data.SharedItems
import app.pliko.media.MediaOpener
import app.pliko.media.MusicPlayer
import app.pliko.transfer.Transfers
import app.pliko.ui.Navigator
import app.pliko.ui.Screen
import app.pliko.ui.browser.BrowserController
import app.pliko.ui.browser.NameDialog
import app.pliko.ui.components.IconTile
import app.pliko.ui.components.ListRow
import app.pliko.ui.theme.CategoryColors
import app.pliko.ui.theme.Pliko
import app.pliko.util.MainToast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the folder picker saves ("Zapisz jako…"): one file, whose name can be changed, or [count] files. */
class SaveTarget(name: String?, val count: Int, val onCancel: () -> Unit) {
    var name by mutableStateOf(name)
}

/** "Zapisz jako…" in Android's share window: asks where to save what another app shared, then goes back to that app. */
@Composable
fun SaveAsHost(pending: MutableState<SharedItems?>, navigator: Navigator) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val container = (context.applicationContext as PlikoApplication).container
    val scope = rememberCoroutineScope()
    val controller = remember { BrowserController(context, container, scope) }
    val title = stringResource(R.string.save_as)
    val shared = pending.value
    LaunchedEffect(shared) {
        if (shared == null) return@LaunchedEffect
        // Not in this effect: clearing the request ends it.
        scope.launch(Dispatchers.Main.immediate) {
            val source = shared.files(context.applicationContext)
            val files = withContext(Dispatchers.IO) { runCatching { source.list("/") }.getOrDefault(emptyList()) }
            if (files.isEmpty()) {
                MainToast.makeText(context, R.string.save_as_nothing, android.widget.Toast.LENGTH_LONG).show()
                return@launch
            }
            // Nothing may cover the question: an open photo or video, the music card, the window of a running operation.
            MediaOpener.closeViewer()
            MusicPlayer.sendToBackground()
            Transfers.front.value?.let { Transfers.sendToBackground(it.id) }
            // Shared again without answering the last time: only the new one counts.
            if ((navigator.current as? Screen.FolderPicker)?.save != null) navigator.pop()
            val save = SaveTarget(files.singleOrNull()?.name, files.size) { goBack(activity) }
            navigator.pickFolder(title, save) { loc ->
                val target = container.sources.get(loc.sourceId) ?: return@pickFolder
                val items = save.name?.let { listOf(files.first().copy(name = it)) } ?: files
                controller.transfer(items, source, target, loc.startPath, move = false, done = R.string.saved, onSuccess = { background ->
                    // Sent to the background means the user stayed in Pliko.
                    if (!background) goBack(activity)
                }, onDone = {})
            }
        }
        pending.value = null
    }
}

/** The app that shared the file is right behind Pliko. */
private fun goBack(activity: Activity?) {
    activity?.moveTaskToBack(true)
}

/** The file being saved, above the folders; tapping it changes its name. */
@Composable
fun SaveNameRow(save: SaveTarget) {
    var editing by remember { mutableStateOf(false) }
    val name = save.name
    ListRow(
        title = name ?: pluralStringResource(R.plurals.items_count, save.count, save.count),
        subtitle = if (name != null) stringResource(R.string.file_name) else null,
        onClick = { editing = true },
        enabled = name != null,
        modifier = Modifier.testTag("save_as_name"),
        leading = { IconTile(Icons.AutoMirrored.Filled.InsertDriveFile, CategoryColors.system) },
        trailing = if (name == null) null else ({ Icon(Icons.Default.Edit, stringResource(R.string.act_rename), tint = Pliko.colors.accent) }),
    )
    if (editing && name != null) {
        NameDialog(
            title = stringResource(R.string.act_rename),
            label = stringResource(R.string.file_name),
            initial = name,
            isDirectory = false,
            validate = { if (FileNames.validate(it) != null) R.string.name_illegal else null },
            onConfirm = { save.name = it.trim(); editing = false },
            onDismiss = { editing = false },
        )
    }
}
