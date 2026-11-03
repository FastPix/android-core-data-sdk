package io.fastpix.data.domain.tracking

import io.fastpix.data.domain.model.ErrorModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PlaybackTrackerTest {

    @Before
    fun setUp() {
        PlaybackTracker.reset()
        AdTracker.reset()
    }

    @Test
    fun `paused duration sums pause intervals`() {
        PlaybackTracker.onPause()
        Thread.sleep(30)
        PlaybackTracker.onPlay()
        assertTrue(PlaybackTracker.summary().pausedDuration >= 30)
    }

    @Test
    fun `a pause still open at view end is counted`() {
        PlaybackTracker.onPause()
        Thread.sleep(30)
        PlaybackTracker.onViewEnd()
        val summary = PlaybackTracker.summary()
        assertTrue(summary.pausedDuration >= 30)
        assertEquals(summary.pausedDuration, summary.contentPausedDuration)
    }

    @Test
    fun `repeated pause keeps the first start`() {
        PlaybackTracker.onPause()
        Thread.sleep(30)
        PlaybackTracker.onPause()
        PlaybackTracker.onPlaying()
        assertTrue(PlaybackTracker.summary().pausedDuration >= 30)
    }

    @Test
    fun `time between seeking and seeked is never a pause`() {
        PlaybackTracker.onPlaying()
        PlaybackTracker.onSeeking()
        PlaybackTracker.onPause() // reported during the seek: ignored
        Thread.sleep(40)
        PlaybackTracker.onSeeked()
        PlaybackTracker.onPlay()
        assertTrue(PlaybackTracker.summary().pausedDuration < 20)
    }

    @Test
    fun `a pause from before the seek counts around it but not during it`() {
        PlaybackTracker.onPause()
        Thread.sleep(30)
        PlaybackTracker.onSeeking()
        Thread.sleep(60)
        PlaybackTracker.onSeeked()
        Thread.sleep(30)
        PlaybackTracker.onPlay()
        val paused = PlaybackTracker.summary().pausedDuration
        assertTrue(paused in 60..89)
    }

    @Test
    fun `played count increments on each play`() {
        assertEquals(1, PlaybackTracker.onPlay())
        PlaybackTracker.onPause()
        assertEquals(2, PlaybackTracker.onPlay())
        assertEquals(2, PlaybackTracker.summary().playedCount)
    }

    @Test
    fun `event count is accepted events plus viewCompleted`() {
        repeat(3) { PlaybackTracker.onEventAccepted() }
        assertEquals(4, PlaybackTracker.summary().eventCount)
    }

    @Test
    fun `last rebuffer start is stamped`() {
        assertNull(PlaybackTracker.summary().lastRebufferStartTime)
        val start = PlaybackTracker.onRebufferStart()
        assertEquals(start, PlaybackTracker.summary().lastRebufferStartTime)
    }

    @Test
    fun `error before start is not a playback failure`() {
        assertFalse(PlaybackTracker.onError(ErrorModel(errorCode = "1000")).playbackFailed)
    }

    @Test
    fun `any error after start is a playback failure, including a business exception`() {
        PlaybackTracker.onPlaying()
        val outcome = PlaybackTracker.onError(ErrorModel(isBusinessException = true))
        assertTrue(outcome.playbackFailed)
        assertEquals(true, outcome.playbackBusinessException)
        assertNull(outcome.startupBusinessException)
    }

    @Test
    fun `an unclassified error sets no business flags`() {
        PlaybackTracker.onPlaying()
        val outcome = PlaybackTracker.onError(ErrorModel(errorCode = "1000"))
        assertNull(outcome.playbackBusinessException)
        assertNull(outcome.startupBusinessException)
    }

    @Test
    fun `a classified technical error sends false`() {
        val outcome = PlaybackTracker.onError(ErrorModel(isBusinessException = false))
        assertEquals(false, outcome.startupBusinessException)
        assertNull(outcome.playbackBusinessException)
    }

    @Test
    fun `a business exception stays true once seen`() {
        PlaybackTracker.onError(ErrorModel(isBusinessException = true))
        val outcome = PlaybackTracker.onError(ErrorModel(isBusinessException = false))
        assertEquals(true, outcome.startupBusinessException)
    }

    @Test
    fun `the player's pause just before ended is not counted`() {
        PlaybackTracker.onPlaying()
        PlaybackTracker.onPause() // the player's end-of-content pause
        Thread.sleep(30)
        PlaybackTracker.onEnded()
        Thread.sleep(30)
        PlaybackTracker.onPause() // after ended: ignored
        Thread.sleep(30)
        PlaybackTracker.onViewEnd()
        assertEquals(0L, PlaybackTracker.summary().pausedDuration)
    }

    @Test
    fun `a viewer pause during playback still counts, and replay after ended resumes counting`() {
        PlaybackTracker.onPause()
        Thread.sleep(30)
        PlaybackTracker.onPlay()
        PlaybackTracker.onEnded()
        PlaybackTracker.onPlay() // replay
        PlaybackTracker.onPause()
        Thread.sleep(30)
        PlaybackTracker.onViewEnd()
        assertTrue(PlaybackTracker.summary().pausedDuration >= 60)
    }
}
