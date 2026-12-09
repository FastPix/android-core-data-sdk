package io.fastpix.data.domain.tracking

import io.fastpix.data.domain.SDKConfiguration
import io.fastpix.data.domain.registry.FastPixParameterKey
import kotlinx.serialization.json.JsonObject

/**
 * Builds [io.fastpix.data.domain.model.events.BaseEvent.trackedFields] for an event from the
 * trackers, following each key's event policy in [FastPixParameterKey]:
 * player state and ad state by the change rule, the initial rendition on the events each of its
 * keys lists (viewBegin and viewCompleted; codecs and dynamic range also on pulse), the furthest
 * playhead position on pulse, pause, ended and viewCompleted, and each request's CMCD on request events.
 */
object TrackedFields {

    /** Every key that travels in trackedFields; the serializer regroups exactly these */
    val ALL_KEYS: Set<String> = FastPixParameterKey.TRACKED_WIRE_KEYS

    private const val VIEW_BEGIN = "viewBegin"
    private const val VIEW_COMPLETED = "viewCompleted"
    private const val VARIANT_CHANGED = "variantChanged"

    /** Request events carry the request's CMCD in full, outside the change filter */
    private val REQUEST_EVENTS = setOf("requestCompleted", "requestFailed", "requestCanceled")

    /** An event's fields; [commit] must be called once the event has been written to the event store */
    class Prepared internal constructor(
        val fields: JsonObject?,
        private val onAccepted: () -> Unit,
    ) {
        fun commit() = onAccepted()
    }

    /**
     * [eventPlayheadMs] is the playhead the event itself reports. On seeking it is the position
     * the seek left, which the player no longer reports by the time the event is built
     */
    fun prepare(
        config: SDKConfiguration,
        eventName: String,
        eventPlayheadMs: Int? = null,
        adRow: AdTracker.AdRow? = null,
    ): Prepared {
        val isLive = config.playerListener.isLive()
        PlayheadTracker.observe(eventPlayheadMs, isLive)
        PlayheadTracker.observe(config.playerListener.playHeadTime(), isLive)
        val maxPlayhead = PlayheadTracker.fields()
            .filterKeys { FastPixParameterKey.fromWireKey(it)?.events?.contains(eventName) == true }
        val playerState = when (eventName) {
            VIEW_BEGIN -> PlayerStateTracker.beginView(config)
            VIEW_COMPLETED -> null
            else -> PlayerStateTracker.changesFor(config, eventName)
        }
        val initial = RenditionTracker.initialFields()
            .filterKeys { FastPixParameterKey.fromWireKey(it)?.events?.contains(eventName) == true }
        val cmcd = if (eventName in REQUEST_EVENTS) {
            CmcdParser.parse(config.playerListener.getBandWidthData().cmcdPayload)
        } else {
            emptyMap()
        }
        val ads = when {
            adRow != null -> null
            eventName == VIEW_BEGIN -> AdTracker.beginView()
            eventName == VIEW_COMPLETED -> null
            else -> AdTracker.changes()
        }
        val adFields = when {
            adRow != null -> adRow.fields
            eventName == VIEW_BEGIN -> ads?.fields.orEmpty() + AdTracker.viewDetails(config.adData, includeReported = false)
            eventName == VIEW_COMPLETED -> AdTracker.completed() + AdTracker.viewDetails(config.adData, includeReported = true)
            else -> ads?.fields.orEmpty()
        }
        val playingTime = if (eventName == VARIANT_CHANGED || eventName == VIEW_COMPLETED) {
            RenditionTracker.playingTimeFields()
        } else {
            emptyMap()
        }
        var fields = playerState?.fields.orEmpty() + initial + maxPlayhead + cmcd + adFields + playingTime
        if (eventName == VIEW_COMPLETED) fields = fields - FastPixParameterKey.STRIPPED_ON_COMPLETED
        return Prepared(fields.takeIf { it.isNotEmpty() }?.let(::JsonObject)) {
            playerState?.let(PlayerStateTracker::commit)
            ads?.let { AdTracker.commit(it) }
            adRow?.let { AdTracker.commit(it) }
            playingTime[RenditionTracker.PLAYING_TIME]?.content?.toLongOrNull()
                ?.let(RenditionTracker::commitPlayingTime)
        }
    }
}
