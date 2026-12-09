package io.fastpix.data.domain.tracking

import io.fastpix.data.domain.model.ErrorModel
import io.fastpix.data.utils.Utils

/**
 * Tracks playback timing and failure outcomes for one view: pause intervals, play count,
 * accepted event count, the last rebuffer, and how errors affected the view.
 */
object PlaybackTracker {

    /**
     * playbackFailed: any error after the first playing event, whatever its classification (Model A).
     * The business-exception flags are null until the app classifies an error; an unclassified
     * error never sets them.
     */
    data class ErrorOutcome(
        val playbackFailed: Boolean,
        val playbackBusinessException: Boolean?,
        val startupBusinessException: Boolean?,
    )

    data class Summary(
        val pausedDuration: Long,
        val contentPausedDuration: Long,
        val playedCount: Int,
        val eventCount: Int,
        val lastRebufferStartTime: Long?,
        val errors: ErrorOutcome,
    )

    private val lock = Any()
    private var pauseStartedAt: Long? = null
    private var pauseDuringAd = false
    private var pausedDuration = 0L
    private var contentPausedDuration = 0L
    private var playedCount = 0
    private var acceptedEvents = 0
    private var lastRebufferStartTime: Long? = null
    private var hasStarted = false
    private var seeking = false
    private var pausedBeforeSeek = false
    private var ended = false
    private var playbackFailed = false
    private var playbackBusinessException: Boolean? = null
    private var startupBusinessException: Boolean? = null
    private var heldTimeToFirstFrame: Long? = null

    /** Time to first frame measured on a playing that was not sent; the next playing sent carries it */
    fun holdTimeToFirstFrame(ms: Long) = synchronized(lock) {
        heldTimeToFirstFrame = ms
    }

    fun takeHeldTimeToFirstFrame(): Long? = synchronized(lock) {
        heldTimeToFirstFrame.also { heldTimeToFirstFrame = null }
    }

    fun reset() = synchronized(lock) {
        heldTimeToFirstFrame = null
        pauseStartedAt = null
        pauseDuringAd = false
        pausedDuration = 0L
        contentPausedDuration = 0L
        playedCount = 0
        acceptedEvents = 0
        lastRebufferStartTime = null
        hasStarted = false
        seeking = false
        pausedBeforeSeek = false
        ended = false
        playbackFailed = false
        playbackBusinessException = null
        startupBusinessException = null
    }

    /** A pause reported while seeking, or after the content ended, is not a viewer pause and is ignored */
    fun onPause() = synchronized(lock) {
        if (!seeking && !ended) startPause()
    }

    /**
     * The content reached its end. A pause still open here is the player's own end-of-content
     * pause (content can't end while the viewer has it paused), so it is discarded, not counted.
     * Pauses after this are ignored until playback starts again
     */
    fun onEnded() = synchronized(lock) {
        pauseStartedAt = null
        ended = true
    }

    /**
     * Play or resume; returns the updated play count. Resuming a paused ad is the ad's play (its
     * adPlay row), not the content's, so a play inside a break counts only when it is the view's first
     */
    fun onPlay(): Int = synchronized(lock) {
        closePause()
        pausedBeforeSeek = false
        ended = false
        if (playedCount == 0 || !AdTracker.isInsideBreak()) ++playedCount
        playedCount
    }

    /** Playing inside an ad break is the ad, not the content starting; after adBreakEnd it is the content */
    fun onPlaying() = synchronized(lock) {
        closePause()
        pausedBeforeSeek = false
        ended = false
        if (!AdTracker.isInsideBreak()) hasStarted = true
    }

    /**
     * The break ended with the viewer still paused (an ad skipped while paused): the pause so far
     * was the ad's, and from here it is content's
     */
    fun onBreakEndedPaused() = synchronized(lock) {
        if (seeking || ended) return@synchronized
        if (pauseStartedAt != null && !pauseDuringAd) return@synchronized
        closePause()
        pauseStartedAt = Utils.currentTimeStamp()
        pauseDuringAd = false
    }

    /** A pause open when the seek starts counts up to here and resumes at seeked */
    fun onSeeking() = synchronized(lock) {
        if (seeking) return@synchronized
        seeking = true
        pausedBeforeSeek = pauseStartedAt != null
        closePause()
    }

    /** True while a seek is open that the viewer started with playback paused */
    fun isSeekFromPause(): Boolean = synchronized(lock) { seeking && pausedBeforeSeek }

    fun onSeeked() = synchronized(lock) {
        if (!seeking) return@synchronized
        seeking = false
        if (pausedBeforeSeek) startPause()
        pausedBeforeSeek = false
    }

    /** A fatal error ended the open seek, if its seeked was not sent before: the pause after the error counts */
    fun onSeekEndedByError() = synchronized(lock) {
        seeking = false
        pausedBeforeSeek = false
    }

    /** Rebuffer began; returns its start time */
    fun onRebufferStart(): Long = synchronized(lock) {
        Utils.currentTimeStamp().also { lastRebufferStartTime = it }
    }

    /** The event store accepted an event of this view */
    fun onEventAccepted() = synchronized(lock) {
        acceptedEvents++
    }

    /**
     * Records an error against the view. playbackFailed is set by any error after start.
     * When the app classified the error, the startup or playback business-exception flag is set
     * from that classification, depending on whether playback had started.
     */
    fun onError(error: ErrorModel): ErrorOutcome = synchronized(lock) {
        if (hasStarted) playbackFailed = true
        error.isBusinessException?.let { isBusiness ->
            if (hasStarted) {
                playbackBusinessException = playbackBusinessException == true || isBusiness
            } else {
                startupBusinessException = startupBusinessException == true || isBusiness
            }
        }
        errorOutcome()
    }

    /** The view is ending: an open pause is closed and counted; seek time never is */
    fun onViewEnd() = synchronized(lock) {
        if (!seeking) closePause()
        pauseStartedAt = null
        seeking = false
        pausedBeforeSeek = false
    }

    /** Final values for viewCompleted; the event count includes viewCompleted itself */
    fun summary(): Summary = synchronized(lock) {
        Summary(
            pausedDuration = pausedDuration,
            contentPausedDuration = contentPausedDuration,
            playedCount = playedCount,
            eventCount = acceptedEvents + 1,
            lastRebufferStartTime = lastRebufferStartTime,
            errors = errorOutcome(),
        )
    }

    /** True once content has reached its first playing event */
    fun hasStarted(): Boolean = synchronized(lock) { hasStarted }

    private fun errorOutcome() =
        ErrorOutcome(playbackFailed, playbackBusinessException, startupBusinessException)

    private fun startPause() {
        if (pauseStartedAt == null) {
            pauseStartedAt = Utils.currentTimeStamp()
            // Not isBreakActive(): a pause just after adBreakEnd is content's (content failing to load there)
            pauseDuringAd = AdTracker.isInsideBreak()
        }
    }

    private fun closePause() {
        val startedAt = pauseStartedAt ?: return
        val interval = (Utils.currentTimeStamp() - startedAt).coerceAtLeast(0L)
        pausedDuration += interval
        if (!pauseDuringAd) contentPausedDuration += interval
        pauseStartedAt = null
    }
}
