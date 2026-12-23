package app.pliko.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.pliko.data.ThemeMode

@Immutable
data class PlikoColors(
    val background: Color,
    val card: Color,
    val search: Color,
    val text: Color,
    val textSecondary: Color,
    val divider: Color,
    val accent: Color,
    val onAccent: Color,
    val selection: Color,
    val isDark: Boolean,
    /** [card] for places that must stay opaque; differs only while a glass effect makes cards see-through. */
    val cardSolid: Color = card,
)

val LocalPlikoColors = staticCompositionLocalOf {
    lightPliko(Color(0xFF1A6EF5))
}

/** Palette offered in Settings → Accent colour. */
val AccentPalette: List<Color> = listOf(
    Color(0xFF1A6EF5), // blue (default, like the original)
    Color(0xFF0A9DD9), // sky
    Color(0xFF00A88F), // teal
    Color(0xFF2EB84F), // green
    Color(0xFFF2A60D), // amber
    Color(0xFFF26B1D), // orange
    Color(0xFFE5383B), // red
    Color(0xFFE0457B), // pink
    Color(0xFF8E4FE8), // purple
    Color(0xFF5B5FE0), // indigo
    Color(0xFF7A8794), // graphite
)

private fun onColor(c: Color): Color {
    val l = 0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue
    return if (l > 0.6f) Color.Black else Color.White
}

fun lightPliko(accent: Color) = PlikoColors(
    background = Color(0xFFF2F2F4),
    card = Color.White,
    search = Color(0xFFE6E6EA),
    text = Color(0xFF111111),
    textSecondary = Color(0xFF7A7A80),
    divider = Color(0x1A000000),
    accent = accent,
    onAccent = onColor(accent),
    selection = accent.copy(alpha = 0.12f),
    isDark = false,
)

fun darkPliko(accent: Color) = PlikoColors(
    background = Color.Black,
    card = Color(0xFF1C1C1E),
    search = Color(0xFF262628),
    text = Color(0xFFF2F2F2),
    textSecondary = Color(0xFF8E8E93),
    divider = Color(0x22FFFFFF),
    accent = accent,
    onAccent = onColor(accent),
    selection = Color(0xFF2C2C2E),
    isDark = true,
)

object CategoryColors {
    val photos = Color(0xFF3D7BF7)
    val videos = Color(0xFF7352F2)
    val audio = Color(0xFFF26B2C)
    val documents = Color(0xFF2E88F5)
    val apk = Color(0xFF2EB84F)
    val archives = Color(0xFFA8825E)
    val downloads = Color(0xFF2EB84F)
    val bluetooth = Color(0xFF2F6FF0)
    val safe = Color(0xFF3949AB)
    val trash = Color(0xFF8E8E93)
    val network = Color(0xFF0A9DD9)
    val cloud = Color(0xFF5B5FE0)
    val system = Color(0xFF607D8B)
    val root = Color(0xFFE5383B)
    val web = Color(0xFF00A88F)
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun PlikoTheme(
    accent: Color,
    mode: ThemeMode,
    tvChoice: Boolean? = null,
    blur: Boolean? = null,
    blurStrength: Int = app.pliko.data.Settings.DEFAULT_BLUR_STRENGTH,
    content: @Composable () -> Unit,
) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val glass = glassMode(androidx.compose.ui.platform.LocalContext.current, blur)
    val solid = if (dark) darkPliko(accent) else lightPliko(accent)
    val colors = when {
        glass == GlassMode.OFF -> solid
        // Cards stay as they are; only the small grey texts get stronger, because on the bars they lie on a blurred picture.
        glass == GlassMode.BLUR -> solid.copy(textSecondary = if (dark) Color(0xFFA6A6AD) else Color(0xFF66666D))
        dark -> solid.copy(card = Color(0xFF3A3A40).copy(alpha = 0.50f), search = Color(0x4D8A8A94), selection = accent.copy(alpha = 0.22f), textSecondary = Color(0xFFA6A6AD))
        else -> solid.copy(card = Color.White.copy(alpha = if (GlassState.wallpaper) 0.60f else 0.88f), search = Color(0x26787880), textSecondary = Color(0xFF56565D))
    }
    val scheme = if (dark) {
        darkColorScheme(
            primary = accent, onPrimary = colors.onAccent, background = colors.background,
            surface = solid.card, onSurface = colors.text, onBackground = colors.text,
            surfaceContainer = solid.card, surfaceContainerHigh = Color(0xFF2C2C2E),
            surfaceContainerHighest = Color(0xFF2C2C2E), secondaryContainer = colors.selection,
            onSurfaceVariant = colors.textSecondary, outline = colors.textSecondary,
        )
    } else {
        lightColorScheme(
            primary = accent, onPrimary = colors.onAccent, background = colors.background,
            surface = solid.card, onSurface = colors.text, onBackground = colors.text,
            surfaceContainer = solid.card, surfaceContainerHigh = Color.White,
            surfaceContainerHighest = Color.White, secondaryContainer = colors.selection,
            onSurfaceVariant = colors.textSecondary, outline = colors.textSecondary,
        )
    }
    val base = Typography()
    val typography = base.copy(
        displaySmall = TextStyle(fontSize = 34.sp, fontWeight = FontWeight.Normal, lineHeight = 40.sp),
        titleLarge = base.titleLarge.copy(fontSize = 22.sp),
        titleMedium = base.titleMedium.copy(fontSize = 18.sp, fontWeight = FontWeight.Medium),
        bodyLarge = base.bodyLarge.copy(fontSize = 17.sp),
        bodyMedium = base.bodyMedium.copy(fontSize = 15.sp),
        bodySmall = base.bodySmall.copy(fontSize = 13.sp),
    )
    val tv = app.pliko.ui.tv.Tv.isTv(androidx.compose.ui.platform.LocalContext.current, tvChoice)
    CompositionLocalProvider(LocalPlikoColors provides colors, LocalGlass provides glass, LocalBlurStrength provides blurStrength, app.pliko.ui.tv.LocalTv provides tv) {
        MaterialTheme(colorScheme = scheme, typography = typography) {
            // Focus (remote, keyboard) must be easy to see: an accent ring on plain clickables and a stronger
            // focus layer on Material buttons. Touch never focuses these, so phones look the same.
            CompositionLocalProvider(
                androidx.compose.foundation.LocalIndication provides app.pliko.ui.tv.FocusRingIndication(accent),
                androidx.compose.material3.LocalRippleConfiguration provides androidx.compose.material3.RippleConfiguration(
                    rippleAlpha = androidx.compose.material.ripple.RippleAlpha(
                        draggedAlpha = 0.16f, focusedAlpha = 0.30f, hoveredAlpha = 0.08f, pressedAlpha = 0.12f,
                    ),
                ),
                content = content,
            )
        }
    }
}

object Pliko {
    val colors: PlikoColors
        @Composable get() = LocalPlikoColors.current
}
