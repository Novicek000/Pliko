package app.pliko.ui.network

import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.pliko.PlikoApplication
import app.pliko.R
import app.pliko.core.net.NetworkSources
import app.pliko.core.net.ServerConfig
import app.pliko.core.net.ServerType
import app.pliko.ui.LocalNavigator
import app.pliko.ui.Screen
import app.pliko.ui.browser.PasswordField
import app.pliko.ui.components.CardGroup
import app.pliko.ui.components.ChipChoice
import app.pliko.ui.components.EmptyState
import app.pliko.ui.components.FormField
import app.pliko.ui.components.HelpText
import app.pliko.ui.components.IconTile
import app.pliko.ui.components.ListRow
import app.pliko.ui.components.PrimaryButton
import app.pliko.ui.components.SecondaryButton
import app.pliko.ui.components.SectionHeader
import app.pliko.ui.components.SubScreen
import app.pliko.ui.components.SwitchListRow
import app.pliko.ui.theme.CategoryColors
import app.pliko.ui.theme.Pliko
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

fun typeLabel(t: ServerType): String = when (t) {
    ServerType.FTP -> "FTP"
    ServerType.FTPS -> "FTPS"
    ServerType.SFTP -> "SFTP"
    ServerType.SMB -> "SMB"
    ServerType.WEBDAV -> "WebDAV"
    ServerType.WEBDAVS -> "WebDAV (HTTPS)"
}

fun openServer(navigator: app.pliko.ui.Navigator, s: ServerConfig) {
    navigator.push(Screen.Browser("/", s.name, NetworkSources.startPath(s), sourceId = s.sourceId))
}

@Composable
fun NetworkScreen() {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val navigator = LocalNavigator.current
    val servers by container.servers.items.collectAsState()
    var confirmDelete by remember { mutableStateOf<ServerConfig?>(null) }

    SubScreen(
        stringResource(R.string.network),
        actions = {
            IconButton(onClick = { navigator.push(Screen.ServerEdit(null)) }) {
                Icon(Icons.Default.Add, stringResource(R.string.add_server), tint = Pliko.colors.text)
            }
        },
    ) {
        if (servers.isEmpty()) {
            EmptyState(stringResource(R.string.network_empty))
            HelpText(stringResource(R.string.network_help))
        } else {
            CardGroup {
                servers.forEachIndexed { i, s ->
                    var menu by remember { mutableStateOf(false) }
                    ListRow(
                        title = s.name,
                        subtitle = typeLabel(s.type) + " · " + s.host,
                        onClick = { openServer(navigator, s) },
                        leading = { IconTile(Icons.Default.Lan, CategoryColors.network) },
                        trailing = {
                            Box {
                                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, null, tint = Pliko.colors.textSecondary) }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    DropdownMenuItem(text = { Text(stringResource(R.string.edit)) }, onClick = { menu = false; navigator.push(Screen.ServerEdit(s.id)) })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.delete)) }, onClick = { menu = false; confirmDelete = s })
                                }
                            }
                        },
                        showDivider = i < servers.lastIndex,
                    )
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        PrimaryButton(stringResource(R.string.add_server), { navigator.push(Screen.ServerEdit(null)) })
    }

    confirmDelete?.let { s ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(stringResource(R.string.server_delete_title, s.name)) },
            text = { Text(stringResource(R.string.server_delete_message)) },
            confirmButton = {
                TextButton(onClick = {
                    container.servers.remove(s.id)
                    container.sources.invalidate(s.sourceId)
                    confirmDelete = null
                }) { Text(stringResource(R.string.delete), color = androidx.compose.ui.graphics.Color(0xFFE5383B)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
fun ServerEditScreen(screen: Screen.ServerEdit) {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val existing = remember(screen.id) { container.servers.items.value.firstOrNull { it.id == screen.id } }

    var type by rememberSaveable { mutableStateOf(existing?.type ?: ServerType.SMB) }
    var name by rememberSaveable { mutableStateOf(existing?.name ?: "") }
    var host by rememberSaveable { mutableStateOf(existing?.host ?: "") }
    var port by rememberSaveable { mutableStateOf(existing?.port?.toString() ?: "") }
    var user by rememberSaveable { mutableStateOf(existing?.username ?: "") }
    var password by rememberSaveable { mutableStateOf(existing?.password ?: "") }
    var path by rememberSaveable { mutableStateOf(existing?.path ?: "/") }
    var anonymous by rememberSaveable { mutableStateOf(existing?.anonymous ?: false) }
    var encoding by rememberSaveable { mutableStateOf(existing?.encoding ?: "UTF-8") }
    var implicitTls by rememberSaveable { mutableStateOf(existing?.implicitTls ?: false) }
    var activeMode by rememberSaveable { mutableStateOf(existing?.activeMode ?: false) }
    var domain by rememberSaveable { mutableStateOf(existing?.domain ?: "") }
    var privateKey by rememberSaveable { mutableStateOf(existing?.privateKey ?: "") }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }

    fun build(): ServerConfig? {
        val h = host.trim()
            .removePrefix("smb://").removePrefix("ftp://").removePrefix("ftps://").removePrefix("sftp://")
            .removePrefix("http://").removePrefix("https://").trimEnd('/')
        if (h.isEmpty()) return null
        val p = port.trim().toIntOrNull()?.takeIf { it in 1..65535 } ?: type.defaultPort
        var dir = path.trim().ifEmpty { "/" }
        if (!dir.startsWith("/")) dir = "/$dir"
        return ServerConfig(
            id = existing?.id ?: UUID.randomUUID().toString(),
            type = type,
            name = name.trim().ifEmpty { h },
            host = h,
            port = p,
            username = if (anonymous) "" else user.trim(),
            password = if (anonymous) "" else password,
            path = dir,
            anonymous = anonymous,
            encoding = encoding.trim().ifEmpty { "UTF-8" },
            implicitTls = implicitTls,
            activeMode = activeMode,
            domain = domain.trim(),
            privateKey = privateKey.trim(),
        )
    }

    val isFtp = type == ServerType.FTP || type == ServerType.FTPS
    SubScreen(stringResource(if (existing == null) R.string.add_server else R.string.edit_server)) {
        SectionHeader(stringResource(R.string.server_type))
        ChipChoice(ServerType.entries.map { it to typeLabel(it) }, type, { t ->
            if (port.isBlank() || port.toIntOrNull() == type.defaultPort) port = ""
            type = t
        })
        Spacer(Modifier.height(8.dp))
        FormField(host, { host = it }, stringResource(R.string.server_host), placeholder = if (type == ServerType.SMB) "192.168.1.10" else "example.com")
        FormField(port, { port = it.filter(Char::isDigit) }, stringResource(R.string.server_port), number = true, placeholder = type.defaultPort.toString())
        FormField(name, { name = it }, stringResource(R.string.server_name), placeholder = host.ifBlank { null })
        FormField(
            path, { path = it },
            stringResource(if (type == ServerType.SMB) R.string.server_share_path else R.string.server_path),
            supporting = if (type == ServerType.SMB) stringResource(R.string.server_share_help) else null,
        )
        if (type != ServerType.SFTP) {
            SwitchListRow(stringResource(R.string.server_anonymous), anonymous) { anonymous = it }
        }
        if (!anonymous) {
            FormField(user, { user = it }, stringResource(R.string.server_user))
            Box(Modifier.padding20()) { PasswordField(password, { password = it }, stringResource(R.string.password)) }
        }
        if (type == ServerType.SMB) FormField(domain, { domain = it }, stringResource(R.string.server_domain))
        if (type == ServerType.SFTP) {
            FormField(privateKey, { privateKey = it }, stringResource(R.string.server_private_key), singleLine = false, supporting = stringResource(R.string.server_private_key_help))
        }
        if (isFtp) {
            FormField(encoding, { encoding = it }, stringResource(R.string.server_encoding))
            SwitchListRow(stringResource(R.string.server_active_mode), activeMode) { activeMode = it }
        }
        if (type == ServerType.FTPS) SwitchListRow(stringResource(R.string.server_implicit_tls), implicitTls) { implicitTls = it }

        testResult?.let { HelpText(it) }
        Spacer(Modifier.height(8.dp))
        SecondaryButton(
            if (testing) stringResource(R.string.server_testing) else stringResource(R.string.server_test),
            onClick = {
                val cfg = build() ?: run { app.pliko.util.MainToast.makeText(context, R.string.server_host_missing, android.widget.Toast.LENGTH_SHORT).show(); return@SecondaryButton }
                testing = true
                testResult = null
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        runCatching {
                            val src = NetworkSources.create(cfg, context.cacheDir)
                            try { src.list(NetworkSources.startPath(cfg)).size } finally { runCatching { src.close() } }
                        }
                    }
                    testing = false
                    testResult = res.fold(
                        { context.getString(R.string.server_test_ok, it) },
                        { context.getString(R.string.server_test_failed, it.message ?: it.javaClass.simpleName) },
                    )
                }
            },
            enabled = !testing,
        )
        PrimaryButton(stringResource(R.string.save), {
            val cfg = build() ?: run { app.pliko.util.MainToast.makeText(context, R.string.server_host_missing, android.widget.Toast.LENGTH_SHORT).show(); return@PrimaryButton }
            container.servers.save(cfg)
            container.sources.invalidate(cfg.sourceId)
            navigator.pop()
        })
        if (testing) Box(Modifier.padding20()) { CircularProgressIndicator(color = Pliko.colors.accent) }
        Spacer(Modifier.height(24.dp))
    }
}

private fun Modifier.padding20() = this.then(Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
