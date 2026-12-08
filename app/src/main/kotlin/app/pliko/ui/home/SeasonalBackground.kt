package app.pliko.ui.home

import android.content.Context
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.testTag
import app.pliko.core.season.Season
import app.pliko.core.season.Seasons
import app.pliko.ui.theme.Pliko
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * Which decoration the home screen shows: by date, or the one picked in the hidden test menu
 * (Settings → 10 taps on the version, long press on the 11th) for one day.
 */
object SeasonState {
    private const val PREFS = "season"
    var season by mutableStateOf(Season.NONE)
        private set
    var testMenuVisible by mutableStateOf(false)
        private set
    /** A season was picked in the test menu (shown even when seasonal themes are off). */
    var forcedActive by mutableStateOf(false)
        private set

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun refresh(context: Context, now: Long = System.currentTimeMillis()) {
        val p = prefs(context)
        val until = p.getLong("testUntil", 0L)
        testMenuVisible = until > now
        val forced = p.getString("forced", null)?.let { runCatching { Season.valueOf(it) }.getOrNull() }
        forcedActive = testMenuVisible && forced != null
        season = if (testMenuVisible && forced != null) forced else Seasons.byDate(LocalDate.now())
        if (!testMenuVisible && (until != 0L || forced != null)) p.edit().remove("testUntil").remove("forced").apply()
    }

    /** Opens the test menu for a day. */
    fun unlockTestMenu(context: Context) {
        prefs(context).edit().putLong("testUntil", System.currentTimeMillis() + Seasons.TEST_MENU_MS).apply()
        refresh(context)
    }

    /** null = by date again. */
    fun force(context: Context, value: Season?) {
        prefs(context).edit().apply { if (value == null) remove("forced") else putString("forced", value.name) }.apply()
        refresh(context)
    }

    fun forced(context: Context): Season? = prefs(context).getString("forced", null)?.let { runCatching { Season.valueOf(it) }.getOrNull() }
}

private class Particle(var x: Float, var y: Float, val size: Float, val speed: Float, val phase: Float, val spin: Float, val variant: Int)

/** Falling snow / pumpkins / Easter eggs behind the home screen content. */
@Composable
fun SeasonalBackground(season: Season, modifier: Modifier = Modifier) {
    if (season == Season.NONE) return
    val dark = Pliko.colors.isDark
    val count = when (season) {
        Season.SNOW -> 46
        else -> 11
    }
    val particles = remember(season) {
        val r = Random(season.ordinal * 31 + 7)
        List(count) {
            Particle(
                x = r.nextFloat(), y = r.nextFloat(),
                size = if (season == Season.SNOW) 1.5f + r.nextFloat() * 3.5f else 14f + r.nextFloat() * 12f,
                speed = if (season == Season.SNOW) 0.025f + r.nextFloat() * 0.04f else 0.012f + r.nextFloat() * 0.014f,
                phase = r.nextFloat() * 2 * PI.toFloat(),
                spin = (r.nextFloat() - 0.5f) * 40f,
                variant = r.nextInt(4),
            )
        }
    }
    var time by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(season) {
        var last = 0L
        while (true) {
            // Infinite-animation frames do not keep Compose tests from going idle.
            withInfiniteAnimationFrameNanos { now ->
                val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(0.1f)
                last = now
                time += dt
                for (p in particles) {
                    p.y += p.speed * dt
                    if (p.y > 1.08f) { p.y = -0.08f; p.x = Random.nextFloat() }
                }
            }
        }
    }
    Canvas(modifier.fillMaxSize().testTag("season_${season.name.lowercase()}")) {
        val t = time
        for (p in particles) {
            val sway = sin(t * 0.9f + p.phase) * (if (season == Season.SNOW) 14f else 22f)
            val c = Offset(p.x * size.width + sway, p.y * size.height)
            when (season) {
                Season.SNOW -> drawCircle(
                    if (dark) Color.White.copy(alpha = 0.55f) else Color(0xFF9FB6D3).copy(alpha = 0.6f),
                    radius = p.size * density / 2f, center = c,
                )
                Season.PUMPKINS -> rotate(sin(t * 0.7f + p.phase) * 14f + p.spin, c) { pumpkin(c, p.size * density, p.variant, alpha = if (dark) 0.5f else 0.42f) }
                Season.EGGS -> rotate(sin(t * 0.6f + p.phase) * 18f + p.spin, c) { egg(c, p.size * density, p.variant, alpha = if (dark) 0.5f else 0.45f) }
                Season.NONE -> {}
            }
        }
    }
}

private fun DrawScope.pumpkin(c: Offset, s: Float, variant: Int, alpha: Float) {
    val w = s * 1.25f
    val h = s
    val orange = Color(0xFFF28C28).copy(alpha = alpha)
    val shade = Color(0xFFD9661F).copy(alpha = alpha)
    // Ribs: three overlapping ovals.
    drawOval(shade, Offset(c.x - w / 2, c.y - h / 2), Size(w * 0.55f, h))
    drawOval(shade, Offset(c.x - w / 2 + w * 0.45f, c.y - h / 2), Size(w * 0.55f, h))
    drawOval(orange, Offset(c.x - w * 0.28f, c.y - h / 2), Size(w * 0.56f, h))
    drawRoundRect(
        Color(0xFF4E8A3A).copy(alpha = alpha), Offset(c.x - s * 0.06f, c.y - h / 2 - s * 0.2f), Size(s * 0.12f, s * 0.26f),
        CornerRadius(s * 0.05f),
    )
    if (variant % 2 == 0) {
        // Jack-o'-lantern face.
        val face = Color(0xFF3A2410).copy(alpha = alpha)
        fun tri(x: Float, y: Float, r: Float) = Path().apply { moveTo(x, y - r); lineTo(x + r, y + r * 0.7f); lineTo(x - r, y + r * 0.7f); close() }
        drawPath(tri(c.x - w * 0.18f, c.y - h * 0.08f, s * 0.1f), face)
        drawPath(tri(c.x + w * 0.18f, c.y - h * 0.08f, s * 0.1f), face)
        drawPath(
            Path().apply {
                moveTo(c.x - w * 0.25f, c.y + h * 0.12f); quadraticTo(c.x, c.y + h * 0.38f, c.x + w * 0.25f, c.y + h * 0.12f)
                quadraticTo(c.x, c.y + h * 0.24f, c.x - w * 0.25f, c.y + h * 0.12f); close()
            },
            face,
        )
    }
}

private val EGG_COLORS = listOf(
    Color(0xFFE57373) to Color(0xFFFFF176),
    Color(0xFF64B5F6) to Color(0xFFFFFFFF),
    Color(0xFF81C784) to Color(0xFFFFB74D),
    Color(0xFFBA68C8) to Color(0xFF4DD0E1),
)

private fun DrawScope.egg(c: Offset, s: Float, variant: Int, alpha: Float) {
    val w = s * 0.8f
    val h = s * 1.05f
    val (base, band) = EGG_COLORS[variant % EGG_COLORS.size]
    val oval = Path().apply { addOval(Rect(c.x - w / 2, c.y - h / 2, c.x + w / 2, c.y + h / 2)) }
    drawPath(oval, base.copy(alpha = alpha))
    clipPath(oval) {
        // Two zig-zag bands and a row of dots.
        for (row in listOf(-0.18f, 0.2f)) {
            val y = c.y + h * row
            val zig = Path().apply {
                moveTo(c.x - w, y)
                var x = c.x - w
                var up = true
                while (x < c.x + w) {
                    x += w * 0.16f
                    lineTo(x, if (up) y - h * 0.07f else y + h * 0.07f)
                    up = !up
                }
                lineTo(c.x + w, y + h * 0.1f); lineTo(c.x - w, y + h * 0.1f); close()
            }
            drawPath(zig, band.copy(alpha = alpha))
        }
        for (i in -1..1) drawCircle(band.copy(alpha = alpha), radius = s * 0.05f, center = Offset(c.x + i * w * 0.28f, c.y + h * 0.02f))
    }
}
