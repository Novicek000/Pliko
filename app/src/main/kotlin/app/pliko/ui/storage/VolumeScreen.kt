package app.pliko.ui.storage

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Eject
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.FormatPaint
import androidx.compose.material.icons.filled.SdCard
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.pliko.PlikoApplication
import app.pliko.R
import app.pliko.core.storage.FileSystem
import app.pliko.storage.AdminMode
import app.pliko.ui.LocalNavigator
import app.pliko.ui.Screen
import app.pliko.ui.components.CardGroup
import app.pliko.ui.components.FormField
import app.pliko.ui.components.HelpText
import app.pliko.ui.components.IconTile
import app.pliko.ui.components.ListRow
import app.pliko.ui.components.PrimaryButton
import app.pliko.ui.components.SecondaryButton
import app.pliko.ui.components.SectionHeader
import app.pliko.ui.components.SubScreen
import app.pliko.ui.theme.CategoryColors
import app.pliko.ui.theme.Pliko
import app.pliko.util.Format
import app.pliko.util.MainToast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** null in the chooser = let the system pick (FAT32 up to 32 GB, exFAT above). */
private data class FsChoice(val fs: FileSystem?, val tool: String?)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VolumeScreen(screen: Screen.Volume) {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val volumes by container.storageMonitor.volumes.collectAsState()
    val volume = volumes.firstOrNull { it.key == screen.key }

    var mode by remember { mutableStateOf<AdminMode?>(null) }
    var tools by remember { mutableStateOf<Map<FileSystem, String>>(emptyMap()) }
    var choice by remember { mutableStateOf(FsChoice(null, null)) }
    var label by remember { mutableStateOf(screen.label.take(11)) }
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        val m = withContext(Dispatchers.IO) { runCatching { container.volumeAdmin.mode() }.getOrDefault(AdminMode.NONE) }
        if (m == AdminMode.ROOT) tools = withContext(Dispatchers.IO) { runCatching { container.volumeAdmin.availableFileSystems() }.getOrDefault(emptyMap()) }
        mode = m
    }

    fun openSystemStorage() {
        val intents = listOf(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS), Intent(Settings.ACTION_MEMORY_CARD_SETTINGS), Intent(Settings.ACTION_SETTINGS))
        for (i in intents) {
            if (runCatching { context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) break
        }
    }

    fun run(message: Int, done: Int, action: (AdminMode) -> Result<Unit>) {
        val m = mode ?: return
        busy = context.getString(message)
        scope.launch {
            val r = withContext(Dispatchers.IO) { action(m) }
            busy = null
            container.storageMonitor.refresh(delayMs = 1500)
            if (r.isSuccess) {
                MainToast.makeText(context, done, Toast.LENGTH_LONG).show()
                navigator.pop()
            } else {
                MainToast.makeText(context, context.getString(R.string.volume_failed, r.exceptionOrNull()?.message ?: ""), Toast.LENGTH_LONG).show()
            }
        }
    }

    SubScreen(screen.label) {
        // Summary card.
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp))
                .background(Pliko.colors.card).padding(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(if (volume?.isUsb == true) Icons.Default.Usb else Icons.Default.SdCard, CategoryColors.system)
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(screen.label, color = Pliko.colors.text, style = MaterialTheme.typography.titleMedium)
                    Text(
                        when {
                            volume == null -> stringResource(R.string.volume_removed)
                            volume.mounted -> stringResource(R.string.volume_connected)
                            else -> stringResource(R.string.volume_unreadable)
                        },
                        color = Pliko.colors.textSecondary, style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            if (volume != null && volume.mounted) {
                Spacer(Modifier.height(16.dp))
                Text(
                    stringResource(R.string.storage_free, Format.size(volume.freeBytes), Format.size(volume.totalBytes)),
                    color = Pliko.colors.textSecondary, style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { volume.usedFraction }, color = Pliko.colors.accent, trackColor = Pliko.colors.divider,
                    strokeCap = StrokeCap.Round, gapSize = 0.dp, drawStopIndicator = {},
                    modifier = Modifier.fillMaxWidth().height(8.dp),
                )
            }
        }

        if (volume != null) {
            CardGroup {
                if (volume.mounted) {
                    ListRow(
                        stringResource(R.string.volume_open), { navigator.push(Screen.Browser(volume.path, screen.label, sourceId = volume.sourceId)) },
                        leading = { Icon(Icons.Default.FolderOpen, null, tint = Pliko.colors.accent) }, showDivider = true,
                    )
                    ListRow(
                        stringResource(R.string.volume_eject),
                        {
                            if (mode == AdminMode.NONE) {
                                MainToast.makeText(context, R.string.volume_eject_system, Toast.LENGTH_LONG).show()
                                openSystemStorage()
                            } else {
                                run(R.string.volume_ejecting, R.string.volume_ejected) { m ->
                                    runCatching { container.volumeAdmin.find(m, volume.uuid) ?: error(context.getString(R.string.volume_not_found)) }
                                        .mapCatching { container.volumeAdmin.eject(m, it).getOrThrow() }
                                }
                            }
                        },
                        subtitle = stringResource(R.string.volume_eject_desc),
                        leading = { Icon(Icons.Default.Eject, null, tint = Pliko.colors.accent) },
                        enabled = mode != null && busy == null,
                    )
                }
            }
        }

        SectionHeader(stringResource(R.string.volume_format_title))
        when (mode) {
            null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Pliko.colors.accent) }
            AdminMode.NONE -> {
                HelpText(stringResource(R.string.volume_format_none))
                SecondaryButton(stringResource(R.string.volume_open_settings), { openSystemStorage() })
            }
            AdminMode.SHIZUKU, AdminMode.ROOT -> {
                HelpText(stringResource(if (mode == AdminMode.ROOT) R.string.volume_format_root else R.string.volume_format_shizuku))
                val options = buildList {
                    add(FsChoice(null, null))
                    if (mode == AdminMode.ROOT) FileSystem.entries.forEach { fs -> tools[fs]?.let { add(FsChoice(fs, it)) } }
                }
                FlowRow(
                    Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    options.forEach { o ->
                        val selected = o == choice
                        Text(
                            o.fs?.label ?: stringResource(R.string.volume_fs_auto),
                            color = if (selected) Pliko.colors.onAccent else Pliko.colors.text,
                            maxLines = 1, softWrap = false,
                            modifier = Modifier.clip(CircleShape).background(if (selected) Pliko.colors.accent else Pliko.colors.search)
                                .clickable { choice = o }.padding(horizontal = 16.dp, vertical = 10.dp),
                        )
                    }
                }
                HelpText(stringResource(fsHint(choice.fs)))
                if (choice.fs != null) {
                    FormField(label, { label = it.take(32) }, stringResource(R.string.volume_label))
                }
                PrimaryButton(stringResource(R.string.volume_format_button), { confirm = true }, enabled = busy == null && volume != null)
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    busy?.let { text ->
        app.pliko.ui.components.PlikoDialog(
            onDismissRequest = {},
            confirmButton = {},
            title = { Text(text) },
            text = { app.pliko.ui.update.PlikoProgress(null, Modifier.fillMaxWidth().height(14.dp)) },
        )
    }

    if (confirm) {
        app.pliko.ui.components.PlikoDialog(
            onDismissRequest = { confirm = false },
            icon = { Icon(Icons.Default.FormatPaint, null, tint = Pliko.colors.accent) },
            title = { Text(stringResource(R.string.volume_format_confirm_title, screen.label)) },
            text = { Text(stringResource(R.string.volume_format_confirm_text, choice.fs?.label ?: stringResource(R.string.volume_fs_auto))) },
            confirmButton = {
                app.pliko.ui.components.DialogButton(primary = true, danger = true, onClick = {
                    confirm = false
                    run(R.string.volume_formatting, R.string.volume_formatted) { m ->
                        runCatching { container.volumeAdmin.find(m, volume?.uuid) ?: error(context.getString(R.string.volume_not_found)) }
                            .mapCatching { container.volumeAdmin.format(m, it, choice.fs, choice.tool, label).getOrThrow() }
                    }
                }) { Text(stringResource(R.string.volume_format_button)) }
            },
            dismissButton = { app.pliko.ui.components.DialogButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

private fun fsHint(fs: FileSystem?): Int = when (fs) {
    null -> R.string.fs_hint_auto
    FileSystem.FAT32 -> R.string.fs_hint_fat32
    FileSystem.EXFAT -> R.string.fs_hint_exfat
    FileSystem.NTFS -> R.string.fs_hint_ntfs
    FileSystem.EXT4 -> R.string.fs_hint_ext4
}
