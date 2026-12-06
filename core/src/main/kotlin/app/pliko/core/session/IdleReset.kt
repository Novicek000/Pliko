package app.pliko.core.session

/**
 * Decides whether Pliko should open on its home screen when it comes back to the foreground:
 * after an hour in the background with nothing to do. A file operation that was still running
 * keeps the place; the hour then counts from when the operation ended.
 */
object IdleReset {
    const val IDLE_MS = 60 * 60 * 1000L

    /**
     * @param leftAt when the app went to the background (monotonic clock, ms)
     * @param lastWorkEndedAt when the last file operation ended (same clock, 0 = never)
     * @param busy a file operation is running right now
     */
    fun shouldReset(leftAt: Long, lastWorkEndedAt: Long, now: Long, busy: Boolean, idleMs: Long = IDLE_MS): Boolean {
        if (busy || leftAt <= 0L) return false
        val idleSince = maxOf(leftAt, lastWorkEndedAt)
        return now - idleSince >= idleMs
    }
}
