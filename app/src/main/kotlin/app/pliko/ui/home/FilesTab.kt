package app.pliko.ui.home

import app.pliko.ui.theme.cardSurface
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.SdCard
import androidx.compose.material.icons.filled.Usb
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.testTag
import app.pliko.storage.UsbDrives
import app.pliko.util.MainToast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.pliko.PlikoApplication
import app.pliko.R
import app.pliko.data.Category
import app.pliko.data.Settings
import app.pliko.data.StorageVolumeInfo
import app.pliko.ui.browser.springOpenTarget
import app.pliko.ui.LocalNavigator
import app.pliko.ui.Screen
import app.pliko.ui.components.CardGroup
import app.pliko.ui.components.IconTile
import app.pliko.ui.components.LargeTitle
import app.pliko.ui.components.ListRow
import app.pliko.ui.components.SearchPill
import app.pliko.ui.components.SectionHeader
import app.pliko.ui.theme.CategoryColors
import app.pliko.ui.theme.Pliko
import app.pliko.util.Format
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class CategoryTile(val category: Category, val label: Int, val icon: ImageVector, val color: Color)

private val categoryTiles = listOf(
    CategoryTile(Category.PHOTOS, R.string.cat_photos, Icons.Default.Image, CategoryColors.photos),
    CategoryTile(Category.VIDEOS, R.string.cat_videos, Icons.Default.Movie, CategoryColors.videos),
    CategoryTile(Category.AUDIO, R.string.cat_audio, Icons.Default.MusicNote, CategoryColors.audio),
    CategoryTile(Category.DOCUMENTS, R.string.cat_documents, Icons.Default.Description, CategoryColors.documents),
    CategoryTile(Category.APK, R.string.cat_apk, Icons.Default.Android, CategoryColors.apk),
    CategoryTile(Category.ARCHIVES, R.string.cat_archives, Icons.Default.FolderZip, CategoryColors.archives),
)

@Composable
fun FilesTab(
    /** Set when the home screen is shown inside a split-view pane: storage places open in that pane. */
    picker: ((app.pliko.ui.Location) -> Unit)? = null,
    modifier: Modifier = Modifier,
    /** Room taken by glass bars the list scrolls under (split view). */
    insets: androidx.compose.foundation.layout.PaddingValues = androidx.compose.foundation.layout.PaddingValues(),
) {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val navigator = LocalNavigator.current
    val settings by container.settings.flow.collectAsState(initial = Settings())
    val volumes by container.storageMonitor.volumes.collectAsState()
    val counts = remember { mutableStateMapOf<Category, Int>() }
    var bluetooth by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { reloadKey++ }
    LaunchedEffect(reloadKey) {
        container.storageMonitor.refresh()
        bluetooth = withContext(Dispatchers.IO) { container.storage.bluetoothPath() }
        Category.entries.forEach { counts[it] = container.media.count(it) }
    }
    val deviceLabel = stringResource(R.string.device_storage)
    // A USB drive hidden from apps: the user picks it once in the system folder picker.
    val usbAccess = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree == null) return@rememberLauncherForActivityResult
        if (UsbDrives.accept(context, tree) == null) {
            MainToast.makeText(context, R.string.usb_access_wrong, Toast.LENGTH_LONG).show()
        }
        container.storageMonitor.refresh()
    }

    fun open(b: Screen.Browser) {
        if (picker != null && b.archive == null) picker(app.pliko.ui.Location(b.sourceId, b.rootPath, b.rootLabel, b.startPath))
        else navigator.push(b)
    }

    LazyColumn(modifier.fillMaxWidth().testTag("home_list"), contentPadding = insets) {
        if (picker == null) item { HomeTopActions() } else item { Spacer(Modifier.height(12.dp)) }
        item { HomeLogoTitle() }
        item {
            SearchPill(onClick = {
                open(Screen.Browser(container.storage.primaryRoot, deviceLabel, startSearch = true))
            })
            Spacer(Modifier.height(16.dp))
        }
        volumes.forEach { v ->
            item(key = "vol:" + v.key) {
                val label = when {
                    v.isPrimary -> deviceLabel
                    v.label.isNotBlank() -> v.label
                    v.isUsb -> stringResource(R.string.usb_drive)
                    else -> stringResource(R.string.sd_card)
                }
                val manage = if (v.isRemovable && !v.needsAccess) ({ navigator.push(Screen.Volume(v.key, label)) }) else null
                if (v.needsAccess) {
                    UsbAccessCard(label) { runCatching { usbAccess.launch(UsbDrives.debugInitialUri) } }
                } else if (v.mounted) {
                    val openVol = { open(Screen.Browser(v.path, label, sourceId = v.sourceId)) }
                    // TV: the remote starts on the first storage (not on ⋮ above the title).
                    StorageCard(label, v, onManage = manage, modifier = Modifier.springOpenTarget(openVol), focusOnStart = picker == null && v == volumes.firstOrNull { it.mounted && !it.needsAccess }, onClick = openVol)
                } else {
                    UnreadableVolumeCard(label) { manage?.invoke() }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
        item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                categoryTiles.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(bottom = 10.dp)) {
                        row.forEach { t ->
                            CategoryCard(
                                label = stringResource(t.label),
                                count = counts[t.category],
                                icon = t.icon,
                                color = t.color,
                                modifier = Modifier.weight(1f),
                            ) { navigator.push(Screen.CategoryList(t.category)) }
                        }
                    }
                }
            }
        }
        item {
            SectionHeader(stringResource(R.string.sources))
            CardGroup {
                ListRow(
                    title = stringResource(R.string.src_downloads),
                    onClick = {
                        open(Screen.Browser(container.storage.primaryRoot, deviceLabel, container.storage.downloadsPath()))
                    },
                    modifier = Modifier.springOpenTarget {
                        open(Screen.Browser(container.storage.primaryRoot, deviceLabel, container.storage.downloadsPath()))
                    },
                    leading = { IconTile(Icons.Default.Download, CategoryColors.downloads) },
                    showDivider = bluetooth != null,
                )
                bluetooth?.let { path ->
                    ListRow(
                        title = stringResource(R.string.src_bluetooth),
                        onClick = { open(Screen.Browser(container.storage.primaryRoot, deviceLabel, path)) },
                        modifier = Modifier.springOpenTarget { open(Screen.Browser(container.storage.primaryRoot, deviceLabel, path)) },
                        leading = { IconTile(Icons.Default.Bluetooth, CategoryColors.bluetooth) },
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            CardGroup {
                if (settings.showSafeShortcut) {
                    ListRow(
                        title = stringResource(R.string.private_safe),
                        onClick = { navigator.push(Screen.Vault) },
                        leading = { IconTile(Icons.Default.Lock, CategoryColors.safe) },
                        showDivider = true,
                    )
                }
                ListRow(
                    title = stringResource(R.string.recently_deleted),
                    onClick = { navigator.push(Screen.Trash) },
                    leading = { IconTile(Icons.Default.Delete, CategoryColors.trash) },
                )
            }
        }
        item {
            SectionHeader(stringResource(R.string.locations))
            CardGroup {
                ListRow(
                    title = stringResource(R.string.network), subtitle = stringResource(R.string.network_desc),
                    onClick = { if (picker != null) navigator.pushForPane(Screen.Network, picker) else navigator.push(Screen.Network) },
                    modifier = Modifier.springOpenTarget { if (picker != null) navigator.pushForPane(Screen.Network, picker) else navigator.push(Screen.Network) }, leading = { IconTile(Icons.Default.Lan, CategoryColors.network) }, showDivider = true,
                )
                ListRow(
                    title = stringResource(R.string.cloud), subtitle = stringResource(R.string.cloud_desc),
                    onClick = { if (picker != null) navigator.pushForPane(Screen.Cloud, picker) else navigator.push(Screen.Cloud) },
                    modifier = Modifier.springOpenTarget { if (picker != null) navigator.pushForPane(Screen.Cloud, picker) else navigator.push(Screen.Cloud) }, leading = { IconTile(Icons.Default.Cloud, CategoryColors.cloud) }, showDivider = true,
                )
                val systemLabel = stringResource(R.string.system_files)
                ListRow(
                    title = systemLabel, subtitle = stringResource(R.string.system_files_desc),
                    onClick = { open(Screen.Browser("/", systemLabel)) },
                    modifier = Modifier.springOpenTarget { open(Screen.Browser("/", systemLabel)) },
                    leading = { IconTile(Icons.Default.Memory, CategoryColors.system) }, showDivider = true,
                )
                // "System (Root)" appears only after root is allowed in Settings.
                if (settings.rootEnabled) {
                    val rootLabel = stringResource(R.string.system_root)
                    ListRow(
                        title = rootLabel,
                        subtitle = stringResource(R.string.system_root_desc),
                        onClick = { open(Screen.Browser("/", rootLabel, sourceId = "root")) },
                        modifier = Modifier.springOpenTarget { open(Screen.Browser("/", rootLabel, sourceId = "root")) },
                        leading = { IconTile(Icons.Default.Security, CategoryColors.root) }, showDivider = true,
                    )
                }
                ListRow(
                    title = stringResource(R.string.web_access), subtitle = stringResource(R.string.web_access_desc),
                    onClick = { navigator.push(Screen.WebAccess) }, leading = { IconTile(Icons.Default.Language, CategoryColors.web) },
                )
            }
            SectionHeader(stringResource(R.string.tools))
            CardGroup {
                ListRow(
                    title = stringResource(R.string.storage_analysis), subtitle = stringResource(R.string.storage_analysis_desc),
                    onClick = { navigator.push(Screen.StorageAnalysis) }, leading = { IconTile(Icons.Default.PieChart, CategoryColors.photos) }, showDivider = true,
                )
                ListRow(
                    title = stringResource(R.string.sync), subtitle = stringResource(R.string.sync_desc),
                    onClick = { navigator.push(Screen.Sync) }, leading = { IconTile(Icons.Default.Sync, CategoryColors.web) }, showDivider = true,
                )
                ListRow(
                    title = stringResource(R.string.network_drive), subtitle = stringResource(R.string.network_drive_desc),
                    onClick = { navigator.push(Screen.NetworkDrive) }, leading = { IconTile(Icons.Default.Router, CategoryColors.network) },
                )
            }
            Spacer(Modifier.height(24.dp + LocalHomeBarInset.current))
        }
    }
}

@Composable
private fun StorageCard(label: String, v: StorageVolumeInfo, onManage: (() -> Unit)? = null, modifier: Modifier = Modifier, focusOnStart: Boolean = false, onClick: () -> Unit) {
    // Remote: the manage button sits inside the card, so the arrows alone never find it; Right/Left link them.
    val cardFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    var cardFocused by remember { mutableStateOf(false) }
    if (focusOnStart && app.pliko.ui.tv.LocalTv.current) {
        LaunchedEffect(Unit) { app.pliko.ui.tv.requestUntilFocused(cardFocus) { cardFocused } }
    }
    val manageFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .then(modifier)
            .cardSurface(20.dp)
            .focusRequester(cardFocus)
            .onFocusChanged { cardFocused = it.isFocused }
            .focusProperties { if (onManage != null) right = manageFocus }
            .clickable(onClick = onClick)
            .padding(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (v.isRemovable) {
                Icon(if (v.isUsb) Icons.Default.Usb else Icons.Default.SdCard, null, tint = Pliko.colors.accent, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(label, color = Pliko.colors.text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (onManage != null) {
                Icon(
                    Icons.Default.Tune, stringResource(R.string.volume_manage), tint = Pliko.colors.textSecondary,
                    modifier = Modifier.size(36.dp).clip(CircleShape)
                        .focusRequester(manageFocus).focusProperties { left = cardFocus }
                        .clickable(onClick = onManage).padding(7.dp),
                )
            }
        }
        Spacer(Modifier.height(if (onManage != null) 22.dp else 36.dp))
        if (v.totalBytes <= 0) {
            // Size unknown (USB drive read through the system picker, nothing on it to measure).
            Text(stringResource(R.string.volume_connected), color = Pliko.colors.textSecondary, style = MaterialTheme.typography.bodyMedium)
        } else {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(Format.size(v.usedBytes), color = Pliko.colors.text, fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "  |  " + Format.size(v.totalBytes),
                    color = Pliko.colors.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { v.usedFraction },
                color = Pliko.colors.accent,
                trackColor = Pliko.colors.divider,
                strokeCap = StrokeCap.Round,
                gapSize = 0.dp,
                drawStopIndicator = {},
                modifier = Modifier.fillMaxWidth().height(8.dp),
            )
        }
    }
}

/** A plugged-in USB drive that Android hides from apps until the user picks it once in the system picker. */
@Composable
private fun UsbAccessCard(label: String, onClick: () -> Unit) {
    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .cardSurface(20.dp)
            .clickable(onClick = onClick)
            .padding(20.dp)
            .testTag("usb_access_card"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Usb, null, tint = Pliko.colors.accent, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(label, color = Pliko.colors.text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(22.dp))
        Text(stringResource(R.string.usb_access_title), color = Pliko.colors.text, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(stringResource(R.string.usb_access_hint), color = Pliko.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.usb_access_button), color = Pliko.colors.accent, style = MaterialTheme.typography.labelLarge)
    }
}

/** A plugged-in card or drive that Android can't read (unsupported or damaged file system). */
@Composable
private fun UnreadableVolumeCard(label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .cardSurface(20.dp)
            .clickable(onClick = onClick)
            .padding(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Warning, null, tint = Color(0xFFF2A93B), modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(label, color = Pliko.colors.text, style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.volume_unreadable), color = Pliko.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
        }
        Text(stringResource(R.string.volume_format), color = Pliko.colors.accent, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun CategoryCard(label: String, count: Int?, icon: ImageVector, color: Color, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier
            .cardSurface(18.dp)
            .clickable(onClick = onClick)
            .padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        IconTile(icon, color, size = 34.dp, iconSize = 20.dp)
        Spacer(Modifier.height(10.dp))
        Text(label, color = Pliko.colors.text, style = MaterialTheme.typography.bodyLarge)
        Text(count?.toString() ?: "–", color = Pliko.colors.textSecondary, style = MaterialTheme.typography.bodyMedium)
    }
}
