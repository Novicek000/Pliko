package app.pliko.ui.intro

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser

val LogoBlue = Color(0xFF2F80ED)
val LogoTile = Color(0xFFE8F4FF)

private const val FOLDER = "M22,34a6,6 0,0 1,6 -6h14l6,6h20a6,6 0,0 1,6 6v24a6,6 0,0 1,-6 6H28a6,6 0,0 1,-6 -6z"

private fun seg(t: Float, from: Float, to: Float) = ((t - from) / (to - from)).coerceIn(0f, 1f)

/** Overshooting ease (like a spring) for the pop-in steps. */
private fun back(x: Float): Float {
    val c1 = 1.70158f
    val c3 = c1 + 1
    return 1 + c3 * (x - 1) * (x - 1) * (x - 1) + c1 * (x - 1) * (x - 1)
}

/**
 * The Pliko icon (blue folder with network nodes) drawn in stages:
 * [progress] 0 → 1 pops the tile in, grows the folder, draws the links and the nodes.
 */
@Composable
fun AnimatedLogo(progress: Float, modifier: Modifier = Modifier, tile: Boolean = true) {
    val folder = remember { PathParser().parsePathString(FOLDER).toPath() }
    Canvas(modifier) {
        val unit = size.minDimension / 108f
        val p = progress
        scale(unit, unit, pivot = Offset.Zero) {
            if (tile) {
                val t = back(seg(p, 0f, 0.35f))
                withTransform({ scale(t, t, pivot = Offset(54f, 54f)) }) {
                    drawRoundRect(LogoTile, Offset(0f, 0f), Size(108f, 108f), CornerRadius(26f, 26f), alpha = seg(p, 0f, 0.15f))
                }
            }
            translate(6f, 5f) {
                val f = back(seg(p, 0.2f, 0.55f))
                withTransform({ scale(f, f, pivot = Offset(48f, 62f)) }) {
                    drawPath(folder, LogoBlue, alpha = seg(p, 0.2f, 0.3f))
                }
                val center = Offset(48f, 50f)
                val nodes = listOf(Offset(34f, 60f), Offset(62f, 60f), Offset(62f, 42f))
                nodes.forEachIndexed { i, n ->
                    val l = seg(p, 0.45f + i * 0.06f, 0.7f + i * 0.06f)
                    if (l > 0f) drawLine(Color.White, center, center + (n - center) * l, strokeWidth = 2.5f, cap = StrokeCap.Round)
                }
                val c = back(seg(p, 0.4f, 0.6f))
                if (c > 0f) drawCircle(Color.White, 5f * c, center)
                nodes.forEachIndexed { i, n ->
                    val r = back(seg(p, 0.62f + i * 0.06f, 0.85f + i * 0.05f))
                    if (r > 0f) drawCircle(Color.White, 3.5f * r, n)
                }
            }
        }
    }
}

private const val HAT = "M-26,-2C-25,-24 -13,-41 6,-41C25,-41 38,-29 42,-11L34,-9C32,-17 28,-22 23,-24C26,-17 26,-10 26,-2Z"
private const val HAT_FOLD = "M23,-24C16,-28 9,-29 3,-28"

/**
 * Santa hat for the logo tile, tilted on its top edge; give it the logo's own size (it reaches above it).
 * [progress] 0 → 1 drops it onto the tile.
 */
@Composable
fun SantaHat(progress: Float, modifier: Modifier = Modifier) {
    val hat = remember { PathParser().parsePathString(HAT).toPath() }
    val fold = remember { PathParser().parsePathString(HAT_FOLD).toPath() }
    Canvas(modifier) {
        if (progress <= 0f) return@Canvas
        val unit = size.minDimension / 108f
        val alpha = (progress * 2f).coerceIn(0f, 1f)
        val edge = Color(0xFFC9D6E6)
        withTransform({
            scale(unit, unit, pivot = Offset.Zero)
            translate(38f, 8f - 40f * (1f - progress))
            rotate(-14f, pivot = Offset.Zero)
        }) {
            drawPath(hat, Color(0xFFD92D2D), alpha = alpha)
            drawPath(fold, Color(0xFFA81E1E), alpha = alpha, style = Stroke(2.5f, cap = StrokeCap.Round))
            // The fur is white like the tile, so it gets a thin outline.
            val fur = CornerRadius(8f, 8f)
            drawRoundRect(Color.White, Offset(-32f, -8f), Size(64f, 16f), fur, alpha = alpha)
            drawRoundRect(edge, Offset(-32f, -8f), Size(64f, 16f), fur, alpha = alpha, style = Stroke(1.5f))
            drawCircle(Color.White, 8.5f, Offset(39f, -7f), alpha = alpha)
            drawCircle(edge, 8.5f, Offset(39f, -7f), alpha = alpha, style = Stroke(1.5f))
        }
    }
}
