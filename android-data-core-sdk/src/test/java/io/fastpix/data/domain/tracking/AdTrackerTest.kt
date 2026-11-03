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
    fun `a failure after an impression is not a startup error`() {
        ad(T.BREAK_START)
        ad(T.PLAY)
        content("playing")
        ad(T.ENDED)
        ad(T.PLAY, preroll.copy(assetId = "asset-2"))
        ad(T.ERROR, preroll.copy(assetId = "asset-2", errorCode = "403", errorSource = "media3-hls", errorFatal = false))
        ad(T.BREAK_END)

        val f = fields()
        assertEquals(1L, count(AdTracker.ERROR_COUNT))
        assertNull(f[AdTracker.STARTUP_ERROR_COUNT])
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
        assertNull(fields()[AdTracker.STARTUP_ERROR_COUNT]) // the break had rendered an ad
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
    fun `a break that never closes is settled at its deadline`() {
        ad(T.BREAK_START, preroll.copy(breakDuration = 10_000L))
        ad(T.PLAY)
        ad(T.ERROR)
        advance(AdTracker.breakTimeout(10_000L)) // 2 x 10s + 30s
        assertFalse(AdTracker.isBreakActive())
        assertEquals(1L, count(AdTracker.ERROR_COUNT))
        assertEquals(120_000L, AdTracker.breakTimeout(null))
        assertEquals(120_000L, AdTracker.breakTimeout(100_000L))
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
        content("buffering")
        advance(1_000) // buffering is not playing time
        content("buffered")
        content("playing")
        advance(4_000)
        ad(T.BREAK_END)
        advance(10_000) // content again
        content("pause")

        // Playing never stopped across the break opening, so its 2s count too
        assertEquals(9_000L, count(AdTracker.PLAYING_TIME))
    }

    @Test
    fun `buffering inside a break is an ad rebuffer`() {
        assertFalse(AdTracker.onBufferingStart())
        assertFalse(AdTracker.onBufferingEnd())

        ad(T.BREAK_START)
        assertTrue(AdTracker.onBufferingStart())
        advance(700)
        assertTrue(AdTracker.onBufferingEnd())

        assertEquals(1L, count(AdTracker.REBUFFER_COUNT))
        assertEquals(700L, count(AdTracker.REBUFFER_DURATION))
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
        assertEquals(JsonPrimitive(0), f[AdTracker.RESPONSE_COUNT]) // a no-fill is reported, not omitted
        // VAST details are view-level: not part of the per-event ad state
        assertNull(f[AdTracker.AD_ID])

        val reported = AdTracker.viewDetails(adData = null, includeReported = true)
        assertEquals(JsonPrimitive("vast-1"), reported[AdTracker.AD_ID])
        assertEquals(JsonPrimitive("w1,w2"), reported[AdTracker.WRAPPER_ID])
        assertEquals(JsonPrimitive(5.0), reported[AdTracker.SKIP_TIME_OFFSET])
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
