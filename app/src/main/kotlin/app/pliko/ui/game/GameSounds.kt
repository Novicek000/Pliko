package app.pliko.ui.game

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Sound effects for the hidden game, synthesised on the fly (no audio files shipped):
 * each effect is rendered to a small WAV in the cache and played through a SoundPool.
 */
class GameSounds(context: Context) : AutoCloseable {
    enum class Fx { SHOOT, HIT, PLAYER_HIT, STEP_A, STEP_B, LEVEL, BONUS, GAME_OVER, START }

    private val rate = 22050
    private val pool = SoundPool.Builder()
        .setMaxStreams(8)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
        .build()
    private val ids = HashMap<Fx, Int>()
    var muted = false

    init {
        val dir = File(context.cacheDir, "game_fx").apply { mkdirs() }
        Fx.entries.forEach { fx ->
            val f = File(dir, "${fx.name.lowercase()}_v1.wav")
            if (!f.exists() || f.length() < 100) writeWav(f, render(fx))
            ids[fx] = pool.load(f.absolutePath, 1)
        }
    }

    fun play(fx: Fx, volume: Float = 1f, pitch: Float = 1f) {
        if (muted) return
        ids[fx]?.let { pool.play(it, volume, volume, 1, 0, pitch.coerceIn(0.5f, 2f)) }
    }

    override fun close() = pool.release()

    // ------------------------------------------------------------------ synthesis

    private fun render(fx: Fx): FloatArray = when (fx) {
        // Bright "pew": square wave sweeping down quickly.
        Fx.SHOOT -> tone(0.11f) { t, i -> square(sweep(t, 0.11f, 1250f, 380f), i) * decay(t, 0.11f, 3f) * 0.35f }
        // Crunchy burst: noise with a falling pitched blip on top.
        Fx.HIT -> tone(0.22f) { t, i -> (noise() * 0.6f + square(sweep(t, 0.22f, 520f, 90f), i) * 0.4f) * decay(t, 0.22f, 5f) * 0.5f }
        // Heavy hit on the ship: long low sweep and rumble.
        Fx.PLAYER_HIT -> tone(0.6f) { t, i -> (tri(sweep(t, 0.6f, 320f, 45f), i) * 0.6f + noise() * 0.4f) * decay(t, 0.6f, 3.5f) * 0.6f }
        // Soft marching thuds, two pitches.
        Fx.STEP_A -> tone(0.07f) { t, i -> tri(180f, i) * decay(t, 0.07f, 6f) * 0.5f }
        Fx.STEP_B -> tone(0.07f) { t, i -> tri(150f, i) * decay(t, 0.07f, 6f) * 0.5f }
        // Rising arpeggio.
        Fx.LEVEL -> notes(listOf(523f, 659f, 784f, 1047f, 1319f), 0.08f)
        // Warbling bonus.
        Fx.BONUS -> tone(0.35f) { t, i -> square(880f + 220f * sin(2 * PI * 18 * t).toFloat(), i) * decay(t, 0.35f, 2f) * 0.25f }
        // Falling minor phrase.
        Fx.GAME_OVER -> notes(listOf(440f, 392f, 349f, 311f, 233f), 0.16f, wave = ::tri)
        Fx.START -> notes(listOf(392f, 523f, 659f), 0.07f)
    }

    private var phase = 0.0
    private fun tone(seconds: Float, fn: (t: Float, i: Int) -> Float): FloatArray {
        phase = 0.0
        val n = (rate * seconds).toInt()
        return FloatArray(n) { i -> fn(i / rate.toFloat(), i) }
    }

    private fun notes(freqs: List<Float>, each: Float, wave: (Float, Int) -> Float = ::square): FloatArray {
        val parts = freqs.map { f -> tone(each) { t, i -> wave(f, i) * decay(t, each, 2.5f) * 0.3f } }
        return parts.reduce { a, b -> a + b }
    }

    private fun sweep(t: Float, len: Float, from: Float, to: Float) = from + (to - from) * (t / len)
    private fun decay(t: Float, len: Float, k: Float) = exp(-k * t / len)

    /** Oscillators keep a running phase so frequency sweeps stay smooth. */
    private fun advance(freq: Float): Double { phase += freq / rate; phase -= phase.toLong(); return phase }
    private fun square(freq: Float, @Suppress("UNUSED_PARAMETER") i: Int): Float = if (advance(freq) < 0.5) 1f else -1f
    private fun tri(freq: Float, @Suppress("UNUSED_PARAMETER") i: Int): Float { val p = advance(freq).toFloat(); return 4f * kotlin.math.abs(p - 0.5f) - 1f }
    private fun noise() = Random.nextFloat() * 2f - 1f

    private fun writeWav(file: File, samples: FloatArray) {
        val data = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { data.putShort((it.coerceIn(-1f, 1f) * 32000).toInt().toShort()) }
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + data.capacity()); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1); putInt(rate); putInt(rate * 2); putShort(2); putShort(16)
            put("data".toByteArray()); putInt(data.capacity())
        }
        FileOutputStream(file).use { it.write(header.array()); it.write(data.array()) }
    }
}
