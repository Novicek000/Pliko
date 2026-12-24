package app.pliko.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pliko.R
import app.pliko.core.season.Season
import app.pliko.ui.LocalNavigator
import app.pliko.ui.Screen
import app.pliko.ui.intro.AnimatedLogo
import app.pliko.ui.intro.SantaHat
import app.pliko.ui.theme.Pliko
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val TAPS_FOR_GAME = 20

/**
 * Big "Pliko" title with the app logo next to it. The logo builds itself up when the app starts,
 * hops and wiggles when tapped, and 20 quick taps open the hidden game.
 */
@Composable
fun HomeLogoTitle() {
    val navigator = LocalNavigator.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val build = remember { Animatable(if (navigator.homeLogoPlayed) 1f else 0f) }
    // In December the logo wears a Santa hat, dropped onto it once the logo is built.
    val hat = remember { Animatable(if (navigator.homeLogoPlayed) 1f else 0f) }
    val hop = remember { Animatable(0f) }
    val spin = remember { Animatable(0f) }
    val squash = remember { Animatable(1f) }
    var taps by remember { mutableIntStateOf(0) }
    var lastTap by remember { mutableLongStateOf(0L) }
    var hint by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(Unit) {
        if (!navigator.homeLogoPlayed) {
            navigator.homeLogoPlayed = true
            // On its own, as a tap cuts the build animation short.
            launch {
                delay(1000)
                hat.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow))
            }
            build.animateTo(1f, tween(1100, delayMillis = 150, easing = LinearEasing))
        }
    }

    fun tap() {
        val now = System.currentTimeMillis()
        taps = if (now - lastTap > 4000) 1 else taps + 1
        lastTap = now
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        val left = TAPS_FOR_GAME - taps
        hint = if (left in 1..7) left else null
        if (taps >= TAPS_FOR_GAME) {
            taps = 0; hint = null
            navigator.push(Screen.Game)
            return
        }
        scope.launch {
            // Squash, jump, land with a little bounce.
            squash.snapTo(1f)
            squash.animateTo(1f, keyframes { durationMillis = 520; 0.82f at 70; 1.12f at 200; 0.92f at 380; 1f at 520 })
        }
        scope.launch {
            hop.snapTo(0f)
            hop.animateTo(0f, keyframes { durationMillis = 520; 0f at 70; -18f at 220; 0f at 400; -4f at 460; 0f at 520 })
        }
        scope.launch {
            spin.snapTo(0f)
            spin.animateTo(if (taps % 2 == 0) 360f else -360f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessLow))
            spin.snapTo(0f)
        }
        scope.launch {
            // The network nodes redraw themselves.
            build.snapTo(0.42f)
            build.animateTo(1f, tween(650, easing = LinearEasing))
        }
    }

    Row(
        Modifier.padding(start = 20.dp, top = 12.dp, bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(52.dp)
                .graphicsLayer {
                    translationY = hop.value.dp.toPx()
                    rotationZ = spin.value
                    scaleX = 2f - squash.value; scaleY = squash.value
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
                }
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { tap() }
                .testTag("home_logo"),
        ) {
            AnimatedLogo(build.value, Modifier.fillMaxSize())
            if (activeSeason() == Season.SNOW) SantaHat(hat.value, Modifier.fillMaxSize().testTag("santa_hat"))
        }
        Spacer(Modifier.width(12.dp))
        val t = ((build.value - 0.3f) / 0.5f).coerceIn(0f, 1f)
        Text(
            stringResource(R.string.app_name),
            style = MaterialTheme.typography.displaySmall,
            color = Pliko.colors.text,
            modifier = Modifier.graphicsLayer { alpha = if (navigator.homeLogoPlayed && build.value >= 1f) 1f else t; translationX = -24.dp.toPx() * (1f - t) },
        )
        hint?.let { left ->
            Spacer(Modifier.width(10.dp))
            Text(
                stringResource(R.string.game_taps_left, left),
                color = Pliko.colors.accent, fontSize = 13.sp,
                modifier = Modifier.testTag("logo_hint"),
            )
        }
    }
}
