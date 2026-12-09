package io.fastpix.data.domain.wallclock

/**
 * The view's watch time: how long it has been running (playing, buffering or starting up) since
 * it began, not counting pauses. Measured from a monotonic clock, so it is exact to the
 * millisecond: counting fixed ticks lost the part-tick at every pause and drifted behind
 */
object ViewWatchCounter {
    private val lock = Any()
    private var accumulatedMs = 0L
    /** When the running stretch began, in [nowMs] time; null while paused */
    private var runningSinceMs: Long? = null

    val value: Long
        get() = synchronized(lock) { accumulatedMs + runningMs() }

    fun start() = synchronized(lock) {
        if (runningSinceMs == null) runningSinceMs = nowMs()
    }

    fun pause() = synchronized(lock) {
        accumulatedMs += runningMs()
        runningSinceMs = null
    }

    /** Back to zero; a counter that was running keeps running from here */
    fun reset() = synchronized(lock) {
        accumulatedMs = 0L
        if (runningSinceMs != null) runningSinceMs = nowMs()
    }

    fun destroy() = synchronized(lock) {
        accumulatedMs = 0L
        runningSinceMs = null
    }

    private fun runningMs(): Long = runningSinceMs?.let { (nowMs() - it).coerceAtLeast(0L) } ?: 0L

    private fun nowMs(): Long = System.nanoTime() / 1_000_000L
}
