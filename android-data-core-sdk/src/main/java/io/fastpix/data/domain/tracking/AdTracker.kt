package io.fastpix.data.domain.tracking

import io.fastpix.data.domain.model.AdDataDetails
import io.fastpix.data.domain.model.AdModel
import io.fastpix.data.domain.registry.FastPixParameterKey
import io.fastpix.data.utils.Utils
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlin.math.min

/**
 * Tracks ads for one view, the same way the Web SDK does.
 *
 * Ad events update the state here; the fields then ride the content events: every field on
 * viewBegin and viewCompleted, otherwise each field on the next event after it changes.
 * [isBreakActive] is what content tracking reads to keep ad time out of content metrics:
 * pauses and rebuffers inside a break count as ad time, and seeks inside one are dropped.
 *
 * Values from the ad source stick until the next source value replaces them; counters appear
 * only once they first count something, so a view without ads reports only [IS_AD_PLAYING].
 */
object AdTracker {

    enum class AdEventType(val wireName: String) {
        REQUEST("adrequest"),
        RESPONSE("adresponse"),
        BREAK_START("adbreakstart"),
        PLAY("adplay"),
        PLAYING("adplaying"),
        IMPRESSION("adimpression"),
        PAUSE("adpause"),
        ENDED("adended"),
        ERROR("aderror"),
        BREAK_END("adbreakend"),
        PREROLL_SCHEDULED("prerollScheduled"),
        PREROLL_REQUESTED("prerollRequested"),
    }

    // VAST metadata, from a client-side ad SDK only
    val AD_ID = FastPixParameterKey.VIEW_AD_ID.wireKey
    val CREATIVE_ID = FastPixParameterKey.VIEW_AD_CREATIVE_ID.wireKey
    val ADVERTISER_NAME = FastPixParameterKey.VIEW_AD_ADVERTISER_NAME.wireKey
    val PARTNER = FastPixParameterKey.VIEW_AD_PARTNER.wireKey
    val DEAL_ID = FastPixParameterKey.VIEW_AD_DEAL_ID.wireKey
    val CLICK_URL = FastPixParameterKey.VIEW_AD_CLICK_URL.wireKey
    val SKIP_TIME_OFFSET = FastPixParameterKey.VIEW_AD_SKIP_TIME_OFFSET.wireKey
    val WRAPPER_ID = FastPixParameterKey.VIEW_AD_WRAPPER_ID.wireKey
    val WRAPPER_CREATIVE_IDS = FastPixParameterKey.VIEW_AD_WRAPPER_CREATIVE_IDS.wireKey
    val WRAPPER_SYSTEMS = FastPixParameterKey.VIEW_AD_WRAPPER_SYSTEMS.wireKey

    // Break, request and media
    val BREAK_ID = FastPixParameterKey.VIEW_AD_BREAK_ID.wireKey
    val BREAK_POSITION = FastPixParameterKey.VIEW_AD_BREAK_POSITION.wireKey
    val TIME_OFFSET = FastPixParameterKey.VIEW_AD_TIME_OFFSET.wireKey
    val AD_DURATION = FastPixParameterKey.VIEW_AD_DURATION.wireKey
    val TAG_URL = FastPixParameterKey.VIEW_AD_TAG_URL.wireKey
    val AD_SYSTEM = FastPixParameterKey.VIEW_AD_SYSTEM.wireKey
    val REQUEST_ID = FastPixParameterKey.VIEW_AD_REQUEST_ID.wireKey
    val RESPONSE_COUNT = FastPixParameterKey.VIEW_AD_RESPONSE_COUNT.wireKey
    val ASSET_ID = FastPixParameterKey.VIEW_AD_ASSET_ID.wireKey
    val ASSET_URL = FastPixParameterKey.VIEW_AD_ASSET_URL.wireKey
    val ASSET_HOSTNAME = FastPixParameterKey.VIEW_AD_ASSET_HOSTNAME.wireKey
    val ASSET_INDEX = FastPixParameterKey.VIEW_AD_ASSET_INDEX.wireKey
    val ASSET_DURATION = FastPixParameterKey.VIEW_AD_ASSET_DURATION.wireKey

    // Counters
    val REQUEST_COUNT = FastPixParameterKey.VIEW_AD_REQUEST_COUNT.wireKey
    val ATTEMPT_COUNT = FastPixParameterKey.VIEW_AD_ATTEMPT_COUNT.wireKey
    val IMPRESSION_COUNT = FastPixParameterKey.VIEW_AD_IMPRESSION_COUNT.wireKey
    val COMPLETE_COUNT = FastPixParameterKey.VIEW_AD_COMPLETE_COUNT.wireKey
    val BREAK_COUNT = FastPixParameterKey.VIEW_AD_BREAK_COUNT.wireKey
    val ERROR_COUNT = FastPixParameterKey.VIEW_AD_ERROR_COUNT.wireKey
    val BREAK_ERROR_COUNT = FastPixParameterKey.VIEW_AD_BREAK_ERROR_COUNT.wireKey
    val STARTUP_ERROR_COUNT = FastPixParameterKey.VIEW_AD_STARTUP_ERROR_COUNT.wireKey
    val EXIT_BEFORE_START_COUNT = FastPixParameterKey.VIEW_AD_EXIT_BEFORE_START_COUNT.wireKey
    val REBUFFER_COUNT = FastPixParameterKey.VIEW_AD_REBUFFER_COUNT.wireKey
    val REBUFFER_DURATION = FastPixParameterKey.VIEW_AD_REBUFFER_DURATION.wireKey
    val PLAYING_TIME = FastPixParameterKey.VIEW_AD_PLAYING_TIME.wireKey

    // Errors and state
    val ERROR_CODE = FastPixParameterKey.VIEW_AD_ERROR_CODE.wireKey
    val ERROR_MESSAGE = FastPixParameterKey.VIEW_AD_ERROR_MESSAGE.wireKey
    val ERROR_SOURCE = FastPixParameterKey.VIEW_AD_ERROR_SOURCE.wireKey
    val ERROR_FATAL = FastPixParameterKey.VIEW_AD_ERROR_FATAL.wireKey
    val HAS_AD = FastPixParameterKey.VIEW_HAS_AD.wireKey
    val IS_AD_PLAYING = FastPixParameterKey.VIEW_IS_AD_PLAYING.wireKey

    // Preroll
    val PREROLL_REQUESTED = FastPixParameterKey.VIEW_PREROLL_REQUESTED.wireKey
    val PREROLL_PLAYED = FastPixParameterKey.VIEW_PREROLL_PLAYED.wireKey
    val PREROLL_REQUEST_TIME = FastPixParameterKey.VIEW_PREROLL_REQUEST_TIME.wireKey
    val PREROLL_REQUEST_COUNT = FastPixParameterKey.VIEW_PREROLL_REQUEST_COUNT.wireKey
    val PREROLL_LOAD_TIME = FastPixParameterKey.VIEW_PREROLL_LOAD_TIME.wireKey
    val PREROLL_ASSET_HOSTNAME = FastPixParameterKey.VIEW_PREROLL_ASSET_HOSTNAME.wireKey
    val PREROLL_TAG_HOSTNAME = FastPixParameterKey.VIEW_PREROLL_TAG_HOSTNAME.wireKey

    const val PREROLL = "preroll"
    const val MIDROLL = "midroll"
    const val POSTROLL = "postroll"

    /**
     * Ceiling on how long a break may stay open without closing. Nothing guarantees a break ever
     * closes (a fatal ad error or the view ending mid-ad), and a stuck break would file the rest
     * of the view's pauses and rebuffers as ad time. This caps the damage at one break
     */
    const val BREAK_MAX_DURATION_MS = 120_000L

    /**
     * The break stays open this long after it ends, so events the player raises while switching
     * back to content (seeks, rebuffers) still count as part of the break
     */
    const val BREAK_CLEAR_DELAY_MS = 500L

    /** Twice the declared break plus 30s, for the ads' own loading and buffering; the ceiling when unknown */
    internal fun breakTimeout(declaredMs: Long?): Long =
        if (declaredMs != null && declaredMs > 0) min(declaredMs * 2 + 30_000L, BREAK_MAX_DURATION_MS)
        else BREAK_MAX_DURATION_MS

    /** Ad fields for one event, plus the snapshot that becomes the baseline once the event is accepted */
    class Candidate internal constructor(
        val fields: Map<String, JsonPrimitive>,
        internal val snapshot: Map<String, JsonPrimitive>,
        internal val generation: Int,
    )

    private const val PLAYING_EVENT = "playing"
    private val STOPPED_EVENTS = setOf("pause", "buffering", "seeking", "ended", "error", "viewCompleted")

    private val lock = Any()

    /** Every field that currently has a value */
    private val fields = mutableMapOf<String, JsonPrimitive>()

    /**
     * The view's ad details an ad SDK reported during the view (VAST through currentAd()). Kept
     * apart from [fields]: these are view-level, sent on viewBegin and viewCompleted only, from
     * AdDataDetails first and from here when the app left a value out
     */
    private val reportedDetails = mutableMapOf<String, JsonPrimitive>()
    private var lastSent: Map<String, JsonPrimitive> = emptyMap()
    private var generation = 0

    private var breakActive = false
    /** Set when the break ended; the break stays active for [BREAK_CLEAR_DELAY_MS] after */
    private var breakEndedAt: Long? = null
    private var breakDeadline: Long? = null
    private var breakHadImpression = false
    /** Ads in the open break that errored and have not rendered since */
    private var failedAssets: MutableSet<String>? = null
    private var currentAssetId: String? = null
    private var pendingImpression = false
    /** The current ad's attempt is already counted, so an error against it adds none */
    private var assetInFlight = false
    private var prerollStartedAt: Long? = null
    private var prerollRequestSeen = false
    /** The last break that opened, and how it settled, for an error that arrives after it closed */
    private var lastBreakId: String? = null
    private var settledFailures: MutableSet<String> = mutableSetOf()
    private var settledHadImpression = false
    /** Breaks that failed before they ever started, so a repeated error counts once */
    private val failedBeforeStart = mutableSetOf<String>()
    private var contentPlaying = false
    private var sliceStartedAt: Long? = null
    private var adRebufferSince: Long? = null

    fun reset() = synchronized(lock) {
        fields.clear()
        reportedDetails.clear()
        lastSent = emptyMap()
        generation++
        breakActive = false
        breakEndedAt = null
        breakDeadline = null
        breakHadImpression = false
        failedAssets = null
        currentAssetId = null
        pendingImpression = false
        assetInFlight = false
        prerollStartedAt = null
        prerollRequestSeen = false
        lastBreakId = null
        settledFailures = mutableSetOf()
        settledHadImpression = false
        failedBeforeStart.clear()
        contentPlaying = false
        sliceStartedAt = null
        adRebufferSince = null
    }

    /** True while an ad break is open, and for [BREAK_CLEAR_DELAY_MS] after it ends */
    fun isBreakActive(): Boolean = synchronized(lock) {
        refresh(Utils.currentTimeStamp())
        breakActive
    }

    /**
     * True from break start to break end, without the trailing window: the boundary that splits
     * playing time between ad and content
     */
    fun isInsideBreak(): Boolean = synchronized(lock) {
        refresh(Utils.currentTimeStamp())
        breakActive && breakEndedAt == null
    }

    /**
     * Applies an ad event. Values in [ad] are stored first, then the event's own effect.
     * @param contentStarted true once content has reached its first playing event
     * @param contentDurationMs content duration, used to tell a postroll from a midroll
     */
    fun onAdEvent(
        type: AdEventType,
        ad: AdModel?,
        contentStarted: Boolean,
        contentDurationMs: Long?,
    ) = synchronized(lock) {
        val now = Utils.currentTimeStamp()
        refresh(now)
        if (ad != null) putAd(ad)
        when (type) {
            AdEventType.REQUEST -> increment(REQUEST_COUNT)
            AdEventType.RESPONSE -> Unit // the response count arrives on the model
            AdEventType.PREROLL_SCHEDULED -> put(PREROLL_REQUESTED, true)
            AdEventType.PREROLL_REQUESTED -> onPrerollRequested(ad, now)
            AdEventType.BREAK_START -> onBreakStart(ad, contentStarted, contentDurationMs, now)
            AdEventType.BREAK_END -> onBreakEnd(now)
            AdEventType.PLAY -> {
                pendingImpression = true
                assetInFlight = true
                currentAssetId = ad?.assetId ?: ad?.breakId ?: "break"
                increment(ATTEMPT_COUNT)
            }
            AdEventType.PLAYING, AdEventType.IMPRESSION -> recordImpression(now)
            AdEventType.PAUSE -> Unit // the content pause event carries the pause
            AdEventType.ENDED -> {
                assetInFlight = false
                increment(COMPLETE_COUNT)
            }
            AdEventType.ERROR -> onError(ad, contentStarted, contentDurationMs)
        }
    }

    /**
     * A content event is about to be built. Ad playing time accrues while content playback runs
     * inside a break, and a playing event inside a break is the ad reaching the screen
     */
    fun onContentEvent(eventName: String) = synchronized(lock) {
        val now = Utils.currentTimeStamp()
        refresh(now)
        accruePlayingTime(now)
        when {
            eventName == PLAYING_EVENT -> {
                contentPlaying = true
                recordImpression(now)
            }
            eventName in STOPPED_EVENTS -> contentPlaying = false
        }
    }

    /** Buffering began; returns true when it belongs to an ad break and is counted as an ad rebuffer */
    fun onBufferingStart(): Boolean = synchronized(lock) {
        val now = Utils.currentTimeStamp()
        refresh(now)
        if (!breakActive) return@synchronized false
        if (adRebufferSince == null) {
            increment(REBUFFER_COUNT)
            adRebufferSince = now
        }
        true
    }

    /** Buffering ended; returns true when the rebuffer was an ad rebuffer */
    fun onBufferingEnd(): Boolean = synchronized(lock) {
        val since = adRebufferSince ?: return@synchronized false
        add(REBUFFER_DURATION, (Utils.currentTimeStamp() - since).coerceAtLeast(0L))
        adRebufferSince = null
        true
    }

    /**
     * The view is ending. A break still open with no ad played means the viewer left during the
     * wait; the break is settled so its failures and ad time are kept
     */
    fun onViewEnd() = synchronized(lock) {
        val now = Utils.currentTimeStamp()
        refresh(now)
        accruePlayingTime(now)
        contentPlaying = false
        adRebufferSince?.let { add(REBUFFER_DURATION, (now - it).coerceAtLeast(0L)) }
        adRebufferSince = null
        val breakStillOpen = breakActive && breakEndedAt == null
        if (breakStillOpen) {
            if (!breakHadImpression) increment(EXIT_BEFORE_START_COUNT)
            settleBreak()
            breakActive = false
            breakDeadline = null
        }
    }

    /** Every field, for viewBegin */
    fun beginView(): Candidate = synchronized(lock) {
        val current = current()
        Candidate(current, current, generation)
    }

    /** Fields that changed since the last accepted event */
    fun changes(): Candidate = synchronized(lock) {
        val current = current()
        Candidate(current.filter { (key, value) -> lastSent[key] != value }, current, generation)
    }

    /** Every field, for viewCompleted */
    fun completed(): Map<String, JsonPrimitive> = synchronized(lock) { current() }

    /** The event carrying [candidate] was persisted: its snapshot is the new baseline */
    fun commit(candidate: Candidate) = synchronized(lock) {
        if (candidate.generation == generation) lastSent = candidate.snapshot
    }

    private fun current(): Map<String, JsonPrimitive> {
        refresh(Utils.currentTimeStamp())
        put(IS_AD_PLAYING, breakActive)
        return fields.toMap()
    }

    /** Applies the time-based transitions: the trailing window closing, and the stuck-break deadline */
    private fun refresh(now: Long) {
        if (!breakActive) return
        val endedAt = breakEndedAt
        if (endedAt != null) {
            if (now - endedAt >= BREAK_CLEAR_DELAY_MS) {
                breakActive = false
                breakEndedAt = null
            }
            return
        }
        val deadline = breakDeadline ?: return
        if (now >= deadline) {
            accruePlayingTime(deadline)
            settleBreak()
            breakActive = false
            breakDeadline = null
        }
    }

    private fun onBreakStart(ad: AdModel?, contentStarted: Boolean, contentDurationMs: Long?, now: Long) {
        accruePlayingTime(now)
        // A break that opens while another never closed: the earlier one is settled first
        if (breakActive && breakEndedAt == null) settleBreak()
        breakEndedAt = null
        breakDeadline = now + breakTimeout(ad?.breakDuration)
        breakActive = true
        breakHadImpression = false
        failedAssets = null
        currentAssetId = null
        pendingImpression = false
        assetInFlight = false
        lastBreakId = Utils.nonBlank(ad?.breakId)
        settledFailures = mutableSetOf()
        settledHadImpression = false

        val position = Utils.nonBlank(ad?.breakPosition)
            ?: derivePosition(ad?.timeOffset, contentStarted, contentDurationMs)
        putString(BREAK_POSITION, position)
        if (position == PREROLL) {
            prerollStartedAt = now
            if (PREROLL_ASSET_HOSTNAME !in fields) putString(PREROLL_ASSET_HOSTNAME, Utils.getDomain(ad?.assetUrl))
        }
        put(HAS_AD, true)
        increment(BREAK_COUNT)
    }

    private fun onBreakEnd(now: Long) {
        if (!breakActive || breakEndedAt != null) return
        accruePlayingTime(now)
        settleBreak()
        breakDeadline = null
        breakEndedAt = now
    }

    private fun onPrerollRequested(ad: AdModel?, now: Long) {
        // Signalled from more than one place for some break shapes; only the first counts
        if (prerollRequestSeen) return
        prerollRequestSeen = true
        if (PREROLL_REQUEST_TIME !in fields) put(PREROLL_REQUEST_TIME, now)
        increment(PREROLL_REQUEST_COUNT)
        if (PREROLL_TAG_HOSTNAME !in fields) putString(PREROLL_TAG_HOSTNAME, Utils.getDomain(ad?.tagUrl))
    }

    /** The ad rendered: counted once per ad, and only inside an open break */
    private fun recordImpression(now: Long) {
        if (!breakActive || !pendingImpression) return
        pendingImpression = false
        assetInFlight = false
        prerollStartedAt?.let { startedAt ->
            if (!breakHadImpression) {
                put(PREROLL_PLAYED, true)
                put(PREROLL_LOAD_TIME, (now - startedAt).coerceAtLeast(0L))
                prerollStartedAt = null
            }
        }
        // It rendered, so whatever it raised on the way was recovered from
        failedAssets?.remove(currentAssetId)
        breakHadImpression = true
        increment(IMPRESSION_COUNT)
    }

    /**
     * Players retry a failing ad and raise an error each time, so errors are tracked per ad and
     * counted when the break settles; an ad that goes on to render is not a failure
     */
    private fun onError(ad: AdModel?, contentStarted: Boolean, contentDurationMs: Long?) {
        if (!(breakActive && breakEndedAt == null)) {
            val breakId = Utils.nonBlank(ad?.breakId)
            // With no id, an error in the trailing window is taken as the break that just ended
            val sameBreak = if (breakId != null) breakId == lastBreakId else breakActive
            if (lastBreakId != null && sameBreak) onLateError(ad)
            else onFailedBeforeStart(ad, breakId, contentStarted, contentDurationMs)
            return
        }
        val assetKey = ad?.assetId ?: currentAssetId ?: ad?.breakId ?: "break"
        val failed = failedAssets ?: mutableSetOf<String>().also { failedAssets = it }
        val alreadyFailed = !failed.add(assetKey)
        // An ad that failed before it was selected was never counted as an attempt
        if (!assetInFlight && !alreadyFailed) increment(ATTEMPT_COUNT)
    }

    /** An error for the break that already closed: added to the totals that break settled with */
    private fun onLateError(ad: AdModel?) {
        val assetKey = ad?.assetId ?: ad?.breakId ?: "break"
        if (!settledFailures.add(assetKey)) return
        if (!assetInFlight) increment(ATTEMPT_COUNT)
        increment(ERROR_COUNT)
        if (settledFailures.size == 1) increment(BREAK_ERROR_COUNT)
        if (!settledHadImpression) increment(STARTUP_ERROR_COUNT)
    }

    /**
     * An error for a break that never started. Media3 loads a break's ad list ahead of the break
     * and skips the break when that fails, so no break start ever arrives. Counted as a break of
     * its own that failed with nothing rendered: one break, attempt, error, errored break and
     * startup error. (hls.js opens the break before loading, so on Web it fails inside one)
     */
    private fun onFailedBeforeStart(ad: AdModel?, breakId: String?, contentStarted: Boolean, contentDurationMs: Long?) {
        if (!failedBeforeStart.add(breakId ?: ad?.assetId ?: "break")) return
        put(HAS_AD, true)
        increment(BREAK_COUNT)
        putString(BREAK_POSITION, Utils.nonBlank(ad?.breakPosition) ?: derivePosition(ad?.timeOffset, contentStarted, contentDurationMs))
        increment(ATTEMPT_COUNT)
        increment(ERROR_COUNT)
        increment(BREAK_ERROR_COUNT)
        increment(STARTUP_ERROR_COUNT)
    }

    private fun settleBreak() {
        settledFailures = failedAssets?.toMutableSet() ?: mutableSetOf()
        settledHadImpression = breakHadImpression
        val failedCount = failedAssets?.size ?: 0
        if (failedCount > 0) {
            add(ERROR_COUNT, failedCount.toLong())
            // Counted once however many ads inside it failed
            increment(BREAK_ERROR_COUNT)
            // Nothing rendered in this break: the viewer sat through a dead pause
            if (!breakHadImpression) add(STARTUP_ERROR_COUNT, failedCount.toLong())
        }
        failedAssets = null
    }

    /** Credits the playback since the last call to ad playing time when it ran inside a break */
    private fun accruePlayingTime(now: Long) {
        val startedAt = sliceStartedAt
        if (contentPlaying && startedAt != null && breakActive && breakEndedAt == null) {
            add(PLAYING_TIME, (now - startedAt).coerceAtLeast(0L))
        }
        sliceStartedAt = now
    }

    private fun putAd(ad: AdModel) {
        // A different break: the last one's break and asset fields must not carry over to it.
        // The last error stays: view_ad_error_* describe the view's latest ad error
        val breakId = Utils.nonBlank(ad.breakId)
        if (breakId != null && fields[BREAK_ID]?.content != breakId) BREAK_FIELDS.forEach(fields::remove)
        reportedDetails.putAll(
            detailFields(
                ad.adId, ad.creativeId, ad.advertiserName, ad.partner, ad.dealId, ad.clickUrl,
                ad.skipTimeOffset, ad.wrapperAdIds, ad.wrapperCreativeIds, ad.wrapperSystems,
            )
        )
        putString(BREAK_ID, ad.breakId)
        putString(BREAK_POSITION, ad.breakPosition)
        ad.timeOffset?.takeIf { it >= 0 }?.let { put(TIME_OFFSET, it) }
        ad.breakDuration?.takeIf { it > 0 }?.let { put(AD_DURATION, it) }
        putString(TAG_URL, ad.tagUrl)
        putString(AD_SYSTEM, ad.adSystem)
        putString(REQUEST_ID, ad.requestId)
        ad.responseCount?.takeIf { it >= 0 }?.let { put(RESPONSE_COUNT, it) }
        putString(ASSET_ID, ad.assetId)
        putString(ASSET_URL, ad.assetUrl)
        putString(ASSET_HOSTNAME, Utils.getDomain(ad.assetUrl))
        ad.assetIndex?.takeIf { it >= 0 }?.let { put(ASSET_INDEX, it) }
        ad.assetDuration?.takeIf { it > 0 }?.let { put(ASSET_DURATION, it) }
        putString(ERROR_CODE, ad.errorCode)
        putString(ERROR_MESSAGE, ad.errorMessage)
        putString(ERROR_SOURCE, ad.errorSource)
        ad.errorFatal?.let { put(ERROR_FATAL, it) }
    }

    /**
     * The view's ad details for viewBegin and viewCompleted: what the app passed in
     * ([adData]), and on viewCompleted ([includeReported]) whatever an ad SDK reported for the
     * fields the app left out
     */
    fun viewDetails(adData: AdDataDetails?, includeReported: Boolean): Map<String, JsonPrimitive> =
        synchronized(lock) {
            val passed = adData?.let {
                detailFields(
                    it.adId, it.creativeId, it.advertiserName, it.partner, it.dealId, it.clickUrl,
                    it.skipTimeOffset, it.wrapperAdIds, it.wrapperCreativeIds, it.wrapperSystems,
                )
            }.orEmpty()
            if (includeReported) reportedDetails + passed else passed
        }

    private fun detailFields(
        adId: String?, creativeId: String?, advertiserName: String?, partner: String?,
        dealId: String?, clickUrl: String?, skipTimeOffset: Double?, wrapperAdIds: List<String>?,
        wrapperCreativeIds: List<String>?, wrapperSystems: List<String>?,
    ): Map<String, JsonPrimitive> = buildMap {
        fun text(key: String, value: String?) = Utils.nonBlank(value)?.let { put(key, JsonPrimitive(it)) }
        text(AD_ID, adId)
        text(CREATIVE_ID, creativeId)
        text(ADVERTISER_NAME, advertiserName)
        text(PARTNER, partner)
        text(DEAL_ID, dealId)
        text(CLICK_URL, clickUrl)
        skipTimeOffset?.takeIf { it >= 0 && it.isFinite() }?.let { put(SKIP_TIME_OFFSET, JsonPrimitive(it)) }
        text(WRAPPER_ID, wrapperAdIds.joined())
        text(WRAPPER_CREATIVE_IDS, wrapperCreativeIds.joined())
        text(WRAPPER_SYSTEMS, wrapperSystems.joined())
    }

    /** Describe one break: cleared when the next break's details arrive */
    private val BREAK_FIELDS by lazy {
        listOf(
            BREAK_POSITION, TIME_OFFSET, AD_DURATION, TAG_URL, AD_SYSTEM, REQUEST_ID, RESPONSE_COUNT,
            ASSET_ID, ASSET_URL, ASSET_HOSTNAME, ASSET_INDEX, ASSET_DURATION,
        )
    }

    private fun derivePosition(offsetMs: Long?, contentStarted: Boolean, durationMs: Long?): String? =
        when {
            offsetMs == null -> if (!contentStarted) PREROLL else null
            offsetMs <= 0L -> PREROLL
            durationMs != null && durationMs > 0 && offsetMs >= durationMs -> POSTROLL
            else -> MIDROLL
        }

    private fun List<String>?.joined(): String? =
        this?.mapNotNull { Utils.nonBlank(it) }?.takeIf { it.isNotEmpty() }?.joinToString(",")

    private fun increment(key: String) = add(key, 1L)

    private fun add(key: String, amount: Long) {
        val previous = fields[key]?.let { it.longOrNull ?: it.intOrNull?.toLong() } ?: 0L
        fields[key] = JsonPrimitive(previous + amount)
    }

    private fun putString(key: String, value: String?) {
        Utils.nonBlank(value)?.let { fields[key] = JsonPrimitive(it) }
    }

    private fun put(key: String, value: Boolean) {
        fields[key] = JsonPrimitive(value)
    }

    private fun put(key: String, value: Number) {
        fields[key] = JsonPrimitive(value)
    }
}
