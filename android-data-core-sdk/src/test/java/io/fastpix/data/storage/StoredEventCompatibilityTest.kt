package io.fastpix.data.storage

import io.fastpix.data.domain.model.events.AdEvent
import io.fastpix.data.domain.model.events.PlayEvent
import io.fastpix.data.domain.model.events.ViewBeginEvent
import io.fastpix.data.domain.model.events.ViewCompletedEvent
import io.fastpix.data.domain.registry.FastPixParameterKey
import io.fastpix.data.utils.JsonSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The persistence contract across SDK versions. Events are stored as one JSON string per Room row,
 * so there is no schema migration; these tests pin down how stored JSON from other versions decodes.
 */
class StoredEventCompatibilityTest {

    private fun parse(json: String): JsonObject = JsonSerializer.json.parseToJsonElement(json).jsonObject

    private val newKeys = FastPixParameterKey.entries.map { it.wireKey }.toSet()

    /** viewBegin as SDK 1.3.1 stored it: flat core keys, no format version, no new parameters */
    private val storedBy131ViewBegin = """
        {"wsid":"ws","veid":"view-1","vesqnu":"1","plsqnu":1,"bedn":"anlytix.io","plphti":0,
         "vitp":1792070151505,"plinid":"player-1","vewati":"0","vicity":"wifi","evna":"viewBegin",
         "plisfl":"false","vest":1792070151505,"snid":"session-1","vdid":"video-1","vdtt":"Title",
         "plna":"media3","osna":"Android","osvn":"16","br":"io.fastpix.app","brvn":"1.0",
         "vdsmty":"on-demand","vdsocc":"c2.android.avc.decoder","cm1":"Custom 1","vdcn":"cloudflare"}
    """.trimIndent()

    /** viewCompleted as SDK 1.3.1 stored it */
    private val storedBy131ViewCompleted = """
        {"wsid":"ws","veid":"view-1","vesqnu":"9","plsqnu":9,"plphti":38880,"vitp":1792070200480,
         "evna":"viewCompleted","vectpbti":"38000","verbdu":"0","verbfq":"0.0","plwt":"412","plht":"915"}
    """.trimIndent()

    @Test
    fun `a viewBegin stored by 1_3_1 decodes in this version`() {
        val event = EventJsonCodec.deserialize(storedBy131ViewBegin) as ViewBeginEvent

        assertEquals("view-1", event.viewId)
        assertEquals("io.fastpix.app", event.applicationName) // br keeps its property name
        assertEquals("1.0", event.applicationVersion)
        assertNull(event.hostApplicationName)
        assertNull(event.trackedFields)
    }

    @Test
    fun `a viewCompleted stored by 1_3_1 decodes and has none of the new fields`() {
        val event = EventJsonCodec.deserialize(storedBy131ViewCompleted) as ViewCompletedEvent
        assertEquals("38000", event.videoContentPlaybackTime)
        assertNull(event.viewEventCount)
        assertNull(event.viewPausedDuration)
    }

    @Test
    fun `a 1_3_1 event retried by this version is sent with its original keys only`() {
        val restored = EventJsonCodec.deserialize(storedBy131ViewBegin)!!
        val resent = parse(EventJsonCodec.serialize(restored)!!)
        val original = parse(storedBy131ViewBegin)

        original.forEach { (key, value) -> assertEquals(key, value, resent[key]) }
        assertTrue(resent.keys.none { it in newKeys })
        assertEquals(JsonPrimitive(EventJsonCodec.FORMAT_VERSION), resent[EventJsonCodec.FORMAT_VERSION_KEY])
    }

    @Test
    fun `an event stored by a newer version drops the keys this version does not know`() {
        val storedByNewer = """
            {"wsid":"ws","veid":"view-1","evna":"play","vdid":"video-1","vepyco":2,"plmu":true,
             "zzfuturekey":"x","plnewstate":3,"_sv":2}
        """.trimIndent()

        val restored = EventJsonCodec.deserialize(storedByNewer) as PlayEvent
        val resent = parse(EventJsonCodec.serialize(restored)!!)

        assertEquals(JsonPrimitive(2), resent["vepyco"])
        assertEquals(JsonPrimitive(true), resent["plmu"])
        assertFalse(resent.containsKey("zzfuturekey"))
        assertFalse(resent.containsKey("plnewstate"))
        assertEquals(JsonPrimitive(EventJsonCodec.FORMAT_VERSION), resent[EventJsonCodec.FORMAT_VERSION_KEY])
    }

    @Test
    fun `an ad event stored by this version survives reload unchanged`() {
        val event = AdEvent(viewId = "view-1", viewSequenceNumber = "7", eventName = "adPlaying").apply {
            trackedFields = JsonObject(
                mapOf(
                    FastPixParameterKey.VIEW_AD_ATTEMPT_ID.wireKey to JsonPrimitive("ad-mid-1~2:0:0"),
                    FastPixParameterKey.VIEW_AD_ATTEMPT_COUNT.wireKey to JsonPrimitive(0L),
                    FastPixParameterKey.VIEW_AD_RESUMED.wireKey to JsonPrimitive(false),
                )
            )
        }
        val stored = EventJsonCodec.serialize(event)!!
        val reloaded = EventJsonCodec.serialize(EventJsonCodec.deserialize(stored)!!)!!

        // A retry resends the same payload, measured zeros included, so the backend can deduplicate it
        assertEquals(parse(stored), parse(reloaded))
    }

    @Test
    fun `an event type this version does not know is kept as its stored wire JSON`() {
        val stored = """{"evna":"adfuture","veid":"view-1","vavz":{"x":1},"_sv":2}"""
        assertNull(EventJsonCodec.deserialize(stored))

        val raw = EventJsonCodec.deserializeForUpload(stored)!!
        assertEquals("adfuture", raw.eventName)
        // Re-stored (a failed batch put back) with nothing lost
        assertEquals(parse(stored) - "_sv", parse(EventJsonCodec.serialize(raw)!!) - "_sv")
    }

    @Test
    fun `a row that is not an event is corrupt`() {
        assertNull(EventJsonCodec.deserializeForUpload("""{"evna":"pl"""))
        assertNull(EventJsonCodec.deserializeForUpload("""[1,2]"""))
        assertNull(EventJsonCodec.deserializeForUpload("""{"foo":"bar"}"""))
    }

    @Test
    fun `an event stored by this version survives reload unchanged`() {
        val event = PlayEvent(viewId = "view-1", eventName = "play", videoId = "video-1").apply {
            viewPlayedCount = 3
            trackedFields = JsonObject(
                mapOf(
                    FastPixParameterKey.PLAYER_PLAYBACK_RATE.wireKey to JsonPrimitive(1.5),
                    FastPixParameterKey.PLAYER_SUBTITLES_LANGUAGE_CODE.wireKey to JsonPrimitive("en-US"),
                )
            )
        }
        val stored = EventJsonCodec.serialize(event)!!
        val reloaded = EventJsonCodec.serialize(EventJsonCodec.deserialize(stored)!!)!!

        assertEquals(parse(stored), parse(reloaded))
    }
}
