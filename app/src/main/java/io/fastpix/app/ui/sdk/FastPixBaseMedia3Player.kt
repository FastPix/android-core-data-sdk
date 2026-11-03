package io.fastpix.data.exo

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.util.Log
import android.view.View
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.AdPlaybackState
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.hls.HlsInterstitialsAdsLoader
import androidx.media3.exoplayer.hls.HlsManifest
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.ui.PlayerView
import io.fastpix.app.ui.sdk.FastPixMedia3LibraryInfo
import io.fastpix.app.ui.sdk.validTransitions
import io.fastpix.data.FastPixAnalytics
import io.fastpix.data.FastPixDataSDK
import io.fastpix.data.domain.SDKConfiguration
import io.fastpix.data.domain.enums.PlayerEventType
import io.fastpix.data.domain.listeners.PlayerListener
import com.google.ads.interactivemedia.v3.api.Ad
import com.google.ads.interactivemedia.v3.api.AdErrorEvent
import io.fastpix.data.domain.model.AdDataDetails
import io.fastpix.data.domain.model.AdModel
import io.fastpix.data.domain.model.ApplicationDataDetails
import io.fastpix.data.domain.model.BandwidthModel
import io.fastpix.data.domain.model.ErrorSeverity
import io.fastpix.data.domain.model.ViewerDataDetails
import com.google.ads.interactivemedia.v3.api.AdEvent as ImaAdEvent
import io.fastpix.data.domain.model.CustomDataDetails
import io.fastpix.data.domain.model.ErrorModel
import io.fastpix.data.domain.model.PlayerDataDetails
import io.fastpix.data.domain.model.VideoDataDetails
import io.fastpix.data.utils.CmcdPayload
import io.fastpix.data.utils.RenditionName
import io.fastpix.data.utils.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.ceil

/**
 * FastPix ExoPlayer wrapper that automatically integrates with FastPixDataSDK
 * This wrapper provides a seamless integration between ExoPlayer and FastPix analytics
 */
@UnstableApi
class  FastPixBaseMedia3Player(
    val context: Context,
    val playerView: View,
    private val exoPlayer: ExoPlayer,
    private val workSpaceId: String,
    private val beaconUrl: String? = null,
    private val enableLogging: Boolean = false,
    private val playerDataDetails: PlayerDataDetails? = null,
    private val videoDataDetails: VideoDataDetails? = null,
    private val customDataDetails: CustomDataDetails? = null,
    private val applicationDataDetails: ApplicationDataDetails? = null,
    private val viewerDataDetails: ViewerDataDetails? = null,
    /** The view's ad details from the app's ad server or VAST, sent on viewBegin and viewCompleted */
    private val adDataDetails: AdDataDetails? = null,
    /**
     * Classifies a player error for the app: true for a business rule (geo-block, entitlement),
     * false for a technical fault, null when the app can't tell. Null classifier = unclassified
     */
    private val errorClassifier: ((PlaybackException) -> Boolean?)? = null,
    /**
     * Whether the app's player controls are enabled. Needed when the app draws its own controls
     * (PlayerView use_controller = false); without it a custom UI reports nothing rather than false
     */
    private val controlsEnabled: (() -> Boolean?)? = null,
    /** Whether the app starts playback on its own (playWhenReady at load); null when unknown */
    private val autoPlay: Boolean? = null,
) : PlayerListener {

    private val TAG = "FastPixBaseMedia3Player"
    private val playerInstanceId: String = UUID.randomUUID().toString()
    private val videoIdForLogs: String? get() = videoDataDetails?.videoId
    private var fastPixDataSDK: FastPixDataSDK? = null

    // State machine for valid event transitions
    private var currentEventState: PlayerEvent? = null
    private val isPulseScheduled = AtomicBoolean(false)
    private val dispatcherScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var pulseJob: Job? = null

    // Queue for variant change events that need to be deferred until play event
    private val pendingVariantChangeEvents = mutableListOf<Boolean>()

    // Chunk downloading monitoring
    private val bandwidthDispatcher = BandwidthMetricDispatcher()
    private var renditionList: List<ChunkRendition>? = null
    private var detectMimeType: Boolean = true
    private var currentTimelineWindow: Timeline.Window = Timeline.Window()

    private var frameRate: Int? = null
    private var declaredFrameRate: Double? = null
    /** The content's own formats, kept so rendition fields never describe an ad playing at the time */
    private var contentVideoFormat: Format? = null
    private var contentAudioFormat: Format? = null
    /** Content's rendition arrived during an ad; its variantChanged waits for content to resume */
    private var variantChangeAfterAd = false

    /** Bitrate of the last audio-only segment, for audio tracks that declare none */
    private var measuredAudioBitrate: Int? = null
    private var codec: String? = null
    private var bitRate: String? = null
    private var mimeType: String? = null
    private var videoSourceWidth: Int? = null
    private val PULSE_INTERVAL = 10_000L // 1 second
    private var videoSourceHeight: Int? = null
    private var errorCode: String? = null
    private var errorMessage: String? = null
    private var errorContext: String? = null
    private var errorIsBusinessException: Boolean? = null
    private var playerCodec: String? = null
    private var isBuffering = false
    private var videoSourceUrl: String? = null
    private var isReleased = false
    private var isSeeking = false
    private var isEnded = false
    private var isVideoPlaying = false

    // Ad tracking. Breaks and ads are read from the player's ad playback state, so IMA and HLS
    // interstitials are measured the same way; IMA adds its VAST metadata on top
    private var currentImaAd: Ad? = null
    private var adTagUrl: String? = null
    /** Ad group and index being played, or null during content */
    private var currentAdSlot: Pair<Int, Int>? = null
    private var lastDiscontinuityReason: Int? = null
    private var prerollScheduledSignalled = false
    /** HLS interstitial ID to the asset list or asset it requests */
    private val interstitialUris = mutableMapOf<String, String>()

    /** Each interstitial's X-AD-SYSTEM, when the SSAI vendor writes one on its DATERANGE, by id */
    private val interstitialAdSystems = mutableMapOf<String, String>()
    /** The ad of the ad event being dispatched; read by currentAd() for the duration of that dispatch */
    private var dispatchingAd: AdModel? = null

    /** CMCD of the request whose event is being dispatched; set only for the duration of that dispatch */
    private var currentCmcdPayload: String? = null

    init {
        initializeFastPixSDK()
    }

    private fun initializeFastPixSDK() {
        Logger.log(
            TAG,
            "SESSION_CREATED: videoId=${videoIdForLogs ?: "none"} playerInstanceId=$playerInstanceId"
        )
        setUpListener()
        val sdkConfiguration = SDKConfiguration(
            workspaceId = workSpaceId,
            beaconUrl = beaconUrl,
            playerData = playerDataDetails ?: PlayerDataDetails(
                "Exoplayer",
                "2.19.1"
            ),
            videoData = videoDataDetails,
            playerListener = this,
            enableLogging = enableLogging,
            customData = customDataDetails,
            applicationData = applicationDataDetails,
            viewerData = viewerDataDetails,
            adData = adDataDetails,
        )
        FastPixAnalytics.initialize(sdkConfiguration, context)
        // The SDK tracks one player at a time: if another player is already tracked, this one stays
        // untracked, sends nothing, and never releases the other player's view
        fastPixDataSDK = FastPixAnalytics.getSDK()?.takeIf { it.isTracking(this) }
        if (fastPixDataSDK == null) {
            Logger.logWarning(TAG, "Another player is already tracked; this player is not tracked")
            return
        }
        dispatchViewBegin()
        dispatchPlayerReadyEvent()
        // With autoplay off, play waits for the viewer to press play (onIsPlayingChanged)
        if (exoPlayer.playWhenReady) dispatchPlayEvent()
    }

    private fun dispatchViewBegin() {
        if (isReleased || fastPixDataSDK?.isInitialized() == false) return
        Logger.log(TAG, "PLAYER_EVENT: viewBegin")
        if (enableLogging) {
            Log.d(TAG, "Dispatching ViewBegin event")
        }
        schedulePulseEvents()
        fastPixDataSDK?.dispatchEvent(PlayerEventType.viewBegin)
    }

    private fun dispatchPlayerReadyEvent() {
        if (isReleased || fastPixDataSDK?.isInitialized() == false) return
        Logger.log(TAG, "PLAYER_EVENT: playerReady")
        if (enableLogging) {
            Log.d(TAG, "Dispatching Play Ready event")
        }
        fastPixDataSDK?.dispatchEvent(PlayerEventType.playerReady)
    }

    /**
     * Validates if the transition from current state to new state is valid
     */
    private fun isValidTransition(newEvent: PlayerEvent): Boolean {
        val allowedTransitions = validTransitions[currentEventState] ?: emptySet()
        return newEvent in allowedTransitions
    }

    /**
     * Safely transitions to a new event state if valid
     */
    private fun transitionToEvent(newEvent: PlayerEvent): Boolean {
        if (isValidTransition(newEvent)) {
            if (newEvent != PlayerEvent.VARIANT_CHANGED) {
                currentEventState = newEvent
            }
            return true
        } else {
            return false
        }
    }

    private fun setUpListener() {
        exoPlayer.addAnalyticsListener(object : AnalyticsListener {
            override fun onVideoDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long
            ) {
                playerCodec = decoderName
            }

            override fun onVideoInputFormatChanged(
                eventTime: AnalyticsListener.EventTime,
                format: Format,
                decoderReuseEvaluation: DecoderReuseEvaluation?
            ) {
                // Ad media formats are not content renditions. Decided by the period the format
                // belongs to, not the player's position: the next period's format is read ahead,
                // so content's first format arrives while the player is still in the preroll
                if (eventTime.mediaPeriodId?.isAd == true) return
                contentVideoFormat = format
                val previousBitrate = bitRate?.toIntOrNull()
                val newBitrate = format.bitrate.takeIf { it > 0 }
                if (newBitrate != null) bitRate = newBitrate.toString()
                codec = format.codecs ?: codec
                frameRate = format.frameRate.takeIf { it > 0 }?.toInt()
                declaredFrameRate = format.frameRate.takeIf { it > 0 }?.toDouble()
                videoSourceWidth = format.width
                videoSourceHeight = format.height
                // The first rendition and every switch after it, as Web does, so the rendition fields
                // (name, audio codec and bitrate, dynamic range) are sent even when playback never
                // switches. The SDK reports no shift for the first one: there is nothing to shift from
                if (newBitrate != null && newBitrate != previousBitrate) {
                    // Read ahead while an ad still plays: sent once content is on screen, so its
                    // audio fields describe the content too
                    if (exoPlayer.isPlayingAd) variantChangeAfterAd = true else dispatchVariantChangeEvent()
                }
            }

            override fun onAudioInputFormatChanged(
                eventTime: AnalyticsListener.EventTime,
                format: Format,
                decoderReuseEvaluation: DecoderReuseEvaluation?
            ) {
                if (eventTime.mediaPeriodId?.isAd != true) contentAudioFormat = format
            }

            // Chunk downloading monitoring methods
            override fun onLoadStarted(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: LoadEventInfo,
                mediaLoadData: MediaLoadData
            ) {
                if (loadEventInfo.uri != null) {
                    var segmentMimeType = "unknown"
                    var segmentWidth = 0
                    var segmentHeight = 0
                    if (mediaLoadData.trackFormat != null) {
                        val format = mediaLoadData.trackFormat
                        if (format!!.sampleMimeType != null) {
                            segmentMimeType = format.sampleMimeType!!
                        }
                        segmentWidth = format.width
                        segmentHeight = format.height
                    }
                    try {
                        if (videoSourceUrl != null) {
                            videoSourceUrl = loadEventInfo.uri.toString()
                        }
                        val fullUri = loadEventInfo.uri.toString()
                        val hostWithScheme = "https://${loadEventInfo.uri.host}"
                        val encodedPath = fullUri.removePrefix(hostWithScheme)
                        bandwidthDispatcher.onLoadStarted(
                            loadEventInfo.loadTaskId,
                            mediaLoadData.mediaStartTimeMs,
                            mediaLoadData.mediaEndTimeMs,
                            encodedPath,
                            mediaLoadData.dataType,
                            loadEventInfo.uri.host,
                            segmentMimeType,
                            segmentWidth,
                            segmentHeight
                        )
                    } catch (e: Exception) {
                        Log.e(TAG, "Error handling load started: ${e.message}")
                    }
                }
            }

            override fun onLoadCompleted(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: LoadEventInfo,
                mediaLoadData: MediaLoadData
            ) {
                // Ad segments are loaded ahead of the break too; only content segments count
                if (eventTime.mediaPeriodId?.isAd != true) {
                    measureAudioBitrate(loadEventInfo, mediaLoadData)
                    captureCdnEdgePop(loadEventInfo, mediaLoadData)
                }
                try {
                    var segmentMimeType = "unknown"
                    if (mediaLoadData.trackFormat != null) {
                        val format = mediaLoadData.trackFormat
                        if (format!!.sampleMimeType != null) {
                            segmentMimeType = format.sampleMimeType!!
                        }
                    }
                    val fullUri = loadEventInfo.uri.toString()
                    val hostWithScheme = "https://${loadEventInfo.uri.host}"
                    val encodedPath = fullUri.removePrefix(hostWithScheme)
                    currentCmcdPayload = cmcdPayload(loadEventInfo)
                    bandwidthDispatcher.onLoadCompleted(
                        loadEventInfo.loadTaskId,
                        encodedPath,
                        loadEventInfo.bytesLoaded,
                        mediaLoadData.trackFormat,
                        loadEventInfo.responseHeaders,
                        mediaLoadData.dataType,
                        loadEventInfo.uri.host,
                        segmentMimeType
                    )
                } catch (e: Exception) {
                    Log.e(TAG, "Error handling load completed: ${e.message}")
                } finally {
                    currentCmcdPayload = null
                }
            }

            override fun onLoadCanceled(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: LoadEventInfo,
                mediaLoadData: MediaLoadData
            ) {
                if (loadEventInfo.uri != null) {
                    try {
                        val fullUri = loadEventInfo.uri.toString()
                        val host = loadEventInfo.uri.host
                        val hostWithScheme = "https://${host}"
                        val encodedPath = fullUri.removePrefix(hostWithScheme)
                        currentCmcdPayload = cmcdPayload(loadEventInfo)
                        bandwidthDispatcher.onLoadCanceled(
                            loadEventInfo.loadTaskId,
                            encodedPath,
                            host,
                            loadEventInfo.responseHeaders
                        )
                    } catch (e: Exception) {
                        Log.e(TAG, "Error handling load canceled: ${e.message}")
                    } finally {
                        currentCmcdPayload = null
                    }
                }
            }

            override fun onLoadError(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: LoadEventInfo,
                mediaLoadData: MediaLoadData,
                error: IOException,
                wasCanceled: Boolean
            ) {
                try {
                    val fullUri = loadEventInfo.uri.toString()
                    val hostWithScheme = "https://${loadEventInfo.uri.host}"
                    val encodedPath = fullUri.removePrefix(hostWithScheme)
                    currentCmcdPayload = cmcdPayload(loadEventInfo)
                    bandwidthDispatcher.onLoadError(
                        loadEventInfo.loadTaskId,
                        encodedPath,
                        error
                    )
                } catch (e: Exception) {
                    Log.e(TAG, "Error handling load error: ${e.message}")
                } finally {
                    currentCmcdPayload = null
                }
            }
        })

        exoPlayer.addListener(object : Player.Listener {

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                measuredAudioBitrate = null
                contentVideoFormat = null
                contentAudioFormat = null
                variantChangeAfterAd = false
                if (videoSourceUrl != null) {
                    mediaItem?.localConfiguration?.uri?.let {
                        videoSourceUrl = it.toString()
                    }
                }
            }

            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                signalPrerollScheduled()
                syncAdState()
                if (videoSourceUrl != null) {
                    exoPlayer.currentMediaItem?.localConfiguration?.uri?.let {
                        videoSourceUrl = it.toString()
                    }
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                super.onVideoSizeChanged(videoSize)
                if (videoSize.height > 0 && videoSize.width > 0) {
                    videoSourceWidth = videoSize.width
                    videoSourceHeight = videoSize.height
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                super.onPlaybackStateChanged(playbackState)
                syncAdState()

                when (playbackState) {
                    Player.STATE_READY -> {
                        isVideoPlaying = true
                        videoSourceHeight = exoPlayer.videoSize.height
                        videoSourceWidth = exoPlayer.videoSize.width
                        if (isBuffering) {
                            isBuffering = false
                            dispatchBufferedEvent()
                            dispatchPlayingEvent()
                        }
                        if (isSeeking) {
                            isSeeking = false
                            dispatchSeekedEvent()
                        }
                    }

                    Player.STATE_BUFFERING -> {
                        if (!isSeeking && !isBuffering) {
                            isBuffering = true
                            dispatchBufferingEvent()
                        }
                    }

                    Player.STATE_IDLE -> {
                        dispatchPauseEvent()
                    }

                    Player.STATE_ENDED -> {
                        isEnded = true
                        dispatchPauseEvent(exoPlayer.duration.toInt())
                        dispatchEndedEvent(exoPlayer.duration.toInt())
                    }
                }

            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                super.onPlayWhenReadyChanged(playWhenReady, reason)
                syncAdState()
                if (!playWhenReady) {
                    dispatchPauseEvent()
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                super.onPositionDiscontinuity(oldPosition, newPosition, reason)
                lastDiscontinuityReason = reason
                syncAdState()
                if (!isSeeking && reason == Player.DISCONTINUITY_REASON_SEEK) {
                    isSeeking = true
                    val currentSeekPosition = oldPosition.positionMs.toInt()
                    // A seek is not a pause: dispatch seeking only, so paused time stays accurate
                    dispatchSeekingEvent(currentSeekPosition)
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                // Play, pause and buffering inside an ad break are sent as usual; the SDK marks
                // them as ad time, and a playing inside the break is the ad's impression
                syncAdState()
                if (isPlaying) {
                    isVideoPlaying = true
                    if (currentEventState != PlayerEvent.SEEKED) {
                        dispatchPlayEvent()
                    }
                    if (isSeeking) {
                        isSeeking = true
                        dispatchSeekedEvent()
                    }
                    if (isBuffering) {
                        isBuffering = false
                        dispatchBufferedEvent()
                    }
                    dispatchPlayingEvent()
                } else {
                    isVideoPlaying = false
                    dispatchPauseEvent()
                }
            }

            override fun onRenderedFirstFrame() {
                // The ad reached the screen, for ads that start without a playing event of their own.
                // Between two ads of a pod the next ad's first frame is reported before the other
                // callbacks, so the ad position is brought up to date first: adPlay before the impression
                syncAdState()
                if (exoPlayer.isPlayingAd) dispatchAdEvent(PlayerEventType.adImpression, currentAdSlot?.let(::adModel))
            }

            override fun onEvents(player: Player, events: Player.Events) {
                syncAdState()
            }

            override fun onTracksChanged(tracks: Tracks) {
                super.onTracksChanged(tracks)
                try {
                    val trackGroups =
                        TrackGroupArray(*tracks.groups.map { it.mediaTrackGroup }.toTypedArray())
                    if (trackGroups.length > 0) {
                        mimeType = trackGroups.get(0).getFormat(0).containerMimeType
                    }
                    bandwidthDispatcher.onTracksChanged(trackGroups)
                } catch (ex: Exception) {
                    mimeType = null
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                super.onPlayerError(error)

                // Detect Error event: can happen from any state
                if (currentEventState != PlayerEvent.ERROR) {
                    dispatchErrorEvent(error)
                }
            }
        })
    }

    private fun dispatchPlayEvent() {
        if (isReleased || fastPixDataSDK?.isInitialized() == false) return
        if (transitionToEvent(PlayerEvent.PLAY)) {
            Logger.log(TAG, "PLAYER_EVENT: play")
            if (enableLogging) {
                Log.d(TAG, "Dispatching Play event")
            }
            schedulePulseEvents()
            fastPixDataSDK?.dispatchEvent(PlayerEventType.play)
            // Process any queued variant change events after play event
            processQueuedVariantChangeEvents()
        }
    }

    private fun dispatchPlayingEvent() {
        if (isReleased || fastPixDataSDK?.isInitialized() == false) return
        if (transitionToEvent(PlayerEvent.PLAYING)) {
            Logger.log(TAG, "PLAYER_EVENT: playing")
            if (enableLogging) {
                Log.d(TAG, "Dispatching Playing event")
            }
            schedulePulseEvents()
            fastPixDataSDK?.dispatchEvent(PlayerEventType.playing)
        }
    }

    private fun dispatchPauseEvent(currentPosition: Int? = null) {
        if (isReleased || fastPixDataSDK?.isInitialized() == false) return
        if (transitionToEvent(PlayerEvent.PAUSE)) {
            Logger.log(TAG, "PLAYER_EVENT: pause position=${currentPosition ?: "none"}")
            if (enableLogging) {
                Log.d(TAG, "Dispatching Pause event")
            }
            // Note: There's no Pause event type in PlayerEventType enum
            // For now, we'll just track the state transition without dispatching
            // You may need to add a Pause event type to PlayerEventType enum
            cancelPulseEvent()
            if (currentPosition != null) {
                fastPixDataSDK?.dispatchEvent(PlayerEventType.pause, currentPosition)
            } else {
                fastPixDataSDK?.dispatchEvent(PlayerEventType.pause)
            }
        }
    }

    private fun dispatchSeekingEvent(currentPosition: Int? = null) {
        if (isReleased || fastPixDataSDK?.isInitialized() == false) return
        if (transitionToEvent(PlayerEvent.SEEKING)) {
            if (enableLogging) {
                Log.d(TAG, "Dispatching Seeking event")
            }
            // Temporarily set currentPosition to seeking start position for the seeking event
            fastPixDataSDK?.dispatchEvent(PlayerEventType.seeking, currentPosition)
        }
    }

    private fun dispatchSeekedEvent() {
        if (isReleased || fastPixDataSDK?.isInitialized() == false) return
        if (transitionToEvent(PlayerEvent.SEEKED)) {
            if (enableLogging) {
                Log.d(TAG, "Dispatching Seeked event")
            }
            if (exoPlayer.isPlaying == false) {
                cancelPulseEvent()
            } else {
                schedulePulseEvents()
            }
            fastPixDataSDK?.dispatchEvent(PlayerEventType.seeked)
        }
    }

    private fun dispatchBufferingEvent() {
        if (isReleased || fastPixDataSDK?.isInitialized() == false) return
        if (transitionToEvent(PlayerEvent.BUFFERING)) {
            Logger.log(TAG, "PLAYER_EVENT: buffering_start")
            if (enableLogging) {
                Log.d(TAG, "Dispatching Buffering event")
            }
            schedulePulseEvents()
            fastPixDataSDK?.dispatchEvent(PlayerEventType.buffering)
        }
    }

    private fun dispatchBufferedEvent() {
        if (isReleased || fastPixDataSDK?.isInitialized() == false) return
        if (transitionToEvent(PlayerEvent.BUFFERED)) {
            Logger.log(TAG, "PLAYER_EVENT: buffering_end")
            if (enableLogging) {
                Log.d(TAG, "Dispatching Buffered event")
            }
            fastPixDataSDK?.dispatchEvent(PlayerEventType.buffered)
        }
    }

    private fun dispatchEndedEvent(currentPosition: Int? = null) {
        if (isReleased || fastPixDataSDK?.isInitialized() == false) return
        if (transitionToEvent(PlayerEvent.ENDED)) {
            Logger.log(TAG, "PLAYER_EVENT: ended position=${currentPosition ?: "none"}")
            if (enableLogging) {
                Log.d(TAG, "Dispatching Ended event")
            }
            cancelPulseEvent()
            if (currentPosition != null) {
                fastPixDataSDK?.dispatchEvent(PlayerEventType.ended, currentPosition)
            } else {
                fastPixDataSDK?.dispatchEvent(PlayerEventType.ended)
            }
        }
    }

    private fun dispatchVariantChangeEvent() {
        if (isReleased || fastPixDataSDK?.isInitialized() == false) return
        if (transitionToEvent(PlayerEvent.VARIANT_CHANGED)) {
            if (enableLogging) {
                Log.d(TAG, "Dispatching VariantChange event")
            }
            fastPixDataSDK?.dispatchEvent(PlayerEventType.variantChanged)
        } else {
            pendingVariantChangeEvents.add(true)
        }
    }

    /** player_error_context: the Media3 error name, its cause chain and the failing URL, one per line as on Web */
    private fun describeError(error: PlaybackException): String = buildList {
        add("error code: ${error.errorCodeName}")
        error.message?.let { add("error message: $it") }
        generateSequence(error.cause) { it.cause }.take(5).forEach { cause ->
            add("cause: ${cause.javaClass.simpleName}" + (cause.message?.let { ": $it" } ?: ""))
        }
        (error.cause as? HttpDataSource.HttpDataSourceException)?.let { add("url: ${it.dataSpec.uri}") }
    }.joinToString("\n")

    private fun dispatchErrorEvent(error: PlaybackException) {
        if (isReleased || fastPixDataSDK?.isInitialized() == false) return
        if (transitionToEvent(PlayerEvent.ERROR)) {
            if (enableLogging) {
                Log.d(TAG, "Dispatching Error event: ${error.message}")
            }
            cancelPulseEvent()
            errorCode = error.errorCode.toString()
            errorMessage = "${error.cause}"
            errorContext = describeError(error)
            errorIsBusinessException = errorClassifier?.invoke(error)
            fastPixDataSDK?.dispatchEvent(PlayerEventType.error)
        }
    }

    /**
     * Process any queued variant change events that were deferred until after play event
     */
    private fun processQueuedVariantChangeEvents() {
        if (pendingVariantChangeEvents.isNotEmpty()) {
            pendingVariantChangeEvents.clear()
            dispatchVariantChangeEvent()
        }
    }

    override fun playerHeight(): Int? {
        val density = context.resources.displayMetrics.density
        val rawHeight = playerView.height
        val height = ceil(rawHeight / density)
        return height.toInt()
    }

    override fun playerWidth(): Int? {
        val density = context.resources.displayMetrics.density
        val rawWidth = playerView.width
        val width = ceil(rawWidth / density)
        return width.toInt()
    }

    override fun videoSourceWidth(): Int? = videoSourceWidth

    override fun videoSourceHeight(): Int? = videoSourceHeight

    /**
     * The content playhead. During an ad, currentPosition is the position inside the ad, which
     * content metrics (playback time, seeks, scaling) would read as content jumping around;
     * contentPosition holds the content position where the break interrupts it
     */
    override fun playHeadTime(): Int? = exoPlayer.contentPosition.toInt()

    override fun mimeType(): String? =
        mimeType ?: exoPlayer.currentMediaItem?.localConfiguration?.mimeType

    override fun sourceFps(): Int? = frameRate

    override fun sourceAdvertisedBitrate(): String? = bitRate

    override fun sourceAdvertiseFrameRate(): Int? = frameRate

    override fun declaredFrameRate(): Double? = declaredFrameRate

    /** Null until the source has a known duration (C.TIME_UNSET would narrow to 1) */
    override fun sourceDuration(): Int? =
        exoPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0 }?.toInt()

    override fun isPause(): Boolean? = !exoPlayer.isPlaying

    override fun isAutoPlay(): Boolean? = autoPlay
    override fun preLoad(): Boolean? {
        return false
    }

    override fun isBuffering(): Boolean? = exoPlayer.playbackState == Player.STATE_BUFFERING

    override fun playerCodec(): String? = playerCodec

    override fun sourceHostName(): String? =
        exoPlayer.currentMediaItem?.localConfiguration?.uri.toString()

    // ExoPlayer's onPlayerError means playback stopped, so every player error is fatal
    override fun getPlayerError(): ErrorModel = ErrorModel(
        errorCode = errorCode,
        errorMessage = errorMessage,
        errorContext = errorContext,
        severity = if (errorCode != null) ErrorSeverity.FATAL else null,
        isBusinessException = errorIsBusinessException,
    )

    override fun getVideoCodec(): String? = codec
    override fun getSoftwareName(): String? {
        return FastPixMedia3LibraryInfo.SDK_NAME
    }

    override fun getSoftwareVersion(): String? {
        return FastPixMedia3LibraryInfo.SDK_VERSION
    }

    override fun isLive(): Boolean? =
        exoPlayer.isCurrentMediaItemLive // This is a sample video, not live

    override fun sourceUrl(): String? =
        videoSourceUrl ?: exoPlayer.currentMediaItem?.localConfiguration?.uri.toString()

    /**
     * Fullscreen means the player fills the window, whatever the orientation: a landscape phone
     * with a small player is not fullscreen. Reading the orientation instead lagged a pulse behind
     * entering and leaving fullscreen. Null before the player is laid out
     */
    override fun isFullScreen(): Boolean? {
        val root = playerView.rootView ?: return null
        if (playerView.width <= 0 || root.width <= 0) return null
        return playerView.width >= root.width * 0.95 && playerView.height >= root.height * 0.9
    }

    // ExoPlayer has no mute flag of its own: Player.mute() sets the volume to 0, so that is its mute state
    override fun isMuted(): Boolean? = exoPlayer.volume == 0f

    override fun volumeLevel(): Double? = exoPlayer.volume.toDouble()

    override fun playbackRate(): Double? = exoPlayer.playbackParameters.speed.toDouble()

    override fun isLooping(): Boolean? = exoPlayer.repeatMode != Player.REPEAT_MODE_OFF

    // useController = false can mean "custom controls", so only true is trusted from PlayerView
    override fun areControlsEnabled(): Boolean? =
        controlsEnabled?.invoke() ?: (playerView as? PlayerView)?.useController?.takeIf { it }

    override fun isPictureInPicture(): Boolean? = findActivity(context)?.isInPictureInPictureMode

    override fun isSubtitlesOn(): Boolean? = viewerSubtitleFormat() != null

    override fun subtitlesLanguageCode(): String? = viewerSubtitleFormat()?.language

    override fun audioLanguageCode(): String? = contentFormat(C.TRACK_TYPE_AUDIO)?.language

    override fun bufferLength(): Long? =
        (exoPlayer.bufferedPosition - exoPlayer.currentPosition).coerceAtLeast(0L)

    /**
     * Wall-clock time of the content frame on screen: the window's program-date-time start plus
     * the content position. None during an ad, whose frames are not the program's, and none when
     * the stream carries no program date time (C.TIME_UNSET, e.g. a static DASH manifest)
     */
    override fun programDateTime(): Long? {
        if (exoPlayer.isPlayingAd) return null
        val timeline = exoPlayer.currentTimeline
        if (timeline.isEmpty) return null
        val windowStartMs =
            timeline.getWindow(exoPlayer.currentMediaItemIndex, currentTimelineWindow).windowStartTimeMs
        return if (windowStartMs == C.TIME_UNSET) null else windowStartMs + exoPlayer.contentPosition
    }

    override fun audioCodec(): String? = contentFormat(C.TRACK_TYPE_AUDIO)?.codecs

    /**
     * The declared bitrate of the selected audio track, else the bitrate measured from its
     * segments. HLS declares no bitrate for an audio rendition (EXT-X-MEDIA has no BANDWIDTH),
     * so for HLS with separate audio it is always measured, as the Web SDK does
     */
    override fun audioBitrate(): Int? {
        val format = contentFormat(C.TRACK_TYPE_AUDIO)
        return format?.averageBitrate?.takeIf { it > 0 }
            ?: format?.bitrate?.takeIf { it > 0 }
            ?: measuredAudioBitrate
    }

    /**
     * The CDN edge that served the content, from the media segment's response headers: the PoP
     * code in Cloudflare's cf-ray, CloudFront's x-amz-cf-pop, or the last entry of x-served-by
     * (FastPix, Fastly). Reported through videoData, so it rides viewCompleted once known
     */
    private fun captureCdnEdgePop(loadEventInfo: LoadEventInfo, mediaLoadData: MediaLoadData) {
        if (mediaLoadData.dataType != C.DATA_TYPE_MEDIA) return
        val video = videoDataDetails ?: return
        edgePopFromHeaders(loadEventInfo.responseHeaders)?.let { video.videoCdnEdgePop = it }
    }

    private fun edgePopFromHeaders(headers: Map<String, List<String>>): String? {
        fun header(name: String): String? = headers.entries
            .firstOrNull { (key, _) -> key.equals(name, ignoreCase = true) }
            ?.value?.firstOrNull()?.takeIf { it.isNotBlank() }

        val pop = header("cf-ray")?.substringAfterLast('-')
            ?: header("x-amz-cf-pop")?.substringBefore('-')
            ?: header("x-served-by")?.split(',')?.last()?.trim()?.substringAfterLast('-')
        return pop?.trim()?.takeIf { it.isNotEmpty() }?.uppercase()
    }

    /**
     * Audio-only media segments: bits loaded over the media time they cover. Muxed audio and
     * video segments are skipped, since their bytes are not the audio's
     */
    private fun measureAudioBitrate(loadEventInfo: LoadEventInfo, mediaLoadData: MediaLoadData) {
        if (mediaLoadData.dataType != C.DATA_TYPE_MEDIA || mediaLoadData.trackType != C.TRACK_TYPE_AUDIO) return
        val durationMs = mediaLoadData.mediaEndTimeMs - mediaLoadData.mediaStartTimeMs
        if (mediaLoadData.mediaStartTimeMs == C.TIME_UNSET || durationMs <= 0 || loadEventInfo.bytesLoaded <= 0) return
        measuredAudioBitrate = (loadEventInfo.bytesLoaded * 8 * 1000 / durationMs).toInt()
    }

    /** The transfer function as HLS names it (VIDEO-RANGE), as Web sends it: SDR, PQ or HLG */
    override fun dynamicRangeType(): String? {
        val format = contentFormat(C.TRACK_TYPE_VIDEO) ?: return null
        return when {
            format.colorInfo?.colorTransfer == C.COLOR_TRANSFER_ST2084 -> "PQ"
            format.colorInfo?.colorTransfer == C.COLOR_TRANSFER_HLG -> "HLG"
            // Dolby Vision is PQ-based, and profile 5 declares no transfer in its colour info;
            // playlists mark it VIDEO-RANGE=PQ, which is what Web reports
            isDolbyVision(format) -> "PQ"
            else -> "SDR"
        }
    }

    /**
     * The rendition's label from the manifest when it has one (DASH Label, or an HLS NAME), else a
     * name built from the rendition as Web does: "1080p FHD", "2160p 4K PQ". FastPix playlists
     * name no rendition, so they always get the built name
     */
    override fun renditionName(): String? {
        val format = contentFormat(C.TRACK_TYPE_VIDEO) ?: return null
        return format.label?.takeIf { it.isNotBlank() }
            ?: RenditionName.from(format.width, format.height, dynamicRangeType())
    }

    /** Call when the player requests ads (an IMA ad tag or VMAP) for the current media item */
    fun onAdsRequested(tagUrl: String) {
        adTagUrl = tagUrl
        dispatchAdEvent(PlayerEventType.adRequest, AdModel(tagUrl = tagUrl, requestId = tagUrl))
    }

    /**
     * Forward from ImaAdsLoader.Builder.setAdEventListener. IMA contributes the VAST metadata and
     * its own impression; breaks and ads themselves are read from the player
     */
    fun onImaAdEvent(event: ImaAdEvent) {
        event.ad?.let { currentImaAd = it }
        when (event.type) {
            ImaAdEvent.AdEventType.STARTED ->
                dispatchAdEvent(PlayerEventType.adImpression, currentAdSlot?.let(::adModel))
            else -> Unit
        }
    }

    /** Forward from ImaAdsLoader.Builder.setAdErrorListener */
    fun onImaAdError(event: AdErrorEvent) {
        val error = event.error
        val model = (currentAdSlot?.let(::adModel) ?: AdModel(tagUrl = adTagUrl)).copy(
            errorCode = error.errorCodeNumber.toString(),
            errorMessage = error.message,
            errorSource = "ima",
        )
        dispatchAdEvent(PlayerEventType.adError, model)
    }

    /**
     * Register on the HlsInterstitialsAdsLoader (addListener) so FastPix sees the asset-list
     * requests, responses and failures of HLS interstitials
     */
    val hlsInterstitialsListener = object : HlsInterstitialsAdsLoader.Listener {
        override fun onContentTimelineChanged(mediaItem: MediaItem, adsId: Any, hlsContentTimeline: Timeline) {
            if (hlsContentTimeline.isEmpty) return
            val window = hlsContentTimeline.getWindow(0, Timeline.Window())
            val manifest = window.manifest as? HlsManifest ?: return
            manifest.mediaPlaylist.interstitials.forEach { interstitial ->
                (interstitial.assetListUri ?: interstitial.assetUri)?.let {
                    interstitialUris[interstitial.id] = it.toString()
                }
                // view_ad_system, read from the same attribute as the Web SDK
                interstitial.clientDefinedAttributes
                    .firstOrNull { it.name == "X-AD-SYSTEM" && it.type != HlsMediaPlaylist.ClientDefinedAttribute.TYPE_DOUBLE }
                    ?.textValue?.takeIf { it.isNotBlank() }
                    ?.let { interstitialAdSystems[interstitial.id] = it }
            }
        }

        override fun onAssetListLoadStarted(mediaItem: MediaItem, adsId: Any, adGroupIndex: Int, adIndexInAdGroup: Int) {
            val model = adModel(adGroupIndex to adIndexInAdGroup)?.let { it.copy(requestId = it.breakId) }
            dispatchAdEvent(PlayerEventType.adRequest, model)
            if (model?.breakPosition == "preroll") dispatchAdEvent(PlayerEventType.prerollRequested, model)
        }

        override fun onAssetListLoadCompleted(
            mediaItem: MediaItem,
            adsId: Any,
            adGroupIndex: Int,
            adIndexInAdGroup: Int,
            assetList: HlsInterstitialsAdsLoader.AssetList,
        ) {
            val model = adModel(adGroupIndex to adIndexInAdGroup)
            dispatchAdEvent(
                PlayerEventType.adResponse,
                model?.copy(requestId = model.breakId, responseCount = assetList.assets.size)
                    ?: AdModel(responseCount = assetList.assets.size),
            )
        }

        override fun onAssetListLoadFailed(
            mediaItem: MediaItem,
            adsId: Any,
            adGroupIndex: Int,
            adIndexInAdGroup: Int,
            ioException: IOException?,
            cancelled: Boolean,
        ) {
            if (cancelled) return
            dispatchAdError(adGroupIndex to adIndexInAdGroup, ioException, fatal = true)
        }

        override fun onPrepareError(
            mediaItem: MediaItem,
            adsId: Any,
            adGroupIndex: Int,
            adIndexInAdGroup: Int,
            exception: IOException,
        ) {
            dispatchAdError(adGroupIndex to adIndexInAdGroup, exception, fatal = false)
        }
    }

    private fun dispatchAdError(slot: Pair<Int, Int>, exception: IOException?, fatal: Boolean) {
        val httpCode = (exception as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        val model = (adModel(slot) ?: AdModel()).copy(
            errorCode = httpCode?.toString() ?: exception?.javaClass?.simpleName,
            errorMessage = exception?.message,
            errorSource = "media3-hls",
            errorFatal = fatal,
        )
        dispatchAdEvent(PlayerEventType.adError, model)
    }

    /**
     * Turns the player's ad position into ad events: a new ad group opens a break, each ad in it
     * is an attempt, and leaving the group closes the break. An ad that ran into the next period
     * played to its end; one left any other way (skipped, seeked past) did not
     */
    private fun syncAdState() {
        if (isReleased) return
        val slot = if (exoPlayer.isPlayingAd) {
            exoPlayer.currentAdGroupIndex to exoPlayer.currentAdIndexInAdGroup
        } else {
            null
        }
        val previous = currentAdSlot
        if (slot == previous) return
        currentAdSlot = slot
        val reason = lastDiscontinuityReason
        lastDiscontinuityReason = null

        previous?.let { leaveAd(it, next = slot, reason = reason) }
        slot?.let { enterAd(it, previous = previous) }
    }

    /** Leaving the ad at [slot]: it ended if it ran out on its own, and the break closes unless [next] is in it */
    private fun leaveAd(slot: Pair<Int, Int>, next: Pair<Int, Int>?, reason: Int?) {
        if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
            dispatchAdEvent(PlayerEventType.adEnded, adModel(slot))
        }
        if (next?.first != slot.first) dispatchAdEvent(PlayerEventType.adBreakEnd, adModel(slot))
        if (next == null && variantChangeAfterAd) {
            variantChangeAfterAd = false
            dispatchVariantChangeEvent()
        }
    }

    /** Entering the ad at [slot]: a new ad group opens a break, and every ad is an attempt */
    private fun enterAd(slot: Pair<Int, Int>, previous: Pair<Int, Int>?) {
        val model = adModel(slot)
        if (previous?.first != slot.first) {
            dispatchAdEvent(PlayerEventType.adBreakStart, model)
            // A single-asset break makes no asset-list request, so the preroll request is signalled here too
            if (model?.breakPosition == "preroll") dispatchAdEvent(PlayerEventType.prerollRequested, model)
        }
        dispatchAdEvent(PlayerEventType.adPlay, model)
        // An ad that starts while playback is already running is on screen at once. Media3 rolls
        // from one ad of a pod into the next without a new playing event or a new first frame, so
        // this is the only impression signal the second and later ads of a pod get
        if (exoPlayer.isPlaying) dispatchAdEvent(PlayerEventType.adImpression, model)
    }

    /** The schedule has a preroll: known before it is requested, so a preroll that never fills still counts as requested */
    private fun signalPrerollScheduled() {
        if (prerollScheduledSignalled) return
        val state = currentAdPlaybackState() ?: return
        val hasPreroll = (0 until state.adGroupCount).any { state.getAdGroup(it).timeUs == 0L }
        if (!hasPreroll) return
        prerollScheduledSignalled = true
        dispatchAdEvent(PlayerEventType.prerollScheduled, null)
    }

    private fun currentAdPlaybackState(): AdPlaybackState? {
        val timeline = exoPlayer.currentTimeline
        if (timeline.isEmpty) return null
        return timeline.getPeriod(exoPlayer.currentPeriodIndex, Timeline.Period()).adPlaybackState
    }

    /** The break and ad at [slot] as the player's ad playback state describes them, plus IMA's VAST metadata */
    private fun adModel(slot: Pair<Int, Int>): AdModel? {
        val state = currentAdPlaybackState() ?: return null
        val (groupIndex, adIndex) = slot
        if (groupIndex !in 0 until state.adGroupCount) return null
        val group = state.getAdGroup(groupIndex)
        val breakId = group.ids.firstOrNull { it != null } ?: "adgroup-$groupIndex"
        val contentDurationUs = state.contentDurationUs.takeIf { it != C.TIME_UNSET }
            ?: exoPlayer.contentDuration.takeIf { it != C.TIME_UNSET }?.times(1000)
        val position = when {
            group.timeUs == C.TIME_END_OF_SOURCE -> "postroll"
            group.timeUs <= 0L -> "preroll"
            else -> "midroll"
        }
        val offsetMs = if (group.timeUs == C.TIME_END_OF_SOURCE) contentDurationUs?.div(1000) else group.timeUs / 1000
        val durationsUs = group.durationsUs.take(group.count)
        val breakDurationMs = durationsUs
            .takeIf { it.isNotEmpty() && it.all { d -> d != C.TIME_UNSET && d > 0 } }
            ?.sum()?.div(1000)
        val ima = currentImaAd
        return AdModel(
            adId = ima?.adId,
            creativeId = ima?.creativeId,
            advertiserName = ima?.advertiserName,
            dealId = ima?.dealId,
            skipTimeOffset = ima?.skipTimeOffset?.takeIf { it >= 0 },
            wrapperAdIds = ima?.adWrapperIds?.toList(),
            wrapperCreativeIds = ima?.adWrapperCreativeIds?.toList(),
            wrapperSystems = ima?.adWrapperSystems?.toList(),
            adSystem = ima?.adSystem ?: interstitialAdSystems[breakId],
            breakId = breakId,
            breakPosition = position,
            timeOffset = offsetMs,
            breakDuration = breakDurationMs,
            tagUrl = interstitialUris[breakId] ?: adTagUrl,
            assetId = "$breakId:$adIndex",
            assetUrl = group.mediaItems.getOrNull(adIndex)?.localConfiguration?.uri?.toString(),
            assetIndex = adIndex,
            assetDuration = group.durationsUs.getOrNull(adIndex)
                ?.takeIf { it != C.TIME_UNSET && it > 0 }?.div(1000),
        )
    }

    private fun dispatchAdEvent(type: PlayerEventType, model: AdModel?) {
        if (isReleased || fastPixDataSDK?.isInitialized() == false) return
        Logger.log(TAG, "PLAYER_EVENT: $type")
        dispatchingAd = model
        try {
            fastPixDataSDK?.dispatchEvent(type)
        } finally {
            dispatchingAd = null
        }
    }

    override fun currentAd(): AdModel? = dispatchingAd

    /**
     * CMCD that Media3 attached to a request: the CMCD query argument, or the CMCD-* header
     * values joined with commas. Null when the player sent none.
     */
    private fun cmcdPayload(loadEventInfo: LoadEventInfo): String? =
        CmcdPayload.from(loadEventInfo.dataSpec.uri, loadEventInfo.dataSpec.httpRequestHeaders)

    private fun isDolbyVision(format: Format): Boolean =
        format.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION ||
                format.codecs?.split(',')?.any { it.trim().substringBefore('.') in DOLBY_VISION_CODECS } == true

    /**
     * The content's format of [trackType]: the last one its decoder received, which carries what the
     * stream itself says (colour info, so PQ/HLG) on top of the playlist's. The selected track's
     * playlist format is the fallback, never during an ad, when the selected tracks are the ad's
     */
    private fun contentFormat(trackType: Int): Format? {
        val stored = if (trackType == C.TRACK_TYPE_VIDEO) contentVideoFormat else contentAudioFormat
        if (stored != null || exoPlayer.isPlayingAd) return stored
        return selectedTrackFormat(trackType)
    }

    /** Format of the selected track of [trackType], or null when none is selected */
    private fun selectedTrackFormat(trackType: Int): Format? {
        val group = exoPlayer.currentTracks.groups
            .firstOrNull { it.type == trackType && it.isSelected } ?: return null
        return (0 until group.length).firstOrNull { group.isTrackSelected(it) }
            ?.let { group.getTrackFormat(it) }
    }

    /** Share of the player view visible on screen, 0 to 100 */
    /**
     * Visible share of the player, 0 to 100: attached, shown, effective alpha above 0, app in the
     * foreground, and a non-empty global visible rect. Null when the view isn't attached or has no
     * size yet. Overlays drawn above the player are not detected
     */
    /** The selected text track, unless it is forced-only: forced subtitles are not a viewer choice */
    private fun viewerSubtitleFormat(): Format? =
        selectedTrackFormat(C.TRACK_TYPE_TEXT)
            ?.takeIf { it.selectionFlags and C.SELECTION_FLAG_FORCED == 0 }

    private fun findActivity(context: Context): Activity? = when (context) {
        is Activity -> context
        is ContextWrapper -> findActivity(context.baseContext)
        else -> null
    }

    override fun getBandWidthData(): BandwidthModel {
        val bandWidthModel = BandwidthModel()
        bandWidthModel.cmcdPayload = currentCmcdPayload
        bandWidthModel.requestId = chunkDownloadData?.requestId
        // Only construct URL if both host and path are available
        val hostName = chunkDownloadData?.requestHostName
        val requestUrl = chunkDownloadData?.requestUrl
        bandWidthModel.requestUrl = if (hostName != null && requestUrl != null) {
            "https://${hostName}${requestUrl}"
        } else {
            null
        }
        bandWidthModel.requestMethod = chunkDownloadData?.requestType
        bandWidthModel.requestResponseHeaders = chunkDownloadData?.requestResponseHeaders
        bandWidthModel.requestResponseCode = chunkDownloadData?.requestErrorCode.toString()
        bandWidthModel.requestResponseSize = chunkDownloadData?.requestBytesLoaded.toString()
        bandWidthModel.requestErrorCode = chunkDownloadData?.requestErrorCode.toString()
        bandWidthModel.requestHostName = chunkDownloadData?.requestHostName
        bandWidthModel.requestCancel = chunkDownloadData?.requestCancel
        bandWidthModel.requestErrorText = chunkDownloadData?.requestErrorText
        return bandWidthModel
    }

    fun release() {
        Logger.log(
            TAG,
            "onPlayerRelease(): begin playerInstanceId=$playerInstanceId videoId=${videoIdForLogs ?: "none"}"
        )
        isReleased = true
        cancelPulseEvent()
        if (fastPixDataSDK != null) {
            FastPixAnalytics.release()
        }
        mimeType = null
        frameRate = null
        declaredFrameRate = null
        playerCodec = null
        currentEventState = null
        isEnded = false
        videoSourceHeight = null
        videoSourceWidth = null
        detectMimeType = false
        renditionList = null
        codec = null
        bitRate = null
        errorCode = null
        errorMessage = null
        errorContext = null
        errorIsBusinessException = null
        pendingVariantChangeEvents.clear()
        Logger.log(TAG, "onPlayerRelease(): complete")
    }

    /**
     * Data class for chunk rendition information
     */
    data class ChunkRendition(
        var bitrate: Long = 0,
        var width: Int = 0,
        var height: Int = 0,
        var codec: String? = null,
        var fps: Int = 0
    )

    /**
     * Data class for chunk download information
     */
    data class ChunkDownloadData(
        var loadTaskId: Long = 0,
        var requestResponseStart: Long = 0,
        var requestResponseEnd: Long = 0,
        var requestMediaStartTime: Long = 0,
        var requestMediaDuration: Long = 0,
        var requestVideoWidth: Int? = null,
        var requestVideoHeight: Int? = null,
        var requestUrl: String? = null,
        var requestType: String? = null,
        var requestHostName: String? = null,
        var requestBytesLoaded: Long = 0,
        var requestCurrentLevel: Int = 0,
        var requestLabeledBitrate: Int = 0,
        var requestError: String? = null,
        var requestErrorCode: Int = 0,
        var requestErrorText: String? = null,
        var requestCancel: String? = null,
        var requestId: String? = null,
        var requestResponseHeaders: Map<String, String>? = null,
        var requestRenditionLists: List<ChunkRendition>? = null
    )

    /**
     * BandwidthMetric class for tracking individual chunk downloads
     */
    internal open inner class BandwidthMetric {
        var availableTracks: TrackGroupArray? = null
        var loadedSegments: HashMap<Long, ChunkDownloadData> = HashMap()

        open fun onLoadError(
            loadTaskId: Long,
            e: IOException,
            segmentUrl: String?
        ): ChunkDownloadData {
            var segmentData: ChunkDownloadData? = loadedSegments[loadTaskId]
            if (segmentData == null) {
                segmentData = ChunkDownloadData(loadTaskId = loadTaskId)
            }
            segmentData.requestError = e.toString()
            segmentData.requestErrorCode = -1
            segmentData.requestErrorText = e.message
            segmentData.requestResponseEnd = System.currentTimeMillis()
            return segmentData
        }

        open fun onLoadCanceled(
            loadTaskId: Long,
            segmentUrl: String?,
            host: String?
        ): ChunkDownloadData {
            var segmentData: ChunkDownloadData? = loadedSegments[loadTaskId]
            if (segmentData == null) {
                segmentData = ChunkDownloadData(loadTaskId = loadTaskId)
            }
            // Set requestUrl and requestHostName if they're not already set
            if (segmentData.requestUrl == null && segmentUrl != null) {
                segmentData.requestUrl = segmentUrl
            }
            if (segmentData.requestHostName == null && host != null) {
                segmentData.requestHostName = host
            }
            segmentData.requestCancel = "genericLoadCanceled"
            segmentData.requestResponseEnd = System.currentTimeMillis()
            return segmentData
        }

        protected fun onLoad(
            loadTaskId: Long,
            mediaStartTimeMs: Long,
            mediaEndTimeMs: Long,
            segmentUrl: String?,
            dataType: Int,
            host: String?,
            segmentMimeType: String
        ): ChunkDownloadData {
            synchronized(currentTimelineWindow) {
                try {
                    exoPlayer.currentTimeline.getWindow(
                        exoPlayer.currentWindowIndex, currentTimelineWindow
                    )
                } catch (e: IllegalStateException) {
                    Log.e(
                        "ChunkDownloadData",
                        "Player is in an invalid state: ${e.message}",
                        e
                    )
                }
            }

            val segmentData = ChunkDownloadData(
                loadTaskId = loadTaskId,
                requestResponseStart = System.currentTimeMillis(),
                requestMediaStartTime = mediaStartTimeMs,
                requestVideoWidth = videoSourceWidth,
                requestVideoHeight = videoSourceHeight,
                requestUrl = segmentUrl,
                requestHostName = host,
                requestRenditionLists = renditionList
            )

            if (dataType == C.DATA_TYPE_MANIFEST) {
                detectMimeType = false
                segmentData.requestType = "manifest"
            } else if (dataType == C.DATA_TYPE_MEDIA_INITIALIZATION) {
                if (segmentMimeType.contains("video")) {
                    segmentData.requestType = "video_init"
                } else if (segmentMimeType.contains("audio")) {
                    segmentData.requestType = "audio_init"
                }
            } else if (dataType == C.DATA_TYPE_MEDIA) {
                segmentData.requestType = "media"
                segmentData.requestMediaDuration = mediaEndTimeMs - mediaStartTimeMs
            } else {
                Log.e("BandwidthMetricDefault", "default")
            }
            loadedSegments[loadTaskId] = segmentData
            return segmentData
        }

        fun onLoadStarted(
            loadTaskId: Long,
            mediaStartTimeMs: Long,
            mediaEndTimeMs: Long,
            segmentUrl: String?,
            dataType: Int,
            host: String?,
            segmentMimeType: String
        ): ChunkDownloadData {
            val loadData = onLoad(
                loadTaskId,
                mediaStartTimeMs,
                mediaEndTimeMs,
                segmentUrl,
                dataType,
                host,
                segmentMimeType
            )
            loadData.requestResponseStart = System.currentTimeMillis()
            return loadData
        }

        open fun onLoadCompleted(
            loadTaskId: Long,
            segmentUrl: String?,
            bytesLoaded: Long,
            trackFormat: Format?
        ): ChunkDownloadData? {
            val segmentData: ChunkDownloadData = loadedSegments[loadTaskId] ?: return null
            segmentData.requestBytesLoaded = bytesLoaded
            segmentData.requestResponseEnd = System.currentTimeMillis()

            if (trackFormat != null && availableTracks != null) {
                availableTracks?.let { tracksList ->
                    for (i in 0 until tracksList.length) {
                        val tracks = tracksList[i]
                        for (trackGroupIndex in 0 until tracks.length) {
                            val currentFormat = tracks.getFormat(trackGroupIndex)
                            if (trackFormat.width == currentFormat.width &&
                                trackFormat.height == currentFormat.height &&
                                trackFormat.bitrate == currentFormat.bitrate
                            ) {
                                segmentData.requestCurrentLevel = trackGroupIndex
                            }
                        }
                    }
                }
            }
            loadedSegments.remove(loadTaskId)
            return segmentData
        }
    }

    /**
     * HLS-specific bandwidth metric implementation
     */
    internal inner class BandwidthMetricHls : BandwidthMetric() {
        override fun onLoadError(
            loadTaskId: Long,
            e: IOException,
            segmentUrl: String?
        ): ChunkDownloadData {
            val loadData: ChunkDownloadData =
                super.onLoadError(loadTaskId, e, segmentUrl)
            return loadData
        }

        override fun onLoadCanceled(
            loadTaskId: Long,
            segmentUrl: String?,
            host: String?
        ): ChunkDownloadData {
            val loadData: ChunkDownloadData =
                super.onLoadCanceled(loadTaskId, segmentUrl, host)
            loadData.requestCancel = "FragLoadEmergencyAborted"
            return loadData
        }

        override fun onLoadCompleted(
            loadTaskId: Long,
            segmentUrl: String?,
            bytesLoaded: Long,
            trackFormat: Format?
        ): ChunkDownloadData? {
            val loadData: ChunkDownloadData? =
                super.onLoadCompleted(loadTaskId, segmentUrl, bytesLoaded, trackFormat)
            if (trackFormat != null && loadData != null) {
                loadData.requestLabeledBitrate = trackFormat.bitrate
            }
            return loadData
        }
    }

    private var chunkDownloadData: ChunkDownloadData? = null

    /**
     * BandwidthMetricDispatcher handles chunk downloading events and dispatches them
     */
    internal inner class BandwidthMetricDispatcher {
        private val bandwidthMetricHls: BandwidthMetric = BandwidthMetricHls()
        var allowedHeaders: ArrayList<String> = ArrayList()
        private var requestSegmentDuration: Long = 1000
        private var lastRequestSentAt: Long = -1
        private var maxNumberOfEventsPerSegmentDuration: Int = 10
        private var numberOfRequestCompletedBeaconsSentPerSegment: Int = 0
        private var numberOfRequestCancelBeaconsSentPerSegment: Int = 0
        private var numberOfRequestFailedBeaconsSentPerSegment: Int = 0

        init {
            allowedHeaders.add("x-cdn")
            allowedHeaders.add("content-type")
            allowedHeaders.add("server")
            allowedHeaders.add("x-request-id")
        }

        fun currentBandwidthMetric(): BandwidthMetric = bandwidthMetricHls

        fun onLoadError(
            loadTaskId: Long,
            segmentUrl: String?,
            e: IOException
        ) {
            val loadData: ChunkDownloadData = currentBandwidthMetric().onLoadError(
                loadTaskId,
                e,
                segmentUrl
            )
            dispatchChunkEvent(REQUEST_FAILED, loadData)
        }

        fun onLoadCanceled(
            loadTaskId: Long,
            segmentUrl: String?,
            host: String?,
            headers: Map<String, List<String>>
        ) {
            val loadData: ChunkDownloadData = currentBandwidthMetric().onLoadCanceled(
                loadTaskId,
                segmentUrl,
                host
            )
            parseHeaders(loadData, headers)
            dispatchChunkEvent(REQUEST_CANCELLED, loadData)
        }

        fun onLoadStarted(
            loadTaskId: Long,
            mediaStartTimeMs: Long,
            mediaEndTimeMs: Long,
            segmentUrl: String?,
            dataType: Int,
            host: String?,
            segmentMimeType: String,
            segmentWidth: Int,
            segmentHeight: Int
        ) {
            currentBandwidthMetric().onLoadStarted(
                loadTaskId,
                mediaStartTimeMs,
                mediaEndTimeMs,
                segmentUrl,
                dataType,
                host,
                segmentMimeType
            )
        }

        fun onLoadCompleted(
            loadTaskId: Long,
            segmentUrl: String?,
            bytesLoaded: Long,
            trackFormat: Format?,
            responseHeaders: Map<String, List<String>>,
            dataType: Int,
            host: String?,
            segmentMimeType: String
        ) {
            val loadData: ChunkDownloadData? = currentBandwidthMetric().onLoadCompleted(
                loadTaskId,
                segmentUrl,
                bytesLoaded,
                trackFormat
            )
            if (loadData != null) {
                parseHeaders(loadData, responseHeaders)
                dispatchChunkEvent(REQUEST_COMPLETED, loadData)
            }
        }

        private fun parseHeaders(
            loadData: ChunkDownloadData,
            responseHeaders: Map<String, List<String>>
        ) {
            val headers: Map<String, String>? = parseHeaders(responseHeaders)
            if (headers != null) {
                loadData.requestId = headers["x-request-id"]
                loadData.requestResponseHeaders = headers
            }
        }

        fun onTracksChanged(trackGroups: TrackGroupArray) {
            currentBandwidthMetric().availableTracks = trackGroups
            if (trackGroups.length > 0) {
                for (groupIndex in 0 until trackGroups.length) {
                    val trackGroup = trackGroups[groupIndex]
                    if (0 < trackGroup.length) {
                        var trackFormat = trackGroup.getFormat(0)
                        if (trackFormat.containerMimeType != null && trackFormat.containerMimeType!!.contains(
                                "video"
                            )
                        ) {
                            val renditions: MutableList<ChunkRendition> = ArrayList()
                            for (i in 0 until trackGroup.length) {
                                trackFormat = trackGroup.getFormat(i)
                                val rendition = ChunkRendition(
                                    bitrate = trackFormat.bitrate.toLong(),
                                    width = trackFormat.width,
                                    height = trackFormat.height,
                                    codec = trackFormat.codecs,
                                    fps = trackFormat.frameRate.toInt()
                                )
                                renditions.add(rendition)
                            }
                            renditionList = renditions
                        }
                    }
                }
            }
        }

        private fun dispatchChunkEvent(eventType: String, data: ChunkDownloadData) {
            if (shouldDispatchEvent(data, eventType)) {
                when (eventType) {
                    REQUEST_FAILED -> {
                        dispatchRequestFailed(data)
                    }

                    REQUEST_CANCELLED -> {
                        dispatchRequestCancelled(data)
                    }

                    REQUEST_COMPLETED -> {
                        dispatchRequestCompleted(data)
                    }
                }
            }
        }

        private fun dispatchRequestCompleted(data: ChunkDownloadData) {
            if (isReleased || fastPixDataSDK?.isInitialized() == false) return
            chunkDownloadData = data
            fastPixDataSDK?.dispatchEvent(PlayerEventType.requestCompleted)
        }

        private fun dispatchRequestCancelled(data: ChunkDownloadData) {
            if (isReleased || fastPixDataSDK?.isInitialized() == false) return
            // Set chunkDownloadData before dispatching to ensure data is available
            // even if SDK state is cleared during release
            chunkDownloadData = data
            // Capture bandwidth data synchronously before dispatch to avoid race condition
            // during SDK release. Store it in SDKStateService so event builder can access it
            // even if playerListener is cleared during release
            val bandwidthData = getBandWidthData()
            try {
                val sdkStateService = io.fastpix.data.di.DependencyContainer.getSDKStateService()
                sdkStateService.setLastRequestCancelledBandwidthData(bandwidthData)
            } catch (e: Exception) {
                // SDK might be in release process, ignore
            }
            fastPixDataSDK?.dispatchEvent(PlayerEventType.requestCanceled)
        }

        private fun dispatchRequestFailed(data: ChunkDownloadData) {
            if (isReleased || fastPixDataSDK?.isInitialized() == false) return
            chunkDownloadData = data
            fastPixDataSDK?.dispatchEvent(PlayerEventType.requestFailed)
        }

        private fun parseHeaders(responseHeaders: Map<String, List<String>>): Map<String, String> {
            if (responseHeaders.isEmpty()) {
                return emptyMap()
            }
            val headers: MutableMap<String, String> = HashMap()
            for ((headerName, headerValues) in responseHeaders) {
                var headerAllowed = false
                synchronized(this) {
                    for (allowedHeader in allowedHeaders) {
                        if (allowedHeader.equals(headerName, ignoreCase = true)) {
                            headerAllowed = true
                            break
                        }
                    }
                }
                if (!headerAllowed) {
                    continue
                }

                if (headerValues != null && !headerValues.isEmpty()) {
                    val headerValue = java.lang.String.join(", ", headerValues)
                    headers[headerName.lowercase()] = headerValue.lowercase()
                }
            }
            return headers
        }

        private fun shouldDispatchEvent(
            data: ChunkDownloadData?,
            eventType: String
        ): Boolean {
            if (data != null) {
                requestSegmentDuration =
                    if (data.requestMediaDuration == null || data.requestMediaDuration < 1000) {
                        1000
                    } else {
                        data.requestMediaDuration
                    }
            }
            val timeDiff = System.currentTimeMillis() - lastRequestSentAt
            if (timeDiff > requestSegmentDuration) {
                // Reset all stats
                lastRequestSentAt = System.currentTimeMillis()
                numberOfRequestCompletedBeaconsSentPerSegment = 0
                numberOfRequestCancelBeaconsSentPerSegment = 0
                numberOfRequestFailedBeaconsSentPerSegment = 0
            }

            when (eventType) {
                REQUEST_COMPLETED -> numberOfRequestCompletedBeaconsSentPerSegment++
                REQUEST_CANCELLED -> numberOfRequestCancelBeaconsSentPerSegment++
                REQUEST_FAILED -> numberOfRequestFailedBeaconsSentPerSegment++
            }

            if (numberOfRequestCompletedBeaconsSentPerSegment > maxNumberOfEventsPerSegmentDuration
                || numberOfRequestCancelBeaconsSentPerSegment > maxNumberOfEventsPerSegmentDuration
                || numberOfRequestFailedBeaconsSentPerSegment > maxNumberOfEventsPerSegmentDuration
            ) {
                return false
            }
            return true
        }
    }

    private fun schedulePulseEvents() {
        if (isPulseScheduled.get()) return

        isPulseScheduled.set(true)
        Logger.log(TAG, "COROUTINE_START: scope=playerScope task=pulseLoop")
        pulseJob = dispatcherScope.launch {
            while (isPulseScheduled.get()) {
                delay(PULSE_INTERVAL)
                if (isPulseScheduled.get()) {
                    withContext(Dispatchers.Main) {
                        fastPixDataSDK?.dispatchEvent(PlayerEventType.pulse)
                    }
                }
            }
        }
    }

    private fun cancelPulseEvent() {
        if (isPulseScheduled.get()) {
            Logger.log(TAG, "COROUTINE_CANCELLED: scope=playerScope task=pulseLoop")
            isPulseScheduled.set(false)
            pulseJob?.cancel()
        }
    }

    companion object {
        private val DOLBY_VISION_CODECS = setOf("dvh1", "dvhe", "dav1", "dva1")

        private const val REQUEST_FAILED = "requestFailed"
        private const val REQUEST_CANCELLED = "requestCanceled"
        private const val REQUEST_COMPLETED = "requestCompleted"
    }
}