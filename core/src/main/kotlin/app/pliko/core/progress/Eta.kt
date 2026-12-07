package app.pliko.core.progress

/**
 * Estimates the time left of an operation from its progress fraction (0..1).
 *
 * The speed comes from the last [windowMs] of samples, so it follows slow and fast phases (many
 * small files, then one big one), and the shown value is smoothed so it does not jump around.
 * Returns null until there is enough data: at least [warmupMs] running and 1 % done.
 */
class Eta(
    private val clock: () -> Long = System::currentTimeMillis,
    private val windowMs: Long = 8_000,
    private val warmupMs: Long = 1_500,
) {
    private val times = ArrayDeque<Long>()
    private val fractions = ArrayDeque<Float>()
    private var startedAt = -1L
    private var shown: Double? = null
    private var shownAt = 0L

    fun reset() {
        times.clear(); fractions.clear(); startedAt = -1L; shown = null
    }

    /** Feeds the current [fraction] (null = unknown) and returns the remaining milliseconds, or null. */
    fun update(fraction: Float?): Long? {
        val now = clock()
        if (fraction == null) return null
        val f = fraction.coerceIn(0f, 1f)
        if (startedAt < 0) startedAt = now
        if (fractions.isNotEmpty() && f < fractions.last()) reset().also { startedAt = now }
        times.addLast(now); fractions.addLast(f)
        // Keep one sample older than the window, so the rate always spans the whole window.
        while (times.size > 2 && now - times[1] >= windowMs) { times.removeFirst(); fractions.removeFirst() }
        if (f >= 1f) return 0L
        if (now - startedAt < warmupMs || f < 0.01f) return shownValue(now)
        val dt = now - times.first()
        val df = f - fractions.first()
        if (dt <= 0 || df <= 0f) return shownValue(now)
        val estimate = (1f - f) / df * dt
        val previous = shown?.let { (it - (now - shownAt)).coerceAtLeast(0.0) }
        shown = if (previous == null) estimate.toDouble() else previous + (estimate - previous) * 0.25
        shownAt = now
        return shown!!.toLong()
    }

    /** No new speed info: keep counting the last estimate down. */
    private fun shownValue(now: Long): Long? {
        val s = shown ?: return null
        val v = (s - (now - shownAt)).coerceAtLeast(0.0)
        shown = v; shownAt = now
        return v.toLong()
    }

    companion object {
        /**
         * Splits [ms] for display, rounded so it does not flicker: under a minute in 5 s steps
         * (1 s steps under 10 s), under 10 min as minutes + 10 s steps, then whole minutes, from an
         * hour on hours + minutes. Returns (hours, minutes, seconds).
         */
        fun parts(ms: Long): Triple<Long, Long, Long> {
            val s = (ms + 999) / 1000
            val r = when {
                s < 10 -> s.coerceAtLeast(1)
                s < 60 -> (s + 4) / 5 * 5
                s < 600 -> (s + 9) / 10 * 10
                else -> (s + 59) / 60 * 60
            }
            return Triple(r / 3600, r % 3600 / 60, r % 60)
        }
    }
}
