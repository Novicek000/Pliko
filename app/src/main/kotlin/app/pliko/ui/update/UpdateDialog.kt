package app.pliko.ui.update

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.pliko.BuildConfig
import app.pliko.PlikoApplication
import app.pliko.R
import app.pliko.core.update.Changelog
import app.pliko.data.UpdateResult
import app.pliko.ui.intro.AnimatedLogo
import app.pliko.ui.intro.NoteBlock
import app.pliko.ui.theme.Pliko
import app.pliko.util.FileIntents
import app.pliko.util.Format
import app.pliko.util.MainToast
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private sealed interface UpdateRow {
    data class Header(val version: String) : UpdateRow
    data class Item(val block: Changelog.Block) : UpdateRow
}

/**
 * Full-screen "update available" screen in the style of "What's new": animated logo,
 * version chip (current → new), the release notes of every newer version, and a download button
 * that turns into a progress bar.
 */
@Composable
fun UpdateDialog(update: UpdateResult.Available, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val colors = Pliko.colors
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf<Float?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    val release = update.release
    val newVersion = release.tag.removePrefix("v")
    val currentVersion = BuildConfig.VERSION_NAME.substringBefore('-')

    fun cancelOrClose() {
        job?.cancel(); job = null
        if (progress != null) progress = null else onDismiss()
    }

    fun start() {
        val apk = release.apk ?: run {
            MainToast.makeText(context, R.string.update_no_apk, android.widget.Toast.LENGTH_LONG).show(); return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            MainToast.makeText(context, R.string.update_allow_install, android.widget.Toast.LENGTH_LONG).show()
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        }
        progress = 0f
        job = scope.launch {
            try {
                val file = container.updates.download(apk) { progress = it }
                FileIntents.installApk(context, file)
                onDismiss()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                MainToast.makeText(context, context.getString(R.string.op_failed, e.message ?: ""), android.widget.Toast.LENGTH_LONG).show()
                progress = null
            }
        }
    }

    val rows = remember(update) {
        update.notes.flatMap { r ->
            val blocks = Changelog.parse(r.body.orEmpty())
            val header = if (update.notes.size > 1) listOf(UpdateRow.Header(r.tag.removePrefix("v"))) else emptyList()
            header + blocks.map { UpdateRow.Item(it) }
        }
    }
    val logo = remember { Animatable(0f) }
    LaunchedEffect(Unit) { logo.animateTo(1f, tween(900, easing = LinearEasing)) }

    Dialog(
        onDismissRequest = { cancelOrClose() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        BackHandler { cancelOrClose() }
        Box(Modifier.fillMaxSize().background(colors.background), contentAlignment = Alignment.TopCenter) {
        // The glow spans the whole screen width, also on tablets in landscape; only the content is narrowed.
        Box(
            Modifier.fillMaxWidth().height(380.dp)
                .background(Brush.verticalGradient(listOf(colors.accent.copy(alpha = 0.22f), colors.background))),
        )
        Column(Modifier.widthIn(max = 680.dp).fillMaxSize().testTag("update_screen")) {
            Box(
                Modifier.fillMaxWidth()
                    .statusBarsPadding().padding(top = 28.dp, bottom = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box {
                        AnimatedLogo(logo.value, Modifier.size(96.dp))
                        Box(
                            Modifier.align(Alignment.BottomEnd).graphicsLayer { val t = logo.value; scaleX = t; scaleY = t }
                                .size(32.dp).clip(CircleShape).background(colors.accent),
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.Download, null, tint = colors.onAccent, modifier = Modifier.size(20.dp)) }
                    }
                    Spacer(Modifier.height(14.dp))
                    val t = ((logo.value - 0.4f) / 0.6f).coerceIn(0f, 1f)
                    Text(
                        stringResource(R.string.update_title),
                        color = colors.text, fontSize = 28.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.graphicsLayer { alpha = t; translationY = 20.dp.toPx() * (1 - t) },
                    )
                    Row(
                        Modifier.padding(top = 6.dp).clip(CircleShape).background(colors.accent.copy(alpha = 0.12f))
                            .padding(horizontal = 14.dp, vertical = 5.dp).graphicsLayer { alpha = t },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(currentVersion, color = colors.textSecondary, fontSize = 15.sp)
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForward, null, tint = colors.accent,
                            modifier = Modifier.padding(horizontal = 6.dp).size(16.dp),
                        )
                        Text(newVersion, color = colors.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                    release.apk?.size?.takeIf { it > 0 }?.let { size ->
                        Text(
                            stringResource(R.string.update_size, Format.size(size)),
                            color = colors.textSecondary, fontSize = 13.sp,
                            modifier = Modifier.padding(top = 6.dp).graphicsLayer { alpha = t },
                        )
                    }
                }
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 22.dp)) {
                if (rows.isEmpty()) item {
                    Text(stringResource(R.string.update_no_notes), color = colors.textSecondary, fontSize = 15.sp, modifier = Modifier.padding(vertical = 12.dp))
                }
                items(rows.size) { index ->
                    val anim = remember { Animatable(0f) }
                    LaunchedEffect(Unit) {
                        delay(250L + 55L * index.coerceAtMost(12))
                        anim.animateTo(1f, tween(380, easing = FastOutSlowInEasing))
                    }
                    Box(Modifier.graphicsLayer { alpha = anim.value; translationY = 28.dp.toPx() * (1 - anim.value) }) {
                        when (val r = rows[index]) {
                            is UpdateRow.Header -> Text(
                                stringResource(R.string.whats_new_version, r.version), color = colors.textSecondary, fontSize = 13.sp,
                                modifier = Modifier.padding(top = 18.dp, bottom = 4.dp),
                            )
                            is UpdateRow.Item -> NoteBlock(r.block)
                        }
                    }
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 22.dp, vertical = 10.dp)) {
                // Keyed on "downloading or not" only, so the percentage changing doesn't cross-fade (blink) the whole row.
                AnimatedContent(progress != null, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "update") { downloading ->
                    if (!downloading) {
                        Button(
                            onClick = { start() },
                            colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                        ) { Text(stringResource(R.string.update_download), fontSize = 16.sp) }
                    } else {
                        val p = progress ?: 1f
                        val left = rememberRemainingMs(p)
                        // Shown as is (no animation): an animated Int restarted by every update stayed stuck at a low number.
                        val shownPct = (p * 100).toInt().coerceIn(0, 100)
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp))
                                .background(colors.card).padding(horizontal = 18.dp, vertical = 10.dp)
                                .testTag("update_progress"),
                        ) {
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(stringResource(R.string.update_downloading_label), color = colors.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                                Text(
                                    "$shownPct%", color = colors.accent, fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                                    style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                                )
                            }
                            CometProgress(p, colors.accent, colors.accent.copy(alpha = 0.14f), Modifier.fillMaxWidth().height(26.dp))
                            app.pliko.ui.browser.RemainingText(left)
                        }
                    }
                }
                TextButton(onClick = { cancelOrClose() }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    Text(stringResource(if (progress == null) R.string.update_later else R.string.cancel), color = colors.textSecondary, fontSize = 15.sp)
                }
            }
        }
        }
    }
}
