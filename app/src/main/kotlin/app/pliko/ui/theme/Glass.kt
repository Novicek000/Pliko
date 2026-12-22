package app.pliko.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import android.view.Window
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.pliko.data.Settings
import app.pliko.ui.tv.Tv
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.ceil

/** Look of the interface's surfaces. OFF is the normal opaque look. */
enum class GlassMode { OFF, BLUR, LIQUID }

/** Real blur exists since Android 12; below it the surfaces stay opaque. */
val blurSupported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/** Blur when nothing was chosen in Settings: on, except on a TV (weak graphics, and nobody scrolls by hand there). */
fun blurByDefault(context: Context): Boolean = !Tv.detected(context)

/** The effect to use: the one being tried in the test menu, else blur as set in Settings ([blur], null = automatic). */
@Composable
fun glassMode(context: Context, blur: Boolean?): GlassMode {
    val automatic = remember(context) { blurByDefault(context) }
    return when {
        GlassState.test != GlassMode.OFF -> GlassState.test
        blurSupported && (blur ?: automatic) -> GlassMode.BLUR
        else -> GlassMode.OFF
    }
}

/** How strong the blur is, in percent (Settings). */
val LocalBlurStrength = staticCompositionLocalOf { Settings.DEFAULT_BLUR_STRENGTH }

/**
 * Experimental: liquid glass, chosen in the hidden test menu (Settings → 10 taps on the version, then hold) and gone
 * together with that menu after a day. While it is on it takes the place of the normal blur.
 */
object GlassState {
    private const val KEY = "glass"
    private const val KEY_WALLPAPER = "glassWallpaper"
    var test by mutableStateOf(GlassMode.OFF)
        private set
    /** The colourful background under liquid glass; off = the theme's plain one (black in the dark theme). */
    var wallpaper by mutableStateOf(false)
        private set

    /** Called by SeasonState.refresh, which owns the test menu and its expiry. */
    fun load(prefs: SharedPreferences, menuVisible: Boolean) {
        val saved = prefs.getString(KEY, null)
        // Blur was here too until 2.6.2; now it is a normal setting.
        test = if (menuVisible && saved == GlassMode.LIQUID.name) GlassMode.LIQUID else GlassMode.OFF
        wallpaper = test != GlassMode.OFF && prefs.getBoolean(KEY_WALLPAPER, true)
        if (!menuVisible && (saved != null || prefs.contains(KEY_WALLPAPER))) prefs.edit().remove(KEY).remove(KEY_WALLPAPER).apply()
    }

    fun save(prefs: SharedPreferences, value: GlassMode) {
        prefs.edit().putString(KEY, value.name).apply()
    }

    fun saveWallpaper(prefs: SharedPreferences, on: Boolean) {
        prefs.edit().putBoolean(KEY_WALLPAPER, on).apply()
    }
}

val LocalGlass = staticCompositionLocalOf { GlassMode.OFF }

/** How see-through a surface is: bars let the most through, menus and dialogs the least (more text on them). */
enum class GlassKind { BAR, PANEL, CARD }

/**
 * Something glass can be laid over: the content marked with [backdropSource] is recorded into [layer], and every
 * [glass] surface above it draws the part right behind itself, blurred (and bent at the edges).
 * A glass surface must never be inside its own source.
 */
class Backdrop(internal val layer: GraphicsLayer) {
    internal var coordinates: LayoutCoordinates? = null
    internal var recorded = false
    internal var tick by mutableIntStateOf(0)

    /** The content behind moved or changed: redraw the glass over it. */
    fun invalidate() { tick++ }

    internal val scroll = object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (consumed != Offset.Zero) invalidate()
            return Offset.Zero
        }
    }
}

/** The whole app's content, for surfaces in their own window (menus, dialogs) and the floating bars. */
val LocalAppBackdrop = compositionLocalOf<Backdrop?> { null }

/** What moves behind the cards (falling snow on the home screen); null = only the still wallpaper, no blur needed. */
val LocalCardBackdrop = compositionLocalOf<Backdrop?> { null }

/** null when the effects are off or this Android can't blur (below 12): surfaces are then just tinted. */
@Composable
fun rememberBackdrop(): Backdrop? {
    if (LocalGlass.current == GlassMode.OFF || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
    val layer = rememberGraphicsLayer()
    return remember(layer) { Backdrop(layer) }
}

fun Modifier.backdropSource(backdrop: Backdrop?): Modifier {
    if (backdrop == null) return this
    return nestedScroll(backdrop.scroll)
        .onGloballyPositioned { backdrop.coordinates = it }
        .drawWithContent {
            backdrop.layer.record { this@drawWithContent.drawContent() }
            backdrop.recorded = true
            drawLayer(backdrop.layer)
        }
}

/**
 * A screen's background: the plain colour, or with the effects on a soft wallpaper in the accent colour (glass over
 * a flat grey would be invisible). Drawn in window coordinates, so neighbouring screens and panes join seamlessly.
 */
@Composable
fun Modifier.screenBackground(): Modifier {
    val colors = Pliko.colors
    if (LocalGlass.current == GlassMode.OFF || !GlassState.wallpaper) return background(colors.background)
    var at by remember { mutableStateOf(Offset.Zero) }
    var root by remember { mutableStateOf(Size.Zero) }
    val palette = remember(colors.accent, colors.isDark) { wallpaperColors(colors.accent, colors.isDark) }
    return onGloballyPositioned {
        at = it.positionInRoot()
        val r = it.findRootCoordinates().size
        root = Size(r.width.toFloat(), r.height.toFloat())
    }.drawWithCache {
        val area = if (root == Size.Zero) size else root
        val radius = maxOf(area.width, area.height)
        // Kept between frames: with falling snow this is drawn all the time.
        val glows = palette.map { (color, x, y, r) ->
            Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), Offset(area.width * x, area.height * y) - at, (radius * r).coerceAtLeast(1f))
        }
        onDrawBehind {
            drawRect(colors.background)
            glows.forEach { drawRect(it) }
        }
    }
}

private data class Glow(val color: Color, val x: Float, val y: Float, val radius: Float)

private fun wallpaperColors(accent: Color, dark: Boolean): List<Glow> {
    fun hue(shift: Float, alpha: Float): Color {
        val hsv = FloatArray(3)
        android.graphics.Color.RGBToHSV((accent.red * 255).toInt(), (accent.green * 255).toInt(), (accent.blue * 255).toInt(), hsv)
        hsv[0] = (hsv[0] + shift + 360f) % 360f
        hsv[1] = hsv[1].coerceIn(0.1f, 0.85f)
        hsv[2] = if (dark) 0.75f else 1f
        return Color(android.graphics.Color.HSVToColor(hsv)).copy(alpha = alpha)
    }
    val a = if (dark) 0.42f else 0.30f
    return listOf(
        Glow(hue(0f, a), 0.05f, 0.08f, 0.55f),
        Glow(hue(55f, a * 0.8f), 1.0f, 0.42f, 0.5f),
        Glow(hue(-40f, a * 0.9f), 0.1f, 0.95f, 0.55f),
    )
}

/** An opaque [color] surface normally; glass over [backdrop] when an effect is on. Clips to rounded corners of [radius]. */
@Composable
fun Modifier.glassOr(
    color: Color,
    radius: Dp,
    kind: GlassKind = GlassKind.PANEL,
    backdrop: Backdrop? = LocalAppBackdrop.current,
): Modifier {
    val shape = RoundedCornerShape(radius)
    return if (LocalGlass.current == GlassMode.OFF) clip(shape).background(color) else glass(radius, kind, backdrop)
}

/** A card on the screen. With liquid glass: a see-through tint, plus real blur when something moves behind it. */
@Composable
fun Modifier.cardSurface(radius: Dp): Modifier {
    val shape = RoundedCornerShape(radius)
    // Cards lie on the plain background: with blur alone there is nothing under them worth blurring.
    if (LocalGlass.current != GlassMode.LIQUID) return clip(shape).background(Pliko.colors.card)
    val backdrop = LocalCardBackdrop.current
    if (backdrop != null) return glass(radius, GlassKind.CARD, backdrop)
    return clip(shape).background(Pliko.colors.card).glassRim(radius)
}

/** @param line for a bar that spans the whole width: draw only this edge (towards the content), not a frame. */
@Composable
fun Modifier.glass(radius: Dp, kind: GlassKind, backdrop: Backdrop?, line: Alignment.Vertical? = null): Modifier {
    val mode = LocalGlass.current
    val colors = Pliko.colors
    val shape = RoundedCornerShape(radius)
    if (backdrop == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
        val solid = if (kind == GlassKind.CARD) colors.card else colors.cardSolid.copy(alpha = 0.95f)
        return clip(shape).background(solid).glassEdge(radius, line)
    }
    val layer = rememberGraphicsLayer()
    val self = remember { GlassSelf() }
    val effects = remember(mode) { EffectCache(mode) }
    val tint = glassTint(mode, kind, colors.isDark)
    val strength = LocalBlurStrength.current
    val shot = windowShot()
    // Menus and dialogs open with a scale animation of their window: line up with the content behind once they settle.
    LaunchedEffect(kind) {
        if (kind == GlassKind.PANEL) for (wait in longArrayOf(32, 100, 200)) { delay(wait); self.tick++ }
    }
    return onGloballyPositioned { self.coordinates = it; self.tick++ }
        .clip(shape)
        .drawBehind {
            // Read here, so a change redraws only this surface.
            self.tick
            val picture = shot?.value
            if (shot == null) backdrop.tick
            val source = backdrop.coordinates
            val own = self.coordinates
            drawRect(colors.background)
            val ready = if (shot != null) picture != null
            else backdrop.recorded && !backdrop.layer.isReleased && source?.isAttached == true
            if (ready && own?.isAttached == true && size.width >= 1f && size.height >= 1f) {
                val sourceAt = picture?.at ?: source!!.positionOnScreen()
                val sourceSize = picture?.size ?: source!!.size
                val blur = when {
                    mode == GlassMode.BLUR -> (MAX_BLUR * (strength / 100f)).toPx()
                    kind == GlassKind.PANEL -> 10.dp.toPx()
                    kind == GlassKind.BAR -> 8.dp.toPx()
                    else -> 5.dp.toPx()
                }
                // A margin around the surface, so the blur at its edge sees what is really next to it. It ends where
                // the content ends (screen edges), otherwise the plain background would bleed in as a pale fringe.
                val pad = ceil(blur * 1.5f)
                val offset = own.positionOnScreen() - sourceAt
                val left = offset.x.coerceIn(0f, pad)
                val top = offset.y.coerceIn(0f, pad)
                val right = (sourceSize.width - offset.x - size.width).coerceIn(0f, pad)
                val bottom = (sourceSize.height - offset.y - size.height).coerceIn(0f, pad)
                layer.renderEffect = effects.get(size, left, top, blur, radius.toPx(), density)
                layer.record(size = IntSize(ceil(size.width + left + right).toInt(), ceil(size.height + top + bottom).toInt())) {
                    drawRect(colors.background)
                    translate(left - offset.x, top - offset.y) {
                        if (picture != null) drawImage(picture.image, dstSize = picture.size) else drawLayer(backdrop.layer)
                    }
                }
                translate(-left, -top) { drawLayer(layer) }
            }
            drawRect(tint)
        }
        .glassEdge(radius, line)
}

/** The app's window as it was on the screen, for glass in another window. */
private class WindowShot(val image: ImageBitmap, val at: Offset, val size: IntSize)

/**
 * Menus and dialogs live in their own window. Drawing the app's live layers there too would render everything twice,
 * so they get a still picture of the app's window: it can't be used while they are open anyway.
 * null = this surface is in the app's own window.
 */
@Composable
private fun windowShot(): State<WindowShot?>? {
    val view = LocalView.current
    val window = remember(view) {
        generateSequence(view.context) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<Activity>().firstOrNull()?.window
    }
    val decor = window?.peekDecorView()
    val shot = remember(view) { mutableStateOf<WindowShot?>(null) }
    if (decor == null || view.rootView === decor) return null
    val configuration = LocalConfiguration.current
    LaunchedEffect(view, configuration) {
        // Right after a rotation the window may have nothing to copy yet.
        for (wait in longArrayOf(0, 100, 300)) {
            delay(wait)
            copyWindow(window, decor)?.let { shot.value = it; return@LaunchedEffect }
        }
    }
    return shot
}

/** Half the size is plenty for something that gets blurred. */
private suspend fun copyWindow(window: Window, decor: View): WindowShot? {
    if (decor.width < 2 || decor.height < 2) return null
    val at = IntArray(2).also { decor.getLocationOnScreen(it) }
    val size = IntSize(decor.width, decor.height)
    val bitmap = Bitmap.createBitmap(size.width / 2, size.height / 2, Bitmap.Config.ARGB_8888)
    val copied = suspendCancellableCoroutine { done ->
        // Throws when the window has no surface (the app is just going to the background).
        runCatching {
            PixelCopy.request(window, bitmap, { result -> done.resume(result == PixelCopy.SUCCESS) }, Handler(Looper.getMainLooper()))
        }.onFailure { done.resume(false) }
    }
    return if (copied) WindowShot(bitmap.asImageBitmap(), Offset(at[0].toFloat(), at[1].toFloat()), size) else null
}

/** At 100 %; the default 50 % is 24 dp. */
private val MAX_BLUR = 48.dp

private class GlassSelf {
    var coordinates: LayoutCoordinates? = null
    var tick by mutableIntStateOf(0)
}

private fun glassTint(mode: GlassMode, kind: GlassKind, dark: Boolean): Color {
    // On the plain light grey a see-through white card would hardly stand out.
    if (kind == GlassKind.CARD && !dark && !GlassState.wallpaper) return Color.White.copy(alpha = 0.88f)
    val alpha = when (kind) {
        GlassKind.BAR -> if (mode == GlassMode.BLUR) 0.62f else 0.58f
        GlassKind.PANEL -> if (mode == GlassMode.BLUR) 0.74f else 0.64f
        GlassKind.CARD -> if (mode == GlassMode.BLUR) 0.58f else 0.44f
    }
    return if (dark) Color(0xFF1C1C1E).copy(alpha = (alpha + 0.04f)) else Color.White.copy(alpha = alpha)
}

@Composable
private fun Modifier.glassEdge(radius: Dp, line: Alignment.Vertical?): Modifier {
    if (line == null) return glassRim(radius)
    val color = if (Pliko.colors.isDark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.09f)
    return drawWithContent {
        drawContent()
        val h = 0.5.dp.toPx().coerceAtLeast(1f)
        drawRect(color, Offset(0f, if (line == Alignment.Top) 0f else size.height - h), Size(size.width, h))
    }
}

/** The lit edge of the glass: a hairline for blur, a brighter line catching light in two corners for liquid glass. */
@Composable
private fun Modifier.glassRim(radius: Dp): Modifier {
    val dark = Pliko.colors.isDark
    val shape = RoundedCornerShape(radius)
    // A white edge can't be seen on the plain light background.
    if (!dark && !GlassState.wallpaper) return border(if (LocalGlass.current == GlassMode.LIQUID) 1.dp else 0.5.dp, Color.Black.copy(alpha = 0.09f), shape)
    return if (LocalGlass.current == GlassMode.LIQUID) {
        val k = if (dark) 0.5f else 1f
        border(
            1.dp,
            Brush.linearGradient(
                0f to Color.White.copy(alpha = 0.95f * k),
                0.35f to Color.White.copy(alpha = 0.18f * k),
                0.65f to Color.White.copy(alpha = 0.14f * k),
                1f to Color.White.copy(alpha = 0.7f * k),
            ),
            shape,
        )
    } else {
        border(0.5.dp, if (dark) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.6f), shape)
    }
}

/** RenderEffects are rebuilt only when the surface changes size. */
@RequiresApi(Build.VERSION_CODES.S)
private class EffectCache(private val mode: GlassMode) {
    private var key: List<Float>? = null
    private var effect: RenderEffect? = null

    fun get(size: Size, left: Float, top: Float, blur: Float, radius: Float, density: Float): RenderEffect {
        val k = listOf(size.width, size.height, left, top, blur, radius, density)
        effect?.let { if (key == k) return it }
        // Colours behind frosted glass look washed out: bring some saturation back.
        val vivid = AndroidRenderEffect.createColorFilterEffect(
            ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(if (mode == GlassMode.LIQUID) 1.4f else 1.6f) }),
            AndroidRenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP),
        )
        val out = if (mode == GlassMode.LIQUID && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            lens(vivid, size, left, top, radius, density)
        } else {
            vivid
        }
        return out.asComposeRenderEffect().also { effect = it; key = k }
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun lens(input: AndroidRenderEffect, size: Size, left: Float, top: Float, radius: Float, density: Float): AndroidRenderEffect {
    val shader = RuntimeShader(LENS)
    shader.setFloatUniform("size", size.width, size.height)
    shader.setFloatUniform("pad", left, top)
    shader.setFloatUniform("radius", minOf(radius, size.minDimension / 2f))
    shader.setFloatUniform("edge", minOf(18f * density, size.minDimension / 2f))
    shader.setFloatUniform("bend", minOf(30f * density, size.minDimension * 0.6f))
    return AndroidRenderEffect.createChainEffect(AndroidRenderEffect.createRuntimeShaderEffect(shader, "content"), input)
}

/**
 * Bends the picture near the edge of a rounded rectangle like a thick drop of glass: the closer to the edge, the
 * further inside it samples; red and blue bend a little differently, which leaves a faint coloured fringe.
 */
private const val LENS = """
uniform shader content;
uniform float2 size;
uniform float2 pad;
uniform float radius;
uniform float edge;
uniform float bend;

half4 main(float2 xy) {
    float2 h = size * 0.5;
    float2 p = xy - pad - h;
    float2 q = abs(p) - h + float2(radius);
    float d = min(max(q.x, q.y), 0.0) + length(max(q, float2(0.0))) - radius;
    float e = clamp(1.0 + d / edge, 0.0, 1.0);
    if (e <= 0.0) return content.eval(xy);
    float2 n = (q.x > 0.0 && q.y > 0.0) ? normalize(q) : (q.x > q.y ? float2(1.0, 0.0) : float2(0.0, 1.0));
    n *= float2(p.x < 0.0 ? -1.0 : 1.0, p.y < 0.0 ? -1.0 : 1.0);
    float k = 1.0 - sqrt(max(0.0, 1.0 - e * e));
    float2 o = -n * k * bend;
    half4 mid = content.eval(xy + o);
    half red = content.eval(xy + o * 1.12).r;
    half blue = content.eval(xy + o * 0.88).b;
    half glow = half(0.10 * e * e * e);
    return half4(min(half3(red, mid.g, blue) + glow, half3(1.0)), 1.0);
}
"""
