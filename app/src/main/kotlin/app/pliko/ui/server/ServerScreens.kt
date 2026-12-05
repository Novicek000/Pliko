package app.pliko.ui.server

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.pliko.PlikoApplication
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.padding
import app.pliko.R
import app.pliko.ui.components.CardGroup
import app.pliko.ui.components.FormField
import app.pliko.ui.components.HelpText
import app.pliko.ui.components.ListRow
import app.pliko.ui.components.SecondaryButton
import app.pliko.ui.components.SectionHeader
import app.pliko.ui.components.SubScreen
import app.pliko.ui.components.SwitchListRow
import app.pliko.ui.theme.Pliko
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun copy(context: Context, text: String) {
    val cm = context.getSystemService(ClipboardManager::class.java)
    cm.setPrimaryClip(ClipData.newPlainText("Pliko", text))
    if (Build.VERSION.SDK_INT < 33) app.pliko.util.MainToast.makeText(context, R.string.copied, android.widget.Toast.LENGTH_SHORT).show()
}

@Composable
private fun CopyRow(title: String, value: String, divider: Boolean = true) {
    val context = LocalContext.current
    ListRow(
        title = value,
        subtitle = title,
        onClick = { copy(context, value) },
        trailing = { Icon(Icons.Default.ContentCopy, stringResource(R.string.copy), tint = Pliko.colors.textSecondary) },
        showDivider = divider,
    )
}

/** Asks for the notification permission (Android 13+) so the "server running" notification shows. */
@Composable
private fun rememberNotificationAsk(): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    return {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

@Composable
fun WebAccessScreen() {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val scope = rememberCoroutineScope()
    val state by container.localServers.state.collectAsState()
    val settings by container.settings.flow.collectAsState(initial = container.settings.current)
    val askNotifications = rememberNotificationAsk()
    var port by remember(settings.webPort) { mutableStateOf(settings.webPort.toString()) }
    var customPassword by remember(settings.webCustomPassword) { mutableStateOf(settings.webCustomPassword.isNotEmpty()) }
    var password by remember(settings.webCustomPassword) { mutableStateOf(settings.webCustomPassword) }
    var busy by remember { mutableStateOf(false) }

    SubScreen(stringResource(R.string.web_access)) {
        HelpText(stringResource(R.string.web_access_help))
        CardGroup {
            SwitchListRow(stringResource(R.string.web_access_enable), state.webRunning, enabled = !busy) { on ->
                busy = true
                if (on) askNotifications()
                scope.launch {
                    withContext(Dispatchers.IO) { if (on) container.localServers.startWeb() else container.localServers.stopWeb() }
                    busy = false
                }
            }
        }
        state.error?.takeIf { !state.webRunning }?.let { HelpText(stringResource(R.string.server_start_failed, it)) }
        if (state.webRunning) {
            SectionHeader(stringResource(R.string.web_access_open_on_pc))
            CardGroup {
                val ip = state.ip
                if (ip == null) {
                    ListRow(stringResource(R.string.no_wifi), {}, trailing = null)
                } else {
                    CopyRow(stringResource(R.string.address), "http://$ip:${settings.webPort}")
                }
                CopyRow(stringResource(R.string.password), state.webPassword, divider = false)
            }
            HelpText(stringResource(if (settings.webCustomPassword.isNotEmpty()) R.string.web_access_running_help_custom else R.string.web_access_running_help))
        } else {
            SectionHeader(stringResource(R.string.options))
            CardGroup {
                SwitchListRow(stringResource(R.string.web_custom_password), customPassword, subtitle = stringResource(R.string.web_custom_password_desc)) { v ->
                    customPassword = v
                    if (!v) scope.launch { container.settings.setWebCustomPassword("") }
                }
            }
            if (customPassword) {
                FormField(password, { password = it.filter { c -> !c.isWhitespace() }.take(32) }, stringResource(R.string.password), supporting = stringResource(R.string.web_password_rules))
            }
            FormField(port, { port = it.filter(Char::isDigit).take(5) }, stringResource(R.string.server_port), number = true)
            SecondaryButton(stringResource(R.string.save), {
                val p = port.toIntOrNull()?.takeIf { it in 1024..65535 }
                when {
                    p == null -> app.pliko.util.MainToast.makeText(context, R.string.port_invalid, android.widget.Toast.LENGTH_SHORT).show()
                    customPassword && password.length < 4 -> app.pliko.util.MainToast.makeText(context, R.string.web_password_rules, android.widget.Toast.LENGTH_SHORT).show()
                    else -> scope.launch {
                        container.settings.setPorts(p, settings.ftpPort, settings.davPort)
                        container.settings.setWebCustomPassword(if (customPassword) password else "")
                        app.pliko.util.MainToast.makeText(context, R.string.saved, android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            })
        }
        if (Build.VERSION.SDK_INT >= 33) {
            SectionHeader(stringResource(R.string.web_tile))
            HelpText(stringResource(R.string.web_tile_help))
            SecondaryButton(stringResource(R.string.web_tile_add), {
                val sbm = context.getSystemService(android.app.StatusBarManager::class.java)
                runCatching {
                    sbm.requestAddTileService(
                        android.content.ComponentName(context, app.pliko.server.WebAccessTileService::class.java),
                        context.getString(R.string.web_access),
                        android.graphics.drawable.Icon.createWithResource(context, R.drawable.ic_tile_web),
                        context.mainExecutor,
                    ) { result ->
                        if (result == android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
                            app.pliko.util.MainToast.makeText(context, R.string.web_tile_already, android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            })
        } else {
            SectionHeader(stringResource(R.string.web_tile))
            HelpText(stringResource(R.string.web_tile_help))
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun NetworkDriveScreen() {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val scope = rememberCoroutineScope()
    val state by container.localServers.state.collectAsState()
    val settings by container.settings.flow.collectAsState(initial = container.settings.current)
    val askNotifications = rememberNotificationAsk()
    var busy by remember { mutableStateOf(false) }
    val running = state.ftpRunning || state.davRunning
    var ftpPort by remember(settings.ftpPort) { mutableStateOf(settings.ftpPort.toString()) }
    var davPort by remember(settings.davPort) { mutableStateOf(settings.davPort.toString()) }
    var user by remember(settings.serverUser) { mutableStateOf(settings.serverUser) }
    var drivePassword by remember(state.serverPassword) { mutableStateOf(state.serverPassword) }

    SubScreen(stringResource(R.string.network_drive)) {
        HelpText(stringResource(R.string.network_drive_help))
        CardGroup {
            SwitchListRow(stringResource(R.string.network_drive_enable), running, enabled = !busy && (settings.ftpEnabled || settings.davEnabled)) { on ->
                busy = true
                if (on) askNotifications()
                scope.launch {
                    withContext(Dispatchers.IO) { if (on) container.localServers.startDrive() else container.localServers.stopDrive() }
                    busy = false
                }
            }
        }
        state.error?.takeIf { !running }?.let { HelpText(stringResource(R.string.server_start_failed, it)) }
        val ip = state.ip ?: "<IP>"
        SectionHeader(stringResource(R.string.network_drive_connect))
        CardGroup {
            if (settings.davEnabled) CopyRow(stringResource(R.string.network_drive_webdav), "http://$ip:${settings.davPort}/")
            if (settings.ftpEnabled) CopyRow(stringResource(R.string.network_drive_ftp), "ftp://$ip:${settings.ftpPort}/")
            CopyRow(stringResource(R.string.server_user), settings.serverUser)
            CopyRow(stringResource(R.string.password), state.serverPassword, divider = false)
        }
        if (state.ip == null) HelpText(stringResource(R.string.no_wifi))
        HelpText(stringResource(R.string.network_drive_windows))
        HelpText(stringResource(R.string.network_drive_smb_note))

        SectionHeader(stringResource(R.string.options))
        CardGroup {
            SwitchListRow(stringResource(R.string.network_drive_webdav), settings.davEnabled, divider = true, enabled = !running) { v ->
                scope.launch { container.settings.setServerOptions(settings.ftpEnabled, v, settings.serverUser, settings.serverReadOnly) }
            }
            SwitchListRow(stringResource(R.string.network_drive_ftp), settings.ftpEnabled, divider = true, enabled = !running) { v ->
                scope.launch { container.settings.setServerOptions(v, settings.davEnabled, settings.serverUser, settings.serverReadOnly) }
            }
            SwitchListRow(stringResource(R.string.network_drive_readonly), settings.serverReadOnly, enabled = !running) { v ->
                scope.launch { container.settings.setServerOptions(settings.ftpEnabled, settings.davEnabled, settings.serverUser, v) }
            }
        }
        if (!running) {
            Spacer(Modifier.height(8.dp))
            FormField(user, { user = it.filter { c -> c.isLetterOrDigit() || c == '_' || c == '-' || c == '.' } }, stringResource(R.string.server_user))
            app.pliko.ui.browser.PasswordField(
                drivePassword, { drivePassword = it.filter { c -> !c.isWhitespace() }.take(32) }, stringResource(R.string.password),
                supporting = stringResource(R.string.web_password_rules),
                isError = drivePassword.isNotEmpty() && drivePassword.length < 4,
                container = app.pliko.ui.theme.Pliko.colors.card,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 5.dp).testTag("drive_password"),
            )
            FormField(davPort, { davPort = it.filter(Char::isDigit).take(5) }, stringResource(R.string.network_drive_webdav_port), number = true)
            FormField(ftpPort, { ftpPort = it.filter(Char::isDigit).take(5) }, stringResource(R.string.network_drive_ftp_port), number = true)
            SecondaryButton(stringResource(R.string.save), {
                val f = ftpPort.toIntOrNull()?.takeIf { it in 1024..65535 }
                val d = davPort.toIntOrNull()?.takeIf { it in 1024..65535 }
                if (f == null || d == null || f == d || user.isBlank()) {
                    app.pliko.util.MainToast.makeText(context, R.string.port_invalid, android.widget.Toast.LENGTH_SHORT).show()
                } else if (drivePassword.length < 4) {
                    app.pliko.util.MainToast.makeText(context, R.string.web_password_rules, android.widget.Toast.LENGTH_SHORT).show()
                } else scope.launch {
                    if (drivePassword != state.serverPassword) container.localServers.setServerPassword(drivePassword)
                    container.settings.setPorts(settings.webPort, f, d)
                    container.settings.setServerOptions(settings.ftpEnabled, settings.davEnabled, user, settings.serverReadOnly)
                    app.pliko.util.MainToast.makeText(context, R.string.saved, android.widget.Toast.LENGTH_SHORT).show()
                }
            })
            SecondaryButton(stringResource(R.string.network_drive_new_password), { container.localServers.newServerPassword() })
        }
        if (Build.VERSION.SDK_INT >= 33) {
            SectionHeader(stringResource(R.string.drive_tile))
            HelpText(stringResource(R.string.drive_tile_help))
            SecondaryButton(stringResource(R.string.web_tile_add), {
                val sbm = context.getSystemService(android.app.StatusBarManager::class.java)
                runCatching {
                    sbm.requestAddTileService(
                        android.content.ComponentName(context, app.pliko.server.NetworkDriveTileService::class.java),
                        context.getString(R.string.network_drive_tile_label),
                        android.graphics.drawable.Icon.createWithResource(context, R.drawable.ic_tile_drive),
                        context.mainExecutor,
                    ) { result ->
                        if (result == android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
                            app.pliko.util.MainToast.makeText(context, R.string.web_tile_already, android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            })
        } else {
            SectionHeader(stringResource(R.string.drive_tile))
            HelpText(stringResource(R.string.drive_tile_help))
        }
        Spacer(Modifier.height(24.dp))
    }
}
