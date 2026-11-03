package io.fastpix.data.utils

import io.fastpix.data.domain.registry.Availability
import io.fastpix.data.domain.registry.CoreWireKeys
import io.fastpix.data.domain.registry.FastPixParameterKey
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The single place where omission rules from [FastPixParameterKey] are applied, to every event,
 * just before serialization. Trackers and builders report raw values and never omit on their own.
 *
 * - null is never sent, and neither is a blank string
 * - 0 and false are kept: there is no generic rule that drops them (seeded counters rely on this)
 * - excluded and deferred parameters are never sent
 * - a key that is neither a registry parameter nor a core key is dropped and logged
 */
object OmissionFilter {

    private const val TAG = "OmissionFilter"

    fun apply(event: JsonObject): JsonObject {
        val kept = LinkedHashMap<String, JsonElement>(event.size)
        for ((key, value) in event) {
            val parameter = FastPixParameterKey.fromWireKey(key)
            when {
                parameter != null -> if (keep(parameter, value)) kept[key] = value
                key in CoreWireKeys.ALL -> kept[key] = value
                else -> Logger.logWarning(TAG, "Dropped undeclared key: $key")
            }
        }
        return JsonObject(kept)
    }

    private fun keep(parameter: FastPixParameterKey, value: JsonElement): Boolean {
        if (value is JsonNull) return false
        if (value is JsonPrimitive && value.isString && value.content.isBlank()) return false
        return when (parameter.availability) {
            Availability.SUPPORTED -> true
            Availability.EXCLUDED -> false
            Availability.DEFERRED -> false
        }
    }
}
