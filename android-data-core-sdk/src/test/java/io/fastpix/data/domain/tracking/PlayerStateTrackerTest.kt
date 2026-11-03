package io.fastpix.data.domain.tracking

import io.fastpix.data.domain.SDKConfiguration
import io.fastpix.data.domain.model.EventRequest
import io.fastpix.data.domain.model.Metadata
import io.fastpix.data.domain.model.events.PlayEvent
import io.fastpix.data.domain.model.events.TRACKED_FIELDS
import io.fastpix.data.storage.EventJsonCodec
import io.fastpix.data.utils.JsonSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PlayerStateTrackerTest {

    private lateinit var player: FakePlayer
    private lateinit var config: SDKConfiguration

    @Before
    fun setUp() {
        player = FakePlayer()
        config = SDKConfiguration(workspaceId = "ws", playerListener = player)
        PlayerStateTracker.reset()
    }

    /** viewBegin accepted by the event store */
    private fun begin() = PlayerStateTracker.beginView(config).also(PlayerStateTracker::commit).fields

    /** Another event accepted by the event store */
    private fun accepted(event: String) =
        PlayerStateTracker.changesFor(config, event)?.also(PlayerStateTracker::commit)?.fields

    @Test
    fun `viewBegin carries full snapshot with defaults`() {
        val state = begin()

        assertEquals(JsonPrimitive(false), state[PlayerStateTracker.MUTED])
        assertEquals(JsonPrimitive(false), state[PlayerStateTracker.DEFAULT_MUTED])
        assertEquals(JsonPrimitive(1.0), state[PlayerStateTracker.PLAYBACK_RATE])
        assertEquals(JsonPrimitive(1.0), state[PlayerStateTracker.DEFAULT_PLAYBACK_RATE])
        assertEquals(JsonPrimitive("HLS"), state[PlayerStateTracker.STREAM_PROTOCOL])
        assertFalse(state.containsKey(PlayerStateTracker.PROGRAM_DATE_TIME))
        assertFalse(state.containsKey(PlayerStateTracker.SUBTITLES_ON))
    }

    @Test
    fun `events before an accepted viewBegin carry nothing`() {
        assertNull(PlayerStateTracker.changesFor(config, "playerReady"))
        PlayerStateTracker.beginView(config) // built but never accepted
        assertNull(PlayerStateTracker.changesFor(config, "play"))
    }

    @Test
    fun `other events carry only changed keys`() {
        begin()
        assertTrue(accepted("play")!!.isEmpty())

        player.rate = 1.5
        assertEquals(setOf(PlayerStateTracker.PLAYBACK_RATE), accepted("pause")!!.keys)
        assertTrue(accepted("play")!!.isEmpty())
    }

    @Test
    fun `muted is never inferred from volume`() {
        player.muted = null
        begin()
        player.volume = 0.0

        val changes = accepted("pause")!!
        assertEquals(setOf(PlayerStateTracker.VOLUME_LEVEL), changes.keys)
        assertFalse(changes.containsKey(PlayerStateTracker.MUTED))
    }

    @Test
    fun `a rejected event leaves the baseline so its change rides the next accepted event`() {
        begin()
        player.volume = 0.4
        val rejected = PlayerStateTracker.changesFor(config, "pause")!!
        assertEquals(setOf(PlayerStateTracker.VOLUME_LEVEL), rejected.fields.keys)
        // not committed: the event store rejected it

        assertEquals(setOf(PlayerStateTracker.VOLUME_LEVEL), accepted("play")!!.keys)
    }

    @Test
    fun `a late commit from an earlier view never becomes the new view's baseline`() {
        val oldView = PlayerStateTracker.beginView(config)
        PlayerStateTracker.reset() // a new view starts before the old event reached Room
        PlayerStateTracker.commit(oldView)
        assertNull(PlayerStateTracker.changesFor(config, "play"))
    }

    @Test
    fun `values are compared at 2 decimals but sent raw`() {
        begin()
        player.volume = 1.0004
        assertTrue(accepted("pause")!!.isEmpty())

        player.volume = 0.7213
        assertEquals(JsonPrimitive(0.7213), accepted("play")!![PlayerStateTracker.VOLUME_LEVEL])
    }

    @Test
    fun `defaults are never re-sent`() {
        begin()
        player.rate = 2.0
        assertEquals(setOf(PlayerStateTracker.PLAYBACK_RATE), accepted("play")!!.keys)
    }

    @Test
    fun `pip stays true once seen`() {
        begin()
        player.pip = true
        assertEquals(JsonPrimitive(true), accepted("play")!![PlayerStateTracker.IS_PIP])
        player.pip = false
        assertTrue(accepted("pause")!!.isEmpty())
    }

    @Test
    fun `nothing buffered ahead is omitted`() {
        player.buffer = 0L
        assertFalse(begin().containsKey(PlayerStateTracker.BUFFER_LENGTH))
    }

    @Test
    fun `language tags are normalized to BCP-47`() {
        player.subtitlesOn = true
        player.subtitlesLanguage = "en_US"
        player.audioLanguage = "eng"
        val state = begin()
        assertEquals(JsonPrimitive("en-US"), state[PlayerStateTracker.SUBTITLES_LANGUAGE])
        assertEquals(JsonPrimitive("en"), state[PlayerStateTracker.AUDIO_LANGUAGE])
    }

    @Test
    fun `variantChanged always carries stream protocol`() {
        begin()
        assertEquals(setOf(PlayerStateTracker.STREAM_PROTOCOL), accepted("variantChanged")!!.keys)
    }

    @Test
    fun `program date time only for live`() {
        player.pdt = 1_700_000_000_000L
        assertFalse(begin().containsKey(PlayerStateTracker.PROGRAM_DATE_TIME))

        player.live = true
        assertTrue(begin().containsKey(PlayerStateTracker.PROGRAM_DATE_TIME))
    }

    @Test
    fun `tracked fields are flattened on the wire and survive storage round trip`() {
        val event = PlayEvent(eventName = "play").apply {
            trackedFields = JsonObject(mapOf(PlayerStateTracker.MUTED to JsonPrimitive(true)))
        }

        val stored = EventJsonCodec.serialize(event)!!
        val storedJson = JsonSerializer.json.parseToJsonElement(stored).jsonObject
        assertEquals(JsonPrimitive(true), storedJson[PlayerStateTracker.MUTED])
        assertFalse(storedJson.containsKey(TRACKED_FIELDS))
        assertEquals(JsonPrimitive(EventJsonCodec.FORMAT_VERSION), storedJson[EventJsonCodec.FORMAT_VERSION_KEY])

        val restored = EventJsonCodec.deserialize(stored)!!
        assertEquals(event.trackedFields, restored.trackedFields)

        val request = EventRequest(Metadata(0L), listOf(restored))
        val wire = JsonSerializer.json.encodeToJsonElement(EventRequest.serializer(), request)
        val wireEvent = wire.jsonObject["events"]!!.jsonArray[0].jsonObject
        assertEquals(JsonPrimitive(true), wireEvent[PlayerStateTracker.MUTED])
        assertFalse(wireEvent.containsKey(TRACKED_FIELDS))
        assertFalse(wireEvent.containsKey(EventJsonCodec.FORMAT_VERSION_KEY))
    }
}
