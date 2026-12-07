package app.pliko.ui.update

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import kotlin.math.PI
import kotlin.math.sin

/**
 * Pliko's own download bar, "comet": the fill flows like liquid (a gently moving wave on its
 * leading edge, light stripes drifting through it), a glowing head pulses at the front and a
 * trail of sparks streams back from it. Progress changes glide instead of jumping.
 */
@Composable
fun CometProgress(progress: Float, accent: Color, track: Color, modifier: Modifier = Modifier) {
    val shown by animateFloatAsState(progress.coerceIn(0f, 1f), spring(dampingRatio = 0.85f, stiffness = 150f), label = "comet")
    val loop = rememberInfiniteTransition(label = "cometLoop")
    val phase by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "phase")
    val pulse by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "pulse")
    val bright = remember(accent) { lerp(accent, Color.White, 0.45f) }
    // Fixed pseudo-random sparks: (speed, vertical offset, size).
    val sparks = remember { List(14) { i -> Triple(0.6f + (i * 37 % 11) / 11f, ((i * 53 % 17) / 17f - 0.5f), 0.5f + (i * 29 % 7) / 7f) } }

    Canvas(modifier) {
        val h = size.height
        val barH = h * 0.42f
        val top = (h - barH) / 2f
        val r = barH / 2f
        // Track
        drawRoundRect(track, Offset(0f, top), Size(size.width, barH), CornerRadius(r, r))
        val fillW = (size.width * shown).coerceAtLeast(barH)
        // Fill clipped to a rounded bar whose front edge is a soft moving wave.
        val wave = Path().apply {
            moveTo(0f, top)
            val amp = barH * 0.18f
            val front = fillW
            lineTo(front - r, top)
            val steps = 12
            for (k in 0..steps) {
                val y = top + barH * k / steps
                val x = front + amp * sin((k.toFloat() / steps * 2f + phase * 2f) * PI.toFloat())
                lineTo(x, y)
            }
            lineTo(0f, top + barH)
            close()
        }
        clipPath(wave) {
            drawRoundRect(
                Brush.horizontalGradient(listOf(accent.copy(alpha = 0.85f), accent, bright), startX = 0f, endX = fillW),
                Offset(0f, top), Size(fillW + barH, barH), CornerRadius(r, r),
            )
            // Light diagonal stripes drifting forward.
            val gap = barH * 2.2f
            var x = -gap + (phase * gap)
            while (x < fillW + gap) {
                val stripe = Path().apply {
                    moveTo(x, top + barH); lineTo(x + barH * 0.7f, top + barH)
                    lineTo(x + barH * 1.7f, top); lineTo(x + barH, top); close()
                }
                drawPath(stripe, Color.White.copy(alpha = 0.16f))
                x += gap
            }
        }
        // Sparks streaming back from the head.
        if (shown < 0.999f) {
            sparks.forEachIndexed { i, (speed, dy, s) ->
                val t = (phase * speed + i / sparks.size.toFloat()) % 1f
                val sx = fillW - t * barH * 6f
                if (sx > 0f) {
                    drawCircle(
                        bright.copy(alpha = (1f - t) * 0.9f),
                        radius = r * 0.32f * s * (1f - t * 0.6f),
                        center = Offset(sx, h / 2f + dy * barH * 1.6f * t),
                    )
                }
            }
        }
        // Glowing head.
        val head = Offset(fillW, h / 2f)
        drawCircle(Brush.radialGradient(listOf(bright.copy(alpha = 0.55f + 0.25f * pulse), Color.Transparent), head, h * (0.55f + 0.15f * pulse)), h * (0.55f + 0.15f * pulse), head)
        drawCircle(Color.White, r * (0.55f + 0.15f * pulse), head)
    }
}

/**
 * The comet bar for any running job. With a known [progress] it fills up; without one the
 * comet keeps flowing back and forth, so every operation in the app looks the same.
 */
@Composable
fun PlikoProgress(progress: Float?, modifier: Modifier = Modifier) {
    val colors = app.pliko.ui.theme.Pliko.colors
    if (progress != null) {
        CometProgress(progress, colors.accent, colors.search, modifier.testTag("comet_progress"))
    } else {
        val loop = rememberInfiniteTransition(label = "cometWait")
        val sweep by loop.animateFloat(0.12f, 0.88f, infiniteRepeatable(tween(1300), RepeatMode.Reverse), label = "sweep")
        CometProgress(sweep, colors.accent, colors.search, modifier.testTag("comet_progress"))
    }
}

/** Time left for a progress [fraction] that changes over time (null until it can be estimated). */
@androidx.compose.runtime.Composable
fun rememberRemainingMs(fraction: Float?): Long? {
    val eta = androidx.compose.runtime.remember { app.pliko.core.progress.Eta() }
    return androidx.compose.runtime.remember(fraction) { eta.update(fraction) }
}
