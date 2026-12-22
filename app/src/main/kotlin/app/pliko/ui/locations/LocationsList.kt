package app.pliko.ui.locations

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SdCard
import androidx.compose.material.icons.filled.Usb
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.pliko.PlikoApplication
import app.pliko.R
import app.pliko.data.Settings
import app.pliko.data.StorageVolumeInfo
import app.pliko.ui.Location
import app.pliko.ui.LocalNavigator
import app.pliko.ui.Screen
import app.pliko.ui.components.CardGroup
import app.pliko.ui.components.IconTile
import app.pliko.ui.components.ListRow
import app.pliko.ui.components.SectionHeader
import app.pliko.ui.theme.CategoryColors
import app.pliko.util.Format
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The list of every place Pliko can open (like the "Pliki" tab). Used by the second pane of
 * split view and by the folder picker.
 */
@Composable
fun LocationsList(onPick: (Location) -> Unit, modifier: Modifier = Modifier, header: (@Composable () -> Unit)? = null, insets: androidx.compose.foundation.layout.PaddingValues = androidx.compose.foundation.layout.PaddingValues()) {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val navigator = LocalNavigator.current
    val settings by container.settings.flow.collectAsState(initial = Settings())
    val servers by container.servers.items.collectAsState()
    val clouds by container.clouds.items.collectAsState()
    val allVolumes by container.storageMonitor.volumes.collectAsState()
    val volumes = allVolumes.filter { it.mounted }
    LaunchedEffect(Unit) { container.storageMonitor.refresh() }
    val deviceLabel = stringResource(R.string.device_storage)
    val sdLabel = stringResource(R.string.sd_card)

    LazyColumn(modifier.fillMaxSize(), contentPadding = insets) {
        if (header != null) item { header() }
        item {
            SectionHeader(stringResource(R.string.storage))
            CardGroup {
                volumes.forEachIndexed { i, v ->
                    val label = if (v.isPrimary) deviceLabel else v.label.ifBlank { sdLabel }
                    ListRow(
                        title = label,
                        subtitle = stringResource(R.string.storage_free, Format.size(v.freeBytes), Format.size(v.totalBytes)),
                        onClick = { onPick(Location(v.sourceId, v.path, label)) },
                        leading = { IconTile(if (v.isPrimary) Icons.Default.PhoneAndroid else if (v.isUsb) Icons.Default.Usb else Icons.Default.SdCard, CategoryColors.system) },
                        showDivider = true,
                    )
                }
                ListRow(
                    title = stringResource(R.string.src_downloads),
                    onClick = { onPick(Location("local", container.storage.primaryRoot, deviceLabel, container.storage.downloadsPath())) },
                    leading = { IconTile(Icons.Default.Download, CategoryColors.downloads) },
                )
            }
        }
        item {
            SectionHeader(stringResource(R.string.network))
            CardGroup {
                servers.forEach { s ->
                    ListRow(
                        title = s.name,
                        subtitle = s.address,
                        onClick = { onPick(Location(s.sourceId, "/", s.name, app.pliko.core.net.NetworkSources.startPath(s))) },
                        leading = { IconTile(Icons.Default.Lan, CategoryColors.network) },
                        showDivider = true,
                    )
                }
                ListRow(
                    title = stringResource(R.string.add_server),
                    onClick = { navigator.push(Screen.ServerEdit(null)) },
                    leading = { IconTile(Icons.Default.Add, CategoryColors.network) },
                )
            }
        }
        item {
            SectionHeader(stringResource(R.string.cloud))
            CardGroup {
                clouds.forEach { a ->
                    ListRow(
                        title = a.name,
                        subtitle = a.email.ifBlank { null },
                        onClick = { onPick(Location(a.sourceId, "/", a.name)) },
                        leading = { IconTile(Icons.Default.Cloud, CategoryColors.cloud) },
                        showDivider = true,
                    )
                }
                ListRow(
                    title = stringResource(R.string.add_cloud),
                    onClick = { navigator.push(Screen.Cloud) },
                    leading = { IconTile(Icons.Default.Add, CategoryColors.cloud) },
                )
            }
        }
        item {
            SectionHeader(stringResource(R.string.locations))
            CardGroup {
                val systemLabel = stringResource(R.string.system_files)
                ListRow(
                    title = systemLabel,
                    onClick = { onPick(Location("local", "/", systemLabel)) },
                    leading = { IconTile(Icons.Default.Memory, CategoryColors.system) },
                    showDivider = settings.rootEnabled,
                )
                if (settings.rootEnabled) {
                    val rootLabel = stringResource(R.string.system_root)
                    ListRow(
                        title = rootLabel,
                        onClick = { onPick(Location("root", "/", rootLabel)) },
                        leading = { IconTile(Icons.Default.Security, CategoryColors.root) },
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
