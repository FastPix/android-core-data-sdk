package io.fastpix.data.domain.registry

import io.fastpix.data.domain.model.events.AdEvent
import io.fastpix.data.domain.model.events.BufferedEvent
import io.fastpix.data.domain.model.events.BufferingEvent
import io.fastpix.data.domain.model.events.EndedEvent
import io.fastpix.data.domain.model.events.ErrorEvent
import io.fastpix.data.domain.model.events.PauseEvent
import io.fastpix.data.domain.model.events.PlayEvent
import io.fastpix.data.domain.model.events.PlayerReadyEvent
import io.fastpix.data.domain.model.events.PlayingEvent
import io.fastpix.data.domain.model.events.PulseEvent
import io.fastpix.data.domain.model.events.RequestCancelledEvent
import io.fastpix.data.domain.model.events.RequestCompletedEvent
import io.fastpix.data.domain.model.events.RequestFailedEvent
import io.fastpix.data.domain.model.events.SeekedEvent
import io.fastpix.data.domain.model.events.SeekingEvent
import io.fastpix.data.domain.model.events.TRACKED_FIELDS
import io.fastpix.data.domain.model.events.VariantChangedEvent
import io.fastpix.data.domain.model.events.ViewBeginEvent
import io.fastpix.data.domain.model.events.ViewCompletedEvent
import io.fastpix.data.domain.tracking.CmcdParser
import io.fastpix.data.domain.tracking.PlayerStateTracker
import io.fastpix.data.domain.tracking.TrackedFields
import io.fastpix.data.storage.EventJsonCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Golden tests: a wire key that drifts, duplicates or goes undeclared fails the build */
class FastPixParameterKeyTest {

    private data class InventoryRow(
        val canonicalName: String,
        val wireKey: String,
        val valueType: String,
        val android: String,
    )

    private val inventory: List<InventoryRow> by lazy {
        val stream = javaClass.classLoader!!.getResourceAsStream("parameter_inventory.csv")!!
        stream.bufferedReader().readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .drop(1)
            .map { line ->
                val cells = line.split(',')
                InventoryRow(cells[0], cells[1], cells[2], cells[4])
            }
    }

    private val eventSerialNames: Map<String, Set<String>> = listOf(
        "play" to PlayEvent.serializer(),
        "playing" to PlayingEvent.serializer(),
        "pause" to PauseEvent.serializer(),
        "ended" to EndedEvent.serializer(),
        "pulse" to PulseEvent.serializer(),
        "seeked" to SeekedEvent.serializer(),
        "seeking" to SeekingEvent.serializer(),
        "buffered" to BufferedEvent.serializer(),
        "buffering" to BufferingEvent.serializer(),
        "error" to ErrorEvent.serializer(),
        "playerReady" to PlayerReadyEvent.serializer(),
        "viewBegin" to ViewBeginEvent.serializer(),
        "viewCompleted" to ViewCompletedEvent.serializer(),
        "variantChanged" to VariantChangedEvent.serializer(),
        "requestCompleted" to RequestCompletedEvent.serializer(),
        "requestFailed" to RequestFailedEvent.serializer(),
        "requestCanceled" to RequestCancelledEvent.serializer(),
        "ad" to AdEvent.serializer(),
    ).associate { (name, serializer) ->
        val descriptor = serializer.descriptor
        name to (0 until descriptor.elementsCount).map(descriptor::getElementName).toSet()
    }

    @Test
    fun `registry matches the shared inventory exactly`() {
        assertEquals(151, inventory.size)
        val expected = inventory.map { "${it.canonicalName},${it.wireKey},${it.valueType},${it.android}" }
        val actual = FastPixParameterKey.entries.map {
            "${it.canonicalName},${it.wireKey},${it.valueType.name.lowercase()},${it.availability.name.lowercase()}"
        }
        assertEquals(expected, actual)
    }

    @Test
    fun `no two parameters share a wire key or a canonical name`() {
        val wireKeys = FastPixParameterKey.entries.map { it.wireKey }
        assertEquals(wireKeys.size, wireKeys.toSet().size)
        val names = FastPixParameterKey.entries.map { it.canonicalName }
        assertEquals(names.size, names.toSet().size)
    }

    @Test
    fun `no parameter collides with a core key`() {
        val collisions = FastPixParameterKey.entries.map { it.wireKey }.filter { it in CoreWireKeys.ALL }
        assertTrue("collisions: $collisions", collisions.isEmpty())
    }

    @Test
    fun `every key on every event class is declared`() {
        val declared = FastPixParameterKey.entries.map { it.wireKey }.toSet() + CoreWireKeys.ALL + TRACKED_FIELDS
        eventSerialNames.forEach { (event, names) ->
            val undeclared = names - declared
            assertTrue("$event has undeclared keys $undeclared", undeclared.isEmpty())
        }
    }

    @Test
    fun `fixed-event parameters name their exact events`() {
        val unnamed = FastPixParameterKey.entries
            .filter { it.eventPolicy == EventPolicy.FIXED_EVENTS && it.events.isEmpty() }
        assertTrue("fixed-event keys without events: $unnamed", unnamed.isEmpty())
        val unknown = FastPixParameterKey.entries.flatMap { it.events }
            .filter { it !in EventNames.CONTENT && it !in EventNames.ADS }
        assertTrue("unknown event names: $unknown", unknown.isEmpty())
    }

    @Test
    fun `each event class carries exactly the typed parameters the registry assigns to it`() {
        val typed = FastPixParameterKey.entries.filter {
            it.transport == Transport.TYPED_FIELD && it.availability == Availability.SUPPORTED
        }
        eventSerialNames.filterKeys { it != "ad" }.forEach { (event, names) ->
            val carried = names.filter { name -> typed.any { it.wireKey == name } }.toSet()
            val expected = typed.filter { event in it.events }.map { it.wireKey }.toSet()
            assertEquals("event $event: missing ${expected - carried}, unexpected ${carried - expected}", expected, carried)
        }
    }

    @Test
    fun `typed fields only use typed-transport parameters`() {
        val tracked = FastPixParameterKey.TRACKED_WIRE_KEYS
        eventSerialNames.forEach { (event, names) ->
            val misplaced = names.filter { it in tracked }
            assertTrue("$event declares tracked keys as properties: $misplaced", misplaced.isEmpty())
        }
    }

    @Test
    fun `every supported typed parameter is on at least one event`() {
        val allNames = eventSerialNames.values.flatten().toSet()
        val missing = FastPixParameterKey.entries
            .filter { it.transport == Transport.TYPED_FIELD && it.availability == Availability.SUPPORTED }
            .map { it.wireKey }
            .filter { it !in allNames }
        assertTrue("supported but never emitted: $missing", missing.isEmpty())
    }

    @Test
    fun `excluded parameters are on no event`() {
        val allNames = eventSerialNames.values.flatten().toSet()
        val excluded = FastPixParameterKey.entries.filter { it.availability == Availability.EXCLUDED }
            .map { it.wireKey }
        assertTrue(excluded.none { it in allNames })
    }

    @Test
    fun `derived key sets come from the registry`() {
        assertEquals(FastPixParameterKey.TRACKED_WIRE_KEYS, TrackedFields.ALL_KEYS)
        assertEquals(
            FastPixParameterKey.wireKeys(EventPolicy.CHANGE_TRACKED) + FastPixParameterKey.wireKeys(EventPolicy.VIEW_BEGIN_ONLY),
            PlayerStateTracker.ALL_KEYS
        )
        assertEquals(FastPixParameterKey.wireKeys(EventPolicy.REQUEST_EVENTS), CmcdParser.KEYS)
        assertTrue(FastPixParameterKey.STRIPPED_ON_COMPLETED.containsAll(PlayerStateTracker.ALL_KEYS))
    }

    @Test
    fun `the serializer regroups registry tracked keys and nothing else`() {
        val stored = """{"evna":"play","vdid":"v1","plmu":true,"rqmcbi":3200,"zzzz":1}"""
        val event = EventJsonCodec.deserialize(stored) as PlayEvent

        assertEquals(setOf("plmu", "rqmcbi"), event.trackedFields!!.keys)
        assertEquals("v1", event.videoId)
    }

    /**
     * Wire keys are not free text: each is its canonical name with every word replaced by the
     * shared fragment (view → ve, last → la, …), the dictionary the Web SDK encodes with. A key
     * typed by hand into the registry and the inventory alike passes the golden test; it fails here
     */
    @Test
    fun `every wire key is its canonical name encoded with the shared word dictionary`() {
        val dictionary = javaClass.classLoader!!.getResourceAsStream("wire_key_words.csv")!!
            .bufferedReader().readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") && it != "word,fragment" }
            .associate { line -> line.split(",").let { it[0] to it[1] } }

        val wrong = FastPixParameterKey.entries.mapNotNull { key ->
            val encoded = key.canonicalName.split("_").joinToString("") { word ->
                dictionary[word] ?: "<$word not in the dictionary>"
            }
            "${key.canonicalName}: ${key.wireKey} should be $encoded".takeIf { encoded != key.wireKey }
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

}
