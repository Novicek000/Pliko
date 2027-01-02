package app.pliko.ui.vault

import androidx.compose.foundation.layout.PaddingValues
import app.pliko.ui.components.barBackground
import app.pliko.ui.components.GlassScaffold
import app.pliko.ui.components.PlikoMenu
import app.pliko.ui.tv.focusFirstOnTv
import app.pliko.ui.tv.plikoClickable
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import app.pliko.ui.components.PlikoIconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import app.pliko.PlikoApplication
import app.pliko.R
import app.pliko.core.fs.FileKind
import app.pliko.core.fs.FileTypes
import app.pliko.core.vault.VaultItem
import app.pliko.ui.LocalNavigator
import app.pliko.ui.browser.PasswordField
import app.pliko.ui.browser.TopRow
import app.pliko.ui.components.ChipTabs
import app.pliko.ui.components.EmptyState
import app.pliko.ui.components.FormField
import app.pliko.ui.components.HelpText
import app.pliko.ui.components.KindTile
import app.pliko.ui.components.PrimaryButton
import app.pliko.ui.components.SecondaryButton
import app.pliko.ui.theme.CategoryColors
import app.pliko.ui.theme.Pliko
import app.pliko.util.FileIntents
import app.pliko.util.Format
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val Red = Color(0xFFE5383B)

private enum class VaultTab(val label: Int) { ALL(R.string.vault_all), PHOTOS(R.string.cat_photos), VIDEOS(R.string.cat_videos), AUDIO(R.string.cat_audio), DOCS(R.string.cat_documents), OTHER(R.string.vault_other) }

private fun tabOf(item: VaultItem): VaultTab = when (FileTypes.kindOfExtension(item.name.substringAfterLast('.', ""))) {
    FileKind.IMAGE -> VaultTab.PHOTOS
    FileKind.VIDEO -> VaultTab.VIDEOS
    FileKind.AUDIO -> VaultTab.AUDIO
    FileKind.DOCUMENT, FileKind.TEXT -> VaultTab.DOCS
    else -> VaultTab.OTHER
}

private fun openCacheDir(context: android.content.Context) = File(context.cacheDir, "vault-open")

@Composable
fun VaultScreen() {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val vault = container.vault
    val unlocked by vault.unlocked.collectAsState()
    var setUp by remember { mutableStateOf(vault.isSetUp) }

    DisposableEffect(Unit) {
        onDispose {
            // Leaving the vault locks it again and removes decrypted copies.
            vault.lock()
            openCacheDir(context).deleteRecursively()
        }
    }
    when {
        !setUp -> VaultSetup(onDone = { setUp = true })
        !unlocked -> VaultUnlock()
        else -> VaultContent()
    }
}

@Composable
private fun VaultFrame(title: String, actions: @Composable () -> Unit = {}, content: @Composable (PaddingValues) -> Unit) {
    val navigator = LocalNavigator.current
    GlassScaffold(top = { TopRow(Icons.AutoMirrored.Filled.ArrowBack, { navigator.pop() }, title, actions = actions) }) { insets -> content(insets) }
}

@Composable
private fun LockHeader(text: String) {
    Column(Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(72.dp)) { app.pliko.ui.components.IconTile(Icons.Default.Lock, CategoryColors.safe, size = 72.dp, iconSize = 40.dp) }
        Spacer(Modifier.height(16.dp))
        Text(text, color = Pliko.colors.text, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 32.dp))
    }
}

@Composable
private fun VaultSetup(onDone: () -> Unit) {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val scope = rememberCoroutineScope()
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    var hint by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val tooShort = pw.isNotEmpty() && pw.length < 4
    val mismatch = pw2.isNotEmpty() && pw != pw2
    VaultFrame(stringResource(R.string.private_safe)) { insets ->
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(insets).focusFirstOnTv()) {
            LockHeader(stringResource(R.string.vault_setup_intro))
            PasswordField(pw, { pw = it }, stringResource(R.string.vault_password), isError = tooShort, supporting = if (tooShort) stringResource(R.string.vault_password_short) else null, modifier = Modifier.padding(horizontal = 16.dp, vertical = 5.dp), container = Pliko.colors.card)
            PasswordField(pw2, { pw2 = it }, stringResource(R.string.vault_password_repeat), isError = mismatch, supporting = if (mismatch) stringResource(R.string.vault_password_mismatch) else null, modifier = Modifier.padding(horizontal = 16.dp, vertical = 5.dp), container = Pliko.colors.card)
            FormField(hint, { hint = it }, stringResource(R.string.vault_hint))
            HelpText(stringResource(R.string.vault_setup_warning))
            PrimaryButton(stringResource(if (busy) R.string.vault_creating else R.string.vault_create), enabled = !busy && pw.length >= 4 && pw == pw2, onClick = {
                busy = true
                scope.launch {
                    withContext(Dispatchers.Default) { container.vault.setUp(pw, hint.trim()) }
                    busy = false
                    onDone()
                }
            })
        }
    }
}

private fun biometricPrompt(activity: FragmentActivity, title: String, cancel: String, cipher: javax.crypto.Cipher, onOk: (javax.crypto.Cipher) -> Unit) {
    val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
            result.cryptoObject?.cipher?.let(onOk)
        }
    })
    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle(title)
        .setNegativeButtonText(cancel)
        .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        .build()
    prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
}

@Composable
private fun VaultUnlock() {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val vault = container.vault
    val scope = rememberCoroutineScope()
    var pw by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val title = stringResource(R.string.private_safe)
    val cancel = stringResource(R.string.cancel)
    val bio = vault.biometricKeyStored()

    fun tryBiometric() {
        val activity = context as? FragmentActivity ?: return
        val cipher = vault.decryptCipher() ?: return
        biometricPrompt(activity, title, cancel, cipher) { c ->
            if (!vault.unlockWithBiometric(c)) app.pliko.util.MainToast.makeText(context, R.string.vault_bio_failed, android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    LaunchedEffect(Unit) { if (bio) tryBiometric() }

    VaultFrame(title) { insets ->
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(insets).focusFirstOnTv()) {
            LockHeader(stringResource(R.string.vault_enter_password))
            Box(Modifier.padding(horizontal = 16.dp, vertical = 5.dp)) {
                PasswordField(
                    pw, { pw = it; wrong = false }, stringResource(R.string.vault_password),
                    container = Pliko.colors.card,
                    isError = wrong,
                    supporting = if (wrong) stringResource(R.string.vault_wrong_password) + vault.vault.hint.let { if (it.isBlank()) "" else " " + context.getString(R.string.vault_hint_is, it) } else null,
                )
            }
            PrimaryButton(stringResource(R.string.vault_unlock), enabled = pw.isNotEmpty() && !busy, onClick = {
                busy = true
                scope.launch {
                    // Key derivation off the main thread, state update on it (Compose state must not change mid-frame from a worker).
                    val ok = withContext(Dispatchers.Default) { vault.vault.unlock(pw.toCharArray()) }
                    vault.refresh()
                    busy = false
                    if (!ok) wrong = true
                }
            })
            if (bio) {
                SecondaryButton(stringResource(R.string.vault_use_fingerprint), { tryBiometric() })
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VaultContent() {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val vault = container.vault
    val scope = rememberCoroutineScope()
    val navigator = LocalNavigator.current
    val items by vault.items.collectAsState()
    var tab by remember { mutableStateOf(VaultTab.ALL) }
    val selected = remember { mutableStateListOf<String>() }
    var menu by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmDestroy by remember { mutableStateOf(false) }
    var changePassword by remember { mutableStateOf(false) }
    val selecting = selected.isNotEmpty()
    val shown = items.filter { tab == VaultTab.ALL || tabOf(it) == tab }.sortedByDescending { it.addedAt }
    val selection = items.filter { it.id in selected }
    BackHandler(enabled = selecting) { selected.clear() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            var failed = 0
            withContext(Dispatchers.IO) {
                uris.forEach { uri ->
                    runCatching {
                        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                            if (c.moveToFirst()) c.getString(0) else null
                        } ?: uri.lastPathSegment ?: "plik"
                        progress = name
                        context.contentResolver.openInputStream(uri)!!.use { input ->
                            vault.vault.add(name, "", System.currentTimeMillis(), input)
                        }
                    }.onFailure { failed++ }
                }
            }
            progress = null
            vault.refresh()
            app.pliko.util.MainToast.makeText(context, if (failed == 0) context.getString(R.string.vault_added_copies) else context.getString(R.string.op_failed, failed.toString()), android.widget.Toast.LENGTH_LONG).show()
        }
    }

    fun open(item: VaultItem) {
        scope.launch {
            progress = item.name
            val file = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(openCacheDir(context), item.id).also { it.mkdirs() }
                    val out = File(dir, item.name)
                    if (!out.exists() || out.length() != item.size) {
                        vault.vault.open(item).use { input -> out.outputStream().use { input.copyTo(it) } }
                    }
                    out
                }.getOrNull()
            }
            progress = null
            if (file != null) {
                if (!app.pliko.media.MediaOpener.openFile(context, file, item.name)) FileIntents.openFile(context, file, item.name)
            } else app.pliko.util.MainToast.makeText(context, R.string.vault_open_failed, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun moveOut(targets: List<VaultItem>) {
        scope.launch {
            var failed = 0
            withContext(Dispatchers.IO) {
                targets.forEach { item ->
                    runCatching {
                        progress = item.name
                        val wanted = item.originalPath.takeIf { it.isNotBlank() }?.let(::File)
                        val dir = wanted?.parentFile?.takeIf { it.isDirectory || it.mkdirs() }
                            ?: File(container.storage.downloadsPath()).also { it.mkdirs() }
                        var target = File(dir, item.name)
                        var n = 1
                        while (target.exists()) {
                            val base = item.name.substringBeforeLast('.', item.name)
                            val ext = if (item.name.contains('.')) "." + item.name.substringAfterLast('.') else ""
                            target = File(dir, "$base ($n)$ext")
                            n++
                        }
                        vault.vault.open(item).use { input -> target.outputStream().use { input.copyTo(it) } }
                        if (target.length() != item.size) error("size")
                        target.setLastModified(item.lastModified)
                        vault.vault.remove(item)
                        android.media.MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), null, null)
                    }.onFailure { failed++ }
                }
            }
            progress = null
            selected.clear()
            vault.refresh()
            app.pliko.util.MainToast.makeText(context, if (failed == 0) context.getString(R.string.vault_moved_out) else context.getString(R.string.op_failed, failed.toString()), android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    GlassScaffold(
        top = {
        if (selecting) {
            TopRow(Icons.Default.Close, { selected.clear() }, stringResource(R.string.selected_count, selected.size)) {
                TextButton(onClick = { val all = shown.map { it.id }; if (selected.containsAll(all)) selected.clear() else { selected.clear(); selected.addAll(all) } }) {
                    Text(stringResource(R.string.select_all), color = Pliko.colors.accent)
                }
            }
        } else {
            TopRow(Icons.AutoMirrored.Filled.ArrowBack, { navigator.pop() }, stringResource(R.string.private_safe)) {
                PlikoIconButton(onClick = { picker.launch("*/*") }) { Icon(Icons.Default.Add, stringResource(R.string.vault_add), tint = Pliko.colors.text) }
                PlikoIconButton(onClick = { vault.lock(); openCacheDir(context).deleteRecursively() }) { Icon(Icons.Default.Lock, stringResource(R.string.vault_lock), tint = Pliko.colors.text) }
                Box {
                    PlikoIconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, null, tint = Pliko.colors.text) }
                    PlikoMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        val bioOn = vault.biometricKeyStored()
                        val canBio = BiometricManager.from(context).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
                        if (bioOn) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.vault_fingerprint_off)) }, onClick = { menu = false; vault.disableBiometric() })
                        } else if (canBio) {
                            val title = stringResource(R.string.vault_fingerprint_on)
                            val cancel = stringResource(R.string.cancel)
                            DropdownMenuItem(
                                text = { Text(title) },
                                leadingIcon = { Icon(Icons.Default.Fingerprint, null) },
                                onClick = {
                                    menu = false
                                    val activity = context as? FragmentActivity
                                    val cipher = vault.encryptCipher()
                                    if (activity != null && cipher != null) {
                                        biometricPrompt(activity, title, cancel, cipher) { c ->
                                            vault.enableBiometric(c)
                                            app.pliko.util.MainToast.makeText(context, R.string.vault_fingerprint_enabled, android.widget.Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                            )
                        }
                        DropdownMenuItem(text = { Text(stringResource(R.string.vault_change_password)) }, onClick = { menu = false; changePassword = true })
                        DropdownMenuItem(text = { Text(stringResource(R.string.vault_destroy), color = Red) }, onClick = { menu = false; confirmDestroy = true })
                    }
                }
            }
        }
        ChipTabs(VaultTab.entries.map { it to stringResource(it.label) }, tab, { tab = it })
        progress?.let {
            app.pliko.ui.update.PlikoProgress(null, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp).height(14.dp))
            Text(it, color = Pliko.colors.textSecondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 20.dp), maxLines = 1)
        }
        },
        bottom = if (!selecting) null else ({
            Row(
                Modifier.fillMaxWidth().barBackground(Pliko.colors.card).navigationBarsPadding().padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                VaultAction(Icons.Default.LockOpen, stringResource(R.string.vault_move_out), progress == null) { moveOut(selection) }
                VaultAction(Icons.Default.Delete, stringResource(R.string.delete), progress == null, Red) { confirmDelete = true }
            }
        }),
        topEstimate = 128.dp,
    ) { insets ->
        if (shown.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(insets)) {
                EmptyState(stringResource(R.string.vault_empty))
                HelpText(stringResource(R.string.vault_empty_help))
            }
        } else {
            LazyColumn(Modifier.fillMaxSize().focusFirstOnTv(), contentPadding = insets) {
                items(shown, key = { it.id }) { item ->
                    val isSel = item.id in selected
                    Row(
                        Modifier.fillMaxWidth()
                            .background(if (isSel) Pliko.colors.selection else Color.Transparent)
                            .plikoClickable(
                                onClick = { if (selecting) { if (isSel) selected.remove(item.id) else selected.add(item.id) } else open(item) },
                                onLongClick = { if (!isSel) selected.add(item.id) },
                            )
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val ext = item.name.substringAfterLast('.', "")
                        KindTile(FileTypes.kindOfExtension(ext), 44.dp, extension = ext)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(item.name, color = Pliko.colors.text, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(Format.size(item.size) + " · " + Format.dateTime(item.addedAt), color = Pliko.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
                        }
                        if (selecting) {
                            Icon(if (isSel) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked, null, tint = if (isSel) Pliko.colors.accent else Pliko.colors.textSecondary)
                        }
                    }
                }
            }
        }
    }

    if (confirmDelete) {
        app.pliko.ui.components.PlikoDialog(
            onDismissRequest = { confirmDelete = false },
            text = { Text(stringResource(R.string.vault_delete_confirm, selection.size)) },
            confirmButton = {
                app.pliko.ui.components.DialogButton(primary = true, danger = true, onClick = {
                    confirmDelete = false
                    selection.forEach { runCatching { vault.vault.remove(it) } }
                    selected.clear()
                    vault.refresh()
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { app.pliko.ui.components.DialogButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (confirmDestroy) {
        app.pliko.ui.components.PlikoDialog(
            onDismissRequest = { confirmDestroy = false },
            title = { Text(stringResource(R.string.vault_destroy)) },
            text = { Text(stringResource(R.string.vault_destroy_message)) },
            confirmButton = {
                app.pliko.ui.components.DialogButton(primary = true, danger = true, onClick = {
                    confirmDestroy = false
                    vault.destroy()
                    openCacheDir(context).deleteRecursively()
                    navigator.pop()
                }) { Text(stringResource(R.string.vault_destroy)) }
            },
            dismissButton = { app.pliko.ui.components.DialogButton(onClick = { confirmDestroy = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (changePassword) ChangePasswordDialog { changePassword = false }
}

@Composable
private fun ChangePasswordDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val scope = rememberCoroutineScope()
    var old by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    app.pliko.ui.components.PlikoDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.vault_change_password)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PasswordField(old, { old = it; error = false }, stringResource(R.string.vault_old_password), isError = error, supporting = if (error) stringResource(R.string.vault_wrong_password) else null)
                PasswordField(new, { new = it }, stringResource(R.string.vault_new_password), supporting = if (new.isNotEmpty() && new.length < 4) stringResource(R.string.vault_password_short) else null)
            }
        },
        confirmButton = {
            app.pliko.ui.components.DialogButton(primary = true, enabled = old.isNotEmpty() && new.length >= 4, onClick = {
                scope.launch {
                    val ok = withContext(Dispatchers.Default) { container.vault.vault.changePassword(old.toCharArray(), new.toCharArray()) }
                    if (ok) {
                        app.pliko.util.MainToast.makeText(context, R.string.vault_password_changed, android.widget.Toast.LENGTH_SHORT).show()
                        onDismiss()
                    } else error = true
                }
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { app.pliko.ui.components.DialogButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun VaultAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean, tint: Color = Pliko.colors.text, onClick: () -> Unit) {
    Column(Modifier.clickable(enabled = enabled, onClick = onClick).padding(horizontal = 24.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = if (enabled) tint else Pliko.colors.textSecondary)
        Text(label, color = if (enabled) tint else Pliko.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
    }
}
