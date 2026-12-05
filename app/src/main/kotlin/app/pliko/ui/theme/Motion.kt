package app.pliko.ui.theme

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.GraphicsLayerScope
import app.pliko.data.AnimationStyle

/** The user's animation choice: style, speed (1 = normal, 2 = twice as fast) and an off switch. */
data class Motion(val style: AnimationStyle = AnimationStyle.SLIDE, val speed: Float = 1f, val enabled: Boolean = true) {
    /** [base] milliseconds adjusted to the chosen speed. */
    fun ms(base: Int): Int = if (!enabled) 0 else (base / speed.coerceIn(0.5f, 2f)).toInt()

    /** Transition between two screens; [forward] when going deeper (opening), false when going back. */
    fun screen(forward: Boolean): ContentTransform {
        if (!enabled) return EnterTransition.None togetherWith ExitTransition.None
        val dir = if (forward) 1 else -1
        return when (style) {
            AnimationStyle.FLOW -> ContentTransform(
                slideInHorizontally(tween(ms(360), easing = Emphasized)) { dir * it / 6 } +
                    fadeIn(tween(ms(260), delayMillis = ms(40))) +
                    scaleIn(tween(ms(360), easing = Emphasized), initialScale = 0.97f),
                slideOutHorizontally(tween(ms(260), easing = FastOutSlowInEasing)) { -dir * it / 10 } +
                    fadeOut(tween(ms(160))),
            )
            AnimationStyle.SLIDE -> ContentTransform(
                slideInHorizontally(tween(ms(340), easing = Emphasized)) { if (forward) it else -it / 3 },
                slideOutHorizontally(tween(ms(340), easing = Emphasized)) { if (forward) -it / 3 else it } +
                    fadeOut(tween(ms(340)), targetAlpha = 0.6f),
                targetContentZIndex = if (forward) 1f else -1f,
            )
            AnimationStyle.ZOOM -> ContentTransform(
                scaleIn(tween(ms(320), easing = Emphasized), initialScale = if (forward) 0.86f else 1.08f) +
                    fadeIn(tween(ms(240), delayMillis = ms(30))),
                scaleOut(tween(ms(260), easing = FastOutSlowInEasing), targetScale = if (forward) 1.06f else 0.9f) +
                    fadeOut(tween(ms(180))),
            )
            AnimationStyle.LIFT -> ContentTransform(
                slideInVertically(tween(ms(340), easing = Emphasized)) { if (forward) it / 7 else -it / 14 } +
                    fadeIn(tween(ms(260))),
                slideOutVertically(tween(ms(240), easing = FastOutSlowInEasing)) { if (forward) -it / 18 else it / 9 } +
                    fadeOut(tween(ms(180))),
            )
            AnimationStyle.CLASSIC -> fadeIn(tween(ms(220))) togetherWith fadeOut(tween(ms(90)))
        }
    }

    /**
     * Folder change inside a list: content appears with [t] going 0 → 1 (no exit, the old list is gone already).
     * [width]/[height] are the list size in pixels.
     */
    fun GraphicsLayerScope.folderEnter(t: Float, forward: Boolean, width: Float, height: Float) {
        val r = 1f - t
        val dir = if (forward) 1f else -1f
        when (style) {
            AnimationStyle.FLOW -> { translationX = dir * width * 0.10f * r; alpha = t; val s = 1f - 0.02f * r; scaleX = s; scaleY = s }
            AnimationStyle.SLIDE -> { translationX = dir * width * r }
            AnimationStyle.ZOOM -> { val s = if (forward) 1f - 0.08f * r else 1f + 0.06f * r; scaleX = s; scaleY = s; alpha = t }
            AnimationStyle.LIFT -> { translationY = dir * height * 0.06f * r; alpha = t }
            AnimationStyle.CLASSIC -> { alpha = t }
        }
    }

    fun folderDuration(): Int = when (style) {
        AnimationStyle.SLIDE -> ms(300)
        AnimationStyle.CLASSIC -> ms(200)
        else -> ms(320)
    }

    companion object {
        val Emphasized = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    }
}

val LocalMotion = staticCompositionLocalOf { Motion() }
