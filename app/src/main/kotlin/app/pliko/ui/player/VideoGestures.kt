package app.pliko.ui.player

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.provider.Settings
import android.view.Window
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.BrightnessHigh
import androidx.compose.material.icons.filled.BrightnessLow
import androidx.compose.material.icons.filled.BrightnessMedium
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pliko.R
import app.pliko.ui.theme.Pliko
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** What a vertical swipe on the video changes: left half brightness, right half volume. */
enum class LevelKind { BRIGHTNESS, VOLUME }

/**
 * Reads and sets the player window's brightness and the media volume.
 *
 * Brightness swiped all the way down turns into automatic brightness ([autoBrightness]): the window drops
 * its own override, so with adaptive brightness on in the system the screen follows the system again.
 * With adaptive brightness off the player follows the light sensor itself.
 */
class VideoLevels(private val context: Context, private val window: Window?, private val allowAuto: Boolean = true) {
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val maxVolume = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    private val sensors = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private var sensorOn = false
    private var smoothed = -1f

    /** True while brightness is automatic (swiped to the bottom). Starts true: the system decides. */
    var autoBrightness = true
        private set

    private val lightListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (!autoBrightness) return
            val target = luxToBrightness(event.values.firstOrNull() ?: return)
            // Smooth the changes so the picture does not flicker with every shadow.
            smoothed = if (smoothed < 0f) target else smoothed + (target - smoothed) * 0.2f
            applyWindow(smoothed)
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private fun systemAdaptive(): Boolean = runCatching {
        Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE) ==
            Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
    }.getOrDefault(false)

    private fun systemLevel(): Float =
        runCatching { Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f }
            .getOrDefault(0.5f).coerceIn(0f, 1f)

    private fun applyWindow(value: Float) {
        window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = value } }
    }

    fun read(kind: LevelKind): Float = when (kind) {
        LevelKind.BRIGHTNESS -> {
            val own = window?.attributes?.screenBrightness ?: -1f
            if (own >= 0f) own else systemLevel()
        }
        LevelKind.VOLUME -> audio.getStreamVolume(AudioManager.STREAM_MUSIC) / maxVolume.toFloat()
    }

    /** Brightness stays only while the player is open (it belongs to the player's window). */
    fun set(kind: LevelKind, level: Float) {
        when (kind) {
            LevelKind.BRIGHTNESS -> if (level <= 0f && allowAuto) startAuto() else {
                stopAuto()
                applyWindow(level.coerceIn(0.01f, 1f))
            }
            LevelKind.VOLUME -> {
                val v = (level * maxVolume).roundToInt().coerceIn(0, maxVolume)
                if (v != audio.getStreamVolume(AudioManager.STREAM_MUSIC)) runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0) }
            }
        }
    }

    private fun startAuto() {
        if (autoBrightness) return
        autoBrightness = true
        if (systemAdaptive()) {
            applyWindow(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
            return
        }
        val light = sensors?.getDefaultSensor(Sensor.TYPE_LIGHT)
        if (light == null) {
            applyWindow(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
            return
        }
        smoothed = -1f
        sensorOn = sensors.registerListener(lightListener, light, SensorManager.SENSOR_DELAY_NORMAL)
        if (!sensorOn) applyWindow(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
    }

    private fun stopAuto() {
        autoBrightness = false
        if (sensorOn) {
            sensors?.unregisterListener(lightListener)
            sensorOn = false
        }
    }

    /** Stops listening to the light sensor; call when the player closes. */
    fun release() = stopAuto()

    companion object {
        /** Roughly like phones' adaptive curves: dark room ~5 %, office ~45 %, daylight 100 %. */
        fun luxToBrightness(lux: Float): Float {
            val l = kotlin.math.log10(lux.coerceAtLeast(0f) + 1f)
            return (0.05f + l / 4.3f * 0.95f).coerceIn(0.05f, 1f)
        }
    }
}

/** Pill in the middle of the screen with the brightness or volume level while swiping. */
@Composable
fun LevelIndicator(visible: Boolean, kind: LevelKind, level: Float, modifier: Modifier = Modifier, auto: Boolean = false) {
    AnimatedVisibility(
        visible,
        enter = fadeIn(tween(150)) + scaleIn(tween(200), initialScale = 0.85f),
        exit = fadeOut(tween(300)) + scaleOut(tween(300), targetScale = 0.9f),
        modifier = modifier,
    ) {
        val shown by animateFloatAsState(level, tween(90), label = "level")
        Column(
            Modifier.clip(RoundedCornerShape(28.dp)).background(Color.Black.copy(alpha = 0.6f))
                .padding(horizontal = 14.dp, vertical = 16.dp).testTag("video_level_hud"),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                if (auto) stringResource(R.string.player_brightness_auto) else "${(level * 100).roundToInt()}", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                style = TextStyle(fontFeatureSettings = "tnum"), modifier = Modifier.testTag("video_level_value"),
            )
            Spacer(Modifier.height(10.dp))
            Box(Modifier.width(8.dp).height(150.dp).clip(RoundedCornerShape(4.dp)).background(Color.White.copy(alpha = 0.25f))) {
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(shown.coerceIn(0f, 1f))
                        .clip(RoundedCornerShape(4.dp)).background(Pliko.colors.accent),
                )
            }
            Spacer(Modifier.height(12.dp))
            val icon = when (kind) {
                LevelKind.BRIGHTNESS -> when {
                    auto -> Icons.Default.BrightnessAuto
                    level < 0.34f -> Icons.Default.BrightnessLow
                    level < 0.67f -> Icons.Default.BrightnessMedium
                    else -> Icons.Default.BrightnessHigh
                }
                LevelKind.VOLUME -> when {
                    level <= 0f -> Icons.AutoMirrored.Filled.VolumeOff
                    level < 0.5f -> Icons.AutoMirrored.Filled.VolumeDown
                    else -> Icons.AutoMirrored.Filled.VolumeUp
                }
            }
            Icon(
                icon, stringResource(if (kind == LevelKind.BRIGHTNESS) R.string.player_brightness else R.string.player_volume),
                tint = Color.White, modifier = Modifier.size(24.dp),
            )
        }
    }
}

/**
 * Double-tap feedback: a light arc on the tapped side with a ripple from the finger, three arrows
 * running towards the seek direction and the seconds skipped in this series of taps.
 * [tap] changes with every tap so the animation restarts.
 */
@Composable
fun SeekHint(visible: Boolean, side: Int, seconds: Int, tap: Int, at: Offset, modifier: Modifier = Modifier) {
    val ripple = remember { Animatable(0f) }
    val arrows = remember { Animatable(0f) }
    LaunchedEffect(tap) {
        if (tap == 0) return@LaunchedEffect
        ripple.snapTo(0f)
        arrows.snapTo(0f)
        coroutineScope {
            launch { ripple.animateTo(1f, tween(550, easing = LinearOutSlowInEasing)) }
            launch { arrows.animateTo(1f, tween(600)) }
        }
    }
    AnimatedVisibility(visible, enter = fadeIn(tween(120)), exit = fadeOut(tween(350)), modifier = modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize().testTag("video_seek_hint")) {
            val right = side > 0
            val bandWidth = maxWidth * 0.4f
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width * 0.4f
                val h = size.height
                // A large oval reaching past the screen edge, like a bubble from that side.
                val oval = Path().apply {
                    addOval(
                        androidx.compose.ui.geometry.Rect(
                            Offset(if (right) size.width - w else -w, -h * 0.2f), Size(w * 2, h * 1.4f),
                        ),
                    )
                }
                clipPath(oval) {
                    drawRect(Color.White.copy(alpha = 0.12f))
                    val p = ripple.value
                    if (p < 1f) drawCircle(Color.White.copy(alpha = 0.22f * (1f - p)), radius = w * 1.3f * p, center = at)
                }
            }
            Column(
                Modifier.align(if (right) Alignment.CenterEnd else Alignment.CenterStart).width(bandWidth),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
                    for (i in 0 until 3) {
                        // The lit arrow moves in the seek direction: → for forward, ← for back.
                        val order = if (right) i else 2 - i
                        val phase = arrows.value * 3f - order
                        val alpha = if (phase in 0f..1.4f) 1f else 0.3f
                        Icon(
                            Icons.Default.PlayArrow, null, tint = Color.White.copy(alpha = alpha),
                            modifier = Modifier.size(26.dp).rotate(if (right) 0f else 180f),
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.player_seconds, seconds), color = Color.White, fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("video_seek_seconds"),
                )
            }
        }
    }
}
