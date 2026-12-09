package io.fastpix.data

import android.util.Log
import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import io.fastpix.data.domain.SDKConfiguration
import io.fastpix.data.domain.enums.PlayerEventType
import io.fastpix.data.domain.lifecycle.SdkLifecycleState
import io.fastpix.data.domain.listeners.PlayerListener
import io.fastpix.data.domain.model.BandwidthModel
import io.fastpix.data.domain.model.ErrorModel
import io.fastpix.data.domain.model.ErrorSeverity
import io.fastpix.data.domain.model.AdModel
import io.fastpix.data.domain.model.events.AdEvent
import io.fastpix.data.domain.model.events.AdEventBuilder
import io.fastpix.data.domain.model.events.BaseEvent
import io.fastpix.data.domain.model.events.BufferedEvent
import io.fastpix.data.domain.model.events.BufferedEventBuilder
import io.fastpix.data.domain.model.events.BufferingEvent
import io.fastpix.data.domain.model.events.BufferingEventBuilder
import io.fastpix.data.domain.model.events.ErrorEvent
import io.fastpix.data.domain.model.events.ErrorEventBuilder
import io.fastpix.data.domain.model.events.PlayEvent
import io.fastpix.data.domain.model.events.PauseEvent
import io.fastpix.data.domain.model.events.PauseEventBuilder
import io.fastpix.data.domain.model.events.PlayEventBuilder
import io.fastpix.data.domain.model.events.PlayerReadyEvent
import io.fastpix.data.domain.model.events.PlayerReadyEventBuilder
import io.fastpix.data.domain.model.events.PlayingEvent
import io.fastpix.data.domain.model.events.PlayingEventBuilder
import io.fastpix.data.domain.model.events.SeekedEvent
import io.fastpix.data.domain.model.events.SeekedEventBuilder
import io.fastpix.data.domain.model.events.SeekingEvent
import io.fastpix.data.domain.model.events.SeekingEventBuilder
import io.fastpix.data.domain.model.events.ViewBeginEvent
import io.fastpix.data.domain.model.events.ViewBeginEventBuilder
import io.fastpix.data.domain.repository.EventDispatcher
import io.fastpix.data.domain.state.SDKStateService
import io.fastpix.data.domain.state.SessionService
import io.fastpix.data.domain.tracking.AdTracker
import io.fastpix.data.domain.tracking.PlaybackTracker
import io.fastpix.data.domain.wallclock.ViewWatchCounter
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import io.mockk.slot
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.atomic.AtomicReference

class FastPixDataSDKTest {

    @get:Rule
    val instantTaskExecutorRule = InstantTaskExecutorRule()

    private val mockViewBeginEvent: ViewBeginEvent = mockk(relaxed = true)
    private val mockPlayerReadyEvent: PlayerReadyEvent = mockk(relaxed = true)
    private val mockPlayEvent: PlayEvent = mockk(relaxed = true)

    private val stubPlayerListener = object : PlayerListener {
        override fun playerHeight(): Int? = 720
        override fun playerWidth(): Int? = 1280
        override fun videoSourceWidth(): Int? = 1920
        override fun videoSourceHeight(): Int? = 1080
        override fun playHeadTime(): Int? = 1000
        override fun mimeType(): String? = "video/mp4"
        override fun sourceFps(): Int? = 30
        override fun sourceAdvertisedBitrate(): String? = "5000000"
        override fun sourceAdvertiseFrameRate(): Int? = 30
        override fun sourceDuration(): Int? = 60000
        override fun isPause(): Boolean? = false
        override fun isAutoPlay(): Boolean? = false
        override fun preLoad(): Boolean? = false
        override fun isBuffering(): Boolean? = false
        override fun playerCodec(): String? = "avc1"
        override fun sourceHostName(): String? = "example.com"
        override fun isLive(): Boolean? = false
        override fun sourceUrl(): String? = "https://example.com/video.mp4"
        override fun isFullScreen(): Boolean? = false
        override fun getBandWidthData(): BandwidthModel = BandwidthModel()
        override fun getPlayerError(): ErrorModel = ErrorModel()
        override fun getVideoCodec(): String? = "h264"
        override fun getSoftwareName(): String? = "TestPlayer"
        override fun getSoftwareVersion(): String? = "1.0"
    }

    private val sdk = FastPixDataSDK()
    private val sdkStateService = SDKStateService()
    private val dispatcher: EventDispatcher = mockk(relaxed = true)
    private val config = SDKConfiguration(
        workspaceId = "test-workspace",
        playerListener = stubPlayerListener,
        enableLogging = false
    )

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.e(any(), any()) } returns 0
        every { Log.d(any(), any()) } returns 0
        every { Log.w(any<String>(), any<String>()) } returns 0
        every { Log.i(any(), any()) } returns 0

        mockkObject(ViewWatchCounter)
        every { ViewWatchCounter.start() } returns Unit
        every { ViewWatchCounter.pause() } returns Unit
        every { ViewWatchCounter.reset() } returns Unit
        every { ViewWatchCounter.value } returns 0L

        mockkObject(SessionService)
        every { SessionService.validateSession() } returns true
        every { SessionService.initializeSession() } returns Unit
        every { SessionService.getSessionId() } returns "test-session"
        every { SessionService.getTraceId() } returns "trace123"

        mockkObject(ViewBeginEventBuilder)
        every { ViewBeginEventBuilder.build(any()) } returns mockViewBeginEvent

        mockkObject(PlayerReadyEventBuilder)
        every { PlayerReadyEventBuilder.build(any()) } returns mockPlayerReadyEvent

        mockkObject(PlayEventBuilder)
        every { PlayEventBuilder.build(any()) } returns mockPlayEvent
        every { PlayEventBuilder.record(any()) } returns Unit

        every { dispatcher.dispatchEvent(any(), any()) } returns true

        injectPrivateField(sdk, "lifecycleState", AtomicReference(SdkLifecycleState.INITIALIZED))
        injectPrivateField(sdk, "configuration", config)
        injectPrivateField(sdk, "eventDispatcher", dispatcher)
        injectPrivateField(sdk, "sdkStateService", sdkStateService)
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    // -- One tracked player at a time --

    @Test
    fun `a second player is not tracked while a view is active`() {
        val secondPlayer = mockk<PlayerListener>(relaxed = true)
        sdk.initialize(config.copy(playerListener = secondPlayer), mockk(relaxed = true))

        assertTrue(sdk.isTracking(stubPlayerListener))
        assertFalse(sdk.isTracking(secondPlayer))
    }

    // -- Ad event beacons --

    private fun dispatchedEventNames(): List<String?> {
        val sent = mutableListOf<BaseEvent>()
        every { dispatcher.dispatchEvent(capture(sent), any()) } returns true
        AdTracker.reset()
        sdk.dispatchEvent(PlayerEventType.adBreakStart)
        sdk.dispatchEvent(PlayerEventType.adPlay)
        sdk.dispatchEvent(PlayerEventType.play)
        sdk.dispatchEvent(PlayerEventType.adImpression)
        sdk.dispatchEvent(PlayerEventType.adBreakEnd)
        return sent.filter { it !== mockPlayEvent }.map { it.eventName } +
                sent.filter { it === mockPlayEvent }.map { "content play" }
    }

    @Test
    fun `ad rows are sent and replace content playback inside a break`() {
        mockkObject(AdEventBuilder)
        every { AdEventBuilder.build(any(), any()) } answers {
            AdEvent(eventName = secondArg<AdTracker.AdEventType>().wireName)
        }
        // The watchdog timer needs the main looper, which a plain JVM test lacks; it is covered in AdEventRowsTest
        mockkObject(AdTracker)
        every { AdTracker.watchdogDeadline() } returns null
        try {
            assertEquals(listOf<String?>("adBreakStart", "adPlay", "adPlaying", "adBreakEnd"), dispatchedEventNames())
            // The play is not sent, but its effect on view metrics is still applied
            verify(exactly = 0) { PlayEventBuilder.build(any()) }
            verify(exactly = 1) { PlayEventBuilder.record(any()) }
        } finally {
            AdTracker.reset()
        }
    }

    @Test
    fun `ad events of a break carry the break's position, requests the live playhead`() {
        // The player already reports the position content resumes from (QA saw adEnded at 20,127)
        val midroll = AdModel(breakId = "mid", breakPosition = "midroll", timeOffset = 20_000L, assetIndex = 0)
        val listener = object : PlayerListener by stubPlayerListener {
            override fun playHeadTime(): Int? = 20_127
            override fun currentAd(): AdModel? = midroll
        }
        injectPrivateField(sdk, "configuration", config.copy(playerListener = listener))
        mockkObject(AdEventBuilder)
        every { AdEventBuilder.build(any(), any()) } answers {
            AdEvent(eventName = secondArg<AdTracker.AdEventType>().wireName, playheadTime = 20_127)
        }
        mockkObject(AdTracker)
        every { AdTracker.watchdogDeadline() } returns null
        val sent = mutableListOf<BaseEvent>()
        every { dispatcher.dispatchEvent(capture(sent), any()) } returns true
        try {
            AdTracker.reset()
            sdk.dispatchEvent(PlayerEventType.adRequest)
            sdk.dispatchEvent(PlayerEventType.adBreakStart)
            sdk.dispatchEvent(PlayerEventType.adPlay)
            sdk.dispatchEvent(PlayerEventType.adImpression)
            // An error while the break is open is one of the break's events too
            sdk.dispatchEvent(PlayerEventType.adError)
            sdk.dispatchEvent(PlayerEventType.adEnded)
            sdk.dispatchEvent(PlayerEventType.adBreakEnd)

            val playheads = sent.map { it.eventName to it.playheadTime }
            assertEquals(
                listOf(
                    "adRequest" to 20_127,
                    "adBreakStart" to 20_000, "adPlay" to 20_000, "adPlaying" to 20_000,
                    "adError" to 20_000, "adEnded" to 20_000, "adBreakEnd" to 20_000,
                ),
                playheads,
            )
        } finally {
            AdTracker.reset()
        }
    }

    private fun eventsForSkip(pausedFirst: Boolean): List<String?> {
        mockkObject(AdEventBuilder)
        every { AdEventBuilder.build(any(), any()) } answers {
            AdEvent(eventName = secondArg<AdTracker.AdEventType>().wireName)
        }
        mockkObject(PauseEventBuilder)
        every { PauseEventBuilder.build(any(), any()) } answers { PauseEvent(eventName = "pause") }
        every { PauseEventBuilder.record(any(), any()) } returns Unit
        mockkObject(AdTracker)
        every { AdTracker.watchdogDeadline() } returns null
        // The pause hold's timer needs the main looper; adSkipped sends the held adPause anyway
        every { AdTracker.hasHeldPause() } returns false
        val sent = mutableListOf<BaseEvent>()
        every { dispatcher.dispatchEvent(capture(sent), any()) } returns true
        AdTracker.reset()
        sdk.dispatchEvent(PlayerEventType.adBreakStart)
        sdk.dispatchEvent(PlayerEventType.adPlay)
        sdk.dispatchEvent(PlayerEventType.adImpression)
        if (pausedFirst) sdk.dispatchEvent(PlayerEventType.pause)
        sdk.dispatchEvent(PlayerEventType.adSkipped)
        sdk.dispatchEvent(PlayerEventType.adBreakEnd)
        return sent.map { it.eventName }.dropWhile { it != "adSkipped" }
    }

    @Test
    fun `an ad skipped while paused leaves content paused, and content's pause is sent after adBreakEnd`() {
        // QA view 0a491a53: no pause after adBreakEnd, so the 20 s of paused content counted as the ad's
        try {
            assertEquals(listOf<String?>("adSkipped", "adBreakEnd", "pause"), eventsForSkip(pausedFirst = true))
        } finally {
            AdTracker.reset()
        }
    }

    @Test
    fun `an ad skipped while playing sends no pause after adBreakEnd`() {
        try {
            assertEquals(listOf<String?>("adSkipped", "adBreakEnd"), eventsForSkip(pausedFirst = false))
        } finally {
            AdTracker.reset()
        }
    }

    @Test
    fun `content played up to an ad break counts toward content playback time`() {
        // The QA view: the last pulse before the 0:20 midroll was at 13,885; the content played on
        // to 20,000 before the break, and those 6.1 s were dropped when the ad's playing started anew
        val listener = object : PlayerListener by stubPlayerListener {
            override fun playHeadTime(): Int? = 20_000
        }
        injectPrivateField(sdk, "configuration", config.copy(playerListener = listener))
        mockkObject(AdEventBuilder)
        every { AdEventBuilder.build(any(), any()) } answers {
            AdEvent(eventName = secondArg<AdTracker.AdEventType>().wireName)
        }
        mockkObject(AdTracker)
        every { AdTracker.watchdogDeadline() } returns null
        try {
            AdTracker.reset()
            scalingTracker.reset()
            scalingTracker.collectDataForScaling(13_885, 1080, 609, 1024, 576)
            sdk.dispatchEvent(PlayerEventType.adBreakStart)
            assertEquals(6_115L, scalingTracker.totalPlaybackTime)
        } finally {
            AdTracker.reset()
            scalingTracker.reset()
        }
    }

    @Test
    fun `a seek that lands in an ad break is closed with seeked when the break starts`() {
        mockkObject(AdEventBuilder)
        every { AdEventBuilder.build(any(), any()) } answers {
            AdEvent(eventName = secondArg<AdTracker.AdEventType>().wireName)
        }
        mockkObject(SeekingEventBuilder, SeekedEventBuilder)
        every { SeekingEventBuilder.build(any(), any()) } answers { SeekingEvent(eventName = "seeking") }
        every { SeekedEventBuilder.build(any(), any()) } answers { SeekedEvent(eventName = "seeked") }
        mockkObject(AdTracker)
        every { AdTracker.watchdogDeadline() } returns null
        val sent = mutableListOf<BaseEvent>()
        every { dispatcher.dispatchEvent(capture(sent), any()) } returns true
        try {
            AdTracker.reset()
            // The QA view: a seek past the 0:25 midroll; Media3 plays the midroll first, and its
            // own seeked only comes once the ad plays, inside the break, where it is dropped
            sdk.dispatchEvent(PlayerEventType.seeking)
            sdk.dispatchEvent(PlayerEventType.adBreakStart)
            sdk.dispatchEvent(PlayerEventType.adPlay)
            sdk.dispatchEvent(PlayerEventType.seeked)
            sdk.dispatchEvent(PlayerEventType.adBreakEnd)
            assertEquals(
                listOf<String?>("seeking", "seeked", "adBreakStart", "adPlay", "adBreakEnd"),
                sent.map { it.eventName },
            )
            // No open seek: a break start adds nothing
            sent.clear()
            AdTracker.reset()
            sdk.dispatchEvent(PlayerEventType.adBreakStart)
            assertEquals(listOf<String?>("adBreakStart"), sent.map { it.eventName })
        } finally {
            AdTracker.reset()
        }
    }

    @Test
    fun `a seek that makes an ad request ends before the request, in QA's order`() {
        mockkObject(AdEventBuilder)
        every { AdEventBuilder.build(any(), any()) } answers {
            AdEvent(eventName = secondArg<AdTracker.AdEventType>().wireName)
        }
        mockkObject(SeekingEventBuilder, SeekedEventBuilder)
        every { SeekingEventBuilder.build(any(), any()) } answers { SeekingEvent(eventName = "seeking") }
        every { SeekedEventBuilder.build(any(), any()) } answers { SeekedEvent(eventName = "seeked") }
        mockkObject(AdTracker)
        every { AdTracker.watchdogDeadline() } returns null
        val sent = mutableListOf<BaseEvent>()
        every { dispatcher.dispatchEvent(capture(sent), any()) } returns true
        try {
            AdTracker.reset()
            // A seek across a midroll whose ad list was not prefetched: the request is part of the seek
            sdk.dispatchEvent(PlayerEventType.seeking)
            sdk.dispatchEvent(PlayerEventType.adRequest)
            sdk.dispatchEvent(PlayerEventType.adResponse)
            sdk.dispatchEvent(PlayerEventType.adBreakStart)
            sdk.dispatchEvent(PlayerEventType.adPlay)
            sdk.dispatchEvent(PlayerEventType.seeked) // the player's own, inside the break
            assertEquals(
                listOf<String?>("seeking", "seeked", "adRequest", "adResponse", "adBreakStart", "adPlay"),
                sent.map { it.eventName },
            )
            // A prefetch request during a seek that lands in content: the player's seeked is not sent twice
            sent.clear()
            AdTracker.reset()
            sdk.dispatchEvent(PlayerEventType.seeking)
            sdk.dispatchEvent(PlayerEventType.adRequest)
            sdk.dispatchEvent(PlayerEventType.seeked)
            assertEquals(listOf<String?>("seeking", "seeked", "adRequest"), sent.map { it.eventName })
            // The next seek is reported as usual
            sent.clear()
            sdk.dispatchEvent(PlayerEventType.seeking)
            sdk.dispatchEvent(PlayerEventType.seeked)
            assertEquals(listOf<String?>("seeking", "seeked"), sent.map { it.eventName })
        } finally {
            AdTracker.reset()
        }
    }

    @Test
    fun `a seek a fatal error ends is closed with seeked just before the error`() {
        mockkObject(SeekingEventBuilder, SeekedEventBuilder, ErrorEventBuilder)
        every { SeekingEventBuilder.build(any(), any()) } answers { SeekingEvent(eventName = "seeking") }
        every { SeekedEventBuilder.build(any(), any()) } answers { SeekedEvent(eventName = "seeked") }
        every { ErrorEventBuilder.build(any()) } answers { ErrorEvent(eventName = "error") }
        val playerListener = mockk<PlayerListener>(relaxed = true)
        injectPrivateField(sdk, "configuration", config.copy(playerListener = playerListener))
        val sent = mutableListOf<BaseEvent>()
        every { dispatcher.dispatchEvent(capture(sent), any()) } returns true
        fun names(severity: ErrorSeverity?, vararg events: PlayerEventType): List<String?> {
            sent.clear()
            every { playerListener.getPlayerError() } returns ErrorModel(errorCode = "2001", severity = severity)
            events.forEach { sdk.dispatchEvent(it) }
            return sent.map { it.eventName }
        }
        val seeking = PlayerEventType.seeking
        val seeked = PlayerEventType.seeked
        val error = PlayerEventType.error
        // A seek made while offline (view ae026926); a second error after it adds no seeked
        assertEquals(listOf("seeking", "seeked", "error", "error"), names(ErrorSeverity.FATAL, seeking, error, error))
        assertEquals("unclassified stops playback too", listOf("seeking", "seeked", "error"), names(null, seeking, error))
        assertEquals("the next seek is its own", listOf("seeking", "seeked"), names(null, seeking, seeked))
        assertEquals("no seek open", listOf("seeking", "seeked", "error"), names(ErrorSeverity.FATAL, seeking, seeked, error))
        // Playback goes on after a warning, so the player's own seeked still comes
        assertEquals(listOf("seeking", "error", "seeked"), names(ErrorSeverity.WARNING, seeking, error, seeked))
    }

    @Test
    fun `a stall after a preroll is content startup, and after content has played it is a rebuffer`() {
        mockkObject(AdEventBuilder)
        every { AdEventBuilder.build(any(), any()) } answers {
            AdEvent(eventName = secondArg<AdTracker.AdEventType>().wireName)
        }
        mockkObject(BufferingEventBuilder, BufferedEventBuilder, PlayingEventBuilder)
        every { BufferingEventBuilder.build(any()) } answers { BufferingEvent(eventName = "buffering") }
        every { BufferedEventBuilder.build(any()) } answers { BufferedEvent(eventName = "buffered") }
        // The real builder marks content as started; that is what decides the second break
        every { PlayingEventBuilder.build(any()) } answers {
            PlaybackTracker.onPlaying()
            PlayingEvent(eventName = "playing")
        }
        mockkObject(AdTracker)
        every { AdTracker.watchdogDeadline() } returns null
        val sent = mutableListOf<BaseEvent>()
        every { dispatcher.dispatchEvent(capture(sent), any()) } returns true
        fun playBreak() {
            sdk.dispatchEvent(PlayerEventType.adBreakStart)
            sdk.dispatchEvent(PlayerEventType.adPlay)
            sdk.dispatchEvent(PlayerEventType.adBreakEnd)
            sdk.dispatchEvent(PlayerEventType.buffering)
            sdk.dispatchEvent(PlayerEventType.buffered)
            sdk.dispatchEvent(PlayerEventType.playing)
        }
        try {
            AdTracker.reset()
            PlaybackTracker.reset()
            // The QA view: the preroll ends, Media3 stalls loading the content, then it plays
            playBreak()
            assertEquals(
                listOf<String?>("adBreakStart", "adPlay", "adBreakEnd", "playing"),
                sent.map { it.eventName },
            )
            assertTrue(PlaybackTracker.hasStarted())
            // A midroll: the content had played, so the stall after it is a content rebuffer
            sent.clear()
            playBreak()
            assertEquals(
                listOf<String?>("adBreakStart", "adPlay", "adBreakEnd", "buffering", "buffered", "playing"),
                sent.map { it.eventName },
            )
        } finally {
            AdTracker.reset()
            PlaybackTracker.reset()
        }
    }

    @Test
    fun `a stall during an ad is sent as adBuffering and adBuffered, not as content buffering`() {
        mockkObject(AdEventBuilder)
        every { AdEventBuilder.build(any(), any()) } answers {
            AdEvent(eventName = secondArg<AdTracker.AdEventType>().wireName)
        }
        mockkObject(BufferingEventBuilder, BufferedEventBuilder)
        every { BufferingEventBuilder.build(any()) } answers { BufferingEvent(eventName = "buffering") }
        every { BufferedEventBuilder.build(any()) } answers { BufferedEvent(eventName = "buffered") }
        mockkObject(AdTracker)
        every { AdTracker.watchdogDeadline() } returns null
        val sent = mutableListOf<BaseEvent>()
        every { dispatcher.dispatchEvent(capture(sent), any()) } returns true
        try {
            AdTracker.reset()
            sdk.dispatchEvent(PlayerEventType.adBreakStart)
            sdk.dispatchEvent(PlayerEventType.adPlay)
            // Before the first frame the stall is the ad loading: neither sent nor counted
            sdk.dispatchEvent(PlayerEventType.buffering)
            sdk.dispatchEvent(PlayerEventType.buffered)
            sdk.dispatchEvent(PlayerEventType.adImpression)
            sdk.dispatchEvent(PlayerEventType.buffering)
            sdk.dispatchEvent(PlayerEventType.buffered)
            sdk.dispatchEvent(PlayerEventType.adClick)
            assertEquals(
                listOf<String?>("adBreakStart", "adPlay", "adPlaying", "adBuffering", "adBuffered", "adClick"),
                sent.map { it.eventName },
            )
            verify(exactly = 0) { BufferingEventBuilder.build(any()) }
            verify(exactly = 0) { BufferedEventBuilder.build(any()) }
        } finally {
            AdTracker.reset()
        }
    }

    // -- Duplicate viewBegin guard tests --

    @Test
    fun `viewBegin dispatches successfully on first call`() {
        sdk.dispatchEvent(PlayerEventType.viewBegin)

        verify(exactly = 1) { dispatcher.dispatchEvent(mockViewBeginEvent, any()) }
    }

    @Test
    fun `viewBegin is blocked on second call with same viewId`() {
        sdk.dispatchEvent(PlayerEventType.viewBegin)
        sdk.dispatchEvent(PlayerEventType.viewBegin)

        verify(exactly = 1) { dispatcher.dispatchEvent(mockViewBeginEvent, any()) }
    }

    @Test
    fun `viewBegin is blocked on third call with same viewId`() {
        sdk.dispatchEvent(PlayerEventType.viewBegin)
        sdk.dispatchEvent(PlayerEventType.viewBegin)
        sdk.dispatchEvent(PlayerEventType.viewBegin)

        verify(exactly = 1) { dispatcher.dispatchEvent(mockViewBeginEvent, any()) }
    }

    @Test
    fun `isViewBeginCalled flag is set after first viewBegin`() {
        assertEquals(false, sdkStateService.sdkState.value.isViewBeginCalled)

        sdk.dispatchEvent(PlayerEventType.viewBegin)

        assertEquals(true, sdkStateService.sdkState.value.isViewBeginCalled)
    }

    // -- Session recovery tests --

    @Test
    fun `session recovery creates new viewId`() {
        sdk.dispatchEvent(PlayerEventType.viewBegin)
        val originalViewId = sdkStateService.sdkState.value.viewId

        every { SessionService.validateSession() } returnsMany listOf(false, true)

        sdk.dispatchEvent(PlayerEventType.play)
        val newViewId = sdkStateService.sdkState.value.viewId

        assertNotNull(originalViewId)
        assertNotNull(newViewId)
        assertNotEquals("Recovery should create a new viewId", originalViewId, newViewId)
    }

    @Test
    fun `session recovery emits playerReady and viewBegin for new view`() {
        every { SessionService.validateSession() } returnsMany listOf(false, true)

        sdk.dispatchEvent(PlayerEventType.play)

        verify(atLeast = 1) { dispatcher.dispatchEvent(mockPlayerReadyEvent, any()) }
        verify(atLeast = 1) { dispatcher.dispatchEvent(mockViewBeginEvent, any()) }
    }

    @Test
    fun `session recovery re-dispatches the original event`() {
        sdk.dispatchEvent(PlayerEventType.viewBegin)

        every { SessionService.validateSession() } returnsMany listOf(false, true)

        sdk.dispatchEvent(PlayerEventType.play)

        verify(atLeast = 1) { dispatcher.dispatchEvent(mockPlayEvent, any()) }
    }

    @Test
    fun `session recovery sets isViewBeginCalled for new view`() {
        every { SessionService.validateSession() } returnsMany listOf(false, true)

        sdk.dispatchEvent(PlayerEventType.play)

        assertEquals(true, sdkStateService.sdkState.value.isViewBeginCalled)
    }

    @Test
    fun `session recovery resets sequence numbers via clearSdkState`() {
        sdkStateService.viewSequenceNumber()
        sdkStateService.viewSequenceNumber()
        assertEquals(2, sdkStateService.sdkState.value.viewSequenceNumber)

        every { SessionService.validateSession() } returnsMany listOf(false, true)
        sdk.dispatchEvent(PlayerEventType.play)

        val seqAfterRecovery = sdkStateService.sdkState.value.viewSequenceNumber
        assert(seqAfterRecovery < 2) {
            "Sequence should reset after clearSdkState, was $seqAfterRecovery"
        }
    }

    // -- Combined scenario: simulates the exact bug from the screenshots --

    @Test
    fun `full scenario - viewBegin then session recovery does not duplicate on same viewId`() {
        // 1. Normal viewBegin
        sdk.dispatchEvent(PlayerEventType.viewBegin)
        val firstViewId = sdkStateService.sdkState.value.viewId

        // 2. Some normal events
        sdk.dispatchEvent(PlayerEventType.play)

        // 3. Session expires (simulating long background)
        every { SessionService.validateSession() } returnsMany listOf(false, true)
        sdk.dispatchEvent(PlayerEventType.pause)
        val secondViewId = sdkStateService.sdkState.value.viewId

        // The recovery created a NEW view, not a duplicate on the old one
        assertNotEquals(
            "Recovery must not reuse the old viewId",
            firstViewId,
            secondViewId
        )
    }

    @Test
    fun `full scenario - multiple player inits without release only send one viewBegin`() {
        // Players A, B and C each initialize the SDK and dispatch viewBegin, as
        // FastPixBaseMedia3Player does, and none of them releases the one before
        val playerB = mockk<PlayerListener>(relaxed = true)
        val playerC = mockk<PlayerListener>(relaxed = true)
        val viewId = sdkStateService.sdkState.value.viewId

        listOf(stubPlayerListener, playerB, playerC).forEach { player ->
            sdk.initialize(config.copy(playerListener = player), mockk(relaxed = true))
            sdk.dispatchEvent(PlayerEventType.viewBegin)
        }

        // One view, owned by the first player; the later ones are rejected, not tracked
        verify(exactly = 1) { dispatcher.dispatchEvent(mockViewBeginEvent, any()) }
        assertEquals(viewId, sdkStateService.sdkState.value.viewId)
        assertTrue(sdk.isTracking(stubPlayerListener))
        assertFalse(sdk.isTracking(playerB))
        assertFalse(sdk.isTracking(playerC))
    }

    private fun injectPrivateField(target: Any, fieldName: String, value: Any?) {
        val field = target::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        field.set(target, value)
    }
}
