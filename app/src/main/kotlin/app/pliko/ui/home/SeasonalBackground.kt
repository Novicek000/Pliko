package app.pliko.ui.home

import app.pliko.ui.theme.GlassState
import app.pliko.ui.theme.GlassMode
import android.content.Context
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PaintingStyle
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import app.pliko.PlikoApplication
import app.pliko.core.season.Season
import app.pliko.core.season.Seasons
import app.pliko.ui.theme.Pliko
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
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
        GlassState.load(p, testMenuVisible)
        season = if (testMenuVisible && forced != null) forced else Seasons.byDate(LocalDate.now())
        if (!testMenuVisible && (until != 0L || forced != null)) p.edit().remove("testUntil").remove("forced").apply()
    }

    /** Opens the test menu for a day. */
    fun unlockTestMenu(context: Context) {
        prefs(context).edit().putLong("testUntil", System.currentTimeMillis() + Seasons.TEST_MENU_MS).apply()
        refresh(context)
    }

    /** Liquid glass from the test menu; ends with the menu. */
    fun setGlass(context: Context, value: GlassMode) {
        GlassState.save(prefs(context), value)
        refresh(context)
    }

    /** The colourful background under the glass, or the theme's plain one. */
    fun setGlassWallpaper(context: Context, on: Boolean) {
        GlassState.saveWallpaper(prefs(context), on)
        refresh(context)
    }

    /** null = by date again. */
    fun force(context: Context, value: Season?) {
        prefs(context).edit().apply { if (value == null) remove("forced") else putString("forced", value.name) }.apply()
        refresh(context)
    }

    fun forced(context: Context): Season? = prefs(context).getString("forced", null)?.let { runCatching { Season.valueOf(it) }.getOrNull() }
}

/** The season to decorate for now: none when the switch in Settings is off, unless one was picked in the test menu. */
@Composable
fun activeSeason(): Season {
    val context = LocalContext.current
    val settings by (context.applicationContext as PlikoApplication).container.settings.flow.collectAsState(initial = null)
    return if (settings?.seasonalThemes == true || SeasonState.forcedActive) SeasonState.season else Season.NONE
}

private class Particle(var x: Float, var y: Float, val size: Float, val speed: Float, val phase: Float, val spin: Float, val variant: Int)

/** Falling snow / pumpkins / Easter eggs behind the home screen content. */
@Composable
fun SeasonalBackground(season: Season, modifier: Modifier = Modifier, onFrame: () -> Unit = {}) {
    if (season == Season.NONE) return
    val dark = Pliko.colors.isDark
    // More of them on a wide screen, so that they fall as densely as on a phone.
    val spread = (LocalConfiguration.current.screenWidthDp / 840f).coerceIn(1f, 2f)
    val count = ((if (season == Season.SNOW) 45 else 14) * spread).roundToInt()
    val particles = remember(season, count) {
        val r = Random(season.ordinal * 31 + 7)
        List(count) {
            Particle(
                x = r.nextFloat(), y = r.nextFloat(),
                size = if (season == Season.SNOW) 8f + r.nextFloat() * 10f else 24f + r.nextFloat() * 16f,
                speed = if (season == Season.SNOW) 0.025f + r.nextFloat() * 0.04f else 0.012f + r.nextFloat() * 0.014f,
                phase = r.nextFloat() * 2 * PI.toFloat(),
                spin = (r.nextFloat() - 0.5f) * 40f,
                variant = r.nextInt(4),
            )
        }
    }
    val density = LocalDensity.current.density
    // Each flake is drawn once into its own small picture; a frame only moves and turns the pictures.
    val flakes = remember(particles, density, dark) {
        if (season != Season.SNOW) emptyList()
        else particles.map { snowflake(it.size * density, if (it.size < 11f) 0 else it.variant, if (dark) Color.White else Color(0xFF7F9CC4)) }
    }
    var time by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(particles) {
        var last = 0L
        while (true) {
            // Infinite-animation frames do not keep Compose tests from going idle.
            withInfiniteAnimationFrameNanos { now ->
                val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(0.1f)
                last = now
                time += dt
                onFrame()
                for (p in particles) {
                    p.y += p.speed * dt
                    if (p.y > 1.08f) { p.y = -0.08f; p.x = Random.nextFloat() }
                }
            }
        }
    }
    Canvas(modifier.fillMaxSize().testTag("season_${season.name.lowercase()}")) {
        val t = time
        for ((i, p) in particles.withIndex()) {
            val sway = sin(t * 0.9f + p.phase) * (if (season == Season.SNOW) 14f else 22f)
            val c = Offset(p.x * size.width + sway, p.y * size.height)
            when (season) {
                Season.SNOW -> rotate(p.spin * (1f + t * 0.6f), c) {
                    val flake = flakes[i]
                    drawImage(flake, Offset(c.x - flake.width / 2f, c.y - flake.height / 2f), alpha = if (dark) 0.6f else 0.7f)
                }
                Season.PUMPKINS -> rotate(sin(t * 0.7f + p.phase) * 14f + p.spin, c) { pumpkin(c, p.size * density, p.variant, alpha = if (dark) 0.55f else 0.5f) }
                Season.EGGS -> rotate(sin(t * 0.6f + p.phase) * 18f + p.spin, c) { egg(c, p.size * density, p.variant, alpha = if (dark) 0.5f else 0.45f) }
                Season.NONE -> {}
            }
        }
    }
}

/** Six-armed snowflake, [s] pixels across. Small ones get the plainest shape, as fine branches would blur together. */
private fun snowflake(s: Float, variant: Int, color: Color): ImageBitmap {
    val side = ceil(s).toInt() + 2
    val image = ImageBitmap(side, side)
    val mid = side / 2f
    val r = s / 2f
    val paint = Paint().apply {
        this.color = color
        isAntiAlias = true
        style = PaintingStyle.Stroke
        strokeCap = StrokeCap.Round
        strokeWidth = s * 0.065f
    }
    val tip = r - paint.strokeWidth
    val canvas = Canvas(image)
    // A point on the arm at [angle] degrees, [along] it and [off] to its side.
    fun at(angle: Float, along: Float, off: Float = 0f): Offset {
        val a = angle * PI.toFloat() / 180f
        return Offset(mid + cos(a) * along - sin(a) * off, mid + sin(a) * along + cos(a) * off)
    }
    for (arm in 0 until 6) {
        val angle = arm * 60f - 90f
        // A pair of branches leaving the arm at [from], each [length] long, 60 degrees off it.
        fun branches(from: Float, length: Float) {
            for (k in listOf(-1f, 1f)) {
                canvas.drawLine(at(angle, tip * from), at(angle, tip * (from + length * 0.5f), k * tip * length * 0.87f), paint)
            }
        }
        canvas.drawLine(Offset(mid, mid), at(angle, tip), paint)
        when (variant) {
            0 -> branches(0.55f, 0.36f)
            1 -> { branches(0.38f, 0.22f); branches(0.66f, 0.3f) }
            2 -> {
                canvas.drawLine(at(angle, tip * 0.36f), at(angle + 60f, tip * 0.36f), paint)
                branches(0.62f, 0.32f)
            }
            else -> { branches(0.48f, 0.34f); branches(0.76f, 0.18f) }
        }
    }
    return image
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
