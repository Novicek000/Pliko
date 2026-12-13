package app.pliko.ui.permission

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pliko.PlikoApplication
import app.pliko.R
import app.pliko.root.RootShell
import app.pliko.ui.components.DialogButton
import app.pliko.ui.components.PlikoDialog
import app.pliko.ui.theme.Pliko
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "All files access" (Android 11+). Many Android TV / Google TV devices have no settings screen for it, so
 * there Pliko offers to grant it with Shizuku or root, or shows the ADB command to run from a computer.
 */
object StorageAccess {
    /** The settings screen for this app's "All files access", or null when the device has none (most TVs). */
    fun settingsIntent(context: Context): Intent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val pm = context.packageManager
        return listOf(
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}")),
            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
        ).firstOrNull { it.resolveActivity(pm) != null }
    }

    fun adbCommand(context: Context) = "adb shell appops set ${context.packageName} MANAGE_EXTERNAL_STORAGE allow"

    private fun command(context: Context) = "appops set ${context.packageName} MANAGE_EXTERNAL_STORAGE allow"

    /** Grants the access through Shizuku (runs as shell) or root. True when it worked. */
    suspend fun grantPrivileged(context: Context): Boolean = withContext(Dispatchers.IO) {
        val container = (context.applicationContext as PlikoApplication).container
        runCatching {
            if (container.shizuku.ready()) container.shizuku.service()?.exec(command(context))
        }
        if (!hasStorageAccess(context)) runCatching { if (RootShell.available()) RootShell.run(command(context)) }
        hasStorageAccess(context)
    }
}

/**
 * Returns the action for an "Allow" button: opens the system screen, or on a TV without one shows a dialog
 * with Shizuku / root / ADB.
 */
@Composable
fun rememberStorageAccessRequest(onGranted: () -> Unit = {}): () -> Unit {
    val context = LocalContext.current
    var dialog by remember { mutableStateOf(false) }
    if (dialog) TvStorageAccessDialog(onDismiss = { dialog = false }, onGranted = { dialog = false; onGranted() })
    return remember(context) {
        {
            val intent = StorageAccess.settingsIntent(context)
            if (intent != null && runCatching { context.startActivity(intent) }.isSuccess) Unit else dialog = true
        }
    }
}

@Composable
private fun TvStorageAccessDialog(onDismiss: () -> Unit, onGranted: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    PlikoDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("tv_access_dialog"),
        stacked = true,
        title = { Text(stringResource(R.string.tv_access_title)) },
        text = {
            Column {
                Text(stringResource(R.string.tv_access_text))
                Spacer(Modifier.height(12.dp))
                SelectionContainer {
                    Text(StorageAccess.adbCommand(context), fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = Pliko.colors.text)
                }
                if (failed) {
                    Spacer(Modifier.height(10.dp))
                    Text(stringResource(R.string.tv_access_failed), color = Pliko.colors.textSecondary, fontSize = 14.sp)
                }
            }
        },
        confirmButton = {
            Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                DialogButton(
                    onClick = {
                        busy = true
                        scope.launch {
                            val ok = StorageAccess.grantPrivileged(context)
                            busy = false
                            if (ok) onGranted() else failed = true
                        }
                    },
                    enabled = !busy,
                    primary = true,
                    modifier = Modifier.fillMaxWidth().testTag("tv_access_grant"),
                ) { Text(stringResource(R.string.tv_access_grant)) }
                DialogButton(
                    onClick = { if (hasStorageAccess(context)) onGranted() else failed = true },
                    modifier = Modifier.fillMaxWidth().testTag("tv_access_check"),
                ) { Text(stringResource(R.string.tv_access_check)) }
            }
        },
        dismissButton = {
            DialogButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.cancel)) }
        },
    )
}
