package io.fastpix.data.domain.tracking

import io.fastpix.data.domain.model.AdDataDetails
import io.fastpix.data.domain.model.AdModel
import io.fastpix.data.domain.registry.FastPixParameterKey
import io.fastpix.data.utils.Utils
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlin.math.roundToLong

/**
 * Tracks ads for one view.
 *
 * Every ad runs through one attempt, which ends with exactly one outcome. Each signal applied here
 * returns the ad rows it produced: none for a duplicate or a late callback, several for a break
 * that failed before it started. The rows are sent only when ad event beacons are enabled.
 *
 * The ad fields also ride the content events: every field on viewBegin and viewCompleted, otherwise
 * each field on the next event after it changes. [isBreakActive] is what content tracking reads to
 * keep ad time out of content metrics: pauses and rebuffers inside a break count as ad time, and
 * seeks inside one are dropped.
 *
 * Values from the ad source stick until the next source value replaces them; counters appear
 * only once they first count something, so a view without ads reports only [IS_AD_PLAYING].
 */
object AdTracker {

    enum class AdEventType(val wireName: String) {
        REQUEST("adRequest"),
        RESPONSE("adResponse"),
        BREAK_START("adBreakStart"),
        PLAY("adPlay"),
        PLAYING("adPlaying"),
        IMPRESSION("adImpression"),
        PAUSE("adPause"),
        ENDED("adEnded"),
        ERROR("adError"),
        BREAK_END("adBreakEnd"),
        PREROLL_SCHEDULED("prerollScheduled"),
        PREROLL_REQUESTED("prerollRequested"),
        FIRST_QUARTILE("adFirstQuartile"),
        MIDPOINT("adMidpoint"),
        THIRD_QUARTILE("adThirdQuartile"),
        SKIPPED("adSkipped"),
        CANCELED("adCanceled"),
        /** The viewer clicked through the ad */
        CLICK("adClick"),
        /** Playback stalled during the ad; the content's buffering, sent as the ad's own */
        BUFFERING("adBuffering"),
        /** The ad's stall ended */
        BUFFERED("adBuffered"),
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

    // Attempts, on ad rows and viewCompleted only
    val ATTEMPT_ID = FastPixParameterKey.VIEW_AD_ATTEMPT_ID.wireKey
    val RESUMED = FastPixParameterKey.VIEW_AD_RESUMED.wireKey
    val OUTCOME = FastPixParameterKey.VIEW_AD_OUTCOME.wireKey
    val BREAK_END_REASON = FastPixParameterKey.VIEW_AD_BREAK_END_REASON.wireKey
    val SKIP_COUNT = FastPixParameterKey.VIEW_AD_SKIP_COUNT.wireKey
    val PAUSE_COUNT = FastPixParameterKey.VIEW_AD_PAUSE_COUNT.wireKey
    val CANCELED_COUNT = FastPixParameterKey.VIEW_AD_CANCELED_COUNT.wireKey
    val ABANDONED_COUNT = FastPixParameterKey.VIEW_AD_ABANDONED_COUNT.wireKey
    val TIMED_OUT_COUNT = FastPixParameterKey.VIEW_AD_TIMED_OUT_COUNT.wireKey
    val UNKNOWN_COUNT = FastPixParameterKey.VIEW_AD_UNKNOWN_COUNT.wireKey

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

    const val OUTCOME_COMPLETED = "completed"
    const val OUTCOME_FAILED = "failed"
    const val OUTCOME_SKIPPED = "skipped"
    const val OUTCOME_CANCELED = "canceled"
    const val OUTCOME_ABANDONED = "abandoned"
    const val OUTCOME_TIMED_OUT = "timed_out"
    const val OUTCOME_UNKNOWN = "unknown"

    const val REASON_COMPLETED = "completed"
    const val REASON_FAILED = "failed"
    const val REASON_SKIPPED = "skipped"
    const val REASON_CANCELED = "canceled"
    const val REASON_VIEW_ENDED = "view_ended"
    const val REASON_TIMED_OUT = "timed_out"
    const val REASON_NO_FILL = "no_fill"

    /**
     * Ceiling on how long a break may stay open without closing. Nothing guarantees a break ever
     * closes (a fatal ad error or the view ending mid-ad), and a stuck break would file the rest
     * of the view's pauses and rebuffers as ad time. This caps the damage at one break
     */
    const val BREAK_MAX_DURATION_MS = 120_000L

    /**
     * The break stays open this long after it ends, so events the player raises while switching
     * back to content (seeks) still count as part of the break; a rebuffer or pause then is the content's
     */
    const val BREAK_CLEAR_DELAY_MS = 500L

    /** A break that makes no progress for this long has timed out, unless the ad is paused */
    const val BREAK_NO_PROGRESS_TIMEOUT_MS = 30_000L

    /** view_ad_error_code and source of an ad that never started before its break timed out */
    const val STARTUP_TIMEOUT_CODE = "ad_startup_timeout"
    const val STARTUP_TIMEOUT_SOURCE = "fastpix-sdk"

    /**
     * How long an adPause waits before it is sent. Apps pause the player just
     * before releasing it, and that pause must not be reported as the viewer's
     */
    const val AD_PAUSE_HOLD_MS = 500L

    /** Joins a replayed break's id to its opening number; not ":", which separates the attempt id's parts */
    const val REPLAY_SEPARATOR = "~"

    /** The hard limit on a break's unpaused time, as a multiple of its scheduled length */
    private const val BREAK_HARD_LIMIT_MULTIPLE = 4L

    /** Ad fields for one event, plus the snapshot that becomes the baseline once the event is accepted */
    class Candidate internal constructor(
        val fields: Map<String, JsonPrimitive>,
        internal val snapshot: Map<String, JsonPrimitive>,
        internal val generation: Int,
    )

    /** One ad event to send, with the complete set of fields it carries */
    class AdRow internal constructor(
        val type: AdEventType,
        val fields: Map<String, JsonPrimitive>,
        internal val generation: Int,
        /** When the row happened, if it was held back before being sent */
        val occurredAt: Long? = null,
    )

    private enum class AttemptState { CREATED, PLAYING, PAUSED }

    private enum class Settlement { BREAK_END, NEXT_BREAK, WATCHDOG, VIEW_END }

    /** One try at playing one ad. [outcome] is set once, when the attempt ends */
    private class Attempt(
        val id: String,
        val key: String,
        val assetId: String?,
        val assetIndex: Int?,
        var assetDuration: Long?,
        var assetUrl: String?,
        var assetHostname: String?,
        /** False while the attempt is known only from an error raised before the ad was selected */
        var selected: Boolean,
    ) {
        var state = AttemptState.CREATED
        var firstFrame = false
        /** The integration reported the resume's adPlay itself, so the resuming adPlaying adds none */
        var resumePlaySent = false
        var errors = 0
        /** Ad playing time credited to this attempt, held to [assetDuration] */
        var playedMs = 0L
        var canceled = false
        var outcome: String? = null
        val quartiles = mutableSetOf<AdEventType>()
        val isOpen get() = outcome == null
    }

    /** One break and its attempts, fixed when the break opens so a later ad model cannot rewrite it */
    private class BreakScope(
        val id: String?,
        val position: String?,
        val timeOffset: Long?,
        var duration: Long?,
        val startedAt: Long,
    ) {
        val attempts = mutableListOf<Attempt>()
        var hadImpression = false
        var lastProgressAt = startedAt
        /** The ad's own position at the last pulse, when the integration reports it */
        var lastAdPosition: Long? = null
        var pausedMs = 0L
        var pausedSince: Long? = null

        fun current(): Attempt? = attempts.lastOrNull { it.selected }
    }

    /** A pause not yet counted or sent, see [AD_PAUSE_HOLD_MS] */
    private class HeldPause(val open: BreakScope, val attempt: Attempt, val at: Long)

    /** Row values only some event types carry; [adPlaying] null means "inside a break and not BREAK_END" */
    private data class RowExtras(
        val outcome: String? = null,
        val resumed: Boolean? = null,
        val endReason: String? = null,
        val adPlaying: Boolean? = null,
        val occurredAt: Long? = null,
    )

    /** The per-ad details shared by AdModel and AdDataDetails */
    private data class DetailValues(
        val adId: String?,
        val creativeId: String?,
        val advertiserName: String?,
        val partner: String?,
        val dealId: String?,
        val clickUrl: String?,
        val skipTimeOffset: Double?,
        val wrapperAdIds: List<String>?,
        val wrapperCreativeIds: List<String>?,
        val wrapperSystems: List<String>?,
    )

    private const val PLAYING_EVENT = "playing"
    private const val PAUSE_EVENT = "pause"
    private const val PLAY_EVENT = "play"
    private const val ERROR_EVENT = "error"
    private const val PULSE_EVENT = "pulse"
    /**
     * Events that stop playback. A stall is not one: playback resumes on its own when it ends, so
     * it is held out of playing time by the rebuffer state instead, see [accruePlayingTime]
     */
    private val HOLD_KEEPING_EVENTS = setOf(AdEventType.PAUSE, AdEventType.BUFFERING, AdEventType.BUFFERED)
    private val STOPPED_EVENTS = setOf("pause", "seeking", "ended", "error", "viewCompleted")

    private val lock = Any()

    /** Every field that currently has a value */
    private val fields = mutableMapOf<String, JsonPrimitive>()

    /** Values only ad rows and viewCompleted carry, kept apart so content rows are unaffected */
    private val attemptFields = mutableMapOf<String, JsonPrimitive>()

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
    /** The break that is open, or the last one that closed, for an error that arrives after it */
    private var scope: BreakScope? = null
    /** Attempts selected outside any open break */
    private var looseScope = newLooseScope()
    private var prerollStartedAt: Long? = null
    private var prerollRequestSeen = false
    /** Breaks that failed or went unfilled before they ever started, so a repeated signal counts once */
    private val failedBeforeStart = mutableSetOf<String>()
    private var contentPlaying = false
    /**
     * The viewer paused and has not pressed play since. A seek made while paused can land in a
     * break: the ad shows its first frame but does not play until the viewer presses play
     */
    private var viewerPaused = false
    private var sliceStartedAt: Long? = null
    private var adRebufferSince: Long? = null
    /**
     * The player stalled before the playing ad's first frame: the ad loading, not a rebuffer, so
     * neither counted nor sent (as content's own startup isn't)
     */
    private var adStartupStall = false
    /** Errors of other breaks raised while a break was open, reported once it ends */
    private class DeferredError(val ad: AdModel?, val contentStarted: Boolean, val contentDurationMs: Long?)
    private val otherBreakErrors = mutableListOf<DeferredError>()

    /** A stall was still open when the break ended; the content buffering it becomes is not sent yet */
    private var stallOutlivedBreak = false
    private var heldPause: HeldPause? = null
    /** The player raised an error and has not played since, so a pause now is not the viewer's */
    private var playerFailed = false
    private var viewEndedInBreak = false
    private val pendingRows = mutableListOf<AdRow>()
    /** How many times each break id has opened in this view */
    private val breakOpenings = mutableMapOf<String, Int>()
    /** The break id the player reports, and the id this opening of it is reported under */
    private var breakAlias: Pair<String, String>? = null

    private fun newLooseScope() = BreakScope(null, null, null, null, 0L)

    fun reset() = synchronized(lock) {
        fields.clear()
        attemptFields.clear()
        reportedDetails.clear()
        lastSent = emptyMap()
        generation++
        breakActive = false
        breakEndedAt = null
        scope = null
        looseScope = newLooseScope()
        prerollStartedAt = null
        prerollRequestSeen = false
        viewerPaused = false
        failedBeforeStart.clear()
        contentPlaying = false
        sliceStartedAt = null
        adRebufferSince = null
        adStartupStall = false
        stallOutlivedBreak = false
        otherBreakErrors.clear()
        heldPause = null
        playerFailed = false
        viewEndedInBreak = false
        pendingRows.clear()
        breakOpenings.clear()
        breakAlias = null
    }

    /** The id a break the player reports as [raw] is reported under: a replayed break gets its own */
    private fun breakInstanceId(raw: String?): String? {
        val id = Utils.nonBlank(raw) ?: return null
        return breakAlias?.takeIf { it.first == id }?.second ?: id
    }

    /**
     * A break id already opened in this view is a replay (a seek back into a played break), and
     * the spec makes a replay a new break: "<id>~<n>" from the second opening, so its attempts
     * cannot collide with the first opening's
     */
    private fun openBreakInstance(raw: String?): String? {
        val id = Utils.nonBlank(raw) ?: return null
        val openings = (breakOpenings[id] ?: 0) + 1
        breakOpenings[id] = openings
        val instance = if (openings == 1) id else "$id$REPLAY_SEPARATOR$openings"
        breakAlias = id to instance
        putString(BREAK_ID, instance)
        return instance
    }

    private fun isOpenBreak(raw: String?): Boolean {
        val id = Utils.nonBlank(raw) ?: return false
        val open = scope?.takeIf { insideBreak() } ?: return false
        return breakAlias?.let { (rawId, instance) -> rawId == id && open.id == instance } == true
    }

    /** True while the viewer has playback paused (an ad's or content's pause, not yet resumed) */
    fun isViewerPaused(): Boolean = synchronized(lock) { viewerPaused }

    /** True while an adPause is waiting out [AD_PAUSE_HOLD_MS] */
    fun hasHeldPause(): Boolean = synchronized(lock) { heldPause != null }

    /** The hold is over and the view is still going: the pause counts, and its row is returned */
    fun releaseHeldPause(): List<AdRow> = synchronized(lock) {
        emitHeldPause()
        drainRows()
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
        insideBreak()
    }

    private fun insideBreak() = breakActive && breakEndedAt == null

    /**
     * The content position the open break sits at, or null outside a break. Content is frozen there
     * while the ads play, so every event sent inside the break reports it
     */
    fun openBreakOffset(): Long? = synchronized(lock) {
        refresh(Utils.currentTimeStamp())
        scope?.timeOffset?.takeIf { insideBreak() }
    }

    /**
     * Applies an ad event. Values in [ad] are stored first, then the event's own effect.
     * @param contentStarted true once content has reached its first playing event
     * @param contentDurationMs content duration, used to tell a postroll from a midroll
     * @return the ad rows this produced
     */
    fun onAdEvent(
        type: AdEventType,
        ad: AdModel?,
        contentStarted: Boolean,
        contentDurationMs: Long?,
    ): List<AdRow> = synchronized(lock) {
        val now = Utils.currentTimeStamp()
        // A player and its ad SDK can both report one pause, so a second report does not end the
        // hold; nor does a stall, which players also report alongside a pause
        if (type !in HOLD_KEEPING_EVENTS) emitHeldPause()
        refresh(now)
        accruePlayingTime(now)
        val otherBreak = isForOtherBreak(type, ad)
        // A request or response before its break starts (the player prefetching the next break's
        // ad list) is that break's: its row carries the break, but the view's ad fields keep
        // describing the last break that started until this one does
        val beforeItsBreak = (type == AdEventType.REQUEST || type == AdEventType.RESPONSE) && !insideBreak()
        if (!otherBreak && !beforeItsBreak) ad?.let(::putAd)
        if (!otherBreak && type != AdEventType.PLAY) completeAttempt(ad)
        when (type) {
            AdEventType.REQUEST -> onRequest(ad, otherBreak)
            AdEventType.RESPONSE -> onResponse(ad, otherBreak, contentStarted, contentDurationMs)
            AdEventType.PREROLL_SCHEDULED -> put(PREROLL_REQUESTED, true)
            AdEventType.PREROLL_REQUESTED -> onPrerollRequested(ad, now)
            AdEventType.BREAK_START -> onBreakStart(ad, contentStarted, contentDurationMs, now)
            AdEventType.BREAK_END -> onBreakEnd(ad, now)
            AdEventType.PLAY -> onPlay(ad)
            AdEventType.PLAYING -> onAdPlaying(ad, now)
            AdEventType.IMPRESSION -> onRendering(ad, now, canResume = false)
            AdEventType.PAUSE -> onAdPause(ad, now)
            AdEventType.ENDED -> onTerminal(type, ad, OUTCOME_COMPLETED)
            AdEventType.SKIPPED -> onTerminal(type, ad, OUTCOME_SKIPPED)
            AdEventType.FIRST_QUARTILE, AdEventType.MIDPOINT, AdEventType.THIRD_QUARTILE -> onQuartile(type, ad)
            AdEventType.CANCELED -> activeScope().let { active -> targetAttempt(active, ad)?.canceled = true }
            AdEventType.ERROR -> onError(ad, contentStarted, contentDurationMs)
            AdEventType.CLICK -> onClick(ad)
            AdEventType.BUFFERING -> onAdStallStart(now)
            AdEventType.BUFFERED -> onAdStallEnd(now)
        }
        drainRows()
    }

    /** A stall that began during the ad and has not ended: its buffered is the ad's adBuffered */
    fun isAdStallOpen(): Boolean = synchronized(lock) { adRebufferSince != null || adStartupStall }

    /**
     * True once after a break ended with the player still stalled, so the caller sends the
     * content buffering that stall now is; the player's own buffered then ends it as usual
     */
    fun takeStallOutlivedBreak(): Boolean = synchronized(lock) { stallOutlivedBreak.also { stallOutlivedBreak = false } }

    private fun onClick(ad: AdModel?) {
        val active = activeScope()
        emitRow(AdEventType.CLICK, scope?.takeIf { insideBreak() }, targetAttempt(active, ad), ad)
    }

    /** Playback stalled during the ad: an ad rebuffer, not a content one */
    private fun onAdStallStart(now: Long) {
        val open = scope?.takeIf { insideBreak() } ?: return
        if (startAdStall(now)) emitRow(AdEventType.BUFFERING, open, open.current())
    }

    private fun onAdStallEnd(now: Long) {
        if (!endAdStall(now)) return
        val open = scope?.takeIf { insideBreak() }
        emitRow(AdEventType.BUFFERED, open, open?.current())
    }

    /**
     * A content event is about to be built. Ad playing time accrues while content playback runs
     * inside a break, and a playing or pause event inside a break is the ad's own
     * @param adPositionMs on a pulse, the position in the playing ad, when the integration reports it
     * @return the ad rows this produced
     */
    fun onContentEvent(eventName: String, adPositionMs: Long? = null): List<AdRow> = synchronized(lock) {
        val now = Utils.currentTimeStamp()
        if (eventName == PLAYING_EVENT) {
            playerFailed = false
            emitHeldPause()
        }
        if (eventName == ERROR_EVENT) {
            playerFailed = true
            dropHeldPause()
        }
        if (eventName == PULSE_EVENT) notePlaybackProgress(now, adPositionMs)
        if (eventName == PLAY_EVENT || eventName == PLAYING_EVENT) viewerPaused = false
        if (eventName == PAUSE_EVENT && adRebufferSince == null) viewerPaused = true
        refresh(now)
        accruePlayingTime(now)
        when {
            eventName == PLAYING_EVENT -> {
                contentPlaying = true
                onRendering(null, now, canResume = true)
            }
            eventName in STOPPED_EVENTS -> {
                contentPlaying = false
                // Players also report a pause when playback stalls; a rebuffer is not the viewer pausing
                if (eventName == PAUSE_EVENT && adRebufferSince == null) onPaused(null, now)
            }
        }
        drainRows()
    }

    /**
     * Progress between an ad's own events. With the ad's position reported, only that position
     * moving forward counts: a frozen ad still in the playing state makes none. Without it, a
     * pulse while the ad is on screen, playing and not stalled is the only evidence there is
     */
    private fun notePlaybackProgress(now: Long, adPositionMs: Long?) {
        val open = scope?.takeIf { insideBreak() } ?: return
        val onScreen = open.current()?.let { it.isOpen && it.firstFrame } == true
        if (!onScreen || !contentPlaying || adRebufferSince != null || playerFailed) return
        if (adPositionMs == null) {
            open.lastProgressAt = now
            return
        }
        val previous = open.lastAdPosition
        open.lastAdPosition = adPositionMs
        if (previous != null && adPositionMs > previous) open.lastProgressAt = now
    }

    /** Buffering began; returns true when it belongs to an ad break, and so is not a content rebuffer */
    fun onBufferingStart(): Boolean = synchronized(lock) {
        val now = Utils.currentTimeStamp()
        refresh(now)
        accruePlayingTime(now)
        // After adBreakEnd the viewer is waiting on content, so that stall is a content rebuffer
        if (!insideBreak()) return@synchronized false
        startAdStall(now)
        true
    }

    /** Buffering ended; returns true when it had been treated as part of an ad break */
    fun onBufferingEnd(): Boolean = synchronized(lock) {
        if (adRebufferSince == null && !adStartupStall) return@synchronized false
        val now = Utils.currentTimeStamp()
        accruePlayingTime(now) // the stall so far, which is not playing time
        endAdStall(now)
        true
    }

    /**
     * Counts a stall that began inside the break once the ad is on screen; false when one is already
     * open, or the ad hasn't shown its first frame yet (it is still loading: see [adStartupStall])
     */
    private fun startAdStall(now: Long): Boolean {
        if (adRebufferSince != null || adStartupStall) return false
        if (scope?.takeIf { insideBreak() }?.current()?.firstFrame != true) {
            adStartupStall = true
            return false
        }
        increment(REBUFFER_COUNT)
        adRebufferSince = now
        return true
    }

    /** Adds the open stall's duration; false when none was open, or it was the ad loading */
    private fun endAdStall(now: Long): Boolean {
        if (adStartupStall) {
            adStartupStall = false
            return false
        }
        val since = adRebufferSince ?: return false
        add(REBUFFER_DURATION, (now - since).coerceAtLeast(0L))
        adRebufferSince = null
        return true
    }

    /**
     * The view is ending. A break still open with no ad played means the viewer left during the
     * wait; the break is settled so its failures and ad time are kept. No ad row follows
     * viewCompleted, which carries the settled counters
     */
    fun onViewEnd() = synchronized(lock) {
        val now = Utils.currentTimeStamp()
        dropHeldPause()
        refresh(now)
        accruePlayingTime(now)
        contentPlaying = false
        adRebufferSince?.let { add(REBUFFER_DURATION, (now - it).coerceAtLeast(0L)) }
        adRebufferSince = null
        adStartupStall = false
        scope?.takeIf { insideBreak() }?.let { open ->
            if (!open.hadImpression) increment(EXIT_BEFORE_START_COUNT)
            settle(open, Settlement.VIEW_END)
            viewEndedInBreak = true
            attemptFields[BREAK_END_REASON] = JsonPrimitive(REASON_VIEW_ENDED)
            breakActive = false
        }
        settle(looseScope, Settlement.VIEW_END)
        // Counted, though no row follows viewCompleted
        reportOtherBreakErrors()
        pendingRows.clear()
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
    fun completed(): Map<String, JsonPrimitive> = synchronized(lock) {
        val current = current()
        val settled = if (viewEndedInBreak) mapOf(IS_AD_PLAYING to JsonPrimitive(true)) else emptyMap()
        current + attemptFields + settled
    }

    /** The event carrying [candidate] was persisted: its snapshot is the new baseline */
    fun commit(candidate: Candidate) = synchronized(lock) {
        if (candidate.generation == generation) lastSent = candidate.snapshot
    }

    /** The ad row was persisted: only the content-row fields it carried join the baseline */
    fun commit(row: AdRow) = synchronized(lock) {
        if (row.generation == generation) lastSent = lastSent + row.fields.filterKeys { it in fields }
    }

    private fun current(): Map<String, JsonPrimitive> {
        refresh(Utils.currentTimeStamp())
        put(IS_AD_PLAYING, insideBreak())
        return fields.toMap()
    }

    private fun drainRows(): List<AdRow> = pendingRows.toList().also { pendingRows.clear() }

    /** Applies the time-based transitions: the trailing window closing, and the stuck-break watchdog */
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
        if (!breakExpired(now)) return
        // The break ended when it expired, not when that was noticed
        val expiredAt = scope?.let(::expiryAt)?.coerceAtMost(now)
        accruePlayingTime(expiredAt ?: now)
        scope?.let { open ->
            reportStartupTimeout(open, expiredAt)
            settle(open, Settlement.WATCHDOG)
            emitRow(AdEventType.BREAK_END, open, extras = RowExtras(endReason = REASON_TIMED_OUT, occurredAt = expiredAt))
        }
        breakActive = false
        // The player is still stuck where the break gave up on it (an ad that never loaded): from
        // here the viewer is waiting on content, so the stall carries on as a content rebuffer
        carryStallPastBreak(expiredAt ?: now)
        reportOtherBreakErrors()
    }

    /** The other breaks' errors held while a break was open, now that it has ended */
    private fun reportOtherBreakErrors() {
        if (otherBreakErrors.isEmpty()) return
        val held = otherBreakErrors.toList()
        otherBreakErrors.clear()
        held.forEach { onFailedBeforeStart(it.ad, breakInstanceId(it.ad?.breakId), it.contentStarted, it.contentDurationMs) }
    }

    /**
     * The ad the break timed out on never showed a frame: it failed to start, so it is an ad error
     * (adError before adBreakEnd), and settling counts it as a startup error. An ad that showed
     * frames and then froze stays a timeout
     */
    private fun reportStartupTimeout(open: BreakScope, expiredAt: Long?) {
        val attempt = open.current()?.takeIf { it.isOpen && !it.firstFrame && it.errors == 0 } ?: return
        attempt.errors++
        val error = AdModel(
            errorCode = STARTUP_TIMEOUT_CODE,
            errorMessage = "The ad did not start within ${BREAK_NO_PROGRESS_TIMEOUT_MS / 1000} s",
            errorSource = STARTUP_TIMEOUT_SOURCE,
            errorFatal = true,
        )
        putString(ERROR_CODE, error.errorCode)
        putString(ERROR_MESSAGE, error.errorMessage)
        putString(ERROR_SOURCE, error.errorSource)
        put(ERROR_FATAL, true)
        emitRow(AdEventType.ERROR, open, attempt, error, RowExtras(outcome = OUTCOME_FAILED, occurredAt = expiredAt))
    }

    /** Ends the ad's open stall at [at] and flags the content buffering it continues as */
    private fun carryStallPastBreak(at: Long) {
        if (adRebufferSince == null && !adStartupStall) return
        endAdStall(at)
        stallOutlivedBreak = true
    }

    private fun breakExpired(now: Long): Boolean {
        val open = scope ?: return false
        return expiryAt(open)?.let { now >= it } ?: false
    }

    /**
     * The moment [open] times out if nothing more happens: 30 s after its last progress, or its
     * hard limit, paused time excluded. Null while paused, since a paused break never times out
     */
    private fun expiryAt(open: BreakScope): Long? {
        if (open.pausedSince != null) return null
        val hardLimit = open.duration?.takeIf { it > 0 }?.times(BREAK_HARD_LIMIT_MULTIPLE) ?: BREAK_MAX_DURATION_MS
        return minOf(open.startedAt + open.pausedMs + hardLimit, open.lastProgressAt + BREAK_NO_PROGRESS_TIMEOUT_MS)
    }

    /**
     * When the open break will time out if no event arrives first, so the caller
     * can check it then: a failed or frozen player sends no events to check it on. Null when no
     * break is open or it is paused
     */
    fun watchdogDeadline(): Long? = synchronized(lock) {
        if (!insideBreak()) return@synchronized null
        scope?.let(::expiryAt)
    }

    /** The watchdog's own check, for when [watchdogDeadline] passes with no event; returns its rows */
    fun checkWatchdog(): List<AdRow> = synchronized(lock) {
        refresh(Utils.currentTimeStamp())
        drainRows()
    }

    private fun onBreakStart(ad: AdModel?, contentStarted: Boolean, contentDurationMs: Long?, now: Long) {
        // The same break reported started twice (two callbacks for one start) is not a replay
        if (isOpenBreak(ad?.breakId)) return
        // A break that opens while another never closed: the earlier one is closed first
        scope?.takeIf { insideBreak() }?.let { previous ->
            settle(previous, Settlement.NEXT_BREAK)
            emitRow(AdEventType.BREAK_END, previous, extras = RowExtras(endReason = REASON_CANCELED))
            reportOtherBreakErrors()
        }
        val position = Utils.nonBlank(ad?.breakPosition)
            ?: derivePosition(ad?.timeOffset, contentStarted, contentDurationMs)
        val opened = BreakScope(
            id = openBreakInstance(ad?.breakId),
            position = position,
            timeOffset = ad?.timeOffset?.takeIf { it >= 0 },
            duration = ad?.breakDuration?.takeIf { it > 0 },
            startedAt = now,
        )
        scope = opened
        breakEndedAt = null
        breakActive = true

        putString(BREAK_POSITION, position)
        if (position == PREROLL) {
            prerollStartedAt = now
            notePrerollAssetHost(opened, Utils.getDomain(ad?.assetUrl))
        }
        put(HAS_AD, true)
        increment(BREAK_COUNT)
        emitRow(AdEventType.BREAK_START, opened)
    }

    private fun onBreakEnd(ad: AdModel?, now: Long) {
        val open = scope?.takeIf { insideBreak() } ?: return
        // A stall still open as the break ends (its ad failed while loading, say) goes on as
        // content's: the viewer now waits on content, so content's buffered ends it, not the ad's
        carryStallPastBreak(now)
        ad?.breakDuration?.takeIf { it > 0 }?.let { open.duration = it }
        open.pausedSince = null
        settle(open, Settlement.BREAK_END)
        emitRow(AdEventType.BREAK_END, open, extras = RowExtras(endReason = endReason(open)))
        breakEndedAt = now
        reportOtherBreakErrors()
        // A preroll that ended without playing may be tried again, with a request of its own
        if (open.position == PREROLL && !open.hadImpression) prerollRequestSeen = false
    }

    private fun onPrerollRequested(ad: AdModel?, now: Long) {
        // Signalled from more than one place for some break shapes; only the first of each try counts
        if (prerollRequestSeen) return
        prerollRequestSeen = true
        // The request time belongs to the try that played, like the load time: a preroll that
        // failed and was tried again (after a network error) is timed from the new request
        if (PREROLL_PLAYED !in fields) put(PREROLL_REQUEST_TIME, now)
        increment(PREROLL_REQUEST_COUNT)
        if (PREROLL_TAG_HOSTNAME !in fields) putString(PREROLL_TAG_HOSTNAME, Utils.getDomain(ad?.tagUrl))
    }

    /** The break attempts belong to right now: the open one, or none */
    private fun activeScope(): BreakScope = scope?.takeIf { insideBreak() } ?: looseScope

    private fun assetKey(ad: AdModel?): String =
        Utils.nonBlank(ad?.assetId)
            ?: ad?.assetIndex?.let { "${ad.breakId ?: "break"}:$it" }
            ?: Utils.nonBlank(ad?.breakId)
            ?: "break"

    /** The attempt a signal is about. One that names a finished attempt finds nothing, and is ignored */
    private fun targetAttempt(active: BreakScope, ad: AdModel?): Attempt? {
        val assetId = Utils.nonBlank(ad?.assetId)
        if (assetId != null) {
            val named = active.attempts.filter { it.key == assetId }
            if (named.isNotEmpty()) return named.lastOrNull { it.isOpen }
        }
        return active.current()?.takeIf { it.isOpen }
    }

    private fun newAttempt(active: BreakScope, key: String, ad: AdModel?, selected: Boolean): Attempt {
        val keys = active.attempts.map { it.key }.distinct()
        val index = ad?.assetIndex?.takeIf { it >= 0 } ?: keys.indexOf(key).takeIf { it >= 0 } ?: keys.size
        val retry = active.attempts.count { it.key == key }
        val breakLabel = active.id ?: Utils.nonBlank(ad?.breakId) ?: "break"
        return Attempt(
            id = "$breakLabel:$index:$retry",
            key = key,
            assetId = Utils.nonBlank(ad?.assetId),
            assetIndex = ad?.assetIndex?.takeIf { it >= 0 },
            assetDuration = ad?.assetDuration?.takeIf { it > 0 },
            assetUrl = AdUrlRedactor.redactUrl(Utils.nonBlank(ad?.assetUrl)),
            assetHostname = Utils.getDomain(ad?.assetUrl),
            selected = selected,
        ).also { active.attempts += it }
    }

    /**
     * The preroll's asset host, from the first preroll ad that names its asset. A break from an
     * asset list knows only the list's URL when it starts; its ads' assets come with each ad
     */
    private fun notePrerollAssetHost(open: BreakScope?, host: String?) {
        if (open?.position != PREROLL || PREROLL_ASSET_HOSTNAME in fields) return
        putString(PREROLL_ASSET_HOSTNAME, host)
    }

    /**
     * Fills in asset details the attempt began without. Media3 starts an asset list's first ad
     * while the list is still a placeholder, with no asset URL or duration; they arrive with the
     * ad's next events
     */
    private fun completeAttempt(ad: AdModel?) {
        val open = scope?.takeIf { insideBreak() } ?: return
        val attempt = targetAttempt(open, ad) ?: return
        if (attempt.assetDuration == null) attempt.assetDuration = ad?.assetDuration?.takeIf { it > 0 }
        if (attempt.assetUrl == null) {
            attempt.assetUrl = AdUrlRedactor.redactUrl(Utils.nonBlank(ad?.assetUrl))
            attempt.assetHostname = Utils.getDomain(ad?.assetUrl)
        }
        if (attempt.firstFrame) notePrerollAssetHost(open, attempt.assetHostname)
    }

    private fun onPlay(ad: AdModel?) {
        val active = activeScope()
        notePrerollAssetHost(scope?.takeIf { insideBreak() }, Utils.getDomain(ad?.assetUrl))
        val key = assetKey(ad)
        val existing = active.attempts.lastOrNull { it.key == key && it.isOpen }
        when {
            // Resuming a paused ad: the same attempt plays again, as on Web (adPause -> adPlay -> adPlaying)
            existing != null && existing.state == AttemptState.PAUSED -> {
                if (!existing.resumePlaySent) emitRow(AdEventType.PLAY, active, existing, ad)
                existing.resumePlaySent = true
            }
            // An error raised before the ad was selected already created this attempt
            existing != null && !existing.selected -> {
                existing.selected = true
                emitRow(AdEventType.PLAY, active, existing, ad)
            }
            // A second callback for the same load
            existing != null && !existing.firstFrame && existing.errors == 0 -> Unit
            else -> {
                val attempt = newAttempt(active, key, ad, selected = true)
                increment(ATTEMPT_COUNT)
                emitRow(AdEventType.PLAY, active, attempt, ad)
            }
        }
    }

    /** The ad's first frame is the impression, once per attempt; a later playing after a pause is the resume */
    private fun onRendering(ad: AdModel?, now: Long, canResume: Boolean) {
        // A first frame shown while the ad is still buffering is not the ad playing: players report
        // it before buffered (Media3 does), and adPlaying must not land between buffering and
        // buffered. The playing that follows buffered renders the ad instead
        if (adRebufferSince != null || adStartupStall) return
        val open = scope?.takeIf { insideBreak() } ?: return
        val attempt = targetAttempt(open, ad)?.takeIf { it.selected } ?: return
        if (!attempt.firstFrame && viewerPaused) {
            // On screen but paused (a seek while paused landed in the break): not playing yet, so
            // no impression or adPlaying until the viewer presses play, and a break waiting on the
            // viewer never times out
            if (open.pausedSince == null) open.pausedSince = now
            return
        }
        if (!attempt.firstFrame) {
            open.pausedSince?.let { open.pausedMs += (now - it).coerceAtLeast(0L) }
            open.pausedSince = null
            recordImpression(open, attempt, now)
            emitRow(AdEventType.PLAYING, open, attempt, extras = RowExtras(resumed = false))
        } else if (canResume && attempt.state == AttemptState.PAUSED) {
            attempt.state = AttemptState.PLAYING
            open.pausedSince?.let { open.pausedMs += (now - it).coerceAtLeast(0L) }
            open.pausedSince = null
            // A resume is adPlay then adPlaying; players report only the playing
            if (!attempt.resumePlaySent) emitRow(AdEventType.PLAY, open, attempt, ad)
            attempt.resumePlaySent = false
            emitRow(AdEventType.PLAYING, open, attempt, extras = RowExtras(resumed = true))
        }
    }

    private fun recordImpression(open: BreakScope, attempt: Attempt, now: Long) {
        attempt.firstFrame = true
        attempt.state = AttemptState.PLAYING
        notePrerollAssetHost(open, attempt.assetHostname)
        prerollStartedAt?.let { startedAt ->
            if (!open.hadImpression) {
                put(PREROLL_PLAYED, true)
                put(PREROLL_LOAD_TIME, (now - startedAt).coerceAtLeast(0L))
                prerollStartedAt = null
            }
        }
        // It rendered, so whatever it, or an earlier try at the same ad, raised was recovered from
        open.attempts.filter { it.key == attempt.key && it.isOpen }.forEach { it.errors = 0 }
        open.hadImpression = true
        increment(IMPRESSION_COUNT)
    }

    private fun onPaused(ad: AdModel?, now: Long) {
        if (playerFailed) return
        val open = scope?.takeIf { insideBreak() } ?: return
        val attempt = targetAttempt(open, ad)?.takeIf { it.state == AttemptState.PLAYING } ?: return
        attempt.state = AttemptState.PAUSED
        open.pausedSince = now
        heldPause = HeldPause(open, attempt, now)
    }

    private fun emitHeldPause() {
        val held = heldPause ?: return
        heldPause = null
        incrementAttemptField(PAUSE_COUNT)
        emitRow(AdEventType.PAUSE, held.open, held.attempt, extras = RowExtras(occurredAt = held.at))
    }

    /** The player failed or the view ended first, so the pause was never the viewer's */
    private fun dropHeldPause() {
        val held = heldPause ?: return
        heldPause = null
        held.attempt.state = AttemptState.PLAYING
        held.attempt.resumePlaySent = false
        held.open.pausedSince = null
    }

    private fun onTerminal(type: AdEventType, ad: AdModel?, outcome: String) {
        val active = activeScope()
        val attempt = targetAttempt(active, ad) ?: return
        attempt.outcome = outcome
        if (attempt.state == AttemptState.PAUSED) {
            active.pausedSince?.let { active.pausedMs += (Utils.currentTimeStamp() - it).coerceAtLeast(0L) }
            active.pausedSince = null
        }
        if (outcome == OUTCOME_COMPLETED) increment(COMPLETE_COUNT) else incrementAttemptField(SKIP_COUNT)
        emitRow(type, active, attempt, extras = RowExtras(outcome = outcome))
    }

    private fun onQuartile(type: AdEventType, ad: AdModel?) {
        val active = activeScope()
        val attempt = targetAttempt(active, ad) ?: return
        if (attempt.quartiles.add(type)) emitRow(type, active, attempt)
    }

    /**
     * A request or response for another break (the player loading the next break's ad list while
     * one plays) describes that break: it neither joins nor overwrites the open one
     */
    private fun isForOtherBreak(type: AdEventType, ad: AdModel?): Boolean =
        (type == AdEventType.REQUEST || type == AdEventType.RESPONSE) && forOtherBreak(ad)

    private fun onRequest(ad: AdModel?, otherBreak: Boolean) {
        increment(REQUEST_COUNT)
        emitRow(AdEventType.REQUEST, scope?.takeIf { insideBreak() && !otherBreak }, ad = ad)
    }

    private fun onAdPlaying(ad: AdModel?, now: Long) {
        playerFailed = false
        viewerPaused = false
        if (insideBreak()) contentPlaying = true
        onRendering(ad, now, canResume = true)
    }

    private fun onAdPause(ad: AdModel?, now: Long) {
        viewerPaused = true
        if (insideBreak()) contentPlaying = false
        onPaused(ad, now)
    }

    /** [ad] names a break other than the one open now */
    private fun forOtherBreak(ad: AdModel?): Boolean {
        val open = scope?.takeIf { insideBreak() } ?: return false
        val id = Utils.nonBlank(ad?.breakId) ?: return false
        return breakInstanceId(id) != open.id
    }

    private fun onResponse(ad: AdModel?, otherBreak: Boolean, contentStarted: Boolean, contentDurationMs: Long?) {
        // view_ad_response_count is the number of ads this response returned (0 = no fill), as on
        // Web; putAd stored it, and the adResponse row carries it
        emitRow(AdEventType.RESPONSE, scope?.takeIf { insideBreak() && !otherBreak }, ad = ad)
        if (ad?.responseCount == 0 && !insideBreak()) {
            onNoFillBeforeStart(ad, contentStarted, contentDurationMs)
        }
    }

    /** Media3 skips a break whose ad list came back empty, so its break events have to be made here */
    private fun onNoFillBeforeStart(ad: AdModel, contentStarted: Boolean, contentDurationMs: Long?) {
        val breakId = Utils.nonBlank(ad.breakId)
        if (!failedBeforeStart.add(breakId ?: ad.assetId ?: "break")) return
        val position = Utils.nonBlank(ad.breakPosition) ?: derivePosition(ad.timeOffset, contentStarted, contentDurationMs)
        val unfilled = BreakScope(breakId, position, ad.timeOffset?.takeIf { it >= 0 }, null, Utils.currentTimeStamp())
        putAd(ad)
        put(HAS_AD, true)
        putString(BREAK_POSITION, position)
        increment(BREAK_COUNT)
        emitRow(AdEventType.BREAK_START, unfilled, extras = RowExtras(adPlaying = true))
        emitRow(AdEventType.BREAK_END, unfilled, extras = RowExtras(endReason = REASON_NO_FILL))
    }

    /**
     * Players retry a failing ad and raise an error each time, so each error is one occurrence and
     * failures are counted when the break settles; an ad that goes on to render is not a failure
     */
    private fun onError(ad: AdModel?, contentStarted: Boolean, contentDurationMs: Long?) {
        val open = scope?.takeIf { insideBreak() }
        // Another break's error while this one plays (its asset list failing in the background):
        // not this break's failure. It is that break failing before it started, reported once
        // this break has ended, so its rows do not land inside this one
        val errorBreak = breakInstanceId(ad?.breakId)
        if (open?.id != null && errorBreak != null && errorBreak != open.id) {
            // A break before the one playing was passed over: a seek jumped past it and the player
            // plays only the last break crossed. Its ad list failing is not an ad the viewer
            // missed, and reporting it would show a break at a position the viewer never reached
            val errorOffset = ad?.timeOffset?.takeIf { it >= 0 }
            val openOffset = open.timeOffset
            if (errorOffset != null && openOffset != null && errorOffset < openOffset) return
            otherBreakErrors += DeferredError(ad, contentStarted, contentDurationMs)
            return
        }
        if (open == null) {
            val breakId = breakInstanceId(ad?.breakId)
            val closed = scope?.takeIf { it.id != null }
            // With no id, an error in the trailing window is taken as the break that just ended
            val sameBreak = if (breakId != null) breakId == closed?.id else breakActive
            if (closed != null && sameBreak) onLateError(closed, ad)
            else onFailedBeforeStart(ad, breakId, contentStarted, contentDurationMs)
            return
        }
        val key = Utils.nonBlank(ad?.assetId) ?: open.current()?.key ?: Utils.nonBlank(ad?.breakId) ?: "break"
        val sameAsset = open.attempts.filter { it.key == key }
        val attempt = sameAsset.lastOrNull { it.isOpen }
        // The ad already ended, so this callback is late
        if (attempt == null && sameAsset.isNotEmpty()) return
        val target = attempt ?: newAttempt(open, key, ad, selected = false).also { increment(ATTEMPT_COUNT) }
        target.errors++
        emitRow(AdEventType.ERROR, open, target, ad, extras = RowExtras(outcome = finalOutcome(ad)))
    }

    /** Only a source that says the failure is final may close the outcome on the error row itself */
    private fun finalOutcome(ad: AdModel?): String? = if (ad?.errorFatal == true) OUTCOME_FAILED else null

    /** An error for an ad the closed break never tried: a failure added to that break's totals */
    private fun onLateError(closed: BreakScope, ad: AdModel?) {
        val key = assetKey(ad)
        if (closed.attempts.any { it.key == key }) return
        val hadFailure = closed.attempts.any { it.outcome == OUTCOME_FAILED }
        val attempt = newAttempt(closed, key, ad, selected = false)
        attempt.outcome = OUTCOME_FAILED
        increment(ATTEMPT_COUNT)
        increment(ERROR_COUNT)
        if (!hadFailure) increment(BREAK_ERROR_COUNT)
        increment(STARTUP_ERROR_COUNT)
        emitRow(AdEventType.ERROR, closed, attempt, ad, extras = RowExtras(outcome = finalOutcome(ad)))
    }

    /**
     * An error for a break that never started. Media3 loads a break's ad list ahead of the break
     * and skips the break when that fails, so no break start ever arrives. Counted as a break of
     * its own that failed with nothing rendered: one break, attempt, error, errored break and
     * startup error, with the break's rows made here. (hls.js opens the break before loading, so
     * on Web it fails inside one)
     */
    private fun onFailedBeforeStart(ad: AdModel?, breakId: String?, contentStarted: Boolean, contentDurationMs: Long?) {
        if (!failedBeforeStart.add(breakId ?: ad?.assetId ?: "break")) return
        val position = Utils.nonBlank(ad?.breakPosition) ?: derivePosition(ad?.timeOffset, contentStarted, contentDurationMs)
        val failed = BreakScope(breakId, position, ad?.timeOffset?.takeIf { it >= 0 }, null, Utils.currentTimeStamp())
        put(HAS_AD, true)
        increment(BREAK_COUNT)
        putString(BREAK_POSITION, position)
        emitRow(AdEventType.BREAK_START, failed, extras = RowExtras(adPlaying = true))

        val attempt = newAttempt(failed, assetKey(ad), ad, selected = false)
        increment(ATTEMPT_COUNT)
        emitRow(AdEventType.ERROR, failed, attempt, ad, extras = RowExtras(outcome = finalOutcome(ad), adPlaying = true))

        attempt.outcome = OUTCOME_FAILED
        increment(ERROR_COUNT)
        increment(BREAK_ERROR_COUNT)
        increment(STARTUP_ERROR_COUNT)
        emitRow(AdEventType.BREAK_END, failed, extras = RowExtras(endReason = REASON_FAILED))
    }

    /** Gives every attempt still open its one outcome, and moves the counters that depend on it */
    private fun settle(target: BreakScope, cause: Settlement) {
        var failed = 0L
        var failedBeforeFrame = 0L
        target.attempts.filter { it.isOpen }.forEach { attempt ->
            attempt.outcome = when {
                attempt.errors > 0 -> OUTCOME_FAILED
                attempt.canceled -> OUTCOME_CANCELED
                cause == Settlement.WATCHDOG -> OUTCOME_TIMED_OUT
                cause == Settlement.VIEW_END -> OUTCOME_ABANDONED
                else -> OUTCOME_UNKNOWN
            }
            when (attempt.outcome) {
                OUTCOME_FAILED -> {
                    failed++
                    if (!attempt.firstFrame) failedBeforeFrame++
                }
                OUTCOME_CANCELED -> incrementAttemptField(CANCELED_COUNT)
                OUTCOME_TIMED_OUT -> incrementAttemptField(TIMED_OUT_COUNT)
                OUTCOME_ABANDONED -> incrementAttemptField(ABANDONED_COUNT)
                else -> incrementAttemptField(UNKNOWN_COUNT)
            }
        }
        if (failed == 0L) return
        add(ERROR_COUNT, failed)
        // Counted once however many ads inside it failed
        increment(BREAK_ERROR_COUNT)
        if (failedBeforeFrame > 0) add(STARTUP_ERROR_COUNT, failedBeforeFrame)
    }

    /** Why the break closed, not whether every ad in it succeeded */
    private fun endReason(closed: BreakScope): String {
        val attempts = closed.attempts
        return when {
            attempts.isEmpty() -> REASON_NO_FILL
            attempts.none { it.firstFrame } && attempts.all { it.outcome == OUTCOME_FAILED } -> REASON_FAILED
            attempts.last().outcome == OUTCOME_CANCELED -> REASON_CANCELED
            attempts.all { it.outcome == OUTCOME_SKIPPED } -> REASON_SKIPPED
            else -> REASON_COMPLETED
        }
    }

    /** Builds the row for [type] from the current counters and what the break and attempt recorded */
    private fun emitRow(
        type: AdEventType,
        rowScope: BreakScope?,
        attempt: Attempt? = null,
        ad: AdModel? = null,
        extras: RowExtras = RowExtras(),
    ) {
        val adPlaying = extras.adPlaying ?: (insideBreak() && type != AdEventType.BREAK_END)
        val values = mutableMapOf<String, JsonPrimitive>()
        fun text(key: String, value: String?) = Utils.nonBlank(value)?.let { values[key] = JsonPrimitive(it) }

        AdRowFields.COUNTERS.forEach { values[it] = fields[it] ?: attemptFields[it] ?: JsonPrimitive(0L) }
        values[IS_AD_PLAYING] = JsonPrimitive(adPlaying)
        text(BREAK_ID, rowScope?.id ?: breakInstanceId(ad?.breakId))
        text(BREAK_POSITION, rowScope?.position ?: ad?.breakPosition)
        (rowScope?.timeOffset ?: ad?.timeOffset?.takeIf { it >= 0 })?.let { values[TIME_OFFSET] = JsonPrimitive(it) }
        rowScope?.duration?.let { values[AD_DURATION] = JsonPrimitive(it) }

        attempt?.let {
            text(ATTEMPT_ID, it.id)
            text(ASSET_ID, it.assetId)
            it.assetIndex?.let { index -> values[ASSET_INDEX] = JsonPrimitive(index) }
            it.assetDuration?.let { duration -> values[ASSET_DURATION] = JsonPrimitive(duration) }
            text(ASSET_URL, it.assetUrl)
            text(ASSET_HOSTNAME, it.assetHostname)
        }
        ad?.let {
            values += adDetailFields(it)
            text(AD_SYSTEM, it.adSystem)
            text(TAG_URL, AdUrlRedactor.redactUrl(it.tagUrl))
            text(REQUEST_ID, it.requestId)
            it.responseCount?.takeIf { count -> count >= 0 }?.let { count -> values[RESPONSE_COUNT] = JsonPrimitive(count) }
            text(ERROR_CODE, it.errorCode)
            text(ERROR_MESSAGE, AdUrlRedactor.redactMessage(it.errorMessage))
            text(ERROR_SOURCE, it.errorSource)
            it.errorFatal?.let { fatal -> values[ERROR_FATAL] = JsonPrimitive(fatal) }
        }
        text(OUTCOME, extras.outcome)
        extras.resumed?.let { values[RESUMED] = JsonPrimitive(it) }
        text(BREAK_END_REASON, extras.endReason)

        rowScope?.lastProgressAt = Utils.currentTimeStamp()
        val keys = AdRowFields.keysFor(type)
        pendingRows += AdRow(type, values.filterKeys { it in keys }, generation, extras.occurredAt)
    }

    /** Credits the playback since the last call to ad playing time when it ran inside a break */
    private fun accruePlayingTime(now: Long) {
        val startedAt = sliceStartedAt
        sliceStartedAt = now
        // Playing means playing: not paused or stopped (contentPlaying), and not stalled
        if (!contentPlaying || adRebufferSince != null || adStartupStall || startedAt == null || !breakActive || breakEndedAt != null) return
        // Only an ad on screen plays: not the wait before adPlay, an ad still loading (no first
        // frame yet), one that never loaded, or the gap after an ad ended before the next adPlay
        val attempt = scope?.takeIf { insideBreak() }?.current() ?: return
        if (!attempt.isOpen || !attempt.firstFrame) return
        var played = (now - startedAt).coerceAtLeast(0L)
        // Players report playing a little before the ad's frames move (about 100 ms on some
        // devices), so the clock can run past the ad's own length; an ad plays its length at most
        attempt.assetDuration?.let { duration -> played = played.coerceAtMost((duration - attempt.playedMs).coerceAtLeast(0L)) }
        attempt.playedMs += played
        add(PLAYING_TIME, played)
    }

    private fun putAd(ad: AdModel) {
        // A different break: the last one's break and asset fields must not carry over to it.
        // The last error stays: view_ad_error_* describe the view's latest ad error
        val breakId = breakInstanceId(ad.breakId)
        if (breakId != null && fields[BREAK_ID]?.content != breakId) {
            BREAK_FIELDS.forEach(fields::remove)
        }
        reportedDetails.putAll(adDetailFields(ad))
        putString(BREAK_ID, breakId)
        putString(BREAK_POSITION, ad.breakPosition)
        ad.timeOffset?.takeIf { it >= 0 }?.let { put(TIME_OFFSET, it) }
        ad.breakDuration?.takeIf { it > 0 }?.let { put(AD_DURATION, it) }
        putString(TAG_URL, AdUrlRedactor.redactUrl(ad.tagUrl))
        putString(AD_SYSTEM, ad.adSystem)
        putString(REQUEST_ID, ad.requestId)
        ad.responseCount?.takeIf { it >= 0 }?.let { put(RESPONSE_COUNT, it) }
        putString(ASSET_ID, ad.assetId)
        putString(ASSET_URL, AdUrlRedactor.redactUrl(ad.assetUrl))
        putString(ASSET_HOSTNAME, Utils.getDomain(ad.assetUrl))
        ad.assetIndex?.takeIf { it >= 0 }?.let { put(ASSET_INDEX, it) }
        ad.assetDuration?.takeIf { it > 0 }?.let { put(ASSET_DURATION, it) }
        putString(ERROR_CODE, ad.errorCode)
        putString(ERROR_MESSAGE, AdUrlRedactor.redactMessage(ad.errorMessage))
        putString(ERROR_SOURCE, ad.errorSource)
        ad.errorFatal?.let { put(ERROR_FATAL, it) }
    }

    private fun adDetailFields(ad: AdModel): Map<String, JsonPrimitive> = detailFields(
        DetailValues(
            ad.adId, ad.creativeId, ad.advertiserName, ad.partner, ad.dealId, ad.clickUrl,
            ad.skipTimeOffset, ad.wrapperAdIds, ad.wrapperCreativeIds, ad.wrapperSystems,
        )
    )

    /**
     * The view's ad details for viewBegin and viewCompleted: what the app passed in
     * ([adData]), and on viewCompleted ([includeReported]) whatever an ad SDK reported for the
     * fields the app left out
     */
    fun viewDetails(adData: AdDataDetails?, includeReported: Boolean): Map<String, JsonPrimitive> =
        synchronized(lock) {
            val passed = adData?.let {
                detailFields(
                    DetailValues(
                        it.adId, it.creativeId, it.advertiserName, it.partner, it.dealId, it.clickUrl,
                        it.skipTimeOffset, it.wrapperAdIds, it.wrapperCreativeIds, it.wrapperSystems,
                    )
                )
            }.orEmpty()
            if (includeReported) reportedDetails + passed else passed
        }

    private fun detailFields(details: DetailValues): Map<String, JsonPrimitive> = buildMap {
        fun text(key: String, value: String?) = Utils.nonBlank(value)?.let { put(key, JsonPrimitive(it)) }
        text(AD_ID, details.adId)
        text(CREATIVE_ID, details.creativeId)
        text(ADVERTISER_NAME, details.advertiserName)
        text(PARTNER, details.partner)
        text(DEAL_ID, details.dealId)
        text(CLICK_URL, AdUrlRedactor.redactUrl(details.clickUrl))
        // Given in seconds (as VAST and IMA report it), sent in milliseconds like Web and the other ad times
        details.skipTimeOffset?.takeIf { it >= 0 && it.isFinite() }?.let { put(SKIP_TIME_OFFSET, JsonPrimitive((it * 1000).roundToLong())) }
        text(WRAPPER_ID, details.wrapperAdIds.joined())
        text(WRAPPER_CREATIVE_IDS, details.wrapperCreativeIds.joined())
        text(WRAPPER_SYSTEMS, details.wrapperSystems.joined())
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

    private fun incrementAttemptField(key: String) {
        val previous = attemptFields[key]?.longOrNull ?: 0L
        attemptFields[key] = JsonPrimitive(previous + 1L)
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
