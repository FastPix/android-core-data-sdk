package io.fastpix.data

import kotlinx.serialization.json.booleanOrNull
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import io.fastpix.data.di.DependencyContainer
import io.fastpix.data.domain.SDKConfiguration
import io.fastpix.data.domain.listeners.PlayerListener
import io.fastpix.data.domain.model.events.AdEventBuilder
import io.fastpix.data.domain.tracking.AdTracker
import io.fastpix.data.domain.tracking.PlaybackTracker
import io.fastpix.data.domain.tracking.PlayheadTracker
import io.fastpix.data.domain.tracking.PlayerStateTracker
import io.fastpix.data.domain.tracking.RenditionTracker
import io.fastpix.data.domain.tracking.TrackedFields
import io.fastpix.data.domain.enums.PlayerEventType
import io.fastpix.data.domain.lifecycle.SdkLifecycleState
import io.fastpix.data.domain.model.events.BufferedEventBuilder
import io.fastpix.data.domain.model.events.BufferingEventBuilder
import io.fastpix.data.domain.model.events.EndedEventBuilder
import io.fastpix.data.domain.model.events.ErrorEventBuilder
import io.fastpix.data.domain.model.events.PauseEventBuilder
import io.fastpix.data.domain.model.events.PlayEventBuilder
import io.fastpix.data.domain.model.events.PlayerReadyEventBuilder
import io.fastpix.data.domain.model.events.PlayingEventBuilder
import io.fastpix.data.domain.model.events.PulseEventBuilder
import io.fastpix.data.domain.model.events.RequestCancelledEventBuilder
import io.fastpix.data.domain.model.events.RequestCompletedEventBuilder
import io.fastpix.data.domain.model.events.RequestFailedEventBuilder
import io.fastpix.data.domain.model.events.SeekedEventBuilder
import io.fastpix.data.domain.model.events.stopsPlayback
import io.fastpix.data.domain.model.events.SeekingEventBuilder
import io.fastpix.data.domain.model.events.VariantChangedEventBuilder
import io.fastpix.data.domain.model.events.ViewBeginEventBuilder
import io.fastpix.data.domain.model.events.ViewCompletedEventBuilder
import io.fastpix.data.domain.repository.EventDispatcher
import io.fastpix.data.domain.state.SDKStateService
import io.fastpix.data.domain.state.SessionService
import io.fastpix.data.domain.tracking.PlayerViewCounter
import io.fastpix.data.domain.wallclock.ViewWatchCounter
import io.fastpix.data.sdkBuild.SDKBuildConfig
import io.fastpix.data.storage.EventJsonCodec
import io.fastpix.data.utils.Logger
import io.fastpix.data.utils.Utils
import io.fastpix.data.utils.ScalingTracker
import java.util.concurrent.atomic.AtomicReference

/**
 * FastPix Data SDK - Main entry point. Lifecycle is managed via [SdkLifecycleState].
 * Events are only dispatched when state is [SdkLifecycleState.INITIALIZED].
 */
val scalingTracker = ScalingTracker()

class FastPixDataSDK {

    companion object {
        private const val TAG = "FastPixDataSDK"
    }

    private val lifecycleState = AtomicReference(SdkLifecycleState.NOT_INITIALIZED)
    private var configuration: SDKConfiguration? = null
    private var context: Context? = null

    private var eventDispatcher: EventDispatcher? = null
    private var sdkStateService: SDKStateService? = null
    private var sessionCreatedAtMs: Long = 0L
    private var lastVisibleAtMs: Long = 0L
    private var totalVisibleDurationMs: Long = 0L

    private val adPauseHandler by lazy { Handler(Looper.getMainLooper()) }
    private var adPauseHoldPosted = false
    /** A content seeking was sent and its seeked has not been yet */
    @Volatile private var seekOpen = false
    /** The open seek was ended at an ad event, so the player's own seeked for it is not sent again */
    @Volatile private var seekClosedByAd = false
    /** A break ended before content's first playing (a preroll), so the content has yet to start */
    @Volatile private var breakEndedBeforeContent = false
    /** A buffering dropped as content startup, whose buffered is dropped with it */
    @Volatile private var startupStallOpen = false
    private val adPauseHoldExpired = Runnable {
        adPauseHoldPosted = false
        val config = configuration ?: return@Runnable
        val dispatcher = eventDispatcher ?: return@Runnable
        if (!currentState().isAcceptingEvents()) return@Runnable
        val playerInstanceId = sdkStateService?.sdkState?.value?.playerId
        emitAdRows(config, dispatcher, AdTracker.releaseHeldPause(), config.videoData?.videoId, playerInstanceId)
    }

    /** The deadline the watchdog check is posted for, or null when none is posted */
    private var watchdogPostedFor: Long? = null
    private val watchdogDue = Runnable {
        watchdogPostedFor = null
        val config = configuration ?: return@Runnable
        val dispatcher = eventDispatcher ?: return@Runnable
        if (!currentState().isAcceptingEvents()) return@Runnable
        val playerInstanceId = sdkStateService?.sdkState?.value?.playerId
        emitAdRows(config, dispatcher, AdTracker.checkWatchdog(), config.videoData?.videoId, playerInstanceId)
    }

    /**
     * Keeps one check posted for the open break's watchdog deadline. A failed or frozen player
     * sends no events, so without it the timeout would wait for the next unrelated event
     */
    private fun armWatchdog() {
        val deadline = AdTracker.watchdogDeadline()
        if (deadline == watchdogPostedFor) return
        cancelWatchdog()
        deadline ?: return
        watchdogPostedFor = deadline
        adPauseHandler.postDelayed(watchdogDue, (deadline - Utils.currentTimeStamp()).coerceAtLeast(0L) + 1)
    }

    private fun cancelWatchdog() {
        if (watchdogPostedFor == null) return
        adPauseHandler.removeCallbacks(watchdogDue)
        watchdogPostedFor = null
    }

    private fun currentState(): SdkLifecycleState = lifecycleState.get()

    /** True when the SDK accepts events (state is [SdkLifecycleState.INITIALIZED]). */
    fun isInitialized(): Boolean = currentState().isAcceptingEvents()

    /**
     * True when this SDK is tracking a view for [listener]. The SDK tracks one player at a time;
     * a player that is not the tracked one must not dispatch events or release the SDK.
     */
    fun isTracking(listener: PlayerListener): Boolean =
        currentState().isAcceptingEvents() && configuration?.playerListener === listener

    /**
     * Initialize the FastPix SDK. Validates configuration, initializes dependencies and pipeline.
     * Multiple calls are safely ignored when already [SdkLifecycleState.INITIALIZED]. A call for a
     * different player while one is tracked is rejected: only one player can be tracked at a time.
     */
    @Synchronized
    fun initialize(config: SDKConfiguration, context: Context) {
        Logger.configure(config.enableLogging)
        when (currentState()) {
            SdkLifecycleState.INITIALIZED -> {
                if (configuration?.playerListener !== config.playerListener) {
                    Logger.logWarning(
                        TAG,
                        "initialize() rejected: a view is already tracked for another player. " +
                                "Only one player can be tracked at a time; this player is not tracked"
                    )
                }
                return
            }
            SdkLifecycleState.INITIALIZING -> return
            SdkLifecycleState.RELEASING, SdkLifecycleState.RELEASED -> {
                Logger.logWarning(
                    TAG,
                    "initialize() ignored: state is ${currentState()}"
                )
                return
            }

            // The only state that goes on to initialize below
            SdkLifecycleState.NOT_INITIALIZED -> Unit
        }

        if (!lifecycleState.get().canTransitionTo(SdkLifecycleState.INITIALIZING)) return
        lifecycleState.set(SdkLifecycleState.INITIALIZING)

        this.context = context.applicationContext
        this.configuration = config

        if (config.workspaceId.isBlank()) {
            Logger.logWarning(TAG, "Invalid config: workspaceId is blank")
            lifecycleState.set(SdkLifecycleState.NOT_INITIALIZED)
            return
        }

        if (config.beaconUrl?.isNotEmpty() == true) {
            SDKBuildConfig.SDK_URL = "https://${config.workspaceId}.${config.beaconUrl}"
        } else {
            SDKBuildConfig.SDK_URL = "https://${config.workspaceId}.anlytix.io"
        }

        DependencyContainer.initialize(context)
        ViewWatchCounter.reset()
        PlayerStateTracker.reset()
        RenditionTracker.reset()
        PlaybackTracker.reset()
        PlayheadTracker.reset()
        PlayerViewCounter.reset()
        AdTracker.reset()
        initializeDependencies()

        ViewWatchCounter.start()
        sessionCreatedAtMs = System.currentTimeMillis()
        lastVisibleAtMs = sessionCreatedAtMs
        totalVisibleDurationMs = 0L
        lifecycleState.set(SdkLifecycleState.INITIALIZED)
        Logger.log(
            TAG,
            "TRACE_KEY: traceId=${SessionService.getTraceId() ?: "none"} sessionId=${SessionService.getSessionId() ?: "none"} videoId=${config.videoData?.videoId ?: "none"}"
        )
        Logger.log(
            TAG,
            "${Logger.SDK_INITIALIZED}: debugEnabled=${config.enableLogging}, videoId=${config.videoData?.videoId ?: "none"}"
        )
    }

    private fun initializeDependencies() {
        if (DependencyContainer.getViewerPref()?.getViewerId() == null) {
            DependencyContainer.getViewerPref()?.viewerId(java.util.UUID.randomUUID().toString())
        }
        DependencyContainer.getViewerPref()?.saveSdkUrl(SDKBuildConfig.SDK_URL)
        SessionService.initializeSession()
        eventDispatcher = DependencyContainer.getEventDispatcher()
        sdkStateService = DependencyContainer.getSDKStateService()
        configuration?.let { sdkStateService?.updateSDKConfiguration(it) }
        eventDispatcher?.let { dispatcher ->
            kotlinx.coroutines.runBlocking {
                dispatcher.onSdkInitialized()
            }
        }
    }

    private data class EventDispatchSpec(
        val eventName: String,
        val build: (SDKConfiguration, Int?) -> io.fastpix.data.domain.model.events.BaseEvent,
        val sideEffect: () -> Unit,
        /** What [build] does to view metrics, run instead of it when the event is applied but not sent */
        val record: (SDKConfiguration, Int?) -> Unit = { _, _ -> },
    )

    /** Ad events and the tracker event each one applies */
    private val AD_EVENT_TYPES: Map<PlayerEventType, AdTracker.AdEventType> = mapOf(
        PlayerEventType.adRequest to AdTracker.AdEventType.REQUEST,
        PlayerEventType.adResponse to AdTracker.AdEventType.RESPONSE,
        PlayerEventType.adBreakStart to AdTracker.AdEventType.BREAK_START,
        PlayerEventType.adPlay to AdTracker.AdEventType.PLAY,
        PlayerEventType.adPlaying to AdTracker.AdEventType.PLAYING,
        PlayerEventType.adImpression to AdTracker.AdEventType.IMPRESSION,
        PlayerEventType.adPause to AdTracker.AdEventType.PAUSE,
        PlayerEventType.adEnded to AdTracker.AdEventType.ENDED,
        PlayerEventType.adError to AdTracker.AdEventType.ERROR,
        PlayerEventType.adBreakEnd to AdTracker.AdEventType.BREAK_END,
        PlayerEventType.prerollScheduled to AdTracker.AdEventType.PREROLL_SCHEDULED,
        PlayerEventType.prerollRequested to AdTracker.AdEventType.PREROLL_REQUESTED,
        PlayerEventType.adFirstQuartile to AdTracker.AdEventType.FIRST_QUARTILE,
        PlayerEventType.adMidpoint to AdTracker.AdEventType.MIDPOINT,
        PlayerEventType.adThirdQuartile to AdTracker.AdEventType.THIRD_QUARTILE,
        PlayerEventType.adSkipped to AdTracker.AdEventType.SKIPPED,
        PlayerEventType.adCanceled to AdTracker.AdEventType.CANCELED,
        PlayerEventType.adClick to AdTracker.AdEventType.CLICK,
    )

    /** Seeks inside an ad break are the player repositioning itself around the ad, not the viewer */
    private val DROPPED_DURING_AD_BREAK = setOf(PlayerEventType.seeking, PlayerEventType.seeked)

    /** Inside a break these are the ad's own playback, reported by ad rows once those are sent */
    private val REPLACED_BY_AD_ROWS = setOf(PlayerEventType.play, PlayerEventType.playing, PlayerEventType.pause)

    private val eventDispatchTable: Map<PlayerEventType, EventDispatchSpec> by lazy {
        mapOf(
            PlayerEventType.play to EventDispatchSpec(
                "play",
                { c, _ -> PlayEventBuilder.build(c) },
                { ViewWatchCounter.start(); lastVisibleAtMs = System.currentTimeMillis() },
                { c, _ -> PlayEventBuilder.record(c) }
            ),
            PlayerEventType.playerReady to EventDispatchSpec(
                "playerReady",
                { c, _ -> PlayerReadyEventBuilder.build(c) },
                { ViewWatchCounter.start() }
            ),
            PlayerEventType.seeked to EventDispatchSpec(
                "seeked",
                { c, o -> SeekedEventBuilder.build(c, o) },
                {}
            ),
            PlayerEventType.variantChanged to EventDispatchSpec(
                "variantChanged",
                { c, _ -> VariantChangedEventBuilder.build(c) },
                {}
            ),
            PlayerEventType.playing to EventDispatchSpec(
                "playing",
                { c, _ -> PlayingEventBuilder.build(c) },
                { ViewWatchCounter.start() },
                { c, _ -> PlayingEventBuilder.record(c) }
            ),
            PlayerEventType.seeking to EventDispatchSpec(
                "seeking",
                { c, o -> SeekingEventBuilder.build(c, o) },
                {}
            ),
            PlayerEventType.pause to EventDispatchSpec(
                "pause",
                { c, o -> PauseEventBuilder.build(c, o) },
                ::onPauseSideEffect,
                { c, o -> PauseEventBuilder.record(c, o) }
            ),
            PlayerEventType.buffering to EventDispatchSpec(
                "buffering_start",
                { c, _ -> BufferingEventBuilder.build(c) },
                { ViewWatchCounter.start() }
            ),
            PlayerEventType.buffered to EventDispatchSpec(
                "buffering_end",
                { c, _ -> BufferedEventBuilder.build(c) },
                {}
            ),
            PlayerEventType.ended to EventDispatchSpec(
                "ended",
                { c, o -> EndedEventBuilder.build(c, o) },
                { ViewWatchCounter.pause() }
            ),
            PlayerEventType.viewCompleted to EventDispatchSpec(
                "viewCompleted",
                { c, _ -> ViewCompletedEventBuilder.build(c) },
                {}
            ),
            PlayerEventType.error to EventDispatchSpec(
                "error",
                { c, _ -> ErrorEventBuilder.build(c) },
                {}
            ),
            PlayerEventType.requestCanceled to EventDispatchSpec(
                "requestCanceled",
                { c, _ -> RequestCancelledEventBuilder.build(c) },
                {}
            ),
            PlayerEventType.requestFailed to EventDispatchSpec(
                "requestFailed",
                { c, _ -> RequestFailedEventBuilder.build(c) },
                {}
            ),
            PlayerEventType.requestCompleted to EventDispatchSpec(
                "requestCompleted",
                { c, _ -> RequestCompletedEventBuilder.build(c) },
                {}
            ),
            PlayerEventType.pulse to EventDispatchSpec(
                "pulse",
                { c, _ -> PulseEventBuilder.build(c) },
                {}
            ),
        )
    }

    private fun onPauseSideEffect() {
        ViewWatchCounter.pause()
        if (lastVisibleAtMs > 0L) {
            totalVisibleDurationMs += (System.currentTimeMillis() - lastVisibleAtMs).coerceAtLeast(0L)
        }
    }

    /**
     * Dispatch a player event. Events are only enqueued when state is [SdkLifecycleState.INITIALIZED].
     * Player adapters must use this only; they must not send to the network directly.
     */
    fun dispatchEvent(event: PlayerEventType, playheadTimeOverride: Int? = null) {
        if (!currentState().isAcceptingEvents()) {
            Logger.logWarning(TAG, "EVENT_SKIPPED: sdk not accepting events, event=$event")
            return
        }
        val config = configuration ?: run {
            Logger.logWarning(TAG, "EVENT_SKIPPED: missing configuration, event=$event")
            return
        }
        val dispatcher = eventDispatcher ?: run {
            Logger.logWarning(TAG, "EVENT_SKIPPED: missing dispatcher, event=$event")
            return
        }

        if (!SessionService.validateSession()) {
            handleSessionRecreation(event, playheadTimeOverride, config, dispatcher)
            return
        }

        val videoId = config.videoData?.videoId
        val playerInstanceId = sdkStateService?.sdkState?.value?.playerId

        if (event == PlayerEventType.viewBegin) {
            seekOpen = false
            seekClosedByAd = false
            breakEndedBeforeContent = false
            startupStallOpen = false
            handleViewBegin(config, dispatcher, videoId, playerInstanceId)
            return
        }

        AD_EVENT_TYPES[event]?.let { adEvent ->
            // A seek that lands in a break (Media3 plays a midroll the seek skipped) ends there: the
            // player reports seeked only once the ad plays, and seeks inside a break are dropped
            // Content stops where the break starts: close its playing stretch there, or the ad's
            // own playing would start a new one and the content played since the last pulse is lost
            if (adEvent == AdTracker.AdEventType.BREAK_START) {
                config.playerListener.playHeadTime()?.let { scalingTracker.calculateScalingForCurrentInterval(it.toLong()) }
            }
            // The seek ends at its first ad event, so the order is seeking, seeked, then the break's
            // adRequest and adResponse (when its ad list was not prefetched) and adBreakStart. An ad
            // event during a seek means the player has resolved where it lands
            if (seekOpen) {
                Logger.log(TAG, "SEEK_CLOSED: the seek reached ${adEvent.wireName}")
                dispatchEvent(PlayerEventType.seeked, playheadTimeOverride)
                seekClosedByAd = true
            }
            val wasInsideBreak = AdTracker.isInsideBreak()
            handleAdEvent(config, dispatcher, adEvent, videoId, playerInstanceId)
            if (adEvent == AdTracker.AdEventType.BREAK_END && !PlaybackTracker.hasStarted()) {
                breakEndedBeforeContent = true
            }
            if (adEvent == AdTracker.AdEventType.BREAK_END && wasInsideBreak && !AdTracker.isInsideBreak()) {
                reportPausedAfterBreak(config, dispatcher, videoId, playerInstanceId)
            }
            return
        }
        adStallType(event)?.let { stall ->
            // A stall during the ad is the ad's: adBuffering and adBuffered, not content buffering
            if (event == PlayerEventType.buffering) ViewWatchCounter.start()
            eventDispatchTable[event]?.let { RenditionTracker.onContentEvent(it.eventName) }
            handleAdEvent(config, dispatcher, stall, videoId, playerInstanceId)
            return
        }
        if (isContentStartupStall(event)) {
            Logger.log(TAG, "EVENT_SKIPPED: $event before content started after an ad break")
            return
        }
        // The player's own seeked for a seek already ended at an ad event
        if (event == PlayerEventType.seeked && seekClosedByAd) {
            seekClosedByAd = false
            Logger.log(TAG, "EVENT_SKIPPED: seeked for a seek already ended at an ad event")
            return
        }
        if (event in DROPPED_DURING_AD_BREAK && AdTracker.isBreakActive()) {
            Logger.log(TAG, "EVENT_SKIPPED: $event inside an ad break")
            return
        }

        // A fatal error ends the open seek, and the player never reports its seeked. Sent here, every
        // seeking has a seeked, which also carries the view's seek count and time
        if (event == PlayerEventType.error && seekOpen && config.playerListener.getPlayerError().stopsPlayback()) {
            Logger.log(TAG, "SEEK_CLOSED: a fatal error ended the seek")
            dispatchEvent(PlayerEventType.seeked)
        }

        val spec = eventDispatchTable[event] ?: return
        val replacedByAdRow = event in REPLACED_BY_AD_ROWS && AdTracker.isInsideBreak()
        spec.sideEffect()
        val adPosition = if (event == PlayerEventType.pulse) config.playerListener.adPlayheadTime() else null
        val adRows = AdTracker.onContentEvent(spec.eventName, adPosition)
        RenditionTracker.onContentEvent(spec.eventName)
        emitAdRows(config, dispatcher, adRows, videoId, playerInstanceId)
        if (replacedByAdRow) {
            // Not sent, but view metrics still move exactly as when it is
            spec.record(config, playheadTimeOverride)
            return
        }
        emitEvent(
            dispatcher,
            spec.build(config, playheadTimeOverride),
            spec.eventName,
            videoId,
            playerInstanceId
        )
        when (event) {
            PlayerEventType.seeking -> {
                seekOpen = true
                seekClosedByAd = false
            }
            PlayerEventType.seeked -> seekOpen = false
            // The seek was closed before the error; no seeked follows it
            PlayerEventType.error -> if (config.playerListener.getPlayerError().stopsPlayback()) {
                seekOpen = false
                seekClosedByAd = false
            }
            else -> Unit
        }
    }

    /**
     * A break that ends with the viewer paused (an ad skipped while paused) leaves content paused,
     * and the player reports no new pause: content's pause is sent here, so the time until play
     * counts as content paused, not as the ad's pause
     */
    private fun reportPausedAfterBreak(
        config: SDKConfiguration,
        dispatcher: EventDispatcher,
        videoId: String?,
        playerInstanceId: String?
    ) {
        if (!AdTracker.isViewerPaused()) return
        PlaybackTracker.onBreakEndedPaused()
        Logger.log(TAG, "CONTENT_PAUSED: the break ended with playback paused")
        emitEvent(dispatcher, PauseEventBuilder.build(config), "pause", videoId, playerInstanceId)
    }

    /**
     * The stall between a preroll's end and content's first frame is content starting up, not a
     * rebuffer: content without ads starts with play then playing and no buffering, and so does
     * content after a preroll. Once content has played, a stall after a break is a content rebuffer
     */
    private fun isContentStartupStall(event: PlayerEventType): Boolean = when (event) {
        PlayerEventType.buffering -> {
            val startup = breakEndedBeforeContent && !PlaybackTracker.hasStarted() && !AdTracker.isInsideBreak()
            if (startup) startupStallOpen = true
            startup
        }
        PlayerEventType.buffered -> startupStallOpen.also { startupStallOpen = false }
        else -> false
    }

    /** The ad event a content buffering or buffered stands for, when the stall is the ad's */
    private fun adStallType(event: PlayerEventType): AdTracker.AdEventType? = when {
        event == PlayerEventType.buffering && AdTracker.isInsideBreak() -> AdTracker.AdEventType.BUFFERING
        event == PlayerEventType.buffered && AdTracker.isAdStallOpen() -> AdTracker.AdEventType.BUFFERED
        else -> null
    }

    /** Applies an ad event to the ad state and sends the ad events it produced */
    private fun handleAdEvent(
        config: SDKConfiguration,
        dispatcher: EventDispatcher,
        type: AdTracker.AdEventType,
        videoId: String?,
        playerInstanceId: String?
    ) {
        val listener = config.playerListener
        RenditionTracker.onAdBoundary()
        val rows = AdTracker.onAdEvent(
            type = type,
            ad = listener.currentAd(),
            contentStarted = PlaybackTracker.hasStarted(),
            contentDurationMs = listener.sourceDuration()?.toLong()?.takeIf { it > 0 },
        )
        Logger.log(TAG, "AD_EVENT_TRACKED: ${type.wireName}")
        emitAdRows(config, dispatcher, rows, videoId, playerInstanceId)
    }

    private fun emitAdRows(
        config: SDKConfiguration,
        dispatcher: EventDispatcher,
        rows: List<AdTracker.AdRow>,
        videoId: String?,
        playerInstanceId: String?
    ) {
        rows.forEach { row ->
            val event = AdEventBuilder.build(config, row.type)
            row.occurredAt?.let { event.viewerTimeStamp = it }
            breakPlayhead(row)?.let { event.playheadTime = it }
            emitEvent(dispatcher, event, row.type.wireName, videoId, playerInstanceId, row)
        }
        if (!adPauseHoldPosted && AdTracker.hasHeldPause()) {
            adPauseHoldPosted = true
            adPauseHandler.postDelayed(adPauseHoldExpired, AdTracker.AD_PAUSE_HOLD_MS)
        }
        // A break that ended (failed, or timed out) on a stalled player leaves the viewer waiting:
        // that is content buffering now, or the time would count as playing
        if (AdTracker.takeStallOutlivedBreak()) dispatchEvent(PlayerEventType.buffering)
        // Every ad and content event passes here, so the deadline is re-armed whenever it moves
        armWatchdog()
    }

    /**
     * Ad events of a break carry the content position the break sits at: content is frozen there
     * while the ads play, but the player reports the position it resumes from (or, for a postroll,
     * runs past) by the time the break's last events are sent. An error raised while its break is
     * open is one of them. Requests and responses, and errors outside a break, keep the live position
     * (the open break's cue, while one is open: see BaseEventFactory)
     */
    private fun breakPlayhead(row: AdTracker.AdRow): Int? {
        val inBreak = row.type in IN_BREAK_ROWS ||
            (row.type == AdTracker.AdEventType.ERROR && row.fields[AdTracker.IS_AD_PLAYING]?.booleanOrNull == true)
        if (!inBreak) return null
        return row.fields[AdTracker.TIME_OFFSET]?.content?.toDoubleOrNull()?.toInt()
    }

    private val IN_BREAK_ROWS = setOf(
        AdTracker.AdEventType.BREAK_START, AdTracker.AdEventType.PLAY, AdTracker.AdEventType.PLAYING,
        AdTracker.AdEventType.IMPRESSION, AdTracker.AdEventType.PAUSE, AdTracker.AdEventType.ENDED,
        AdTracker.AdEventType.BREAK_END, AdTracker.AdEventType.FIRST_QUARTILE, AdTracker.AdEventType.MIDPOINT,
        AdTracker.AdEventType.THIRD_QUARTILE, AdTracker.AdEventType.SKIPPED, AdTracker.AdEventType.CANCELED,
        AdTracker.AdEventType.CLICK, AdTracker.AdEventType.BUFFERING, AdTracker.AdEventType.BUFFERED,
    )

    private fun handleViewBegin(
        config: SDKConfiguration,
        dispatcher: EventDispatcher,
        videoId: String?,
        playerInstanceId: String?
    ) {
        val alreadySent = sdkStateService?.sdkState?.value?.isViewBeginCalled == true
        if (alreadySent) {
            Logger.logWarning(
                TAG,
                "VIEW_BEGIN_SKIPPED: viewBegin already dispatched for viewId=${sdkStateService?.sdkState?.value?.viewId}"
            )
            return
        }
        ViewWatchCounter.start()
        lastVisibleAtMs = System.currentTimeMillis()
        sdkStateService?.viewBeginCalled()
        Logger.log(TAG, "VIEW_BEGIN_TRIGGERED: video became visible")
        PlayerViewCounter.onViewBegin()
        emitEvent(
            dispatcher,
            ViewBeginEventBuilder.build(config),
            "viewBegin",
            videoId,
            playerInstanceId
        )
    }

    private fun handleSessionRecreation(
        event: PlayerEventType,
        playheadTimeOverride: Int?,
        config: SDKConfiguration,
        dispatcher: EventDispatcher
    ) {
        Logger.logWarning(
            TAG,
            "SESSION_RECREATED: event=$event triggered without valid session; creating new view"
        )
        SessionService.initializeSession()
        sdkStateService?.clearSdkState()
        PlayerStateTracker.reset()
        RenditionTracker.reset()
        PlaybackTracker.reset()
        PlayheadTracker.reset()
        AdTracker.reset()
        configuration?.let { sdkStateService?.updateSDKConfiguration(it) }
        ViewWatchCounter.reset()
        ViewWatchCounter.start()
        sessionCreatedAtMs = System.currentTimeMillis()
        lastVisibleAtMs = sessionCreatedAtMs
        totalVisibleDurationMs = 0L

        val newVideoId = config.videoData?.videoId
        val newPlayerInstanceId = sdkStateService?.sdkState?.value?.playerId

        sdkStateService?.viewBeginCalled()
        // The same player starts its next view
        PlayerViewCounter.onViewBegin()
        emitEvent(
            dispatcher,
            PlayerReadyEventBuilder.build(config),
            "playerReady",
            newVideoId,
            newPlayerInstanceId
        )
        emitEvent(
            dispatcher,
            ViewBeginEventBuilder.build(config),
            "viewBegin",
            newVideoId,
            newPlayerInstanceId
        )

        Logger.log(
            TAG,
            "SESSION_RECREATED: new viewId=${sdkStateService?.sdkState?.value?.viewId}, re-dispatching original event=$event"
        )
        dispatchEvent(event, playheadTimeOverride)
    }

    /**
     * Release the SDK: enqueue viewCompleted, flush pipeline (no event loss), then clean up.
     */
    fun release(playheadTimeOverride: Int? = null) {
        if (currentState().isReleased()) return
        if (!currentState().canTransitionTo(SdkLifecycleState.RELEASING)) {
            Logger.logWarning(TAG, "release() ignored: state is ${currentState()}")
            return
        }

        val config = configuration
        val releaseDuration = if (lastVisibleAtMs > 0L) {
            totalVisibleDurationMs + (System.currentTimeMillis() - lastVisibleAtMs).coerceAtLeast(0L)
        } else {
            totalVisibleDurationMs
        }
        Logger.log(
            TAG,
            "SESSION_ENDED: reason=release visibleDurationMs=$releaseDuration totalSessionMs=${System.currentTimeMillis() - sessionCreatedAtMs}"
        )

        config?.let {
            if (adPauseHoldPosted) {
                adPauseHandler.removeCallbacks(adPauseHoldExpired)
                adPauseHoldPosted = false
            }
            // A break the watchdog closes now still gets its adBreakEnd before viewCompleted
            eventDispatcher?.let { dispatcher ->
                val playerInstanceId = sdkStateService?.sdkState?.value?.playerId
                emitAdRows(it, dispatcher, AdTracker.onContentEvent("viewCompleted"), it.videoData?.videoId, playerInstanceId)
            }
            cancelWatchdog() // the view is ending; nothing is left for it to close
            val viewCompletedEvent = ViewCompletedEventBuilder.build(it, playheadTimeOverride)
            viewCompletedEvent.trackedFields = TrackedFields.prepare(it, "viewCompleted", viewCompletedEvent.playheadTime).fields
            val payload = EventJsonCodec.serialize(viewCompletedEvent)
            Logger.log(
                TAG,
                "EVENT_EMIT_BEFORE: event=viewCompleted payload=${payload ?: "serialization_failed"}"
            )
            eventDispatcher?.enqueue(viewCompletedEvent)
        }

        lifecycleState.set(SdkLifecycleState.RELEASING)
        Logger.log(TAG, "${Logger.SDK_RELEASE_STARTED}")

        eventDispatcher?.flushAndShutdown()
        PlayerStateTracker.reset()
        RenditionTracker.reset()
        PlaybackTracker.reset()
        PlayheadTracker.reset()
        AdTracker.reset()
        DependencyContainer.prepareForRelease()
        eventDispatcher?.cleanThroughWorkManager(null)
        eventDispatcher = null
        sdkStateService = null
        configuration = null
        context = null

        lifecycleState.set(SdkLifecycleState.RELEASED)
        Logger.log(TAG, "${Logger.SDK_RELEASE_COMPLETED}")
    }

    private fun emitEvent(
        dispatcher: EventDispatcher,
        eventData: io.fastpix.data.domain.model.events.BaseEvent,
        eventName: String,
        videoId: String?,
        playerInstanceId: String?,
        adRow: AdTracker.AdRow? = null
    ) {
        Logger.log("EVENT_NAME_KEY", eventName)
        val prepared = configuration?.let { config -> TrackedFields.prepare(config, eventName, eventData.playheadTime, adRow) }
        eventData.trackedFields = prepared?.fields
        val payload = EventJsonCodec.serialize(eventData)
        Logger.log(
            TAG,
            "EVENT_EMIT_BEFORE: event=$eventName payload=${payload ?: "serialization_failed"}",
            videoId = videoId,
            playerInstanceId = playerInstanceId
        )
        // The change baseline moves only once the event is written to Room, so an event lost before
        // that leaves its changes to ride the next one
        val enqueued = dispatcher.dispatchEvent(eventData) { prepared?.commit() }
        if (enqueued) {
            // Counted on acceptance: an event lost after this point still counts, so the backend sees the gap
            PlaybackTracker.onEventAccepted()
            Logger.log(
                TAG,
                "EVENT_EMIT_AFTER: event=$eventName enqueue=success",
                videoId = videoId,
                playerInstanceId = playerInstanceId
            )
        } else {
            Logger.logWarning(
                TAG,
                "EVENT_EMIT_FAILED: event=$eventName enqueue=false",
                videoId = videoId,
                playerInstanceId = playerInstanceId
            )
        }
    }
}
