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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.testTag
import app.pliko.core.season.Season
import app.pliko.core.season.Seasons
import app.pliko.ui.theme.Pliko
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.roundToInt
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

/** Falling snow with Christmas lights / pumpkins / Easter eggs behind the home screen content. */
@Composable
fun SeasonalBackground(season: Season, modifier: Modifier = Modifier) {
    if (season == Season.NONE) return
    val dark = Pliko.colors.isDark
    val count = when (season) {
        Season.SNOW -> 60
        else -> 14
    }
    val particles = remember(season) {
        val r = Random(season.ordinal * 31 + 7)
        List(count) {
            Particle(
                x = r.nextFloat(), y = r.nextFloat(),
                size = if (season == Season.SNOW) 2.5f + r.nextFloat() * 4f else 24f + r.nextFloat() * 16f,
                speed = if (season == Season.SNOW) 0.025f + r.nextFloat() * 0.04f else 0.012f + r.nextFloat() * 0.014f,
                phase = r.nextFloat() * 2 * PI.toFloat(),
                spin = (r.nextFloat() - 0.5f) * 40f,
                variant = r.nextInt(4),
            )
        }
    }
    val bulbs = remember { makeBulbs() }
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
                Season.PUMPKINS -> rotate(sin(t * 0.7f + p.phase) * 14f + p.spin, c) { pumpkin(c, p.size * density, p.variant, alpha = if (dark) 0.55f else 0.5f) }
                Season.EGGS -> rotate(sin(t * 0.6f + p.phase) * 18f + p.spin, c) { egg(c, p.size * density, p.variant, alpha = if (dark) 0.5f else 0.45f) }
                Season.NONE -> {}
            }
        }
        if (season == Season.SNOW) christmasLights(t, bulbs, dark)
    }
}

private class Bulb(val color: Color, val tilt: Float, val speed1: Float, val speed2: Float, val phase1: Float, val phase2: Float)

private val BULB_COLORS = listOf(Color(0xFFE53935), Color(0xFF43A047), Color(0xFF1E88E5), Color(0xFFFDD835), Color(0xFFFB8C00))

/** Enough bulbs for a wide screen; the ones past the right edge are not drawn. */
private fun makeBulbs(): List<Bulb> {
    val r = Random(2025)
    return List(60) { i ->
        Bulb(
            color = BULB_COLORS[i % BULB_COLORS.size],
            tilt = (r.nextFloat() - 0.5f) * 28f,
            // Very slow, each bulb on its own rhythm (periods of about 10–25 s): looks random, never flashes.
            speed1 = 0.25f + r.nextFloat() * 0.35f,
            speed2 = 0.11f + r.nextFloat() * 0.2f,
            phase1 = r.nextFloat() * 2 * PI.toFloat(),
            phase2 = r.nextFloat() * 2 * PI.toFloat(),
        )
    }
}

/**
 * A string of classic coloured bulbs hanging in arcs along the top. Each bulb slowly dims and
 * brightens at random (smooth fades only, nothing blinks quickly: safe for light-sensitive people).
 */
private fun DrawScope.christmasLights(t: Float, bulbs: List<Bulb>, dark: Boolean) {
    val top = 6f * density
    val sag = 14f * density
    val spans = (size.width / (130f * density)).roundToInt().coerceAtLeast(2)
    val spanW = size.width / spans
    val perSpan = 5
    val wire = Path().apply {
        for (i in 0 until spans) {
            moveTo(i * spanW, top)
            quadraticTo(i * spanW + spanW / 2, top + 2 * sag, (i + 1) * spanW, top)
        }
    }
    drawPath(wire, if (dark) Color(0xFF4B5A4B) else Color(0xFF3B4A3B), style = Stroke(width = 1.6f * density))
    val b = 7f * density
    var n = 0
    for (i in 0 until spans) for (k in 1..perSpan) {
        val bulb = bulbs[n++ % bulbs.size]
        val u = k / (perSpan + 1f)
        val x = i * spanW + u * spanW
        val y = top + sag * 4 * u * (1 - u)
        val wave = (sin(t * bulb.speed1 + bulb.phase1) + sin(t * bulb.speed2 + bulb.phase2)) / 2f
        val on = (0.6f + 0.4f * wave).coerceIn(0.2f, 1f)
        rotate(bulb.tilt, Offset(x, y)) {
            drawRect(Color(0xFF555555), Offset(x - b * 0.28f, y), Size(b * 0.56f, b * 0.45f))
            val glass = Offset(x, y + b * 1.15f)
            drawCircle(
                Brush.radialGradient(
                    listOf(bulb.color.copy(alpha = on * (if (dark) 0.55f else 0.4f)), bulb.color.copy(alpha = 0f)),
                    center = glass, radius = b * 2.6f,
                ),
                radius = b * 2.6f, center = glass,
            )
            drawOval(bulb.color.copy(alpha = 0.55f + 0.45f * on), Offset(x - b * 0.55f, glass.y - b * 0.8f), Size(b * 1.1f, b * 1.6f))
            drawOval(Color.White.copy(alpha = 0.55f), Offset(x - b * 0.3f, y + b * 0.65f), Size(b * 0.24f, b * 0.5f))
        }
    }
}

/**
 * Pumpkin drawn opaque into its own layer, then faded as a whole: the lobes overlap without
 * showing through each other (2.3.0 drew translucent ovals, which looked like three eggs).
 */
private fun DrawScope.pumpkin(c: Offset, s: Float, variant: Int, alpha: Float) {
    val w = s * 1.3f
    val h = s
    val bounds = Rect(c.x - w, c.y - h, c.x + w, c.y + h)
    drawIntoCanvas { it.saveLayer(bounds, Paint().apply { this.alpha = alpha }) }
    fun lobe(dx: Float, dy: Float, lw: Float, lh: Float, color: Color) =
        drawOval(color, Offset(c.x + dx - lw / 2, c.y + dy - lh / 2), Size(lw, lh))
    // Stem with a little curl, behind the body.
    drawPath(
        Path().apply {
            moveTo(c.x - s * 0.07f, c.y - h * 0.38f)
            quadraticTo(c.x - s * 0.05f, c.y - h * 0.62f, c.x + s * 0.06f, c.y - h * 0.7f)
            lineTo(c.x + s * 0.13f, c.y - h * 0.62f)
            quadraticTo(c.x + s * 0.04f, c.y - h * 0.55f, c.x + s * 0.07f, c.y - h * 0.38f)
            close()
        },
        Color(0xFF5B7F2E),
    )
    drawPath(
        Path().apply {
            moveTo(c.x + s * 0.03f, c.y - h * 0.48f)
            cubicTo(c.x + s * 0.25f, c.y - h * 0.62f, c.x + s * 0.32f, c.y - h * 0.4f, c.x + s * 0.2f, c.y - h * 0.42f)
        },
        Color(0xFF6E9A3A), style = Stroke(width = s * 0.035f, cap = StrokeCap.Round),
    )
    // Five lobes, darker towards the sides.
    val outer = Color(0xFFD2601A)
    val middle = Color(0xFFE8781F)
    lobe(-w * 0.29f, h * 0.02f, w * 0.46f, h * 0.86f, outer)
    lobe(w * 0.29f, h * 0.02f, w * 0.46f, h * 0.86f, outer)
    lobe(-w * 0.14f, 0f, w * 0.46f, h * 0.96f, middle)
    lobe(w * 0.14f, 0f, w * 0.46f, h * 0.96f, middle)
    lobe(0f, 0f, w * 0.4f, h, Color(0xFFF59331))
    val rib = Color(0xFFB95213).copy(alpha = 0.5f)
    for (k in listOf(-1f, 1f)) {
        drawPath(
            Path().apply {
                moveTo(c.x + k * w * 0.12f, c.y - h * 0.44f)
                quadraticTo(c.x + k * w * 0.2f, c.y, c.x + k * w * 0.12f, c.y + h * 0.44f)
            },
            rib, style = Stroke(width = s * 0.025f, cap = StrokeCap.Round),
        )
    }
    // Shine.
    rotate(-11f, Offset(c.x - w * 0.05f, c.y - h * 0.22f)) {
        lobe(-w * 0.05f, -h * 0.22f, w * 0.1f, h * 0.28f, Color(0xFFFFDCA0).copy(alpha = 0.55f))
    }
    if (variant % 2 == 0) {
        // Jack-o'-lantern face: triangle eyes and nose, toothy grin.
        val face = Color(0xFF3A2410)
        for (k in listOf(-1f, 1f)) {
            drawPath(
                Path().apply {
                    moveTo(c.x + k * w * 0.17f, c.y - h * 0.2f); lineTo(c.x + k * w * 0.27f, c.y - h * 0.02f)
                    lineTo(c.x + k * w * 0.07f, c.y - h * 0.02f); close()
                },
                face,
            )
        }
        drawPath(Path().apply { moveTo(c.x, c.y); lineTo(c.x + w * 0.05f, c.y + h * 0.09f); lineTo(c.x - w * 0.05f, c.y + h * 0.09f); close() }, face)
        drawPath(
            Path().apply {
                moveTo(c.x - w * 0.3f, c.y + h * 0.12f)
                quadraticTo(c.x, c.y + h * 0.5f, c.x + w * 0.3f, c.y + h * 0.12f)
                lineTo(c.x + w * 0.17f, c.y + h * 0.2f); lineTo(c.x + w * 0.12f, c.y + h * 0.14f); lineTo(c.x + w * 0.05f, c.y + h * 0.22f)
                lineTo(c.x - w * 0.05f, c.y + h * 0.22f); lineTo(c.x - w * 0.12f, c.y + h * 0.14f); lineTo(c.x - w * 0.17f, c.y + h * 0.2f)
                close()
            },
            face,
        )
    }
    drawIntoCanvas { it.restore() }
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
