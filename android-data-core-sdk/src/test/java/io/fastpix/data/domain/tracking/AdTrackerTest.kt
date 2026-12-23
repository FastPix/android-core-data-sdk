package io.fastpix.data.domain.tracking

import io.fastpix.data.domain.model.AdModel
import io.fastpix.data.domain.model.events.AdEvent
import io.fastpix.data.storage.EventJsonCodec
import io.fastpix.data.utils.JsonSerializer
import io.fastpix.data.utils.Utils
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkAll
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import io.fastpix.data.domain.tracking.AdTracker.AdEventType as T

/** The ad rules of the Web SDK, applied to Android's AdTracker */
class AdTrackerTest {

    private var now = 1_000_000L

    private val preroll = AdModel(
        breakId = "break-1",
        breakPosition = "preroll",
        timeOffset = 0L,
        breakDuration = 30_000L,
        tagUrl = "https://ads.example.com/list.json?x=1",
        assetId = "asset-1",
        assetUrl = "https://adcdn.example.com/ad1/index.m3u8",
        assetIndex = 0,
        assetDuration = 15_000L,
    )

    @Before
    fun setUp() {
        mockkObject(Utils)
        every { Utils.currentTimeStamp() } answers { now }
        AdTracker.reset()
        PlaybackTracker.reset()
    }

    @After
    fun tearDown() = unmockkAll()

    private fun advance(ms: Long) {
        now += ms
    }

    private fun ad(type: T, model: AdModel? = preroll, started: Boolean = false) =
        AdTracker.onAdEvent(type, model, started, contentDurationMs = 60_000L)

    private fun content(event: String) = AdTracker.onContentEvent(event)

    private fun fields() = AdTracker.completed()

    private fun count(key: String) = fields()[key]?.content?.toLong()

    /** A preroll whose one ad plays through: break, attempt, impression, completion */
    private fun playPreroll(adPlayMs: Long = 15_000L) {
        ad(T.PREROLL_SCHEDULED)
        ad(T.PREROLL_REQUESTED)
        ad(T.BREAK_START)
        ad(T.PLAY)
        advance(800)
        content("playing")
        advance(adPlayMs)
        ad(T.ENDED)
        ad(T.BREAK_END)
    }

    @Test
    fun `a view without ads reports only that no ad is playing`() {
        AdTracker.onViewEnd()
        assertEquals(mapOf(AdTracker.IS_AD_PLAYING to JsonPrimitive(false)), fields())
    }

    @Test
    fun `a preroll that plays through`() {
        playPreroll()
        val f = fields()

        assertEquals(JsonPrimitive(true), f[AdTracker.HAS_AD])
        assertEquals(1L, count(AdTracker.BREAK_COUNT))
        assertEquals(1L, count(AdTracker.ATTEMPT_COUNT))
        assertEquals(1L, count(AdTracker.IMPRESSION_COUNT))
        assertEquals(1L, count(AdTracker.COMPLETE_COUNT))
        assertEquals(JsonPrimitive("preroll"), f[AdTracker.BREAK_POSITION])
        assertEquals(JsonPrimitive("break-1"), f[AdTracker.BREAK_ID])
        assertEquals(JsonPrimitive(30_000L), f[AdTracker.AD_DURATION]) // the break, not one ad
        assertEquals(JsonPrimitive(0L), f[AdTracker.TIME_OFFSET])
        assertEquals(JsonPrimitive("adcdn.example.com"), f[AdTracker.ASSET_HOSTNAME])
        assertEquals(JsonPrimitive(0), f[AdTracker.ASSET_INDEX])
        assertEquals(15_000L, count(AdTracker.PLAYING_TIME))
        assertNull(f[AdTracker.ERROR_COUNT]) // counters appear only once they count something
    }

    @Test
    fun `preroll fill and latency`() {
        playPreroll()
        val f = fields()

        assertEquals(JsonPrimitive(true), f[AdTracker.PREROLL_REQUESTED])
        assertEquals(JsonPrimitive(true), f[AdTracker.PREROLL_PLAYED])
        assertEquals(JsonPrimitive(1_000_000L), f[AdTracker.PREROLL_REQUEST_TIME])
        assertEquals(1L, count(AdTracker.PREROLL_REQUEST_COUNT))
        // From the break opening to the first frame, not from request to load
        assertEquals(JsonPrimitive(800L), f[AdTracker.PREROLL_LOAD_TIME])
        assertEquals(JsonPrimitive("ads.example.com"), f[AdTracker.PREROLL_TAG_HOSTNAME])
        assertEquals(JsonPrimitive("adcdn.example.com"), f[AdTracker.PREROLL_ASSET_HOSTNAME])
    }

    @Test
    fun `ad playing time never exceeds the ads' own length`() {
        // QA's 65b11709: a 10 s and a 15 s ad from an asset list. The player said playing ~120 ms
        // before the first ad moved, and the gaps between ads ran on the clock too: 25,101 of 25,000
        val first = preroll.copy(assetId = "a:0", assetIndex = 0, assetDuration = 10_000L)
        val second = preroll.copy(assetId = "a:1", assetIndex = 1, assetDuration = 15_000L)
        ad(T.BREAK_START, first)
        ad(T.PLAY, first)
        content("playing")
        advance(10_134)
        ad(T.ENDED, first)
        advance(14) // adEnded to the next adPlay: no ad on screen
        ad(T.PLAY, second)
        advance(7)
        ad(T.IMPRESSION, second)
        advance(14_940)
        ad(T.ENDED, second)
        advance(5)
        ad(T.BREAK_END, second)

        // 10,000 (held to the first ad's length) + 14,940: never the 14 ms with no ad open, nor the
        // 7 ms the second ad loaded before its first frame
        assertEquals(24_940L, count(AdTracker.PLAYING_TIME))
    }

    @Test
    fun `an asset-list preroll takes its asset host from its first ad`() {
        // When an asset list's break starts only the list is known, not its ads' assets
        val listBreak = preroll.copy(assetId = null, assetUrl = null, assetIndex = null)
        ad(T.PREROLL_REQUESTED, listBreak)
        ad(T.BREAK_START, listBreak)
        assertNull(fields()[AdTracker.PREROLL_ASSET_HOSTNAME])
        ad(T.PLAY)
        content("playing")
        val f = fields()

        assertEquals(JsonPrimitive("adcdn.example.com"), f[AdTracker.PREROLL_ASSET_HOSTNAME])
        assertEquals(JsonPrimitive("ads.example.com"), f[AdTracker.PREROLL_TAG_HOSTNAME])
    }

    @Test
    fun `an ad that starts without its asset details takes them from its later events`() {
        // Media3 starts an asset list's first ad while the list is still a placeholder: no asset
        // URL or duration at adBreakStart and adPlay, both known from the next event on
        val resolved = preroll.copy(assetId = "list:0", assetDuration = 10_000L)
        val placeholder = resolved.copy(assetUrl = null, assetDuration = null)
        ad(T.BREAK_START, placeholder)
        ad(T.PLAY, placeholder)
        content("playing")
        advance(2_500)
        val quartile = ad(T.FIRST_QUARTILE, resolved).single()
        advance(7_634)
        ad(T.ENDED, resolved)
        val f = fields()

        assertEquals(JsonPrimitive(10_000L), quartile.fields[AdTracker.ASSET_DURATION])
        assertEquals(10_000L, count(AdTracker.PLAYING_TIME)) // 10,134 on the clock, held to the ad's length
        assertEquals(JsonPrimitive("adcdn.example.com"), f[AdTracker.PREROLL_ASSET_HOSTNAME])
    }

    @Test
    fun `a midroll's asset host is not the preroll's`() {
        playPreroll()
        val midroll = preroll.copy(breakId = "break-2", breakPosition = "midroll", timeOffset = 20_000L,
            assetId = "mid-1", assetUrl = "https://othercdn.example.com/m.m3u8")
        ad(T.BREAK_START, midroll, started = true)
        ad(T.PLAY, midroll, started = true)

        assertEquals(JsonPrimitive("adcdn.example.com"), fields()[AdTracker.PREROLL_ASSET_HOSTNAME])
    }

    @Test
    fun `a scheduled preroll that never fills is requested but not played`() {
        ad(T.PREROLL_SCHEDULED)
        ad(T.BREAK_START)
        ad(T.BREAK_END)
        assertEquals(JsonPrimitive(true), fields()[AdTracker.PREROLL_REQUESTED])
        assertNull(fields()[AdTracker.PREROLL_PLAYED])
    }

    @Test
    fun `the preroll request counts once however many places signal it`() {
        ad(T.PREROLL_REQUESTED)
        advance(500)
        ad(T.PREROLL_REQUESTED)
        assertEquals(1L, count(AdTracker.PREROLL_REQUEST_COUNT))
        assertEquals(JsonPrimitive(1_000_000L), fields()[AdTracker.PREROLL_REQUEST_TIME])
    }

    @Test
    fun `a preroll that failed and was tried again is timed from the try that played`() {
        // First try: requested, then the network error ends the break before any ad plays
        ad(T.PREROLL_REQUESTED)
        ad(T.BREAK_START)
        ad(T.PLAY)
        advance(3_000)
        ad(T.ERROR)
        ad(T.BREAK_END)
        // The app retries 15 s later and the preroll plays
        advance(15_000)
        val retryAt = now
        playPreroll()

        val f = fields()
        assertEquals(JsonPrimitive(retryAt), f[AdTracker.PREROLL_REQUEST_TIME])
        assertEquals(JsonPrimitive(800L), f[AdTracker.PREROLL_LOAD_TIME])
        assertEquals(2L, count(AdTracker.PREROLL_REQUEST_COUNT))
    }

    @Test
    fun `an ad reached by a seek while paused plays only once the viewer presses play`() {
        content("playing")
        content("pause")
        content("seeking")
        val entered = ad(T.BREAK_START) + ad(T.PLAY) + ad(T.IMPRESSION)
        assertEquals(listOf(T.BREAK_START, T.PLAY), entered.map { it.type })
        // On screen but paused: no impression yet, and a break waiting on the viewer never times out
        assertNull(count(AdTracker.IMPRESSION_COUNT))
        assertNull(AdTracker.watchdogDeadline())
        advance(60_000)
        assertTrue(AdTracker.checkWatchdog().isEmpty())

        val resumed = content("play") + content("playing")
        assertEquals(listOf(T.PLAYING), resumed.map { it.type })
        assertEquals(1L, count(AdTracker.IMPRESSION_COUNT))
        advance(10_000)
        assertEquals(listOf(T.ENDED), ad(T.ENDED).map { it.type })
        assertEquals(listOf(T.BREAK_END), ad(T.BREAK_END).map { it.type })
        // The minute spent paused on the ad is not ad playing time
        assertEquals(10_000L, count(AdTracker.PLAYING_TIME))
    }

    @Test
    fun `is ad playing covers the whole break and a short trailing window`() {
        ad(T.BREAK_START)
        assertTrue(AdTracker.isBreakActive()) // before any ad frame
        ad(T.BREAK_END)
        advance(AdTracker.BREAK_CLEAR_DELAY_MS - 1)
        assertTrue(AdTracker.isBreakActive())
        advance(1)
        assertFalse(AdTracker.isBreakActive())
        assertEquals(JsonPrimitive(false), fields()[AdTracker.IS_AD_PLAYING])
    }

    @Test
    fun `an impression needs a playing inside the break, once per ad`() {
        content("playing") // content, no break
        ad(T.BREAK_START)
        content("playing") // no ad selected yet
        ad(T.PLAY)
        content("playing")
        content("pause")
        content("playing") // resuming the same ad
        ad(T.IMPRESSION) // an ad SDK signalling it too
        assertEquals(1L, count(AdTracker.IMPRESSION_COUNT))
    }

    @Test
    fun `an ad that errors and then plays is not a failure`() {
        ad(T.BREAK_START)
        ad(T.PLAY)
        ad(T.ERROR) // retried by the player
        ad(T.ERROR)
        content("playing")
        ad(T.BREAK_END)
        assertNull(fields()[AdTracker.ERROR_COUNT])
        assertEquals(1L, count(AdTracker.ATTEMPT_COUNT))
    }

    @Test
    fun `failed ads are counted per ad when the break settles`() {
        val first = preroll.copy(assetId = "asset-0")
        ad(T.BREAK_START)
        ad(T.ERROR, first) // failed before it was ever selected: its attempt is counted here
        ad(T.PLAY)
        ad(T.ERROR)
        ad(T.ERROR) // the same ad again
        assertNull(fields()[AdTracker.ERROR_COUNT]) // not until the break settles
        ad(T.BREAK_END)

        assertEquals(2L, count(AdTracker.ERROR_COUNT))
        assertEquals(1L, count(AdTracker.BREAK_ERROR_COUNT))
        assertEquals(2L, count(AdTracker.STARTUP_ERROR_COUNT)) // nothing rendered in the break
        assertEquals(2L, count(AdTracker.ATTEMPT_COUNT))
    }

    @Test
    fun `a later ad that fails before its first frame is a startup error`() {
        ad(T.BREAK_START)
        ad(T.PLAY)
        content("playing")
        ad(T.ENDED)
        ad(T.PLAY, preroll.copy(assetId = "asset-2"))
        ad(T.ERROR, preroll.copy(assetId = "asset-2", errorCode = "403", errorSource = "media3-hls", errorFatal = false))
        ad(T.BREAK_END)

        val f = fields()
        assertEquals(1L, count(AdTracker.ERROR_COUNT))
        // Counted per ad: asset-2 never rendered, though asset 1 had
        assertEquals(1L, count(AdTracker.STARTUP_ERROR_COUNT))
        assertEquals(JsonPrimitive("403"), f[AdTracker.ERROR_CODE])
        assertEquals(JsonPrimitive("media3-hls"), f[AdTracker.ERROR_SOURCE])
        assertEquals(JsonPrimitive(false), f[AdTracker.ERROR_FATAL])
    }

    private val brokenMidroll = AdModel(
        breakId = "midroll-1",
        breakPosition = "midroll",
        timeOffset = 20_000L,
        tagUrl = "https://ads.example.com/midroll-list.json",
        assetId = "midroll-1:0",
        errorCode = "404",
    )

    @Test
    fun `a midroll whose ad list fails before the break starts is a failed break`() {
        // The "Video with broken Ads" view: the preroll fails inside its break, the midroll's ad
        // list fails ahead of the break, which Media3 then skips without ever starting it
        ad(T.BREAK_START)
        ad(T.PLAY)
        ad(T.ERROR)
        ad(T.BREAK_END)
        advance(10_000)
        ad(T.REQUEST, brokenMidroll, started = true)
        ad(T.ERROR, brokenMidroll, started = true)
        ad(T.ERROR, brokenMidroll, started = true) // reported again: counted once

        assertEquals(2L, count(AdTracker.BREAK_COUNT))
        assertEquals(2L, count(AdTracker.ATTEMPT_COUNT))
        assertEquals(2L, count(AdTracker.ERROR_COUNT))
        assertEquals(2L, count(AdTracker.BREAK_ERROR_COUNT))
        assertEquals(2L, count(AdTracker.STARTUP_ERROR_COUNT))
        assertEquals(JsonPrimitive("midroll"), fields()[AdTracker.BREAK_POSITION])
    }

    @Test
    fun `an error just after its break closed is added to that break`() {
        ad(T.BREAK_START)
        ad(T.PLAY)
        content("playing")
        ad(T.ENDED)
        ad(T.BREAK_END)
        advance(100) // inside the trailing window
        ad(T.ERROR, preroll.copy(assetId = "asset-2"))

        assertEquals(1L, count(AdTracker.BREAK_COUNT))
        assertEquals(1L, count(AdTracker.ERROR_COUNT))
        assertEquals(1L, count(AdTracker.BREAK_ERROR_COUNT))
        // asset-2 failed before its first frame: a startup error, even though the break had rendered an ad
        assertEquals(1L, count(AdTracker.STARTUP_ERROR_COUNT))
    }

    @Test
    fun `a new break's details replace the last break's, never mix with them`() {
        ad(T.BREAK_START)
        ad(T.ERROR, preroll.copy(errorCode = "404"))
        ad(T.BREAK_END)
        advance(10_000)
        ad(T.ERROR, brokenMidroll, started = true)

        val f = fields()
        assertEquals(JsonPrimitive("midroll-1"), f[AdTracker.BREAK_ID])
        assertEquals(JsonPrimitive("midroll"), f[AdTracker.BREAK_POSITION])
        assertEquals(JsonPrimitive(20_000L), f[AdTracker.TIME_OFFSET])
        assertEquals(JsonPrimitive("https://ads.example.com/midroll-list.json"), f[AdTracker.TAG_URL])
        assertEquals(JsonPrimitive("midroll-1:0"), f[AdTracker.ASSET_ID])
        // The midroll never loaded an ad: no asset, and none of the preroll's
        assertNull(f[AdTracker.ASSET_URL])
        assertNull(f[AdTracker.ASSET_HOSTNAME])
        assertNull(f[AdTracker.ASSET_INDEX])
        assertNull(f[AdTracker.ASSET_DURATION])
        assertNull(f[AdTracker.AD_DURATION])
        // View-level, kept across breaks
        assertEquals(JsonPrimitive("404"), f[AdTracker.ERROR_CODE])
        assertEquals(JsonPrimitive("adcdn.example.com"), f[AdTracker.PREROLL_ASSET_HOSTNAME])
    }

    @Test
    fun `ads of one break keep the break's details`() {
        ad(T.BREAK_START)
        ad(T.PLAY)
        ad(T.PLAY, preroll.copy(assetId = "asset-2", assetUrl = null, assetIndex = 1))
        val f = fields()
        assertEquals(JsonPrimitive("asset-2"), f[AdTracker.ASSET_ID])
        assertEquals(JsonPrimitive(1), f[AdTracker.ASSET_INDEX])
        assertEquals(JsonPrimitive("preroll"), f[AdTracker.BREAK_POSITION])
        assertEquals(JsonPrimitive(30_000L), f[AdTracker.AD_DURATION])
    }

    @Test
    fun `leaving during a break before any ad played is an exit before start`() {
        ad(T.BREAK_START)
        ad(T.PLAY)
        ad(T.ERROR)
        AdTracker.onViewEnd()
        assertEquals(1L, count(AdTracker.EXIT_BEFORE_START_COUNT))
        assertEquals(1L, count(AdTracker.ERROR_COUNT)) // the open break is settled
        assertFalse(AdTracker.isBreakActive())
    }

    @Test
    fun `a break that closes without filling is not an exit before start`() {
        ad(T.BREAK_START)
        ad(T.BREAK_END)
        AdTracker.onViewEnd()
        assertNull(fields()[AdTracker.EXIT_BEFORE_START_COUNT])
    }

    @Test
    fun `a break that never closes is settled once it stops making progress`() {
        ad(T.BREAK_START, preroll.copy(breakDuration = 10_000L))
        ad(T.PLAY)
        ad(T.ERROR)
        advance(AdTracker.BREAK_NO_PROGRESS_TIMEOUT_MS)
        assertFalse(AdTracker.isBreakActive())
        assertEquals(1L, count(AdTracker.ERROR_COUNT))
    }

    @Test
    fun `ad playing time counts only playback inside the break`() {
        content("playing")
        advance(5_000) // content
        ad(T.BREAK_START)
        ad(T.PLAY)
        advance(2_000) // still the content frame, the ad is loading
        content("playing")
        advance(3_000)
        // A stall as the SDK applies it: the names it dispatches, then the buffering builders
        content("buffering_start")
        AdTracker.onBufferingStart()
        advance(1_000) // buffering is not playing time
        content("buffering_end")
        AdTracker.onBufferingEnd()
        advance(4_000)
        ad(T.BREAK_END)
        advance(10_000) // content again
        content("pause")

        // From the ad's first frame only: the 2s it loaded are not ad playing time
        assertEquals(7_000L, count(AdTracker.PLAYING_TIME))
    }

    @Test
    fun `an ad that never loads plays no ad time`() {
        // Gowtham's 0a880e06: content kept playing while the midroll ad loaded, then failed
        content("playing")
        advance(5_000)
        ad(T.BREAK_START)
        ad(T.PLAY)
        advance(5_436)
        ad(T.ERROR)
        ad(T.BREAK_END)
        advance(3_000)
        content("pause")

        assertNull(count(AdTracker.PLAYING_TIME))
    }

    @Test
    fun `an ad stalled before its first frame plays no ad time until it shows`() {
        content("playing")
        ad(T.BREAK_START)
        ad(T.PLAY)
        content("buffering_start")
        AdTracker.onBufferingStart() // loading, before the first frame
        advance(8_000)
        content("buffering_end")
        AdTracker.onBufferingEnd()
        content("playing") // first frame
        advance(4_000)
        ad(T.ENDED)
        ad(T.BREAK_END)

        assertEquals(4_000L, count(AdTracker.PLAYING_TIME))
    }

    @Test
    fun `buffering inside a break is an ad rebuffer`() {
        assertFalse(AdTracker.onBufferingStart())
        assertFalse(AdTracker.onBufferingEnd())

        ad(T.BREAK_START)
        ad(T.PLAY)
        ad(T.IMPRESSION)
        assertTrue(AdTracker.onBufferingStart())
        advance(700)
        assertTrue(AdTracker.onBufferingEnd())

        assertEquals(1L, count(AdTracker.REBUFFER_COUNT))
        assertEquals(700L, count(AdTracker.REBUFFER_DURATION))
    }

    @Test
    fun `a stall before the ad's first frame is the ad loading, not a rebuffer`() {
        // The QA view: adPlay, then a 27 ms stall, then adPlaying
        ad(T.BREAK_START)
        ad(T.PLAY)
        assertTrue("still the ad's, not a content rebuffer", AdTracker.onBufferingStart())
        assertTrue(AdTracker.isAdStallOpen())
        advance(27)
        assertTrue(AdTracker.onBufferingEnd())
        assertFalse(AdTracker.isAdStallOpen())
        assertNull(count(AdTracker.REBUFFER_COUNT))
        assertNull(count(AdTracker.REBUFFER_DURATION))

        // Once on screen, a stall is a rebuffer
        ad(T.IMPRESSION)
        assertTrue(AdTracker.onBufferingStart())
        advance(500)
        assertTrue(AdTracker.onBufferingEnd())
        assertEquals(1L, count(AdTracker.REBUFFER_COUNT))
        assertEquals(500L, count(AdTracker.REBUFFER_DURATION))
    }

    @Test
    fun `a load stall still open when the break ends does not hold on to content's buffered`() {
        ad(T.BREAK_START)
        ad(T.PLAY)
        AdTracker.onBufferingStart()
        ad(T.BREAK_END)
        assertFalse(AdTracker.isAdStallOpen())
    }

    @Test
    fun `a pause inside a break is ad time, not content paused time`() {
        ad(T.BREAK_START)
        PlaybackTracker.onPause()
        advance(3_000)
        PlaybackTracker.onPlay()

        val summary = PlaybackTracker.summary()
        assertEquals(3_000L, summary.pausedDuration)
        assertEquals(0L, summary.contentPausedDuration)
    }

    @Test
    fun `a pause carried from a skipped ad into content counts as content paused from the break's end`() {
        // QA view 0a491a53: preroll paused, skipped while paused, content stayed paused for 20 s
        ad(T.BREAK_START)
        ad(T.PLAY)
        content("playing")
        PlaybackTracker.onPause()
        content("pause")
        advance(2_000)
        ad(T.SKIPPED)
        ad(T.BREAK_END)
        assertTrue(AdTracker.isViewerPaused())
        PlaybackTracker.onBreakEndedPaused()
        advance(20_000)
        PlaybackTracker.onPlay()

        val summary = PlaybackTracker.summary()
        assertEquals(22_000L, summary.pausedDuration)
        assertEquals(20_000L, summary.contentPausedDuration)
    }

    @Test
    fun `a pause right after the break ended is content paused time`() {
        // QA view 8b4ebb12: the 0:40 break ended, and content failed and paused 31 ms later
        ad(T.BREAK_START)
        ad(T.PLAY)
        content("playing")
        ad(T.SKIPPED)
        ad(T.BREAK_END)
        advance(31)
        PlaybackTracker.onPause()
        advance(6_508)
        PlaybackTracker.onPlay()

        val summary = PlaybackTracker.summary()
        assertEquals(6_508L, summary.pausedDuration)
        assertEquals(6_508L, summary.contentPausedDuration)
    }

    @Test
    fun `a break that ends while playing leaves the viewer not paused`() {
        ad(T.BREAK_START)
        ad(T.PLAY)
        content("playing")
        ad(T.ENDED)
        ad(T.BREAK_END)
        assertFalse(AdTracker.isViewerPaused())
    }

    @Test
    fun `resuming a paused ad is not a content play`() {
        PlaybackTracker.onPlay() // the view's play
        ad(T.BREAK_START)
        ad(T.PLAY)
        ad(T.IMPRESSION)
        PlaybackTracker.onPause()
        assertEquals(1, PlaybackTracker.onPlay()) // the ad resumes
        ad(T.BREAK_END)
        advance(AdTracker.BREAK_CLEAR_DELAY_MS)
        PlaybackTracker.onPause()
        assertEquals(2, PlaybackTracker.onPlay()) // the content resumes
    }

    @Test
    fun `a view's first play counts even inside a preroll`() {
        ad(T.BREAK_START)
        assertEquals(1, PlaybackTracker.onPlay())
    }

    @Test
    fun `playing inside a preroll is not content starting`() {
        ad(T.BREAK_START)
        PlaybackTracker.onPlaying()
        assertFalse(PlaybackTracker.hasStarted())
        ad(T.BREAK_END)
        advance(AdTracker.BREAK_CLEAR_DELAY_MS)
        PlaybackTracker.onPlaying()
        assertTrue(PlaybackTracker.hasStarted())
    }

    @Test
    fun `break position is derived when the source does not give one`() {
        ad(T.BREAK_START, AdModel(timeOffset = 30_000L), started = true)
        assertEquals(JsonPrimitive("midroll"), fields()[AdTracker.BREAK_POSITION])
        ad(T.BREAK_START, AdModel(timeOffset = 60_000L), started = true)
        assertEquals(JsonPrimitive("postroll"), fields()[AdTracker.BREAK_POSITION])
        ad(T.BREAK_START, AdModel(), started = false)
        assertEquals(JsonPrimitive("preroll"), fields()[AdTracker.BREAK_POSITION])
    }

    @Test
    fun `requests, responses and VAST metadata`() {
        ad(T.REQUEST, AdModel(requestId = "req-1", tagUrl = "https://ads.example.com/vmap"))
        ad(T.RESPONSE, AdModel(requestId = "req-1", responseCount = 0))
        ad(T.PLAY, AdModel(adId = "vast-1", creativeId = "cr-1", wrapperAdIds = listOf("w1", " ", "w2"), skipTimeOffset = 5.0))

        val f = fields()
        assertEquals(1L, count(AdTracker.REQUEST_COUNT))
        assertEquals(JsonPrimitive("req-1"), f[AdTracker.REQUEST_ID])
        assertEquals(JsonPrimitive(0), f[AdTracker.RESPONSE_COUNT]) // ads returned: a no-fill is reported as 0, not omitted
        // VAST details are view-level: not part of the per-event ad state
        assertNull(f[AdTracker.AD_ID])

        val reported = AdTracker.viewDetails(adData = null, includeReported = true)
        assertEquals(JsonPrimitive("vast-1"), reported[AdTracker.AD_ID])
        assertEquals(JsonPrimitive("w1,w2"), reported[AdTracker.WRAPPER_ID])
        assertEquals(JsonPrimitive(5_000L), reported[AdTracker.SKIP_TIME_OFFSET])
    }

    @Test
    fun `the app's ad details win over what an ad SDK reported`() {
        ad(T.PLAY, AdModel(adId = "from-ima", creativeId = "ima-creative"))
        val passed = io.fastpix.data.domain.model.AdDataDetails(adId = "from-app", partner = "partner-1")

        val begin = AdTracker.viewDetails(passed, includeReported = false)
        assertEquals(mapOf(AdTracker.AD_ID to JsonPrimitive("from-app"), AdTracker.PARTNER to JsonPrimitive("partner-1")), begin)

        val completed = AdTracker.viewDetails(passed, includeReported = true)
        assertEquals(JsonPrimitive("from-app"), completed[AdTracker.AD_ID])
        assertEquals(JsonPrimitive("ima-creative"), completed[AdTracker.CREATIVE_ID]) // the app left it out
    }

    @Test
    fun `fields ride the next event after they change, once`() {
        val begin = AdTracker.beginView()
        assertEquals(mapOf(AdTracker.IS_AD_PLAYING to JsonPrimitive(false)), begin.fields)
        AdTracker.commit(begin)

        ad(T.BREAK_START)
        val first = AdTracker.changes()
        assertEquals(JsonPrimitive(true), first.fields[AdTracker.IS_AD_PLAYING])
        assertEquals(JsonPrimitive(1L), first.fields[AdTracker.BREAK_COUNT])
        AdTracker.commit(first)

        assertTrue(AdTracker.changes().fields.isEmpty())
    }

    @Test
    fun `changes of an event that was never stored ride the next one`() {
        AdTracker.commit(AdTracker.beginView())
        ad(T.BREAK_START)
        AdTracker.changes() // lost before it reached the event store: never committed
        assertEquals(JsonPrimitive(1L), AdTracker.changes().fields[AdTracker.BREAK_COUNT])
    }

    @Test
    fun `a late commit from an earlier view is ignored`() {
        ad(T.BREAK_START)
        val stale = AdTracker.changes()
        AdTracker.reset()
        AdTracker.commit(stale)
        ad(T.BREAK_START)
        assertEquals(JsonPrimitive(1L), AdTracker.changes().fields[AdTracker.BREAK_COUNT])
    }

    @Test
    fun `ad fields survive the event store round trip`() {
        playPreroll()
        val event = AdEvent(viewId = "view-1", eventName = T.BREAK_START.wireName).apply {
            trackedFields = JsonObject(fields())
        }
        val restored = EventJsonCodec.deserialize(EventJsonCodec.serialize(event)!!) as AdEvent
        val json = JsonSerializer.json.parseToJsonElement(EventJsonCodec.serialize(restored)!!).jsonObject
        fields().forEach { (key, value) -> assertEquals(key, value.content, json[key]?.let { (it as JsonPrimitive).content }) }
    }
}
