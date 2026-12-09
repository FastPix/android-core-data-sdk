package io.fastpix.data.domain.tracking

import io.fastpix.data.domain.SDKConfiguration
import io.fastpix.data.domain.listeners.PlayerListener
import io.fastpix.data.domain.registry.FastPixParameterKey
import io.fastpix.data.utils.Utils
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.roundToLong

/**
 * Tracks the rendition for one view: the initial rendition, and every switch after it.
 * The initial rendition is captured for adaptive and progressive sources alike; switches exist
 * only for adaptive sources, which have a quality ladder.
 */
object RenditionTracker {

    val INITIAL_BITRATE = FastPixParameterKey.VIEW_INITIAL_BITRATE.wireKey
    val INITIAL_FPS = FastPixParameterKey.VIEW_INITIAL_FPS.wireKey
    val INITIAL_SOURCE_HEIGHT = FastPixParameterKey.VIEW_INITIAL_SOURCE_HEIGHT.wireKey
    val INITIAL_SOURCE_WIDTH = FastPixParameterKey.VIEW_INITIAL_SOURCE_WIDTH.wireKey
    val INITIAL_SOURCE_CODEC = FastPixParameterKey.VIEW_INITIAL_SOURCE_CODEC.wireKey
    val INITIAL_AUDIO_CODEC = FastPixParameterKey.VIEW_INITIAL_AUDIO_CODEC.wireKey
    val INITIAL_DYNAMIC_RANGE_TYPE = FastPixParameterKey.VIEW_INITIAL_DYNAMIC_RANGE_TYPE.wireKey
    val PLAYING_TIME = FastPixParameterKey.VIDEO_SOURCE_PLAYING_TIME.wireKey

    private val ADAPTIVE_PROTOCOLS = setOf("HLS", "DASH")
    private const val PLAYING_EVENT = "playing"
    private val STOPPED_EVENTS = setOf("pause", "seeking", "ended", "error", "viewCompleted")
    private const val STALL_START_EVENT = "buffering_start"
    private const val STALL_END_EVENT = "buffering_end"

    data class InitialRendition(
        /** Null when the format declares no bitrate, e.g. some progressive files */
        val bitrate: Long?,
        /** Declared frame rate of the format, not the observed render rate; 3 decimals (23.976) */
        val fps: Double?,
        val height: Int?,
        val width: Int?,
        val videoCodec: String?,
        val audioCodec: String?,
        val dynamicRangeType: String?,
    )

    data class Switches(
        val upshiftCount: Int,
        val downshiftCount: Int,
        val lastChangedTime: Long?,
    )

    data class Switch(
        val bitrateShift: Long?,
        val switches: Switches,
    )

    private val lock = Any()
    private var initial: InitialRendition? = null
    private var lastBitrate: Long? = null
    private var upshiftCount = 0
    private var downshiftCount = 0
    private var lastChangedTime: Long? = null

    /** Content playing time at the current rendition since it was last reported */
    private var stretchMs = 0L
    private var playing = false
    /** A stall: playing time stops, and resumes on its own when the stall ends */
    private var stalled = false
    private var sliceStartedAt: Long? = null

    fun reset() = synchronized(lock) {
        stalled = false
        initial = null
        lastBitrate = null
        upshiftCount = 0
        downshiftCount = 0
        lastChangedTime = null
        stretchMs = 0L
        playing = false
        sliceStartedAt = null
    }

    /** A content event is about to be built: playing time accrues from playing until playback stops */
    fun onContentEvent(eventName: String) = synchronized(lock) {
        accrue(Utils.currentTimeStamp())
        when {
            eventName == PLAYING_EVENT -> {
                playing = true
                stalled = false
            }
            eventName == STALL_START_EVENT -> stalled = true
            eventName == STALL_END_EVENT -> stalled = false
            eventName in STOPPED_EVENTS -> {
                playing = false
                stalled = false
            }
        }
    }

    /** An ad break is about to open or close: the time so far is attributed before the break state changes */
    fun onAdBoundary() = synchronized(lock) {
        accrue(Utils.currentTimeStamp())
    }

    /**
     * The stretch to report on variantChanged and viewCompleted, as Web does: playing time at the
     * rendition that was current until now, ads excluded. Null when nothing played
     */
    fun playingTimeFields(): Map<String, JsonPrimitive> = synchronized(lock) {
        accrue(Utils.currentTimeStamp())
        if (stretchMs > 0) mapOf(PLAYING_TIME to JsonPrimitive(stretchMs)) else emptyMap()
    }

    /** The event carrying [reportedMs] was accepted: that much is no longer pending */
    fun commitPlayingTime(reportedMs: Long) = synchronized(lock) {
        stretchMs = (stretchMs - reportedMs).coerceAtLeast(0L)
    }

    private fun accrue(now: Long) {
        val startedAt = sliceStartedAt
        // Ad time is excluded; it is reported as ad playing time instead
        if (playing && !stalled && startedAt != null && !AdTracker.isInsideBreak()) {
            stretchMs += (now - startedAt).coerceAtLeast(0L)
        }
        sliceStartedAt = now
    }

    /**
     * Called on every event; captures the initial rendition once. Adaptive sources capture at the
     * first rendition with a known bitrate; progressive sources at the first known video format
     */
    fun observe(config: SDKConfiguration) = synchronized(lock) { capture(config, contentFormat = false) }

    /**
     * [contentFormat]: the player reported content's own format (variantChanged), so its size and
     * codec are the content's even without a bitrate, as for a single-rendition media playlist.
     * Elsewhere an adaptive source waits for a bitrate: before content starts, the size may be a preroll's
     */
    private fun capture(config: SDKConfiguration, contentFormat: Boolean) {
        if (initial != null) return
        val listener = config.playerListener
        val adaptive = isAdaptive(config)
        val bitrate = currentBitrate(config)
        val height = listener.videoSourceHeight()?.takeIf { it > 0 }
        val width = listener.videoSourceWidth()?.takeIf { it > 0 }
        val videoCodec = Utils.videoCodecName(listener.getVideoCodec())
        val sized = height != null || width != null || videoCodec != null
        val formatKnown = if (adaptive) bitrate != null || (contentFormat && sized) else sized
        if (!formatKnown) return

        initial = InitialRendition(
            bitrate = bitrate,
            fps = declaredFrameRate(listener),
            height = height,
            width = width,
            videoCodec = videoCodec,
            audioCodec = Utils.audioCodecName(listener.audioCodec()),
            dynamicRangeType = Utils.nonBlank(listener.dynamicRangeType()),
        )
        if (adaptive) lastBitrate = bitrate
    }

    fun initial(): InitialRendition? = synchronized(lock) { initial }

    /** Initial rendition as wire keys, for viewBegin and viewCompleted; empty before it is captured */
    fun initialFields(): Map<String, JsonPrimitive> = synchronized(lock) {
        val initial = initial ?: return@synchronized emptyMap()
        buildMap {
            initial.bitrate?.let { put(INITIAL_BITRATE, JsonPrimitive(it)) }
            initial.fps?.let { put(INITIAL_FPS, JsonPrimitive(it)) }
            initial.height?.let { put(INITIAL_SOURCE_HEIGHT, JsonPrimitive(it)) }
            initial.width?.let { put(INITIAL_SOURCE_WIDTH, JsonPrimitive(it)) }
            initial.videoCodec?.let { put(INITIAL_SOURCE_CODEC, JsonPrimitive(it)) }
            initial.audioCodec?.let { put(INITIAL_AUDIO_CODEC, JsonPrimitive(it)) }
            initial.dynamicRangeType?.let { put(INITIAL_DYNAMIC_RANGE_TYPE, JsonPrimitive(it)) }
        }
    }

    /** Current counters, seeded to 0; null for progressive sources */
    fun switches(config: SDKConfiguration): Switches? = synchronized(lock) {
        if (!isAdaptive(config)) null
        else Switches(upshiftCount, downshiftCount, lastChangedTime)
    }

    /**
     * Records a variantChanged; null for progressive sources.
     * A switch counts only when the bitrate moved from a known previous rendition;
     * otherwise the shift is null and the counters and switch time are left as they were.
     */
    fun onVariantChanged(config: SDKConfiguration): Switch? = synchronized(lock) {
        capture(config, contentFormat = true)
        if (!isAdaptive(config)) return@synchronized null
        val bitrate = currentBitrate(config)
        val previous = lastBitrate
        val shift = if (bitrate != null && previous != null) bitrate - previous else null
        if (bitrate != null) lastBitrate = bitrate
        // Stamped on every variantChanged, the first rendition included, as Web does
        lastChangedTime = Utils.currentTimeStamp()
        if (shift == null || shift == 0L) {
            return@synchronized Switch(null, Switches(upshiftCount, downshiftCount, lastChangedTime))
        }
        if (shift > 0) upshiftCount++ else downshiftCount++
        Switch(shift, Switches(upshiftCount, downshiftCount, lastChangedTime))
    }

    private fun declaredFrameRate(listener: PlayerListener): Double? {
        val rate = listener.declaredFrameRate()?.takeIf { it.isFinite() && it > 0 }
            ?: listener.sourceAdvertiseFrameRate()?.takeIf { it > 0 }?.toDouble()
            ?: return null
        return (rate * 1000).roundToLong() / 1000.0
    }

    private fun currentBitrate(config: SDKConfiguration): Long? =
        config.playerListener.sourceAdvertisedBitrate()?.toLongOrNull()?.takeIf { it > 0 }

    private fun isAdaptive(config: SDKConfiguration): Boolean {
        val listener = config.playerListener
        return Utils.streamProtocol(
            config.videoData?.videoSourceUrl ?: listener.sourceUrl(),
            listener.mimeType()
        ) in ADAPTIVE_PROTOCOLS
    }
}
