package io.fastpix.data.domain.tracking

import io.fastpix.data.domain.registry.FastPixParameterKey
import kotlinx.serialization.json.JsonPrimitive

/**
 * view_max_playhead_position: the furthest content position this view has reached, in ms.
 * Sampled on every event the SDK builds (request events arrive several times a second while
 * playing, pulses every ten seconds), so it trails the true furthest point by at most one event.
 * A seek ahead counts as reaching that point, as on Web. Not tracked for live, where the
 * position follows the stream's own timeline
 */
object PlayheadTracker {

    private val KEY = FastPixParameterKey.VIEW_MAX_PLAYHEAD_POSITION.wireKey

    private val lock = Any()
    private var maxPosition: Long? = null

    fun reset() = synchronized(lock) {
        maxPosition = null
    }

    fun observe(positionMs: Int?, isLive: Boolean?) = synchronized(lock) {
        if (isLive == true || positionMs == null || positionMs < 0) return@synchronized
        maxPosition = maxOf(maxPosition ?: 0L, positionMs.toLong())
    }

    fun fields(): Map<String, JsonPrimitive> = synchronized(lock) {
        maxPosition?.let { mapOf(KEY to JsonPrimitive(it)) }.orEmpty()
    }
}
