package app.pliko.ui.intro

import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** True for "whole" releases such as 2.0 or 3.0.0, which get fireworks on the "What's new" screen. */
fun isMajorRelease(version: String): Boolean {
    val parts = version.substringBefore('-').split('.').map { it.toIntOrNull() ?: -1 }
    return parts.isNotEmpty() && parts[0] > 0 && parts.drop(1).all { it == 0 }
}

private val Palette = listOf(
    Color(0xFFFF5A5F), Color(0xFFFFB400), Color(0xFF3DDC84), Color(0xFF2F80ED),
    Color(0xFFB15CFF), Color(0xFFFF7AC6), Color(0xFF00D1D1), Color(0xFFFFE066),
)

private class Rocket(var x: Float, var y: Float, val vx: Float, var vy: Float, val color: Color, val fuse: Float, var age: Float = 0f)
private class Spark(
    var x: Float, var y: Float, var vx: Float, var vy: Float,
    val color: Color, val life: Float, val size: Float, var age: Float = 0f,
    var px: Float = x, var py: Float = y,
)

private class Show {
    val rockets = ArrayList<Rocket>()
    val sparks = ArrayList<Spark>()
    var next = 0.2f
    var elapsed = 0f
    var pendingDt = 0f

    fun step(dt: Float, w: Float, h: Float) {
        elapsed += dt
        next -= dt
        // A busier opening salvo, then a calmer rhythm.
        if (next <= 0f) {
            val burst = if (elapsed < 3f) 2 else 1
            repeat(burst) {
                val x = w * (0.15f + Random.nextFloat() * 0.7f)
                rockets += Rocket(
                    x, h + 10f, (Random.nextFloat() - 0.5f) * w * 0.08f, -h * (0.95f + Random.nextFloat() * 0.35f),
                    Palette.random(), 0.75f + Random.nextFloat() * 0.45f,
                )
            }
            next = if (elapsed < 3f) 0.35f + Random.nextFloat() * 0.3f else 0.7f + Random.nextFloat() * 0.9f
        }
        val gravity = h * 0.55f
        val it = rockets.iterator()
        while (it.hasNext()) {
            val r = it.next()
            r.age += dt; r.x += r.vx * dt; r.y += r.vy * dt; r.vy += gravity * dt
            if (r.age >= r.fuse || r.vy > 0) {
                it.remove()
                explode(r, w)
            }
        }
        val sit = sparks.iterator()
        while (sit.hasNext()) {
            val s = sit.next()
            s.px = s.x; s.py = s.y
            s.age += dt
            s.vx *= (1f - 1.6f * dt); s.vy = s.vy * (1f - 1.6f * dt) + gravity * 0.35f * dt
            s.x += s.vx * dt; s.y += s.vy * dt
            if (s.age >= s.life) sit.remove()
        }
    }

    private fun explode(r: Rocket, w: Float) {
        val n = 46 + Random.nextInt(24)
        val second = if (Random.nextFloat() < 0.4f) Palette.random() else r.color
        val speed = w * (0.28f + Random.nextFloat() * 0.12f)
        val ring = Random.nextFloat() < 0.3f
        repeat(n) { i ->
            val a = (2 * PI * i / n).toFloat() + Random.nextFloat() * 0.08f
            val v = if (ring) speed else speed * (0.35f + Random.nextFloat() * 0.65f)
            sparks += Spark(r.x, r.y, cos(a) * v, sin(a) * v, if (i % 3 == 0) second else r.color, 1.1f + Random.nextFloat() * 0.7f, 2.2f + Random.nextFloat() * 2f)
        }
    }
}

/** Colourful fireworks drawn behind the "What's new" content of a whole release. */
@Composable
fun Fireworks(modifier: Modifier = Modifier) {
    val show = remember { Show() }
    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withInfiniteAnimationFrameNanos { now ->
                val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(0.05f)
                last = now
                frame = now
                show.pendingDt += dt
            }
        }
    }
    Canvas(modifier.testTag("fireworks")) {
        frame // read to redraw every frame
        show.step(show.pendingDt, size.width, size.height)
        show.pendingDt = 0f
        show.rockets.forEach { r ->
            drawLine(r.color.copy(alpha = 0.5f), Offset(r.x, r.y), Offset(r.x - r.vx * 0.04f, r.y - r.vy * 0.04f), strokeWidth = 4f, cap = StrokeCap.Round)
            drawCircle(Color.White, 3.5f, Offset(r.x, r.y))
        }
        show.sparks.forEach { s ->
            val t = 1f - s.age / s.life
            val alpha = (t * t).coerceIn(0f, 1f)
            drawLine(s.color.copy(alpha = alpha * 0.55f), Offset(s.px, s.py), Offset(s.x, s.y), strokeWidth = s.size, cap = StrokeCap.Round)
            drawCircle(s.color.copy(alpha = alpha), s.size * (0.6f + 0.4f * t), Offset(s.x, s.y), blendMode = BlendMode.SrcOver)
        }
    }
}
