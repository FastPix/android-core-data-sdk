package io.fastpix.data.domain.tracking

import io.fastpix.data.domain.model.AdModel
import io.fastpix.data.domain.model.events.AdEvent
import io.fastpix.data.storage.EventJsonCodec
import io.fastpix.data.utils.Utils
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkAll
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import io.fastpix.data.domain.tracking.AdTracker.AdEventType as T

/** The ad rows of the shared ad events specification, with beacons switched on */
class AdEventRowsTest {

    private var now = 1_000_000L
    private val rows = mutableListOf<AdTracker.AdRow>()

    private val midroll = AdModel(
        breakId = "ad-mid-1", breakPosition = "midroll", timeOffset = 30_000L, breakDuration = 20_000L,
    )
    private val first = midroll.copy(
        assetId = "ad-mid-1-0", assetIndex = 0, assetDuration = 10_000L,
        assetUrl = "https://ads.example.com/mid-1/ad1.m3u8?sig=secret",
        adId = "vast-77213", creativeId = "cr-9041", adSystem = "GDFP",
    )
    private val second = midroll.copy(
        assetId = "ad-mid-1-1", assetIndex = 1, assetUrl = "https://ads.example.com/mid-1/missing.m3u8",
    )

    @Before
    fun setUp() {
        mockkObject(Utils)
        every { Utils.currentTimeStamp() } answers { now }
        AdTracker.reset()
    }

    @After
    fun tearDown() {
        AdTracker.reset()
        unmockkAll()
    }

    private fun ad(type: T, model: AdModel? = first): List<AdTracker.AdRow> =
        AdTracker.onAdEvent(type, model, contentStarted = true, contentDurationMs = 600_000L).also {
            rows += it
            assertInvariants(it)
        }

    private fun content(event: String, adPositionMs: Long? = null): List<AdTracker.AdRow> =
        AdTracker.onContentEvent(event, adPositionMs).also {
            rows += it
            assertInvariants(it)
        }

    private fun holdExpires(): List<AdTracker.AdRow> {
        now += AdTracker.AD_PAUSE_HOLD_MS
        return AdTracker.releaseHeldPause().also {
            rows += it
            assertInvariants(it)
        }
    }

    private fun AdTracker.AdRow.long(key: String) = fields[key]?.content?.toLong() ?: 0L
    private fun AdTracker.AdRow.text(key: String) = fields[key]?.content
    private fun names() = rows.map { it.type.wireName }

    private fun assertInvariants(emitted: List<AdTracker.AdRow>) {
        emitted.forEach { row ->
            assertTrue("impressions exceed attempts", row.long(AdTracker.IMPRESSION_COUNT) <= row.long(AdTracker.ATTEMPT_COUNT))
            val settled = OUTCOME_COUNTERS.sumOf { row.long(it) }
            assertTrue("outcomes exceed attempts: ${row.fields}", settled <= row.long(AdTracker.ATTEMPT_COUNT))
            AdRowFields.COUNTERS.forEach { assertTrue("missing counter $it", it in row.fields) }
        }
    }

    private fun assertReconciled(row: AdTracker.AdRow) =
        assertEquals(row.long(AdTracker.ATTEMPT_COUNT), OUTCOME_COUNTERS.sumOf { row.long(it) })

    /** Rows 41 to 52 of the specification, minus the preroll history */
    @Test
    fun `a two-ad midroll whose second ad fails`() {
        val start = ad(T.BREAK_START, midroll).single()
        assertEquals(JsonPrimitive(true), start.fields[AdTracker.IS_AD_PLAYING])
        assertEquals("ad-mid-1", start.text(AdTracker.BREAK_ID))
        assertEquals("midroll", start.text(AdTracker.BREAK_POSITION))
        assertEquals(30_000L, start.long(AdTracker.TIME_OFFSET))
        assertEquals(20_000L, start.long(AdTracker.AD_DURATION))
        assertNull(start.text(AdTracker.ASSET_ID))

        now += 290
        val play = ad(T.PLAY).single()
        assertEquals("ad-mid-1:0:0", play.text(AdTracker.ATTEMPT_ID))
        assertEquals("ad-mid-1-0", play.text(AdTracker.ASSET_ID))
        assertEquals("https://ads.example.com/mid-1/ad1.m3u8", play.text(AdTracker.ASSET_URL))
        assertEquals("ads.example.com", play.text(AdTracker.ASSET_HOSTNAME))
        assertEquals("vast-77213", play.text(AdTracker.AD_ID))
        assertEquals("cr-9041", play.text(AdTracker.CREATIVE_ID))
        assertEquals("GDFP", play.text(AdTracker.AD_SYSTEM))
        assertEquals(0L, play.long(AdTracker.IMPRESSION_COUNT))

        now += 570
        val impression = content("playing").single()
        assertEquals(T.PLAYING, impression.type)
        assertEquals(JsonPrimitive(false), impression.fields[AdTracker.RESUMED])
        assertEquals(1L, impression.long(AdTracker.IMPRESSION_COUNT))

        now += 2_500
        assertEquals(2_500L, ad(T.FIRST_QUARTILE).single().long(AdTracker.PLAYING_TIME))

        now += 1_500
        assertTrue(content("pause").isEmpty())
        val pause = holdExpires().single()
        assertEquals(T.PAUSE, pause.type)
        assertEquals(4_000L, pause.long(AdTracker.PLAYING_TIME))

        now += 3_000
        val (resumePlay, resume) = content("playing")
        assertEquals(T.PLAY, resumePlay.type)
        assertEquals(JsonPrimitive(true), resume.fields[AdTracker.RESUMED])
        assertEquals(1L, resume.long(AdTracker.IMPRESSION_COUNT))
        assertEquals(4_000L, resume.long(AdTracker.PLAYING_TIME))

        now += 1_000
        ad(T.MIDPOINT)
        now += 2_500
        ad(T.THIRD_QUARTILE)
        now += 2_500
        val ended = ad(T.ENDED).single()
        assertEquals(AdTracker.OUTCOME_COMPLETED, ended.text(AdTracker.OUTCOME))
        assertEquals(1L, ended.long(AdTracker.COMPLETE_COUNT))
        assertEquals(10_000L, ended.long(AdTracker.PLAYING_TIME))

        ad(T.PLAY, second)
        val error = ad(T.ERROR, second.copy(errorSource = "hlsjs", errorCode = "manifestLoadError", errorMessage = "404")).single()
        assertNull(error.text(AdTracker.OUTCOME))
        assertEquals(0L, error.long(AdTracker.ERROR_COUNT))
        assertEquals("hlsjs", error.text(AdTracker.ERROR_SOURCE))
        assertEquals("ad-mid-1:1:0", error.text(AdTracker.ATTEMPT_ID))

        val end = ad(T.BREAK_END, midroll).single()
        assertEquals(JsonPrimitive(false), end.fields[AdTracker.IS_AD_PLAYING])
        assertEquals(AdTracker.REASON_COMPLETED, end.text(AdTracker.BREAK_END_REASON))
        assertEquals(1L, end.long(AdTracker.ERROR_COUNT))
        assertEquals(1L, end.long(AdTracker.BREAK_ERROR_COUNT))
        assertEquals(1L, end.long(AdTracker.STARTUP_ERROR_COUNT))
        assertEquals(0L, end.long(AdTracker.REBUFFER_DURATION))
        assertNull(end.text(AdTracker.ERROR_CODE))
        assertReconciled(end)

        assertEquals(
            listOf(
                "adBreakStart", "adPlay", "adPlaying", "adFirstQuartile", "adPause", "adPlay", "adPlaying",
                "adMidpoint", "adThirdQuartile", "adEnded", "adPlay", "adError", "adBreakEnd",
            ),
            names(),
        )
    }

    @Test
    fun `a skip is terminal and is not a completion`() {
        ad(T.BREAK_START, midroll)
        ad(T.PLAY)
        content("playing")
        val skip = ad(T.SKIPPED).single()
        assertEquals(AdTracker.OUTCOME_SKIPPED, skip.text(AdTracker.OUTCOME))
        assertEquals(1L, skip.long(AdTracker.SKIP_COUNT))
        assertEquals(0L, skip.long(AdTracker.COMPLETE_COUNT))
        assertTrue(ad(T.ENDED).isEmpty())
        assertEquals(AdTracker.REASON_SKIPPED, ad(T.BREAK_END, midroll).single().text(AdTracker.BREAK_END_REASON))
    }

    @Test
    fun `an error followed by recovery is completed with no failure`() {
        ad(T.BREAK_START, midroll)
        ad(T.PLAY)
        ad(T.ERROR)
        content("playing")
        ad(T.ENDED)
        val end = ad(T.BREAK_END, midroll).single()
        assertEquals(0L, end.long(AdTracker.ERROR_COUNT))
        assertEquals(1L, end.long(AdTracker.COMPLETE_COUNT))
        assertReconciled(end)
    }

    @Test
    fun `an error before adPlay does not count the attempt twice`() {
        ad(T.BREAK_START, midroll)
        ad(T.ERROR)
        val play = ad(T.PLAY).single()
        assertEquals(1L, play.long(AdTracker.ATTEMPT_COUNT))
    }

    @Test
    fun `a retried asset is a new attempt of the same ad`() {
        ad(T.BREAK_START, midroll)
        ad(T.PLAY)
        ad(T.ERROR)
        val retry = ad(T.PLAY).single()
        assertEquals("ad-mid-1:0:1", retry.text(AdTracker.ATTEMPT_ID))
        assertEquals(2L, retry.long(AdTracker.ATTEMPT_COUNT))
    }

    @Test
    fun `a pod of four reaches one distinct outcome each`() {
        fun asset(i: Int) = midroll.copy(assetId = "a$i", assetIndex = i)
        ad(T.BREAK_START, midroll)
        ad(T.PLAY, asset(0))
        content("playing")
        ad(T.ENDED, asset(0))
        ad(T.PLAY, asset(1))
        ad(T.ERROR, asset(1))
        ad(T.PLAY, asset(2))
        content("playing")
        ad(T.SKIPPED, asset(2))
        ad(T.PLAY, asset(3))
        ad(T.CANCELED, asset(3))
        val end = ad(T.BREAK_END, midroll).single()

        assertEquals(4L, end.long(AdTracker.ATTEMPT_COUNT))
        assertEquals(1L, end.long(AdTracker.COMPLETE_COUNT))
        assertEquals(1L, end.long(AdTracker.ERROR_COUNT))
        assertEquals(1L, end.long(AdTracker.SKIP_COUNT))
        assertEquals(1L, end.long(AdTracker.CANCELED_COUNT))
        assertReconciled(end)
    }

    @Test
    fun `a late ended cannot change the next ad or count twice`() {
        ad(T.BREAK_START, midroll)
        ad(T.PLAY, first)
        content("playing")
        ad(T.ENDED, first)
        ad(T.PLAY, second)
        assertTrue(ad(T.ENDED, first).isEmpty())
        val rendered = content("playing").single()
        assertEquals("ad-mid-1:1:0", rendered.text(AdTracker.ATTEMPT_ID))
        assertEquals(1L, rendered.long(AdTracker.COMPLETE_COUNT))
    }

    @Test
    fun `a duplicate first frame is one row and one impression`() {
        ad(T.BREAK_START, midroll)
        ad(T.PLAY)
        assertEquals(1, ad(T.IMPRESSION).size)
        assertTrue(content("playing").isEmpty())
        assertEquals(1, rows.count { it.type == T.PLAYING })
    }

    @Test
    fun `an impression is reported as adPlaying, never as its own event`() {
        ad(T.BREAK_START, midroll)
        ad(T.PLAY)
        assertEquals(T.PLAYING, ad(T.IMPRESSION).single().type)
    }

    @Test
    fun `each quartile fires once and a pause does not repeat it`() {
        ad(T.BREAK_START, midroll)
        ad(T.PLAY)
        content("playing")
        assertEquals(1, ad(T.FIRST_QUARTILE).size)
        content("pause")
        content("playing")
        assertTrue(ad(T.FIRST_QUARTILE).isEmpty())
    }

    @Test
    fun `resuming a paused ad sends adPlay before adPlaying, on the same attempt`() {
        ad(T.BREAK_START, midroll)
        ad(T.PLAY)
        content("playing")
        content("pause")
        val resumed = content("playing")
        assertEquals(listOf("adPause", "adPlay", "adPlaying"), resumed.map { it.type.wireName })
        assertEquals(resumed[0].text(AdTracker.ATTEMPT_ID), resumed[1].text(AdTracker.ATTEMPT_ID))
        assertEquals(resumed[1].text(AdTracker.ATTEMPT_ID), resumed[2].text(AdTracker.ATTEMPT_ID))
        assertEquals(1L, ad(T.ENDED).single().long(AdTracker.ATTEMPT_COUNT))
    }

    @Test
    fun `an adPlay the integration sends on resume is not doubled and opens no new attempt`() {
        ad(T.BREAK_START, midroll)
        ad(T.PLAY)
        content("playing")
        content("pause")
        val play = ad(T.PLAY)
        assertEquals(listOf("adPause", "adPlay"), play.map { it.type.wireName })
        assertEquals(listOf("adPlaying"), content("playing").map { it.type.wireName })
        assertEquals(1L, ad(T.ENDED).single().long(AdTracker.ATTEMPT_COUNT))
    }

    @Test
    fun `a host pause and the content pause are one adPause`() {
        ad(T.BREAK_START, midroll)
        ad(T.PLAY)
        content("playing")
        assertTrue(ad(T.PAUSE).isEmpty())
        assertTrue(content("pause").isEmpty())
        assertEquals(1, holdExpires().size)
        assertEquals(1L, ad(T.ENDED).single().long(AdTracker.PAUSE_COUNT))
    }

    @Test
    fun `a replayed break is a new break with its own attempt ids`() {
        fun playBreak(): List<AdTracker.AdRow> {
            val made = ad(T.BREAK_START, midroll) + ad(T.PLAY)
            content("playing")
            ad(T.ENDED)
            ad(T.BREAK_END, midroll)
            now += 1_000
            return made
        }
        val first = playBreak()
        val replay = playBreak()

        assertEquals("ad-mid-1", first[0].text(AdTracker.BREAK_ID))
        assertEquals("ad-mid-1:0:0", first[1].text(AdTracker.ATTEMPT_ID))
        assertEquals("ad-mid-1~2", replay[0].text(AdTracker.BREAK_ID))
        assertEquals("ad-mid-1~2:0:0", replay[1].text(AdTracker.ATTEMPT_ID))
        assertEquals(2L, replay[1].long(AdTracker.ATTEMPT_COUNT))
    }

    @Test
    fun `each adResponse carries the number of ads it returned, as on Web`() {
        val first = ad(T.RESPONSE, midroll.copy(requestId = "ad-mid-1", responseCount = 2)).single()
        assertEquals(2L, first.long(AdTracker.RESPONSE_COUNT))
        assertEquals("ad-mid-1", first.text(AdTracker.REQUEST_ID))
        // A no-fill is 0, and belongs to its own response rather than a running total
        val second = ad(T.RESPONSE, midroll.copy(breakId = "ad-mid-2", requestId = "ad-mid-2", responseCount = 0)).filter { it.type == T.RESPONSE }.single()
        assertEquals("0", second.text(AdTracker.RESPONSE_COUNT))
        assertEquals("ad-mid-2", second.text(AdTracker.REQUEST_ID))
    }

    @Test
    fun `a request for the next break made while one plays is that break's, not the open one's`() {
        ad(T.BREAK_START, midroll)
        ad(T.PLAY, midroll)
        val next = AdModel(
            breakId = "ad-mid-2", breakPosition = "midroll", timeOffset = 55_000L,
            requestId = "ad-mid-2", tagUrl = "https://ads.example.com/mid-2.json",
        )
        val request = ad(T.REQUEST, next).single()
        val response = ad(T.RESPONSE, next.copy(responseCount = 3)).single()

        assertEquals("ad-mid-2", request.text(AdTracker.BREAK_ID))
        assertEquals("ad-mid-2", request.text(AdTracker.REQUEST_ID))
        assertEquals("ad-mid-2", response.text(AdTracker.BREAK_ID))
        assertEquals("3", response.text(AdTracker.RESPONSE_COUNT))
        // The open break keeps its own id, and the next break's tag did not replace its fields
        assertEquals("ad-mid-1", AdTracker.completed()[AdTracker.BREAK_ID]?.content)
        assertNull(AdTracker.completed()[AdTracker.TAG_URL])
    }

    @Test
    fun `a prefetch request before its break starts leaves the view's ad fields on the last break that started`() {
        // QA view 0a491a53: the 20 s break's list was prefetched at 2 s, but never played, and the
        // view's break id and offset pointed at it while the asset url was still the preroll's
        val preroll = first.copy(breakId = "pre", breakPosition = "preroll", timeOffset = 0L)
        ad(T.BREAK_START, preroll)
        ad(T.PLAY, preroll)
        ad(T.ENDED, preroll)
        ad(T.BREAK_END, preroll)
        val next = AdModel(
            breakId = "ad-mid-2", breakPosition = "midroll", timeOffset = 20_000L,
            requestId = "ad-mid-2", tagUrl = "https://ads.example.com/mid-2.json",
        )
        val request = ad(T.REQUEST, next).single()
        ad(T.RESPONSE, next.copy(responseCount = 1))

        // The request's row is the next break's
        assertEquals("ad-mid-2", request.text(AdTracker.BREAK_ID))
        assertEquals("20000", request.text(AdTracker.TIME_OFFSET))
        // The view still describes the preroll, the last break that started
        val view = AdTracker.completed()
        assertEquals("pre", view[AdTracker.BREAK_ID]?.content)
        assertEquals("0", view[AdTracker.TIME_OFFSET]?.content)
        assertEquals("preroll", view[AdTracker.BREAK_POSITION]?.content)
        assertNull(view[AdTracker.TAG_URL])

        // Once that break starts, it describes the view
        ad(T.BREAK_START, next)
        assertEquals("ad-mid-2", AdTracker.completed()[AdTracker.BREAK_ID]?.content)
    }

    @Test
    fun `an ad's first frame shown while it buffers waits for buffered before adPlaying`() {
        // The QA view: adBreakStart, adPlay, buffering, then the first frame, then buffered
        ad(T.BREAK_START, midroll)
        ad(T.PLAY, first)
        AdTracker.onBufferingStart()
        assertEquals(emptyList<AdTracker.AdRow>(), ad(T.IMPRESSION, first))
        now += 3_000
        AdTracker.onBufferingEnd()
        val playing = content("playing")
        assertEquals(listOf("adPlaying"), playing.map { it.type.wireName })
        assertEquals(1L, playing.single().long(AdTracker.IMPRESSION_COUNT))
        assertEquals(listOf("adBreakStart", "adPlay", "adPlaying"), names())
    }

    @Test
    fun `a stall during the ad is sent as adBuffering and adBuffered, and counted as an ad rebuffer`() {
        ad(T.BREAK_START, midroll)
        ad(T.PLAY, first)
        content("playing")
        val stall = ad(T.BUFFERING, null).single()
        assertEquals("adBuffering", stall.type.wireName)
        assertEquals("ad-mid-1:0:0", stall.text(AdTracker.ATTEMPT_ID))
        assertEquals(1L, stall.long(AdTracker.REBUFFER_COUNT))
        // A second report of the same stall adds nothing
        assertTrue(ad(T.BUFFERING, null).isEmpty())
        now += 2_000
        val resumed = ad(T.BUFFERED, null).single()
        assertEquals("adBuffered", resumed.type.wireName)
        assertEquals(2_000L, resumed.long(AdTracker.REBUFFER_DURATION))
        // No stall open: a buffered adds nothing
        assertTrue(ad(T.BUFFERED, null).isEmpty())
    }

    @Test
    fun `a stall outside a break is not the ad's`() {
        assertTrue(ad(T.BUFFERING, null).isEmpty())
        assertTrue(ad(T.BUFFERED, null).isEmpty())
        assertFalse(AdTracker.isAdStallOpen())
    }

    @Test
    fun `a click is sent as adClick on the ad that was clicked`() {
        ad(T.BREAK_START, midroll)
        ad(T.PLAY, first)
        content("playing")
        val click = ad(T.CLICK, first.copy(clickUrl = "https://advertiser.example/landing")).single()
        assertEquals("adClick", click.type.wireName)
        assertEquals("ad-mid-1:0:0", click.text(AdTracker.ATTEMPT_ID))
        assertEquals("https://advertiser.example/landing", click.text(AdTracker.CLICK_URL))
    }

    @Test
    fun `a pause right before the view ends is not reported`() {
        ad(T.BREAK_START, midroll)
        ad(T.PLAY)
        content("playing")
        content("pause")
        assertTrue(AdTracker.hasHeldPause())
        now += 44
        AdTracker.onViewEnd()
        assertTrue(AdTracker.releaseHeldPause().isEmpty())
        val completed = AdTracker.completed()
        assertEquals(null, completed[AdTracker.PAUSE_COUNT])
        assertEquals("1", completed[AdTracker.ABANDONED_COUNT]?.content)
        assertTrue(rows.none { it.type == T.PAUSE })
    }

    @Test
    fun `a resume inside the hold sends the pause first, with the time it happened`() {
        ad(T.BREAK_START, midroll)
        ad(T.PLAY)
        content("playing")
        val pausedAt = now
        content("pause")
        now += 100
        val made = content("playing")
        assertEquals(listOf(T.PAUSE, T.PLAY, T.PLAYING), made.map { it.type })
        assertEquals(pausedAt, made.first().occurredAt)
        assertEquals(JsonPrimitive(true), made.last().fields[AdTracker.RESUMED])
    }

    @Test
    fun `a pause after a player error is not an adPause`() {
        ad(T.BREAK_START, midroll)
        ad(T.PLAY)
        content("playing")
        content("error")
        content("pause")
        assertFalse(AdTracker.hasHeldPause())
        assertTrue(holdExpires().isEmpty())
    }

    @Test
    fun `a player error during the hold cancels the pause`() {
        ad(T.BREAK_START, midroll)
        ad(T.PLAY)
        content("playing")
        content("pause")
        content("error")
        assertTrue(holdExpires().isEmpty())
    }

    @Test
    fun `pulses keep an ad that is playing from timing out`() {
        ad(T.BREAK_START, midroll.copy(breakDuration = 600_000L))
        ad(T.PLAY)
        content("playing")
        repeat(12) {
            now += 10_000
            assertTrue(content("pulse").isEmpty())
        }
        assertTrue(AdTracker.isInsideBreak())
    }

    @Test
    fun `an ad on screen stops making progress once the player has failed`() {
        ad(T.BREAK_START, midroll.copy(breakDuration = 600_000L))
        ad(T.PLAY)
        content("playing")
        content("error")
        now += 20_000
        assertTrue(content("pulse").isEmpty())
        now += AdTracker.BREAK_NO_PROGRESS_TIMEOUT_MS - 20_000
        val end = content("pulse").single()
        assertEquals(AdTracker.REASON_TIMED_OUT, end.text(AdTracker.BREAK_END_REASON))
        assertEquals(1L, end.long(AdTracker.TIMED_OUT_COUNT))
        assertReconciled(end)
    }

    /** A stall in the order the SDK applies it: the content event, then the buffering builder */
    private fun stallStarts() {
        content("buffering_start")
        AdTracker.onBufferingStart()
    }

    private fun stallEnds() {
        content("buffering_end")
        AdTracker.onBufferingEnd()
    }

    private fun adPlayingTime(): Long? = AdTracker.completed()[AdTracker.PLAYING_TIME]?.content?.toLong()

    private fun adOnScreen() {
        ad(T.BREAK_START, midroll.copy(breakDuration = 600_000L))
        ad(T.PLAY)
        content("playing")
    }

    @Test
    fun `ad playing time counts playback only`() {
        // 10s of playback
        adOnScreen()
        now += 10_000
        assertEquals(10_000L, ad(T.ENDED).single().long(AdTracker.PLAYING_TIME))
    }

    @Test
    fun `ad playing time leaves out a stall`() {
        adOnScreen()
        now += 10_000
        stallStarts()
        now += 20_000
        stallEnds()
        assertEquals(10_000L, adPlayingTime())
    }

    @Test
    fun `ad playing time leaves out a pause`() {
        adOnScreen()
        now += 10_000
        content("pause")
        now += 20_000
        assertEquals(10_000L, ad(T.ENDED).last().long(AdTracker.PLAYING_TIME))
    }

    @Test
    fun `ad playing time resumes after a stall with no playing event`() {
        adOnScreen()
        now += 4_000
        stallStarts()
        now += 5_000
        stallEnds()
        now += 4_000 // the 10 s ad's playback, inside its length
        assertEquals(8_000L, ad(T.ENDED).single().long(AdTracker.PLAYING_TIME))
    }

    @Test
    fun `an ad that ends while stalled leaves the stall out`() {
        adOnScreen()
        now += 10_000
        stallStarts()
        now += 5_000
        assertEquals(10_000L, ad(T.ENDED).single().long(AdTracker.PLAYING_TIME))
    }

    @Test
    fun `a player failure closes the playing interval`() {
        adOnScreen()
        now += 10_000
        content("error")
        now += 20_000
        AdTracker.onViewEnd()
        assertEquals(10_000L, adPlayingTime())
    }

    @Test
    fun `an ad frozen in the playing state times out even though pulses continue`() {
        adOnScreen()
        var position = 1_000L
        content("pulse", position)
        repeat(2) {
            now += 10_000
            position += 10_000
            assertTrue(content("pulse", position).isEmpty())
        }
        // The picture freezes: still "playing", pulses still arrive, the position stops
        repeat(2) {
            now += 10_000
            assertTrue(content("pulse", position).isEmpty())
        }
        now += 10_000
        val end = content("pulse", position).single()
        assertEquals(AdTracker.REASON_TIMED_OUT, end.text(AdTracker.BREAK_END_REASON))
        assertReconciled(end)
    }

    @Test
    fun `an ad whose position advances does not time out`() {
        adOnScreen()
        var position = 0L
        repeat(12) {
            now += 10_000
            position += 10_000
            assertTrue(content("pulse", position).isEmpty())
        }
        assertTrue(AdTracker.isInsideBreak())
    }

    @Test
    fun `a failed player's break times out at its deadline, stamped when it expired`() {
        adOnScreen()
        val lastProgress = now
        now += 10_000
        content("error") // the player stops: no pulse or event follows
        assertEquals(lastProgress + AdTracker.BREAK_NO_PROGRESS_TIMEOUT_MS, AdTracker.watchdogDeadline())
        now += 59_000 // the check runs late
        val end = AdTracker.checkWatchdog().single()
        assertEquals(AdTracker.REASON_TIMED_OUT, end.text(AdTracker.BREAK_END_REASON))
        assertEquals(lastProgress + AdTracker.BREAK_NO_PROGRESS_TIMEOUT_MS, end.occurredAt)
        assertEquals(10_000L, end.long(AdTracker.PLAYING_TIME))
        assertNull(AdTracker.watchdogDeadline())
    }

    @Test
    fun `the watchdog deadline moves with progress and stops while paused`() {
        adOnScreen()
        assertEquals(now + AdTracker.BREAK_NO_PROGRESS_TIMEOUT_MS, AdTracker.watchdogDeadline())
        now += 10_000
        content("pulse")
        assertEquals(now + AdTracker.BREAK_NO_PROGRESS_TIMEOUT_MS, AdTracker.watchdogDeadline())
        content("pause")
        assertNull(AdTracker.watchdogDeadline())
        now += 120_000
        assertTrue(AdTracker.checkWatchdog().isEmpty())
        content("playing")
        assertEquals(now + AdTracker.BREAK_NO_PROGRESS_TIMEOUT_MS, AdTracker.watchdogDeadline())
    }

    @Test
    fun `the watchdog check does nothing before the deadline`() {
        adOnScreen()
        now += AdTracker.BREAK_NO_PROGRESS_TIMEOUT_MS - 1
        assertTrue(AdTracker.checkWatchdog().isEmpty())
        assertTrue(AdTracker.isInsideBreak())
    }

    @Test
    fun `the same break reported started twice is one break, not a replay`() {
        ad(T.BREAK_START, midroll)
        assertTrue(ad(T.BREAK_START, midroll).isEmpty())
        val play = ad(T.PLAY).single()
        assertEquals("ad-mid-1:0:0", play.text(AdTracker.ATTEMPT_ID))
        assertEquals("1", AdTracker.completed()[AdTracker.BREAK_COUNT]?.content)
    }

    @Test
    fun `a duplicate start inside one opening is ignored but a genuine reopening is a replay`() {
        val opened = ad(T.BREAK_START, midroll).single()
        assertTrue(ad(T.BREAK_START, midroll).isEmpty())
        ad(T.PLAY)
        content("playing")
        ad(T.ENDED)
        ad(T.BREAK_END, midroll)
        now += 1_000
        val reopened = ad(T.BREAK_START, midroll).single()
        assertTrue(ad(T.BREAK_START, midroll).isEmpty())
        val replayPlay = ad(T.PLAY).single()

        assertEquals("ad-mid-1", opened.text(AdTracker.BREAK_ID))
        assertEquals("ad-mid-1~2", reopened.text(AdTracker.BREAK_ID))
        assertEquals("ad-mid-1~2:0:0", replayPlay.text(AdTracker.ATTEMPT_ID))
        assertEquals("2", AdTracker.completed()[AdTracker.BREAK_COUNT]?.content)
    }

    @Test
    fun `a stall that outlasts the no progress interval times the ad out`() {
        ad(T.BREAK_START, midroll.copy(breakDuration = 600_000L))
        ad(T.PLAY)
        content("playing")
        AdTracker.onBufferingStart()
        now += AdTracker.BREAK_NO_PROGRESS_TIMEOUT_MS
        assertEquals(AdTracker.REASON_TIMED_OUT, content("pulse").single().text(AdTracker.BREAK_END_REASON))
    }

    @Test
    fun `an ad that never loads times out and its stall carries on as content buffering`() {
        // QA's view: a seek lands in the midroll, adPlay, the ad loads forever; no frame, no playing
        ad(T.BREAK_START, midroll)
        ad(T.PLAY)
        assertTrue(AdTracker.onBufferingStart())
        assertFalse(AdTracker.takeStallOutlivedBreak())
        now += AdTracker.BREAK_NO_PROGRESS_TIMEOUT_MS
        val rows = AdTracker.checkWatchdog()
        // The ad never started: adError, then adBreakEnd, both stamped when the break expired
        assertEquals(listOf(T.ERROR, T.BREAK_END), rows.map { it.type })
        val error = rows.first()
        assertEquals(AdTracker.STARTUP_TIMEOUT_CODE, error.text(AdTracker.ERROR_CODE))
        assertEquals(AdTracker.STARTUP_TIMEOUT_SOURCE, error.text(AdTracker.ERROR_SOURCE))
        assertEquals(AdTracker.OUTCOME_FAILED, error.text(AdTracker.OUTCOME))
        assertEquals(rows.last().occurredAt, error.occurredAt)
        val end = rows.last()
        assertEquals(AdTracker.REASON_TIMED_OUT, end.text(AdTracker.BREAK_END_REASON))
        assertEquals(1L, end.long(AdTracker.ERROR_COUNT))
        assertEquals(1L, end.long(AdTracker.STARTUP_ERROR_COUNT))
        assertEquals(1L, end.long(AdTracker.BREAK_ERROR_COUNT))
        assertEquals(0L, end.long(AdTracker.TIMED_OUT_COUNT))
        val completed = AdTracker.completed()
        assertEquals(AdTracker.STARTUP_TIMEOUT_CODE, completed[AdTracker.ERROR_CODE]?.content)
        assertEquals("1", completed[AdTracker.STARTUP_ERROR_COUNT]?.content)
        assertTrue(AdTracker.takeStallOutlivedBreak())
        assertFalse(AdTracker.takeStallOutlivedBreak())
        // The player's buffered once it recovers is content's, not an adBuffered after the break
        assertFalse(AdTracker.isAdStallOpen())
        assertFalse(AdTracker.isInsideBreak())
    }

    @Test
    fun `a break that ends while its ad is still loading leaves content buffering`() {
        // The ad fails while loading and the player stays stalled, now on content
        ad(T.BREAK_START, midroll)
        ad(T.PLAY)
        assertTrue(AdTracker.onBufferingStart())
        now += 3_000
        ad(T.BREAK_END, midroll)
        assertTrue(AdTracker.takeStallOutlivedBreak())
        assertFalse(AdTracker.isAdStallOpen())
    }

    @Test
    fun `a passed-over break's error during a break is not reported`() {
        // QA: a seek from 0:06 to 0:55 played the @40 break; the @20 break's asset list failed in
        // the background and showed up as a break at 0:20, which the viewer never reached
        val passed = AdModel(
            breakId = "ad-mid-20", breakPosition = "midroll", timeOffset = 20_000L,
            errorCode = "IOException", errorSource = "media3-hls", errorFatal = true,
        )
        ad(T.BREAK_START, midroll)
        ad(T.PLAY)
        assertTrue(ad(T.ERROR, passed).isEmpty())
        content("playing")
        ad(T.ENDED)
        val after = ad(T.BREAK_END, midroll)
        assertEquals(listOf(T.BREAK_END), after.map { it.type })
        assertEquals(0L, after.single().long(AdTracker.ERROR_COUNT))
        assertEquals(1L, after.single().long(AdTracker.BREAK_COUNT))
    }

    @Test
    fun `another break's error during a break is reported after it, as that break failing`() {
        // The next break's (@60) asset list fails in the background while the @30 break plays
        val skipped = AdModel(
            breakId = "ad-mid-20", breakPosition = "midroll", timeOffset = 60_000L,
            errorCode = "IOException", errorSource = "media3-hls", errorFatal = true,
        )
        ad(T.BREAK_START, midroll)
        val play = ad(T.PLAY).single()
        assertTrue(ad(T.ERROR, skipped).isEmpty())
        content("playing")
        ad(T.ENDED)
        val after = ad(T.BREAK_END, midroll)
        assertEquals(listOf(T.BREAK_END, T.BREAK_START, T.ERROR, T.BREAK_END), after.map { it.type })
        // The open break's own ad is untouched: one attempt, no error
        assertEquals("ad-mid-1:0:0", play.text(AdTracker.ATTEMPT_ID))
        assertEquals(1L, after.first().long(AdTracker.ATTEMPT_COUNT))
        assertEquals(0L, after.first().long(AdTracker.ERROR_COUNT))
        assertEquals(AdTracker.REASON_COMPLETED, after.first().text(AdTracker.BREAK_END_REASON))
        // The failed break is its own, with its own id
        assertEquals("ad-mid-20", after[1].text(AdTracker.BREAK_ID))
        assertEquals("ad-mid-20", after[2].text(AdTracker.BREAK_ID))
        assertEquals(1L, after.last().long(AdTracker.ERROR_COUNT))
        assertEquals(2L, after.last().long(AdTracker.BREAK_COUNT))
    }

    @Test
    fun `a break that ends normally sends no content buffering`() {
        adOnScreen()
        ad(T.ENDED)
        ad(T.BREAK_END, midroll)
        assertFalse(AdTracker.takeStallOutlivedBreak())
    }

    @Test
    fun `a break that times out with no stall open sends no content buffering`() {
        adOnScreen()
        now += AdTracker.BREAK_NO_PROGRESS_TIMEOUT_MS
        AdTracker.checkWatchdog()
        assertFalse(AdTracker.takeStallOutlivedBreak())
    }

    @Test
    fun `an ad that started and then froze times out without an ad error`() {
        adOnScreen()
        now += AdTracker.BREAK_NO_PROGRESS_TIMEOUT_MS
        val end = AdTracker.checkWatchdog().single()
        assertEquals(T.BREAK_END, end.type)
        assertEquals(1L, end.long(AdTracker.TIMED_OUT_COUNT))
        assertEquals(0L, end.long(AdTracker.ERROR_COUNT))
        assertEquals(0L, end.long(AdTracker.STARTUP_ERROR_COUNT))
    }

    @Test
    fun `buffering after the break ends is a content rebuffer, not an ad one`() {
        ad(T.BREAK_START, midroll)
        ad(T.PLAY)
        content("playing")
        ad(T.ENDED)
        ad(T.BREAK_END, midroll)
        assertFalse(AdTracker.onBufferingStart())
        now += 70
        assertFalse(AdTracker.onBufferingEnd())
        val completed = AdTracker.completed()
        assertEquals(null, completed[AdTracker.REBUFFER_COUNT])
        assertEquals(null, completed[AdTracker.REBUFFER_DURATION])
    }

    @Test
    fun `a stall inside an ad is not an adPause`() {
        ad(T.BREAK_START, midroll)
        ad(T.PLAY)
        content("playing")
        AdTracker.onBufferingStart()
        assertTrue(content("pause").isEmpty())
        AdTracker.onBufferingEnd()
        assertTrue(content("playing").isEmpty())
        assertEquals(0L, ad(T.ENDED).single().long(AdTracker.PAUSE_COUNT))
    }

    @Test
    fun `no fill inside a break closes with no attempt`() {
        ad(T.BREAK_START, midroll)
        val end = ad(T.BREAK_END, midroll).single()
        assertEquals(AdTracker.REASON_NO_FILL, end.text(AdTracker.BREAK_END_REASON))
        assertEquals(0L, end.long(AdTracker.ATTEMPT_COUNT))
    }

    @Test
    fun `an empty ad list before the break makes its own break rows once`() {
        val made = ad(T.RESPONSE, midroll.copy(responseCount = 0))
        assertEquals(listOf(T.RESPONSE, T.BREAK_START, T.BREAK_END), made.map { it.type })
        assertEquals(AdTracker.REASON_NO_FILL, made.last().text(AdTracker.BREAK_END_REASON))
        assertEquals(1L, made.last().long(AdTracker.BREAK_COUNT))
        assertEquals(listOf(T.RESPONSE), ad(T.RESPONSE, midroll.copy(responseCount = 0)).map { it.type })
    }

    @Test
    fun `an ad list that fails before the break makes a failed break`() {
        val made = ad(T.ERROR, midroll.copy(errorCode = "404"))
        assertEquals(listOf(T.BREAK_START, T.ERROR, T.BREAK_END), made.map { it.type })
        assertEquals(JsonPrimitive(true), made[1].fields[AdTracker.IS_AD_PLAYING])
        assertEquals(AdTracker.REASON_FAILED, made.last().text(AdTracker.BREAK_END_REASON))
        assertEquals(1L, made.last().long(AdTracker.STARTUP_ERROR_COUNT))
        assertReconciled(made.last())
        assertTrue(ad(T.ERROR, midroll.copy(errorCode = "404")).isEmpty())
    }

    @Test
    fun `a fatal error closes the outcome on its own row`() {
        ad(T.BREAK_START, midroll)
        ad(T.PLAY)
        val error = ad(T.ERROR, first.copy(errorFatal = true)).single()
        assertEquals(AdTracker.OUTCOME_FAILED, error.text(AdTracker.OUTCOME))
        assertEquals(0L, error.long(AdTracker.ERROR_COUNT)) // still counted at settlement
    }

    @Test
    fun `an unexplained early end is unknown and never a skip`() {
        ad(T.BREAK_START, midroll)
        ad(T.PLAY)
        content("playing")
        val end = ad(T.BREAK_END, midroll).single()
        assertEquals(1L, end.long(AdTracker.UNKNOWN_COUNT))
        assertEquals(0L, end.long(AdTracker.SKIP_COUNT))
    }

    @Test
    fun `the view ending mid-ad abandons the attempt`() {
        ad(T.BREAK_START, midroll)
        ad(T.PLAY)
        content("playing")
        AdTracker.onViewEnd()
        val completed = AdTracker.completed()
        assertEquals("1", completed[AdTracker.ABANDONED_COUNT]?.content)
        assertEquals(JsonPrimitive(true), completed[AdTracker.IS_AD_PLAYING])
        assertEquals(AdTracker.REASON_VIEW_ENDED, completed[AdTracker.BREAK_END_REASON]?.content)
    }

    @Test
    fun `the watchdog closes a break that stops making progress`() {
        ad(T.BREAK_START, midroll)
        ad(T.PLAY)
        now += AdTracker.BREAK_NO_PROGRESS_TIMEOUT_MS
        // The ad never started, so the timeout is its startup error: adError, then adBreakEnd
        val rows = content("pulse")
        assertEquals(listOf(T.ERROR, T.BREAK_END), rows.map { it.type })
        val end = rows.last()
        assertEquals(AdTracker.REASON_TIMED_OUT, end.text(AdTracker.BREAK_END_REASON))
        assertEquals(1L, end.long(AdTracker.STARTUP_ERROR_COUNT))
        assertEquals(0L, end.long(AdTracker.TIMED_OUT_COUNT))
        assertFalse(AdTracker.isBreakActive())
        assertReconciled(end)
    }

    @Test
    fun `a long pause does not time out a break`() {
        ad(T.BREAK_START, midroll)
        ad(T.PLAY)
        content("playing")
        content("pause")
        now += 60_000
        assertTrue(content("pulse").isEmpty())
        now += 60_000
        assertTrue(content("pulse").isEmpty())
        assertTrue(AdTracker.isInsideBreak())
    }

    @Test
    fun `the hard limit closes a break that plays too long`() {
        ad(T.BREAK_START, midroll)
        ad(T.PLAY)
        content("playing")
        now += 80_000 // four times the scheduled 20s
        assertEquals(AdTracker.REASON_TIMED_OUT, content("pulse").single().text(AdTracker.BREAK_END_REASON))
    }

    @Test
    fun `a break opening over an unclosed one closes it first`() {
        ad(T.BREAK_START, midroll)
        val made = ad(T.BREAK_START, midroll.copy(breakId = "ad-mid-2"))
        assertEquals(listOf(T.BREAK_END, T.BREAK_START), made.map { it.type })
        assertEquals("ad-mid-1", made.first().text(AdTracker.BREAK_ID))
        assertEquals("ad-mid-2", made.last().text(AdTracker.BREAK_ID))
    }

    @Test
    fun `is ad playing is false as soon as the break ends`() {
        ad(T.BREAK_START, midroll)
        ad(T.BREAK_END, midroll)
        assertEquals(JsonPrimitive(false), AdTracker.changes().fields[AdTracker.IS_AD_PLAYING])
    }

    @Test
    fun `an ad row joins the change baseline only for what it carried`() {
        AdTracker.commit(AdTracker.beginView())
        val row = ad(T.BREAK_START, midroll).single()
        AdTracker.commit(row)
        val changes = AdTracker.changes().fields
        assertNull(changes[AdTracker.BREAK_COUNT])
        assertEquals(JsonPrimitive(true), changes[AdTracker.HAS_AD]) // not on the row, so it still rides
    }

    @Test
    fun `a new event survives the event store round trip`() {
        ad(T.BREAK_START, midroll)
        ad(T.PLAY)
        content("playing")
        val skip = ad(T.SKIPPED).single()
        val event = AdEvent(viewId = "v", eventName = skip.type.wireName).apply { trackedFields = JsonObject(skip.fields) }
        val restored = EventJsonCodec.deserialize(EventJsonCodec.serialize(event)!!) as AdEvent
        assertEquals("adSkipped", restored.eventName)
        assertEquals(AdTracker.OUTCOME_SKIPPED, restored.trackedFields!![AdTracker.OUTCOME]?.let { (it as JsonPrimitive).content })
    }

    private companion object {
        val OUTCOME_COUNTERS by lazy {
            listOf(
                AdTracker.COMPLETE_COUNT, AdTracker.ERROR_COUNT, AdTracker.SKIP_COUNT, AdTracker.CANCELED_COUNT,
                AdTracker.ABANDONED_COUNT, AdTracker.TIMED_OUT_COUNT, AdTracker.UNKNOWN_COUNT,
            )
        }
    }
}
