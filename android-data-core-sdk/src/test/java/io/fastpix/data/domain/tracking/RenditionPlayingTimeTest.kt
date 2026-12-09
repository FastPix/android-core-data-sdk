package io.fastpix.data.domain.tracking

import io.fastpix.data.domain.SDKConfiguration
import io.fastpix.data.utils.Utils
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkAll
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** video_source_playing_time: content playing time at the outgoing rendition, as Web reports it */
class RenditionPlayingTimeTest {

    private var now = 1_000_000L
    private lateinit var config: SDKConfiguration

    @Before
    fun setUp() {
        mockkObject(Utils)
        every { Utils.currentTimeStamp() } answers { now }
        config = SDKConfiguration(workspaceId = "ws", playerListener = FakePlayer())
        RenditionTracker.reset()
        AdTracker.reset()
        PlayerStateTracker.reset()
    }

    @After
    fun tearDown() = unmockkAll()

    private fun accepted(event: String) = TrackedFields.prepare(config, event).also { it.commit() }.fields

    private fun playingTime(event: String) = accepted(event)?.get(RenditionTracker.PLAYING_TIME)

    @Test
    fun `the stretch at the outgoing rendition rides variantChanged, then starts again`() {
        RenditionTracker.onContentEvent("playing")
        now += 4_000
        assertEquals(JsonPrimitive(4_000L), playingTime("variantChanged"))
        now += 1_500
        assertEquals(JsonPrimitive(1_500L), playingTime("variantChanged"))
    }

    @Test
    fun `paused and buffering time is not playing time`() {
        RenditionTracker.onContentEvent("playing")
        now += 2_000
        RenditionTracker.onContentEvent("pause")
        now += 10_000
        RenditionTracker.onContentEvent("playing")
        now += 1_000
        RenditionTracker.onContentEvent("buffering_start") // the name the SDK dispatches
        now += 3_000
        assertEquals(JsonPrimitive(3_000L), playingTime("variantChanged"))
    }

    @Test
    fun `playing time resumes when a stall ends, with no playing event`() {
        RenditionTracker.onContentEvent("playing")
        now += 10_000
        RenditionTracker.onContentEvent("buffering_start")
        now += 5_000
        RenditionTracker.onContentEvent("buffering_end")
        now += 10_000
        assertEquals(JsonPrimitive(20_000L), playingTime("variantChanged"))
    }

    @Test
    fun `the last stretch rides viewCompleted, and no other event carries it`() {
        RenditionTracker.onContentEvent("playing")
        now += 2_000
        assertFalse(accepted("pulse").orEmpty().containsKey(RenditionTracker.PLAYING_TIME))
        assertEquals(JsonPrimitive(2_000L), playingTime("viewCompleted"))
    }

    @Test
    fun `nothing played means nothing sent`() {
        assertNull(playingTime("variantChanged"))
    }

    @Test
    fun `ad break time is excluded`() {
        RenditionTracker.onContentEvent("playing")
        now += 1_000
        RenditionTracker.onAdBoundary()
        AdTracker.onAdEvent(AdTracker.AdEventType.BREAK_START, null, contentStarted = true, contentDurationMs = null)
        now += 5_000
        RenditionTracker.onAdBoundary()
        AdTracker.onAdEvent(AdTracker.AdEventType.BREAK_END, null, contentStarted = true, contentDurationMs = null)
        now += 2_000
        // Content again from the break's end, as ad playing time stops there
        assertEquals(JsonPrimitive(3_000L), playingTime("variantChanged"))
    }

    @Test
    fun `a stretch whose event was never stored rides the next one`() {
        RenditionTracker.onContentEvent("playing")
        now += 1_000
        TrackedFields.prepare(config, "variantChanged") // lost: never committed
        now += 1_000
        assertEquals(JsonPrimitive(2_000L), playingTime("variantChanged"))
    }
}
