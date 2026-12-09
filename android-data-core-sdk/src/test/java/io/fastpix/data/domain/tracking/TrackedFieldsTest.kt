package io.fastpix.data.domain.tracking

import io.fastpix.data.domain.SDKConfiguration
import io.fastpix.data.domain.model.events.ViewCompletedEvent
import io.fastpix.data.domain.registry.FastPixParameterKey
import io.fastpix.data.storage.EventJsonCodec
import io.fastpix.data.utils.JsonSerializer
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TrackedFieldsTest {

    private lateinit var player: FakePlayer
    private lateinit var config: SDKConfiguration

    @Before
    fun setUp() {
        player = FakePlayer()
        config = SDKConfiguration(workspaceId = "ws", playerListener = player)
        PlayerStateTracker.reset()
        RenditionTracker.reset()
        AdTracker.reset()
        PlayheadTracker.reset()
    }

    private fun accepted(event: String) = TrackedFields.prepare(config, event).also { it.commit() }.fields

    private fun captureInitial() {
        player.bitrate = "1500000"
        RenditionTracker.observe(config)
    }

    @Test
    fun `initial rendition is absent until captured`() {
        assertFalse(accepted("viewBegin")!!.containsKey(RenditionTracker.INITIAL_BITRATE))
    }

    @Test
    fun `initial rendition rides only viewBegin and viewCompleted`() {
        captureInitial()
        assertEquals(JsonPrimitive(1_500_000L), accepted("viewBegin")!![RenditionTracker.INITIAL_BITRATE])
        for (event in listOf("play", "pause", "pulse", "variantChanged")) {
            assertFalse(event, accepted(event).orEmpty().containsKey(RenditionTracker.INITIAL_BITRATE))
        }
        assertEquals(JsonPrimitive(1_500_000L), accepted("viewCompleted")!![RenditionTracker.INITIAL_BITRATE])
    }

    @Test
    fun `initial codecs and dynamic range also ride every pulse`() {
        player.videoCodecValue = "avc1.64001f"
        player.audioCodecValue = "mp4a.40.2"
        player.dynamicRangeValue = "SDR"
        captureInitial()
        val onPulse = mapOf(
            RenditionTracker.INITIAL_SOURCE_CODEC to JsonPrimitive("h264"),
            RenditionTracker.INITIAL_AUDIO_CODEC to JsonPrimitive("aac"),
            RenditionTracker.INITIAL_DYNAMIC_RANGE_TYPE to JsonPrimitive("SDR"),
        )
        for (event in listOf("viewBegin", "pulse", "pulse", "viewCompleted")) {
            val fields = accepted(event)!!
            onPulse.forEach { (key, value) -> assertEquals("$event $key", value, fields[key]) }
        }
        for (event in listOf("play", "pause", "variantChanged")) {
            assertTrue(event, accepted(event).orEmpty().keys.none { it in onPulse })
        }
    }

    @Test
    fun `viewCompleted strips every registry-stripped key`() {
        accepted("viewBegin")
        captureInitial()
        val fields = accepted("viewCompleted")!!
        assertTrue(fields.keys.none { it in FastPixParameterKey.STRIPPED_ON_COMPLETED })
        assertEquals(setOf(RenditionTracker.INITIAL_BITRATE, AdTracker.IS_AD_PLAYING), fields.keys)
    }

    @Test
    fun `an uncommitted event does not move the baseline`() {
        accepted("viewBegin")
        player.rate = 2.0
        TrackedFields.prepare(config, "pause") // rejected: never committed
        assertEquals(JsonPrimitive(2.0), accepted("play")!![PlayerStateTracker.PLAYBACK_RATE])
    }

    @Test
    fun `request events carry CMCD in full every time`() {
        accepted("viewBegin")
        player.cmcd = "br=3200,bl=21300,sid=\"abc\""

        repeat(2) {
            val fields = accepted("requestCompleted")!!
            assertEquals(JsonPrimitive(3200L), fields["rqmcbi"])
            assertEquals(JsonPrimitive("abc"), fields["rqmcsnid"])
        }
    }

    @Test
    fun `other events never carry CMCD`() {
        accepted("viewBegin")
        player.cmcd = "br=3200"
        for (event in listOf("play", "pulse", "viewCompleted")) {
            assertFalse(accepted(event).orEmpty().containsKey("rqmcbi"))
        }
    }

    @Test
    fun `ad fields ride the content events once they change`() {
        assertEquals(JsonPrimitive(false), accepted("viewBegin")!![AdTracker.IS_AD_PLAYING])
        AdTracker.onAdEvent(AdTracker.AdEventType.BREAK_START, null, contentStarted = false, contentDurationMs = null)

        val play = accepted("play")!!
        assertEquals(JsonPrimitive(true), play[AdTracker.HAS_AD])
        assertEquals(JsonPrimitive(true), play[AdTracker.IS_AD_PLAYING])
        assertFalse(accepted("pause").orEmpty().containsKey(AdTracker.HAS_AD))
        assertEquals(JsonPrimitive(true), accepted("viewCompleted")!![AdTracker.HAS_AD])
    }

    @Test
    fun `a view without ads carries only that no ad is playing`() {
        val fields = TrackedFields.prepare(config, "viewCompleted").fields!!
        assertEquals(mapOf(AdTracker.IS_AD_PLAYING to JsonPrimitive(false)), fields)
    }

    @Test
    fun `initial rendition keys survive storage round trip`() {
        captureInitial()
        val event = ViewCompletedEvent(eventName = "viewCompleted").apply {
            trackedFields = TrackedFields.prepare(config, "viewCompleted").fields
        }

        val stored = EventJsonCodec.serialize(event)!!
        assertEquals(
            JsonPrimitive(1_500_000L),
            JsonSerializer.json.parseToJsonElement(stored).jsonObject[RenditionTracker.INITIAL_BITRATE]
        )
        assertEquals(event.trackedFields, EventJsonCodec.deserialize(stored)!!.trackedFields)
    }

    @Test
    fun `the app's ad details ride viewBegin and viewCompleted only`() {
        val withAds = SDKConfiguration(
            workspaceId = "ws",
            playerListener = player,
            adData = io.fastpix.data.domain.model.AdDataDetails(
                adId = "ad-1", creativeId = "cr-1", wrapperSystems = listOf("A", "B"), skipTimeOffset = 5.0,
            ),
        )
        fun accepted(event: String) = TrackedFields.prepare(withAds, event).also { it.commit() }.fields

        val begin = accepted("viewBegin")!!
        assertEquals(JsonPrimitive("ad-1"), begin[AdTracker.AD_ID])
        assertEquals(JsonPrimitive("A,B"), begin[AdTracker.WRAPPER_SYSTEMS])
        assertEquals(JsonPrimitive(5_000L), begin[AdTracker.SKIP_TIME_OFFSET])
        assertFalse(accepted("play").orEmpty().containsKey(AdTracker.AD_ID))
        assertEquals(JsonPrimitive("cr-1"), accepted("viewCompleted")!![AdTracker.CREATIVE_ID])
    }

    private val maxPlayhead = FastPixParameterKey.VIEW_MAX_PLAYHEAD_POSITION.wireKey

    @Test
    fun `max playhead keeps the furthest position, also after seeking back`() {
        player.playhead = 0
        accepted("viewBegin")
        player.playhead = 150_000
        accepted("requestCompleted")
        player.playhead = 40_000
        assertEquals(JsonPrimitive(150_000L), accepted("pause")!![maxPlayhead])
        assertEquals(JsonPrimitive(150_000L), accepted("viewCompleted")!![maxPlayhead])
    }

    @Test
    fun `max playhead rides only pulse, pause, ended and viewCompleted`() {
        player.playhead = 5_000
        for (event in listOf("viewBegin", "play", "playing", "seeked", "requestCompleted")) {
            assertFalse(event, accepted(event).orEmpty().containsKey(maxPlayhead))
        }
        for (event in listOf("pulse", "pause", "ended", "viewCompleted")) {
            assertEquals(event, JsonPrimitive(5_000L), accepted(event)!![maxPlayhead])
        }
    }

    @Test
    fun `max playhead counts the position a seek left`() {
        player.playhead = 18_343 // the player already reports the seek target
        TrackedFields.prepare(config, "seeking", eventPlayheadMs = 23_343).commit()
        player.playhead = 15_150
        assertEquals(JsonPrimitive(23_343L), accepted("pause")!![maxPlayhead])
    }

    @Test
    fun `max playhead is not tracked for live`() {
        player.live = true
        player.playhead = 90_000_000
        assertFalse(accepted("viewCompleted").orEmpty().containsKey(maxPlayhead))
    }
}
