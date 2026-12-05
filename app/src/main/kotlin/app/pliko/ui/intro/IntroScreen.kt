package app.pliko.ui.intro

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pliko.R
import app.pliko.ui.theme.Pliko
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** About two seconds: the logo assembles itself, the name slides in, then everything fades out. */
@Composable
fun IntroScreen(onFinished: () -> Unit) {
    val progress = remember { Animatable(0f) }
    val exit = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(950, easing = LinearEasing))
        // Keep the finished logo and name on screen long enough to read them.
        delay(1000)
        launch { exit.animateTo(1f, tween(300, easing = FastOutSlowInEasing)) }.join()
        onFinished()
    }
    val p = progress.value
    val colors = Pliko.colors
    Box(
        Modifier.fillMaxSize().background(colors.background).testTag("intro")
            .graphicsLayer { alpha = 1f - exit.value },
        contentAlignment = Alignment.Center,
    ) {
        // Soft accent glow that grows behind the logo.
        val glow = (p * 1.4f).coerceAtMost(1f)
        Box(
            Modifier.size((180 + 220 * glow).dp).alpha(0.9f * glow)
                .background(Brush.radialGradient(listOf(colors.accent.copy(alpha = 0.22f), colors.accent.copy(alpha = 0f)))),
        )
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            AnimatedLogo(p, Modifier.size(124.dp).graphicsLayer {
                val s = 1f + 0.06f * exit.value
                scaleX = s; scaleY = s
            })
            Spacer(Modifier.height(22.dp))
            val t = ((p - 0.5f) / 0.4f).coerceIn(0f, 1f)
            Text(
                stringResource(R.string.app_name),
                color = colors.text,
                fontSize = 38.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (6 * (1 - t)).sp,
                modifier = Modifier.graphicsLayer { alpha = t; translationY = 24.dp.toPx() * (1 - t) },
            )
            Spacer(Modifier.height(6.dp))
            val t2 = ((p - 0.65f) / 0.35f).coerceIn(0f, 1f)
            Text(
                stringResource(R.string.intro_tagline),
                color = colors.textSecondary,
                fontSize = 15.sp,
                modifier = Modifier.graphicsLayer { alpha = t2; translationY = 16.dp.toPx() * (1 - t2) },
            )
        }
    }
}
