package io.fastpix.data.domain.tracking

import io.fastpix.data.domain.SDKConfiguration
import io.fastpix.data.domain.registry.EventPolicy
import io.fastpix.data.domain.registry.FastPixParameterKey
import io.fastpix.data.utils.Utils
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.roundToLong

/**
 * Samples player state on every event and decides which keys ride it:
 * viewBegin carries the full snapshot, other events carry only keys whose value changed since
 * the last event the event store accepted, and viewCompleted carries none.
 *
 * Each event gets a [Candidate]; it becomes the new baseline only through [commit], which the SDK
 * calls once the event is accepted. A rejected event leaves the baseline untouched, so its changes
 * ride the next accepted event.
 */
object PlayerStateTracker {

    val MUTED = FastPixParameterKey.PLAYER_MUTED.wireKey
    val DEFAULT_MUTED = FastPixParameterKey.PLAYER_DEFAULT_MUTED_ON.wireKey
    val VOLUME_LEVEL = FastPixParameterKey.PLAYER_VOLUME_LEVEL.wireKey
    val PLAYBACK_RATE = FastPixParameterKey.PLAYER_PLAYBACK_RATE.wireKey
    val DEFAULT_PLAYBACK_RATE = FastPixParameterKey.PLAYER_DEFAULT_PLAYBACK_RATE.wireKey
    val LOOP_ON = FastPixParameterKey.PLAYER_LOOP_ON.wireKey
    val CONTROLS_ON = FastPixParameterKey.PLAYER_CONTROLS_ON.wireKey
    val IS_PIP = FastPixParameterKey.PLAYER_IS_PIP.wireKey
    val SUBTITLES_ON = FastPixParameterKey.PLAYER_SUBTITLES_ON.wireKey
    val SUBTITLES_LANGUAGE = FastPixParameterKey.PLAYER_SUBTITLES_LANGUAGE_CODE.wireKey
    val AUDIO_LANGUAGE = FastPixParameterKey.PLAYER_AUDIO_LANGUAGE_CODE.wireKey
    val BUFFER_LENGTH = FastPixParameterKey.VIDEO_SOURCE_BUFFER_LENGTH.wireKey
    val STREAM_PROTOCOL = FastPixParameterKey.VIDEO_SOURCE_STREAM_PROTOCOL.wireKey
    val PROGRAM_DATE_TIME = FastPixParameterKey.PLAYER_PROGRAM_DATE_TIME.wireKey

    /** Every key this tracker can emit, from the registry */
    val ALL_KEYS: Set<String> = FastPixParameterKey.wireKeys(EventPolicy.CHANGE_TRACKED) +
            FastPixParameterKey.wireKeys(EventPolicy.VIEW_BEGIN_ONLY)

    /** Decimal keys compared at 2 decimals so float noise is not a change; the raw value is still sent */
    private val ROUNDED_FOR_COMPARISON = setOf(VOLUME_LEVEL, PLAYBACK_RATE)

    private const val VARIANT_CHANGED = "variantChanged"

    /** Fields for one event, plus the snapshot that becomes the baseline if the event is accepted */
    class Candidate internal constructor(
        val fields: Map<String, JsonPrimitive>,
        internal val snapshot: Map<String, JsonPrimitive>,
        internal val generation: Int,
    )

    private val lock = Any()
    private var lastSent: Map<String, JsonPrimitive>? = null
    private var pipSeen = false

    /** Bumped on reset, so a late commit from an earlier view can't become this view's baseline */
    private var generation = 0

    /** Clears all state. Events before the next accepted viewBegin carry no player state */
    fun reset() = synchronized(lock) {
        lastSent = null
        pipSeen = false
        generation++
    }

    /** Full snapshot for viewBegin, plus the default values captured at setup */
    fun beginView(config: SDKConfiguration): Candidate = synchronized(lock) {
        pipSeen = false
        val snapshot = sample(config)
        val defaults = buildMap {
            snapshot[MUTED]?.let { put(DEFAULT_MUTED, it) }
            snapshot[PLAYBACK_RATE]?.let { put(DEFAULT_PLAYBACK_RATE, it) }
        }
        Candidate(snapshot + defaults, snapshot, generation)
    }

    /** Keys that changed since the last accepted event, or null before an accepted viewBegin */
    fun changesFor(config: SDKConfiguration, eventName: String): Candidate? = synchronized(lock) {
        val previous = lastSent ?: return null
        val snapshot = sample(config)
        val changed = snapshot.filter { (key, value) -> !sameValue(key, previous[key], value) }
            .toMutableMap()
        if (eventName == VARIANT_CHANGED) {
            snapshot[STREAM_PROTOCOL]?.let { changed[STREAM_PROTOCOL] = it }
        }
        Candidate(changed, snapshot, generation)
    }

    /** The event carrying [candidate] was persisted: its snapshot is the new baseline */
    fun commit(candidate: Candidate) = synchronized(lock) {
        if (candidate.generation == generation) lastSent = candidate.snapshot
    }

    private fun sameValue(key: String, previous: JsonPrimitive?, current: JsonPrimitive): Boolean {
        if (previous == null) return false
        if (key !in ROUNDED_FOR_COMPARISON) return previous == current
        val a = previous.doubleOrNull ?: return previous == current
        val b = current.doubleOrNull ?: return previous == current
        return (a * 100).roundToLong() == (b * 100).roundToLong()
    }

    private fun sample(config: SDKConfiguration): Map<String, JsonPrimitive> {
        val listener = config.playerListener
        if (listener.isPictureInPicture() == true) pipSeen = true

        return buildMap {
            putIfNotNull(MUTED, listener.isMuted())
            putIfNotNull(VOLUME_LEVEL, listener.volumeLevel()?.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0))
            putIfNotNull(PLAYBACK_RATE, listener.playbackRate()?.takeIf { it.isFinite() && it > 0 })
            putIfNotNull(LOOP_ON, listener.isLooping())
            putIfNotNull(CONTROLS_ON, listener.areControlsEnabled())
            putIfNotNull(IS_PIP, pipSeen.takeIf { it } ?: listener.isPictureInPicture())
            putIfNotNull(SUBTITLES_ON, listener.isSubtitlesOn())
            putIfNotNull(SUBTITLES_LANGUAGE, Utils.normalizeLanguageTag(listener.subtitlesLanguageCode()))
            putIfNotNull(AUDIO_LANGUAGE, Utils.normalizeLanguageTag(listener.audioLanguageCode()))
            // Nothing buffered ahead is omitted, not sent as 0
            putIfNotNull(BUFFER_LENGTH, listener.bufferLength()?.takeIf { it > 0 })
            putIfNotNull(
                STREAM_PROTOCOL,
                Utils.streamProtocol(
                    config.videoData?.videoSourceUrl ?: listener.sourceUrl(),
                    listener.mimeType()
                )
            )
            if (listener.isLive() == true) {
                putIfNotNull(PROGRAM_DATE_TIME, listener.programDateTime()?.takeIf { it > 0 })
            }
        }
    }

    private fun MutableMap<String, JsonPrimitive>.putIfNotNull(key: String, value: Any?) {
        when (value) {
            is Boolean -> put(key, JsonPrimitive(value))
            is Number -> put(key, JsonPrimitive(value))
            is String -> put(key, JsonPrimitive(value))
        }
    }
}
