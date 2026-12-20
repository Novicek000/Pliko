package app.pliko.ui.sync

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import app.pliko.ui.components.PlikoIconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import app.pliko.PlikoApplication
import app.pliko.R
import app.pliko.core.sync.SyncJob
import app.pliko.core.sync.SyncMode
import app.pliko.sync.SyncRunner
import app.pliko.sync.SyncScheduler
import app.pliko.ui.Location
import app.pliko.ui.LocalNavigator
import app.pliko.ui.Screen
import app.pliko.ui.components.CardGroup
import app.pliko.ui.components.ChipChoice
import app.pliko.ui.components.EmptyState
import app.pliko.ui.components.FormField
import app.pliko.ui.components.HelpText
import app.pliko.ui.components.IconTile
import app.pliko.ui.components.ListRow
import app.pliko.ui.components.PrimaryButton
import app.pliko.ui.components.SectionHeader
import app.pliko.ui.components.SubScreen
import app.pliko.ui.components.SwitchListRow
import app.pliko.ui.rememberRetained
import app.pliko.ui.theme.Pliko
import app.pliko.util.Format
import kotlinx.coroutines.launch
import java.util.UUID

/** Jobs currently running from the app (job id -> current file). */
object SyncProgress {
    val running = mutableStateMapOf<String, String>()
}

private val SyncColor = Color(0xFF00A3A3)

fun syncModeLabel(context: Context, mode: SyncMode): String = context.getString(
    when (mode) {
        SyncMode.UPLOAD -> R.string.sync_upload
        SyncMode.DOWNLOAD -> R.string.sync_download
        SyncMode.TWO_WAY -> R.string.sync_two_way
    },
)

fun syncResultText(context: Context, job: SyncJob): String {
    if (job.lastRun == 0L) return context.getString(R.string.sync_never)
    val r = job.lastResult
    val whenText = Format.relative(context, job.lastRun)
    return if (r.startsWith("ok:")) {
        val p = r.removePrefix("ok:").split(':').map { it.toIntOrNull() ?: 0 }
        val (up, down, del, conf, err) = (p + List(5) { 0 }).take(5)
        context.getString(R.string.sync_result_ok, whenText, up, down, del) +
            (if (conf > 0) " · " + context.getString(R.string.sync_conflicts, conf) else "") +
            (if (err > 0) " · " + context.getString(R.string.sync_errors, err) else "")
    } else {
        val msg = r.removePrefix("error:")
        context.getString(R.string.sync_result_error, whenText, if (msg == "source") context.getString(R.string.location_unavailable) else msg)
    }
}

fun runSyncNow(context: Context, job: SyncJob) {
    if (SyncProgress.running.containsKey(job.id)) return
    val container = (context.applicationContext as PlikoApplication).container
    SyncProgress.running[job.id] = ""
    container.scope.launch {
        try {
            SyncRunner.run(context.applicationContext, job) { name -> SyncProgress.running[job.id] = name }
        } finally {
            SyncProgress.running.remove(job.id)
        }
    }
}

@Composable
fun SyncScreen() {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val navigator = LocalNavigator.current
    val jobs by container.syncJobs.items.collectAsState()
    var confirmDelete by remember { mutableStateOf<SyncJob?>(null) }

    SubScreen(
        stringResource(R.string.sync),
        actions = { PlikoIconButton(onClick = { navigator.push(Screen.SyncEdit(null)) }) { Icon(Icons.Default.Add, stringResource(R.string.sync_add), tint = Pliko.colors.text) } },
    ) {
        HelpText(stringResource(R.string.sync_help))
        if (jobs.isEmpty()) {
            EmptyState(stringResource(R.string.sync_empty))
        } else {
            CardGroup {
                jobs.forEachIndexed { i, job ->
                    var menu by remember { mutableStateOf(false) }
                    val running = SyncProgress.running[job.id]
                    val remoteName = container.sources.label(job.remoteSourceId) ?: stringResource(R.string.location_unavailable)
                    ListRow(
                        title = job.name,
                        subtitle = syncModeLabel(context, job.mode) + " · " + remoteName + "\n" +
                            (if (running != null) stringResource(R.string.sync_running) + " " + running else syncResultText(context, job)) +
                            (if (!job.enabled) " · " + stringResource(R.string.sync_paused) else ""),
                        onClick = { navigator.push(Screen.SyncEdit(job.id)) },
                        leading = { IconTile(Icons.Default.Sync, if (job.enabled) SyncColor else Pliko.colors.textSecondary) },
                        trailing = {
                            if (running != null) CircularProgressIndicator(color = Pliko.colors.accent)
                            Box {
                                PlikoIconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, null, tint = Pliko.colors.textSecondary) }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp), containerColor = app.pliko.ui.theme.Pliko.colors.card, modifier = Modifier.padding(horizontal = 6.dp)) {
                                    DropdownMenuItem(text = { Text(stringResource(R.string.sync_now)) }, enabled = running == null, onClick = { menu = false; runSyncNow(context, job) })
                                    DropdownMenuItem(text = { Text(stringResource(if (job.enabled) R.string.sync_pause else R.string.sync_resume)) }, onClick = {
                                        menu = false
                                        container.syncJobs.save(job.copy(enabled = !job.enabled))
                                        SyncScheduler.reschedule(context, container.syncJobs.items.value)
                                    })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.edit)) }, onClick = { menu = false; navigator.push(Screen.SyncEdit(job.id)) })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.delete)) }, onClick = { menu = false; confirmDelete = job })
                                }
                            }
                        },
                        showDivider = i < jobs.lastIndex,
                    )
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        PrimaryButton(stringResource(R.string.sync_add), { navigator.push(Screen.SyncEdit(null)) })
        Spacer(Modifier.height(24.dp))
    }

    confirmDelete?.let { job ->
        app.pliko.ui.components.PlikoDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(stringResource(R.string.sync_delete_title, job.name)) },
            text = { Text(stringResource(R.string.sync_delete_message)) },
            confirmButton = {
                app.pliko.ui.components.DialogButton(primary = true, danger = true, onClick = {
                    SyncScheduler.cancel(context, job.id)
                    container.syncJobs.remove(job.id)
                    confirmDelete = null
                }) { Text(stringResource(R.string.delete), color = Color(0xFFE5383B)) }
            },
            dismissButton = { app.pliko.ui.components.DialogButton(onClick = { confirmDelete = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** Form state kept while the folder picker is open on top of the edit screen. */
private class SyncForm(job: SyncJob?) {
    var name by mutableStateOf(job?.name ?: "")
    var local by mutableStateOf<Location?>(job?.let { Location("local", "/", it.localPath, it.localPath) })
    var remote by mutableStateOf<Location?>(job?.let { Location(it.remoteSourceId, "/", "", it.remotePath) })
    var mode by mutableStateOf(job?.mode ?: SyncMode.UPLOAD)
    var interval by mutableStateOf(job?.intervalMinutes ?: 60)
    var wifiOnly by mutableStateOf(job?.wifiOnly ?: true)
    var deleteExtras by mutableStateOf(job?.deleteExtras ?: false)
    var enabled by mutableStateOf(job?.enabled ?: true)
}

@Composable
fun SyncEditScreen(screen: Screen.SyncEdit) {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val navigator = LocalNavigator.current
    val existing = remember(screen.id) { container.syncJobs.items.value.firstOrNull { it.id == screen.id } }
    val form = rememberRetained("form") { SyncForm(existing) }
    val pickLocal = stringResource(R.string.sync_pick_local)
    val pickRemote = stringResource(R.string.sync_pick_remote)

    fun describe(loc: Location?): String? {
        loc ?: return null
        val src = if (loc.sourceId == "local") null else container.sources.label(loc.sourceId)
        return listOfNotNull(src, loc.startPath).joinToString(": ")
    }

    SubScreen(stringResource(if (existing == null) R.string.sync_add else R.string.sync_edit)) {
        FormField(form.name, { form.name = it }, stringResource(R.string.sync_name))
        SectionHeader(stringResource(R.string.sync_folders))
        CardGroup {
            ListRow(
                title = stringResource(R.string.sync_local_folder),
                subtitle = describe(form.local) ?: stringResource(R.string.sync_choose),
                onClick = {
                    navigator.pickFolder(pickLocal) { loc ->
                        if (loc.sourceId != "local") app.pliko.util.MainToast.makeText(context, R.string.sync_local_only, android.widget.Toast.LENGTH_LONG).show()
                        else form.local = loc
                    }
                },
                showDivider = true,
            )
            ListRow(
                title = stringResource(R.string.sync_remote_folder),
                subtitle = describe(form.remote) ?: stringResource(R.string.sync_choose),
                onClick = {
                    navigator.pickFolder(pickRemote) { loc ->
                        if (!(loc.sourceId.startsWith("net:") || loc.sourceId.startsWith("cloud:"))) {
                            app.pliko.util.MainToast.makeText(context, R.string.sync_remote_only, android.widget.Toast.LENGTH_LONG).show()
                        } else {
                            form.remote = loc
                            if (form.name.isBlank()) form.name = loc.startPath.trimEnd('/').substringAfterLast('/').ifBlank { loc.label }
                        }
                    }
                },
            )
        }
        SectionHeader(stringResource(R.string.sync_direction))
        ChipChoice(SyncMode.entries.map { it to syncModeLabel(context, it) }, form.mode, { form.mode = it })
        HelpText(
            stringResource(
                when (form.mode) {
                    SyncMode.UPLOAD -> R.string.sync_upload_help
                    SyncMode.DOWNLOAD -> R.string.sync_download_help
                    SyncMode.TWO_WAY -> R.string.sync_two_way_help
                },
            ),
        )
        SectionHeader(stringResource(R.string.sync_interval))
        ChipChoice(
            listOf(0 to stringResource(R.string.sync_manual), 15 to "15 min", 60 to "1 h", 360 to "6 h", 1440 to "24 h"),
            form.interval, { form.interval = it },
        )
        CardGroup {
            SwitchListRow(stringResource(R.string.sync_wifi_only), form.wifiOnly, divider = true) { form.wifiOnly = it }
            if (form.mode != SyncMode.TWO_WAY) {
                SwitchListRow(stringResource(R.string.sync_delete_extras), form.deleteExtras, subtitle = stringResource(R.string.sync_delete_extras_help), divider = true) { form.deleteExtras = it }
            }
            SwitchListRow(stringResource(R.string.sync_enabled), form.enabled) { form.enabled = it }
        }
        Spacer(Modifier.height(12.dp))
        PrimaryButton(stringResource(R.string.save), enabled = form.local != null && form.remote != null, onClick = {
            val local = form.local ?: return@PrimaryButton
            val remote = form.remote ?: return@PrimaryButton
            val job = SyncJob(
                id = existing?.id ?: UUID.randomUUID().toString(),
                name = form.name.trim().ifBlank { local.startPath.trimEnd('/').substringAfterLast('/') },
                localPath = local.startPath,
                remoteSourceId = remote.sourceId,
                remotePath = remote.startPath,
                mode = form.mode,
                deleteExtras = form.deleteExtras && form.mode != SyncMode.TWO_WAY,
                intervalMinutes = form.interval,
                wifiOnly = form.wifiOnly,
                enabled = form.enabled,
                lastRun = existing?.lastRun ?: 0,
                lastResult = existing?.lastResult ?: "",
            )
            // Changing the folders makes the old snapshot meaningless.
            val foldersChanged = existing != null && (existing.localPath != job.localPath || existing.remoteSourceId != job.remoteSourceId || existing.remotePath != job.remotePath)
            if (foldersChanged) container.syncJobs.remove(job.id)
            container.syncJobs.save(job)
            SyncScheduler.reschedule(context, container.syncJobs.items.value)
            navigator.pop()
            if (existing == null) runSyncNow(context, job)
        })
        Spacer(Modifier.height(24.dp))
    }
}
