package app.pliko.ui.tv

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.pliko.R
import app.pliko.ui.components.DialogButton
import app.pliko.ui.components.PlikoDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Until 2.5.5 the TV had its own app (app.pliko.tv). The 2.6 update of that app installs this one next to
 * it, so once, here, Pliko offers to uninstall the old one.
 */
object OldTvApp {
    const val PACKAGE = "app.pliko.tv"
    private const val PREFS = "tv"
    private const val ASKED = "old_tv_app_asked"

    fun installed(context: Context): Boolean =
        runCatching { context.packageManager.getPackageInfo(PACKAGE, 0); true }.getOrDefault(false)

    fun asked(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ASKED, false)

    fun markAsked(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(ASKED, true).apply()

    fun uninstall(context: Context) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:$PACKAGE")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

@Composable
fun OldTvAppPrompt() {
    val context = LocalContext.current
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        show = withContext(Dispatchers.IO) { !OldTvApp.asked(context) && OldTvApp.installed(context) }
    }
    if (!show) return
    val close = { OldTvApp.markAsked(context); show = false }
    PlikoDialog(
        onDismissRequest = close,
        modifier = Modifier.testTag("old_tv_app"),
        title = { Text(stringResource(R.string.old_tv_app_title)) },
        text = { Text(stringResource(R.string.old_tv_app_text)) },
        dismissButton = { DialogButton(onClick = close) { Text(stringResource(R.string.old_tv_app_later)) } },
        confirmButton = {
            DialogButton(primary = true, onClick = { close(); OldTvApp.uninstall(context) }) {
                Text(stringResource(R.string.old_tv_app_uninstall))
            }
        },
    )
}
