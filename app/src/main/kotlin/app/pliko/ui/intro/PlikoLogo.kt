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
