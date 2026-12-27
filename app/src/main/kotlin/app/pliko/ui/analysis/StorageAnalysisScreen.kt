package app.pliko.ui.analysis

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pliko.AppContainer
import app.pliko.PlikoApplication
import app.pliko.R
import app.pliko.core.analysis.DuplicateGroup
import app.pliko.core.analysis.StorageAnalyzer
import app.pliko.core.analysis.StorageReport
import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.FileKind
import app.pliko.core.fs.PathUtils
import app.pliko.ui.LocalNavigator
import app.pliko.ui.Screen
import app.pliko.ui.components.CardGroup
import app.pliko.ui.components.FileIcon
import app.pliko.ui.components.HelpText
import app.pliko.ui.components.ListRow
import app.pliko.ui.components.PrimaryButton
import app.pliko.ui.components.SecondaryButton
import app.pliko.ui.components.SectionHeader
import app.pliko.ui.components.SubScreen
import app.pliko.ui.rememberRetained
import app.pliko.ui.rememberRetainedScope
import app.pliko.ui.theme.CategoryColors
import app.pliko.ui.theme.Pliko
import app.pliko.util.Format
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class AnalysisState {
    var scanning by mutableStateOf(false)
    var scanned by mutableStateOf(0)
    var report by mutableStateOf<StorageReport?>(null)
    var dupProgress by mutableStateOf<Pair<Int, Int>?>(null)
    var duplicates by mutableStateOf<List<DuplicateGroup>?>(null)
    var job: Job? = null
    val dupSelected = mutableStateListOf<String>()

    fun scan(container: AppContainer, root: String, scope: CoroutineScope) {
        job?.cancel()
        scanning = true
        scanned = 0
        report = null
        duplicates = null
        dupSelected.clear()
        job = scope.launch {
            try {
                report = withContext(Dispatchers.IO) {
                    StorageAnalyzer().scan(container.localSource, root) { n -> scanned = n }
                }
            } finally {
                scanning = false
            }
        }
    }

    fun findDuplicates(container: AppContainer, scope: CoroutineScope) {
        val r = report ?: return
        job?.cancel()
        dupProgress = 0 to 1
        dupSelected.clear()
        job = scope.launch {
            try {
                val groups = withContext(Dispatchers.IO) {
                    StorageAnalyzer().duplicates(container.localSource, r.allFiles, minSize = 1024) { done, total -> dupProgress = done to total }
                }
                duplicates = groups.sortedByDescending { it.wasted }
                // Pre-select every copy except the oldest one of each group.
                groups.forEach { g -> g.files.sortedBy { it.lastModified }.drop(1).forEach { dupSelected.add(it.path) } }
            } finally {
                dupProgress = null
            }
        }
    }
}

private fun kindColor(kind: String): Color = when (kind) {
    FileKind.IMAGE.name -> CategoryColors.photos
    FileKind.VIDEO.name -> CategoryColors.videos
    FileKind.AUDIO.name -> CategoryColors.audio
    FileKind.DOCUMENT.name, FileKind.TEXT.name -> CategoryColors.documents
    FileKind.APK.name -> CategoryColors.apk
    FileKind.ARCHIVE.name -> CategoryColors.archives
    else -> CategoryColors.trash
}

private fun kindLabel(kind: String): Int = when (kind) {
    FileKind.IMAGE.name -> R.string.cat_photos
    FileKind.VIDEO.name -> R.string.cat_videos
    FileKind.AUDIO.name -> R.string.cat_audio
    FileKind.DOCUMENT.name -> R.string.cat_documents
    FileKind.TEXT.name -> R.string.analysis_text
    FileKind.APK.name -> R.string.cat_apk
    FileKind.ARCHIVE.name -> R.string.cat_archives
    else -> R.string.vault_other
}

@Composable
fun StorageAnalysisScreen() {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val navigator = LocalNavigator.current
    val scope = rememberRetainedScope()
    val state = rememberRetained("analysis") { AnalysisState() }
    val root = container.storage.primaryRoot
    val deviceLabel = stringResource(R.string.device_storage)
    var confirmDelete by remember { mutableStateOf(false) }

    fun openFolder(path: String) = navigator.push(Screen.Browser(root, deviceLabel, path))

    SubScreen(stringResource(R.string.storage_analysis)) {
        val report = state.report
        if (report == null) {
            HelpText(stringResource(R.string.analysis_help))
            if (state.scanning) {
                app.pliko.ui.update.PlikoProgress(null, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp).height(14.dp))
                HelpText(stringResource(R.string.analysis_scanning, state.scanned))
            } else {
                PrimaryButton(stringResource(R.string.analysis_start), { state.scan(container, root, scope) })
            }
            return@SubScreen
        }

        // Summary + type bar
        Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
            Text(Format.size(report.totalSize), color = Pliko.colors.text, fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.analysis_files, report.fileCount), color = Pliko.colors.textSecondary, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp))
            val types = report.byType.entries.filter { it.value > 0 }.sortedByDescending { it.value }
            val total = report.totalSize.coerceAtLeast(1)
            Row(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp)).background(Pliko.colors.divider)) {
                types.forEach { (k, v) ->
                    val w = v.toFloat() / total
                    if (w > 0.002f) Box(Modifier.weight(w).height(14.dp).background(kindColor(k)))
                }
                val rest = 1f - types.sumOf { it.value }.toFloat() / total
                if (rest > 0.002f) Spacer(Modifier.weight(rest))
            }
            Spacer(Modifier.height(10.dp))
            types.forEach { (k, v) ->
                Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(kindColor(k)))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(kindLabel(k)), color = Pliko.colors.text, modifier = Modifier.weight(1f))
                    Text(Format.size(v), color = Pliko.colors.textSecondary)
                }
            }
        }

        SectionHeader(stringResource(R.string.analysis_top_folders))
        CardGroup {
            val folders = report.topFolders.take(10)
            folders.forEachIndexed { i, f ->
                ListRow(
                    title = f.name,
                    subtitle = Format.size(f.size) + " · " + stringResource(R.string.analysis_files, f.files),
                    onClick = { openFolder(f.path) },
                    showDivider = i < folders.lastIndex,
                )
            }
        }

        SectionHeader(stringResource(R.string.analysis_largest))
        CardGroup {
            val files = report.largestFiles.take(15)
            files.forEachIndexed { i, f ->
                FileRow(f, Format.size(f.size) + " · " + (PathUtils.parent(f.path)?.removePrefix(root) ?: ""), i < files.lastIndex) {
                    openFolder(PathUtils.parent(f.path) ?: root)
                }
            }
        }

        SectionHeader(stringResource(R.string.analysis_duplicates))
        val dups = state.duplicates
        val progress = state.dupProgress
        val dupLeft = app.pliko.ui.update.rememberRemainingMs(progress?.let { if (it.second == 0) 0f else it.first.toFloat() / it.second })
        when {
            progress != null -> {
                app.pliko.ui.update.PlikoProgress(
                    if (progress.second == 0) 0f else progress.first.toFloat() / progress.second,
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp).height(14.dp),
                )
                app.pliko.ui.browser.RemainingText(dupLeft, Modifier.padding(horizontal = 20.dp))
                HelpText(stringResource(R.string.analysis_dup_checking))
            }
            dups == null -> {
                HelpText(stringResource(R.string.analysis_dup_help))
                SecondaryButton(stringResource(R.string.analysis_dup_find), { state.findDuplicates(container, scope) })
            }
            dups.isEmpty() -> HelpText(stringResource(R.string.analysis_dup_none))
            else -> {
                val selectedSize = dups.flatMap { it.files }.filter { it.path in state.dupSelected }.sumOf { it.size }
                HelpText(stringResource(R.string.analysis_dup_summary, dups.size, Format.size(dups.sumOf { it.wasted })))
                dups.take(100).forEach { g ->
                    CardGroup(Modifier.padding(bottom = 10.dp)) {
                        g.files.forEachIndexed { i, f ->
                            val sel = f.path in state.dupSelected
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    if (sel) state.dupSelected.remove(f.path)
                                    // Never allow selecting every copy of a file.
                                    else if (g.files.count { it.path in state.dupSelected } < g.files.size - 1) state.dupSelected.add(f.path)
                                }.padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                FileIcon(f, size = 40.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(f.name, color = Pliko.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        Format.size(f.size) + " · " + (PathUtils.parent(f.path)?.removePrefix(root)?.ifEmpty { "/" } ?: ""),
                                        color = Pliko.colors.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Icon(if (sel) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked, null, tint = if (sel) Pliko.colors.accent else Pliko.colors.textSecondary)
                            }
                        }
                    }
                }
                PrimaryButton(
                    stringResource(R.string.analysis_dup_delete, state.dupSelected.size, Format.size(selectedSize)),
                    { confirmDelete = true },
                    enabled = state.dupSelected.isNotEmpty(),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        SecondaryButton(stringResource(R.string.analysis_rescan), { state.scan(container, root, scope) })
        Spacer(Modifier.height(24.dp))
    }

    if (confirmDelete) {
        val toTrash = container.settings.current.trashEnabled && state.dupSelected.none { container.storageMonitor.isOnUsb(it) }
        app.pliko.ui.components.PlikoDialog(
            onDismissRequest = { confirmDelete = false },
            text = { Text(if (toTrash) stringResource(R.string.delete_message_trash, app.pliko.util.Format.afterDays(androidx.compose.ui.platform.LocalContext.current, (androidx.compose.ui.platform.LocalContext.current.applicationContext as app.pliko.PlikoApplication).container.settings.current.trashDays)) else stringResource(R.string.delete_message)) },
            confirmButton = {
                app.pliko.ui.components.DialogButton(primary = true, danger = true, onClick = {
                    confirmDelete = false
                    val paths = state.dupSelected.toList()
                    scope.launch {
                        val failed = withContext(Dispatchers.IO) {
                            paths.count { p ->
                                val ok = runCatching {
                                    if (toTrash) container.trash.moveToTrash(p) || run { container.localSource.delete(p); true }
                                    else { container.localSource.delete(p); true }
                                }.getOrDefault(false)
                                if (ok) container.tags.pathRemoved(p)
                                !ok
                            }
                        }
                        val gone = paths.toSet()
                        state.duplicates = state.duplicates?.map { g -> g.copy(files = g.files.filterNot { it.path in gone }) }?.filter { it.files.size > 1 }
                        state.dupSelected.clear()
                        app.pliko.util.MainToast.makeText(context, if (failed == 0) context.getString(R.string.analysis_dup_deleted, paths.size) else context.getString(R.string.op_failed, failed.toString()), android.widget.Toast.LENGTH_SHORT).show()
                    }
                }) { Text(stringResource(R.string.delete), color = Color(0xFFE5383B)) }
            },
            dismissButton = { app.pliko.ui.components.DialogButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun FileRow(f: FileEntry, subtitle: String, divider: Boolean, onClick: () -> Unit) {
    ListRow(title = f.name, subtitle = subtitle, onClick = onClick, leading = { FileIcon(f, size = 40.dp) }, trailing = null, showDivider = divider)
}
