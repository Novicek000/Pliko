package app.pliko.ui.update

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.pliko.PlikoApplication
import app.pliko.R
import app.pliko.data.GithubRelease
import app.pliko.util.FileIntents
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
fun UpdateDialog(release: GithubRelease, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf<Int?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }

    fun start() {
        val apk = release.apk ?: run {
            app.pliko.util.MainToast.makeText(context, R.string.update_no_apk, android.widget.Toast.LENGTH_LONG).show(); return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            app.pliko.util.MainToast.makeText(context, R.string.update_allow_install, android.widget.Toast.LENGTH_LONG).show()
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        }
        progress = 0
        job = scope.launch {
            try {
                val file = container.updates.download(apk) { progress = it }
                FileIntents.installApk(context, file)
                onDismiss()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                app.pliko.util.MainToast.makeText(context, context.getString(R.string.op_failed, e.message ?: ""), android.widget.Toast.LENGTH_LONG).show()
                progress = null
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (progress == null) onDismiss() },
        title = { Text(stringResource(R.string.update_available, release.tag.removePrefix("v"))) },
        text = {
            Column {
                val notes = release.body.orEmpty().trim()
                if (notes.isNotEmpty()) {
                    Text(notes, modifier = Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()))
                }
                progress?.let {
                    Spacer(Modifier.height(16.dp))
                    Text(stringResource(R.string.update_downloading, it))
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(progress = { it / 100f }, modifier = Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            if (progress == null) TextButton(onClick = { start() }) { Text(stringResource(R.string.update_download)) }
        },
        dismissButton = {
            TextButton(onClick = { job?.cancel(); onDismiss() }) {
                Text(stringResource(if (progress == null) R.string.update_later else R.string.cancel))
            }
        },
    )
}
