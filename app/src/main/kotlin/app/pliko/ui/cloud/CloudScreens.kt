package app.pliko.ui.cloud

import android.net.Uri
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Window
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import app.pliko.ui.components.PlikoIconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.pliko.PlikoApplication
import app.pliko.R
import app.pliko.core.cloud.CloudAccount
import app.pliko.core.cloud.CloudAccountInfo
import app.pliko.core.cloud.CloudProvider
import app.pliko.core.cloud.CloudSources
import app.pliko.core.cloud.DropboxFileSource
import app.pliko.core.cloud.GoogleDriveFileSource
import app.pliko.core.cloud.OAuth
import app.pliko.core.cloud.OneDriveFileSource
import app.pliko.core.fs.FileSource
import app.pliko.data.Settings
import app.pliko.ui.LocalNavigator
import app.pliko.ui.Screen
import app.pliko.ui.browser.PasswordField
import app.pliko.ui.components.CardGroup
import app.pliko.ui.components.FormField
import app.pliko.ui.components.HelpText
import app.pliko.ui.components.IconTile
import app.pliko.ui.components.ListRow
import app.pliko.ui.components.PrimaryButton
import app.pliko.ui.components.SectionHeader
import app.pliko.ui.components.SubScreen
import app.pliko.ui.theme.CategoryColors
import app.pliko.ui.theme.Pliko
import app.pliko.util.Format
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.TimeUnit

fun providerLabel(p: CloudProvider): String = when (p) {
    CloudProvider.DROPBOX -> "Dropbox"
    CloudProvider.GOOGLE_DRIVE -> "Google Drive"
    CloudProvider.ONEDRIVE -> "OneDrive"
    CloudProvider.OWNCLOUD -> "ownCloud / Nextcloud"
}

private fun providerColor(p: CloudProvider): Color = when (p) {
    CloudProvider.DROPBOX -> Color(0xFF0061FE)
    CloudProvider.GOOGLE_DRIVE -> Color(0xFF1FA463)
    CloudProvider.ONEDRIVE -> Color(0xFF0364B8)
    CloudProvider.OWNCLOUD -> Color(0xFF0082C9)
}

private fun providerIcon(p: CloudProvider) = when (p) {
    CloudProvider.DROPBOX -> Icons.Default.CloudQueue
    CloudProvider.GOOGLE_DRIVE -> Icons.Default.Cloud
    CloudProvider.ONEDRIVE -> Icons.Default.Window
    CloudProvider.OWNCLOUD -> Icons.Default.Storage
}

fun accountInfoOf(source: FileSource): CloudAccountInfo? = when (source) {
    is DropboxFileSource -> source.accountInfo()
    is GoogleDriveFileSource -> source.accountInfo()
    is OneDriveFileSource -> source.accountInfo()
    else -> null
}

@Composable
fun CloudScreen() {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val accounts by container.clouds.items.collectAsState()
    val settings by container.settings.flow.collectAsState(initial = Settings())
    var signingIn by remember { mutableStateOf<Pair<CloudProvider, String>?>(null) }
    var missingKey by remember { mutableStateOf<CloudProvider?>(null) }
    var ownCloud by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf<CloudAccount?>(null) }
    val quotas = remember { mutableStateMapOf<String, String>() }

    LaunchedEffect(accounts.map { it.id }) {
        accounts.forEach { a ->
            if (a.provider == CloudProvider.OWNCLOUD || quotas.containsKey(a.id)) return@forEach
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    val q = container.sources.get(a.sourceId)?.let(::accountInfoOf)?.quota ?: return@runCatching null
                    context.getString(R.string.cloud_quota, Format.size(q.used), Format.size(q.total))
                }.getOrNull()
            }
            if (text != null) quotas[a.id] = text
        }
    }

    fun signIn(provider: CloudProvider) {
        val cfg = container.sources.oauthConfig(provider)
        if (cfg == null) {
            missingKey = provider
            return
        }
        val pkce = OAuth.pkce()
        signingIn = provider to pkce.state
        scope.launch {
            try {
                val serverOk = withContext(Dispatchers.IO) { container.localServers.ensureOAuthServer() }
                if (!serverOk) {
                    app.pliko.util.MainToast.makeText(context, R.string.cloud_port_busy, android.widget.Toast.LENGTH_LONG).show()
                    return@launch
                }
                val future = container.localServers.loopbackHandler.awaitOAuth(pkce.state)
                runCatching {
                    CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, Uri.parse(OAuth.authorizationUrl(cfg, pkce)))
                }.onFailure {
                    app.pliko.util.MainToast.makeText(context, R.string.no_browser, android.widget.Toast.LENGTH_LONG).show()
                    container.localServers.loopbackHandler.cancelOAuth(pkce.state)
                    return@launch
                }
                val params = withContext(Dispatchers.IO) { runCatching { future.get(15, TimeUnit.MINUTES) }.getOrNull() } ?: return@launch
                val code = params["code"]
                if (code == null) {
                    app.pliko.util.MainToast.makeText(context, context.getString(R.string.cloud_signin_failed, params["error_description"] ?: params["error"] ?: ""), android.widget.Toast.LENGTH_LONG).show()
                    return@launch
                }
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val tokens = OAuth.exchangeCode(container.http, cfg, code, pkce)
                        val account = CloudAccount(UUID.randomUUID().toString(), provider, providerLabel(provider), tokens = tokens)
                        var latest = tokens
                        val src = CloudSources.create(account, cfg, container.http, context.cacheDir) { latest = it }
                        val info = runCatching { accountInfoOf(src) }.getOrNull()
                        val sameProvider = container.clouds.items.value.count { it.provider == provider }
                        val name = if (sameProvider == 0) providerLabel(provider) else providerLabel(provider) + " (" + (info?.email?.ifBlank { null } ?: (sameProvider + 1).toString()) + ")"
                        account.copy(name = name, email = info?.email.orEmpty(), tokens = latest)
                    }
                }
                result.fold(
                    { acc ->
                        container.clouds.save(acc)
                        app.pliko.util.MainToast.makeText(context, context.getString(R.string.cloud_added, acc.name), android.widget.Toast.LENGTH_SHORT).show()
                    },
                    { e -> app.pliko.util.MainToast.makeText(context, context.getString(R.string.cloud_signin_failed, e.message ?: ""), android.widget.Toast.LENGTH_LONG).show() },
                )
            } finally {
                signingIn = null
            }
        }
    }

    SubScreen(stringResource(R.string.cloud)) {
        if (accounts.isNotEmpty()) {
            SectionHeader(stringResource(R.string.cloud_accounts))
            CardGroup {
                accounts.forEachIndexed { i, a ->
                    var menu by remember { mutableStateOf(false) }
                    ListRow(
                        title = a.name,
                        subtitle = listOfNotNull(a.email.ifBlank { null } ?: a.serverUrl.ifBlank { null }, quotas[a.id]).joinToString(" · ").ifBlank { null },
                        onClick = { navigator.openLocation(Screen.Browser("/", a.name, sourceId = a.sourceId)) },
                        leading = { IconTile(providerIcon(a.provider), providerColor(a.provider)) },
                        trailing = {
                            Box {
                                PlikoIconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, null, tint = Pliko.colors.textSecondary) }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp), containerColor = app.pliko.ui.theme.Pliko.colors.card, modifier = Modifier.padding(horizontal = 6.dp)) {
                                    DropdownMenuItem(text = { Text(stringResource(R.string.cloud_remove)) }, onClick = { menu = false; confirmRemove = a })
                                }
                            }
                        },
                        showDivider = i < accounts.lastIndex,
                    )
                }
            }
        }
        SectionHeader(stringResource(R.string.add_cloud))
        CardGroup {
            val providers = listOf(CloudProvider.DROPBOX, CloudProvider.GOOGLE_DRIVE, CloudProvider.ONEDRIVE, CloudProvider.OWNCLOUD)
            providers.forEachIndexed { i, p ->
                // Reading [settings] keeps this fresh after returning from the keys screen.
                val configured = settings.let { p == CloudProvider.OWNCLOUD || container.sources.clientId(p).isNotBlank() }
                ListRow(
                    title = providerLabel(p),
                    subtitle = when {
                        signingIn?.first == p -> stringResource(R.string.cloud_waiting)
                        !configured -> stringResource(R.string.cloud_needs_key)
                        else -> null
                    },
                    onClick = {
                        if (signingIn != null) return@ListRow
                        if (p == CloudProvider.OWNCLOUD) ownCloud = true else signIn(p)
                    },
                    leading = { IconTile(providerIcon(p), providerColor(p)) },
                    trailing = if (signingIn?.first == p) ({ CircularProgressIndicator(color = Pliko.colors.accent, modifier = Modifier.padding(4.dp)) }) else null,
                    showDivider = i < providers.lastIndex,
                )
            }
        }
        signingIn?.let { (_, state) ->
            Spacer(Modifier.height(8.dp))
            HelpText(stringResource(R.string.cloud_waiting_help))
            TextButton(onClick = { container.localServers.loopbackHandler.cancelOAuth(state) }, modifier = Modifier.padding(horizontal = 16.dp)) {
                Text(stringResource(R.string.cancel), color = Pliko.colors.accent)
            }
        }
        Spacer(Modifier.height(12.dp))
        CardGroup {
            ListRow(
                title = stringResource(R.string.cloud_keys),
                subtitle = stringResource(R.string.cloud_keys_desc),
                onClick = { navigator.push(Screen.CloudKeys) },
            )
        }
        Spacer(Modifier.height(24.dp))
    }

    missingKey?.let { p ->
        app.pliko.ui.components.PlikoDialog(
            onDismissRequest = { missingKey = null },
            title = { Text(stringResource(R.string.cloud_key_missing_title, providerLabel(p))) },
            text = { Text(stringResource(R.string.cloud_key_missing_message)) },
            confirmButton = { app.pliko.ui.components.DialogButton(primary = true, onClick = { missingKey = null; navigator.push(Screen.CloudKeys) }) { Text(stringResource(R.string.cloud_keys)) } },
            dismissButton = { app.pliko.ui.components.DialogButton(onClick = { missingKey = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    confirmRemove?.let { a ->
        app.pliko.ui.components.PlikoDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text(stringResource(R.string.cloud_remove_title, a.name)) },
            text = { Text(stringResource(R.string.cloud_remove_message)) },
            confirmButton = {
                app.pliko.ui.components.DialogButton(primary = true, danger = true, onClick = {
                    container.clouds.remove(a.id)
                    container.sources.invalidate(a.sourceId)
                    confirmRemove = null
                }) { Text(stringResource(R.string.cloud_remove), color = Color(0xFFE5383B)) }
            },
            dismissButton = { app.pliko.ui.components.DialogButton(onClick = { confirmRemove = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    if (ownCloud) OwnCloudDialog(onDismiss = { ownCloud = false })
}

@Composable
private fun OwnCloudDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    app.pliko.ui.components.PlikoDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(providerLabel(CloudProvider.OWNCLOUD)) },
        text = {
            Column {
                FormField(url, { url = it }, stringResource(R.string.cloud_server_url), placeholder = "https://cloud.example.com")
                FormField(user, { user = it }, stringResource(R.string.server_user))
                PasswordField(password, { password = it }, stringResource(R.string.password), modifier = Modifier.padding(horizontal = 16.dp, vertical = 5.dp), container = Pliko.colors.card)
                HelpText(stringResource(R.string.cloud_owncloud_help))
                error?.let { Text(it, color = Color(0xFFE5383B), modifier = Modifier.padding(horizontal = 20.dp)) }
            }
        },
        confirmButton = {
            app.pliko.ui.components.DialogButton(primary = true, enabled = !busy && url.isNotBlank() && user.isNotBlank(), onClick = {
                busy = true
                error = null
                scope.launch {
                    val account = CloudAccount(
                        UUID.randomUUID().toString(), CloudProvider.OWNCLOUD,
                        name = Uri.parse(CloudSources.ownCloudDavUrl(url, user)).host ?: "ownCloud",
                        email = user.trim(), serverUrl = url.trim(), username = user.trim(), password = password,
                    )
                    val res = withContext(Dispatchers.IO) {
                        runCatching {
                            val src = CloudSources.create(account, null, container.http, context.cacheDir) {}
                            try { src.list("/") } finally { runCatching { src.close() } }
                        }
                    }
                    busy = false
                    res.fold(
                        { container.clouds.save(account); onDismiss() },
                        { e -> error = context.getString(R.string.server_test_failed, e.message ?: e.javaClass.simpleName) },
                    )
                }
            }) { Text(stringResource(if (busy) R.string.server_testing else R.string.cloud_connect)) }
        },
        dismissButton = { app.pliko.ui.components.DialogButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun CloudKeysScreen() {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val s = remember { container.settings.current }
    var dropbox by remember { mutableStateOf(s.dropboxKey) }
    var googleId by remember { mutableStateOf(s.googleClientId) }
    var googleSecret by remember { mutableStateOf(s.googleClientSecret) }
    var oneDrive by remember { mutableStateOf(s.oneDriveClientId) }

    SubScreen(stringResource(R.string.cloud_keys)) {
        HelpText(stringResource(R.string.cloud_keys_help, OAuth.REDIRECT_URI))
        SectionHeader("Dropbox")
        FormField(dropbox, { dropbox = it.trim() }, stringResource(R.string.cloud_app_key), placeholder = stringResource(R.string.cloud_builtin_hint))
        SectionHeader("Google Drive")
        FormField(googleId, { googleId = it.trim() }, stringResource(R.string.cloud_client_id), placeholder = stringResource(R.string.cloud_builtin_hint))
        FormField(googleSecret, { googleSecret = it.trim() }, stringResource(R.string.cloud_client_secret))
        SectionHeader("OneDrive")
        FormField(oneDrive, { oneDrive = it.trim() }, stringResource(R.string.cloud_client_id), placeholder = stringResource(R.string.cloud_builtin_hint))
        Spacer(Modifier.height(12.dp))
        PrimaryButton(stringResource(R.string.save), {
            scope.launch {
                container.settings.setCloudKeys(dropbox, googleId, googleSecret, oneDrive)
                container.settings.current = container.settings.current.copy(
                    dropboxKey = dropbox, googleClientId = googleId, googleClientSecret = googleSecret, oneDriveClientId = oneDrive,
                )
                container.clouds.items.value.forEach { container.sources.invalidate(it.sourceId) }
                navigator.pop()
            }
        })
        Spacer(Modifier.height(24.dp))
    }
}
