package io.fastpix.data.utils

import io.fastpix.data.domain.model.events.BaseEvent
import io.fastpix.data.domain.model.events.TRACKED_FIELDS
import io.fastpix.data.domain.tracking.TrackedFields
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlinx.serialization.json.jsonObject

/**
 * Wraps an event serializer so [BaseEvent.trackedFields] travels as top-level keys, and applies
 * [OmissionFilter] to every event it writes.
 * Encoding lifts its entries into the event object; decoding gathers the known
 * tracked keys back into it, so stored events round-trip unchanged.
 */
class FlattenedEventSerializer<T : BaseEvent>(serializer: KSerializer<T>) :
    JsonTransformingSerializer<T>(serializer) {

    override fun transformSerialize(element: JsonElement): JsonElement {
        val event = element.jsonObject
        val trackedFields = event[TRACKED_FIELDS] as? JsonObject
        val flat = if (trackedFields == null) event else JsonObject(event - TRACKED_FIELDS + trackedFields)
        return OmissionFilter.apply(flat)
    }

    override fun transformDeserialize(element: JsonElement): JsonElement {
        val event = element.jsonObject
        val (state, rest) = event.entries.partition { it.key in TrackedFields.ALL_KEYS }
        if (state.isEmpty()) return element
        return JsonObject(
            rest.associate { it.key to it.value } +
                    (TRACKED_FIELDS to JsonObject(state.associate { it.key to it.value }))
        )
    }
}
