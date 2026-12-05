package app.pliko.ui.intro

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Notifications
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.pliko.R
import app.pliko.ui.components.Adaptive
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.widthIn
import app.pliko.ui.permission.hasStorageAccess
import app.pliko.ui.theme.Pliko

fun hasNotificationAccess(context: Context): Boolean =
    Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

private enum class Step { FILES, NOTIFICATIONS }

/** First setup: asks for file access, then for notifications. Steps already granted are skipped. */
@Composable
fun OnboardingScreen(demo: Boolean = false, onDone: () -> Unit) {
    val context = LocalContext.current
    // demo: every step is shown and its button only moves on (UI tests, screenshots).
    var files by remember { mutableStateOf(!demo && hasStorageAccess(context)) }
    var notifications by remember { mutableStateOf(!demo && hasNotificationAccess(context)) }
    var notificationsAsked by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (!demo) {
            files = hasStorageAccess(context)
            notifications = hasNotificationAccess(context)
        }
    }
    val steps = remember { listOf(Step.FILES, Step.NOTIFICATIONS) }
    val step = when {
        !files -> Step.FILES
        !notifications && !notificationsAsked -> Step.NOTIFICATIONS
        else -> null
    }
    LaunchedEffect(step) { if (step == null) onDone() }
    if (step == null) {
        Box(Modifier.fillMaxSize().background(Pliko.colors.background))
        return
    }

    val legacy = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        files = hasStorageAccess(context)
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notifications = hasNotificationAccess(context)
        notificationsAsked = true
    }

    Column(
        Modifier.fillMaxSize().background(Pliko.colors.background).statusBarsPadding().navigationBarsPadding().padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(24.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            AnimatedLogo(1f, Modifier.size(36.dp))
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.app_name), color = Pliko.colors.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        }
        AnimatedContent(
            targetState = step,
            transitionSpec = {
                (slideInHorizontally(tween(320)) { it / 3 } + fadeIn(tween(320))) togetherWith
                    (slideOutHorizontally(tween(260)) { -it / 3 } + fadeOut(tween(200)))
            },
            label = "onboarding",
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) { s ->
            when (s) {
                Step.FILES -> StepPage(
                    icon = Icons.Default.Folder,
                    title = stringResource(R.string.onboarding_files_title),
                    text = stringResource(R.string.onboarding_files_text),
                    button = stringResource(R.string.onboarding_allow),
                    onButton = {
                        if (demo) {
                            files = true
                        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))
                            runCatching { context.startActivity(intent) }.onFailure {
                                runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                            }
                        } else {
                            legacy.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
                        }
                    },
                    skip = null,
                )
                Step.NOTIFICATIONS -> StepPage(
                    icon = Icons.Default.Notifications,
                    title = stringResource(R.string.onboarding_notifications_title),
                    text = stringResource(R.string.onboarding_notifications_text),
                    button = stringResource(R.string.onboarding_allow),
                    onButton = {
                        if (demo) notificationsAsked = true
                        else if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) else notificationsAsked = true
                    },
                    skip = { notificationsAsked = true },
                )
            }
        }
        // Progress dots.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 24.dp)) {
            steps.forEach { s ->
                val active = s == step
                val w by animateDpAsState(if (active) 22.dp else 8.dp, label = "dot")
                Box(Modifier.height(8.dp).width(w).clip(CircleShape).background(if (active) Pliko.colors.accent else Pliko.colors.divider))
            }
        }
    }
}

@Composable
private fun StepPage(icon: ImageVector, title: String, text: String, button: String, onButton: () -> Unit, skip: (() -> Unit)?) {
    val landscape = Adaptive.landscape()
    val iconBox: @Composable (Dp) -> Unit = { size ->
        Box(
            Modifier.size(size).clip(RoundedCornerShape(size * 2 / 7)).background(Pliko.colors.accent.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = Pliko.colors.accent, modifier = Modifier.size(size / 2)) }
    }
    val texts: @Composable (TextAlign, Alignment.Horizontal) -> Unit = { align, horizontal ->
        Column(horizontalAlignment = horizontal) {
            Text(title, color = Pliko.colors.text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, textAlign = align)
            Spacer(Modifier.height(12.dp))
            Text(text, color = Pliko.colors.textSecondary, fontSize = 16.sp, lineHeight = 23.sp, textAlign = align)
        }
    }
    val buttons: @Composable () -> Unit = {
        Button(
            onClick = onButton,
            colors = ButtonDefaults.buttonColors(containerColor = Pliko.colors.accent, contentColor = Pliko.colors.onAccent),
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) { Text(button, fontSize = 16.sp) }
        if (skip != null) {
            TextButton(onClick = skip, modifier = Modifier.padding(top = 6.dp)) { Text(stringResource(R.string.onboarding_not_now), color = Pliko.colors.textSecondary) }
        } else if (!landscape) {
            Spacer(Modifier.height(54.dp))
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (landscape) {
            // Icon on the left, text and buttons on the right, so nothing is cut off on a low screen.
            Row(
                Modifier.widthIn(max = 760.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                iconBox(96.dp)
                Spacer(Modifier.width(32.dp))
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth()) { texts(TextAlign.Start, Alignment.Start) }
                    Spacer(Modifier.height(24.dp))
                    buttons()
                }
            }
        } else {
            Column(
                Modifier.widthIn(max = 520.dp).fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                iconBox(112.dp)
                Spacer(Modifier.height(28.dp))
                texts(TextAlign.Center, Alignment.CenterHorizontally)
                Spacer(Modifier.height(36.dp))
                buttons()
            }
        }
    }
}
