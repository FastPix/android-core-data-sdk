package io.fastpix.data.exo

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.net.Uri
import android.util.Log
import android.view.View
import androidx.media3.common.C
import androidx.media3.common.util.Util
import androidx.media3.common.Format
import androidx.media3.common.AdViewProvider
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
import com.google.ads.interactivemedia.v3.api.AdError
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
import kotlin.math.abs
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
    /**
     * The [RequestTiming] attached to the player's data source, for each request's response start
     * (time to first byte). Without it requestCompleted has no response start
     */
    private val requestTiming: RequestTiming? = null,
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
    /** Watches an HLS interstitial's progress for its quartiles; IMA reports its own */
    private var quartileJob: Job? = null
    /** Back from an ad break; sends content's playing if it resumes without a stall */
    private var contentResumeJob: Job? = null
    /**
     * An ad the player calls playing whose position has not moved yet: its start (adPlaying, the
     * impression) waits in [pendingAdStart] until it does
     */
    private var adStartJob: Job? = null
    private val pendingAdStart = mutableListOf<() -> Unit>()
    /**
     * An IMA ad's adPlay, held until IMA describes that ad (its LOADED event, which comes just after
     * Media3 starts the ad), so the row carries the ad's VAST details. Any other event sends it first
     */
    private var heldImaPlay: Pair<Int, Int>? = null
    private var heldImaPlayJob: Job? = null
    /** The ad IMA already reported skipped, so the player's skip transition out of it isn't sent again */
    private var skipReportedFor: Pair<Int, Int>? = null
    /**
     * The postroll ended and Media3 is returning to the content's end only to finish it: its load
     * there is not a stall, and the content does not play again
     */
    private var endingAfterPostroll = false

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
    /** IMA's ad response (its schedule) has been reported for the current ad tag request */
    private var imaResponseSignalled = false
    /** HLS interstitial ID to the asset list or asset it requests */
    private val interstitialUris = mutableMapOf<String, String>()
    /** The playback state before the current one, to tell a retry's prepare from a stall */
    private var lastPlaybackState = Player.STATE_IDLE
    /** A pause was sent and no play since: a seek made now does not resume playback by itself */
    private var pausedByViewer = false
    /** Whether the current item's first content rendition was reported */
    private var contentVariantSent = false

    /** Each interstitial's X-AD-SYSTEM, when the SSAI vendor writes one on its DATERANGE, by id */
    private val interstitialAdSystems = mutableMapOf<String, String>()

    /**
     * The playlist's interstitials by ad group, in Media3's order: one group per distinct start
     * (HlsInterstitialsAdsLoader.mapInterstitialsForVod), each with its break position and offset.
     * An asset list can start loading before the player's ad schedule exists, so its request is
     * described from these
     */
    private val interstitialGroups = mutableListOf<AdModel>()

    /** Ad groups whose asset list is loading: the break starts once the list has come back */
    private val pendingAssetLists = mutableSetOf<Int>()

    /** Asset lists Media3 is loading now, whichever break they belong to (it loads one at a time) */
    private var assetListsLoading = 0

    /**
     * The HlsInterstitialsAdsLoader the [hlsInterstitialsListener] is registered on. Set it so a
     * break stuck after a seek (see [recoverUnresolvedAd]) can be loaded and played
     */
    var interstitialsAdsLoader: HlsInterstitialsAdsLoader? = null

    /** The ad skipped while paused, which resumes playback once it is left: see [skipCurrentAd] */
    private var resumeAfterSkip: Pair<Int, Int>? = null

    /**
     * Skips the ad that is playing through [interstitialsAdsLoader]. Skipping means carry on, as on
     * YouTube and in IMA: an ad skipped while paused resumes playback with what comes next. Media3
     * alone would leave the player paused. The resume is reported as the skipped ad is left, after
     * adSkipped and before adBreakEnd, so content is never reported paused: adSkipped, adBreakEnd,
     * playing
     */
    fun skipCurrentAd() {
        val loader = interstitialsAdsLoader ?: return
        resumeAfterSkip = currentAdSlot?.takeIf { !exoPlayer.playWhenReady }
        loader.skipCurrentAd()
    }

    /** The ads id of the HLS interstitials content, from the loader's callbacks */
    private var interstitialsAdsId: Any? = null

    /**
     * Failures of ads whose break the viewer has not reached. Media3 loads a break's ads well ahead
     * of it, so reporting them at once put adBreakStart, adError and adBreakEnd in the middle of
     * content (QA's view 57e54f88: at 0:05, for the 0:20 break). They are sent at the cue, and not at
     * all if the ad loaded on a later try or the viewer never got there
     */
    private val heldAdErrors = linkedMapOf<Pair<Int, Int>, AdModel>()
    private var heldAdErrorsJob: Job? = null
    private val failedAdGroups = mutableSetOf<Int>()

    /**
     * Breaks whose asset list failed before the break was opened here, already reported as a failed
     * break of their own (adBreakStart, adError, adBreakEnd). For a moment after the failure the
     * player still shows itself in the break, which opened it a second time with an adPlay and
     * nothing else (QA's view 220100c0). Cleared when the list is loaded again
     */
    private val failedBeforeOpened = mutableSetOf<Int>()

    /** Whether the break of [adGroupIndex] was reported as failed, at its cue or while in it: see [PlayedBreaksAdsLoader] */
    fun isBreakReportedFailed(adGroupIndex: Int): Boolean = adGroupIndex in failedAdGroups

    /** The ad group [recoverUnresolvedAd] is loading; its break stays open meanwhile */
    private var recoveringGroup: Int? = null
    private val recoveryTries = mutableMapOf<Int, Int>()
    /** Ad groups whose asset list Media3 has started loading: those are not stuck, only loading or loaded */
    private val listStartedGroups = mutableSetOf<Int>()
    private var recoveryJob: Job? = null

    /** The seek [recoverUnresolvedAd] makes, which is the player's own and not the viewer's */
    private var recoverySeek = false
    /** Where the viewer's seek landed, to return to once the recovered break has played */
    private var recoveryResumeMs: Long? = null
    /** The recovery's last step: the seek from the break's cue back to [recoveryResumeMs] */
    private var recoveryResuming = false


    /**
     * Asset-list requests that started before the playlist was known: Media3 starts loading the
     * first list (a preroll's) and only then reports the content timeline, in the same call
     */
    private val requestsAwaitingPlaylist = mutableListOf<Pair<Int, Int>>()

    /**
     * Ad groups whose break has played. When the player is prepared again after an error, Media3
     * loads their asset lists again; that is no ad request of this view, so it is not reported
     */
    private val playedAdGroups = mutableSetOf<Int>()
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
                // A single-rendition media playlist declares no bitrate, so the first format is sent on
                // its own: it is what carries the initial resolution and codec
                val first = !contentVariantSent
                if (first || (newBitrate != null && newBitrate != previousBitrate)) {
                    contentVariantSent = true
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

            // Chunk downloading monitoring methods. URLs come from the data spec, the URL that was
            // requested: LoadEventInfo.uri is the last URL the source opened, which on a retry
            // after a connection failure (DNS, no network) is empty
            override fun onLoadStarted(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: LoadEventInfo,
                mediaLoadData: MediaLoadData
            ) {
                if (loadEventInfo.dataSpec.uri != null) {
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
                            videoSourceUrl = loadEventInfo.dataSpec.uri.toString()
                        }
                        val fullUri = loadEventInfo.dataSpec.uri.toString()
                        val hostWithScheme = "https://${loadEventInfo.dataSpec.uri.host}"
                        val encodedPath = fullUri.removePrefix(hostWithScheme)
                        bandwidthDispatcher.onLoadStarted(
                            loadEventInfo.loadTaskId,
                            mediaLoadData.mediaStartTimeMs,
                            mediaLoadData.mediaEndTimeMs,
                            encodedPath,
                            mediaLoadData.dataType,
                            loadEventInfo.dataSpec.uri.host,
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
                    val fullUri = loadEventInfo.dataSpec.uri.toString()
                    val hostWithScheme = "https://${loadEventInfo.dataSpec.uri.host}"
                    val encodedPath = fullUri.removePrefix(hostWithScheme)
                    currentCmcdPayload = cmcdPayload(loadEventInfo)
                    bandwidthDispatcher.onLoadCompleted(
                        loadEventInfo.loadTaskId,
                        encodedPath,
                        loadEventInfo.bytesLoaded,
                        mediaLoadData.trackFormat,
                        loadEventInfo.responseHeaders,
                        mediaLoadData.dataType,
                        loadEventInfo.dataSpec.uri.host,
                        segmentMimeType,
                        requestTiming?.takeResponseStart(loadEventInfo.dataSpec)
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
                requestTiming?.takeResponseStart(loadEventInfo.dataSpec)
                if (loadEventInfo.dataSpec.uri != null) {
                    try {
                        val fullUri = loadEventInfo.dataSpec.uri.toString()
                        val host = loadEventInfo.dataSpec.uri.host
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
                requestTiming?.takeResponseStart(loadEventInfo.dataSpec)
                // Media3 repeats a failed ad's last error as a load of its own (DATA_TYPE_AD, a new
                // load ID, AdLoadException). The failed requests were reported already, and the
                // failure itself is the adError
                if (mediaLoadData.dataType == C.DATA_TYPE_AD) return
                try {
                    val fullUri = loadEventInfo.dataSpec.uri.toString()
                    val hostWithScheme = "https://${loadEventInfo.dataSpec.uri.host}"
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
                contentVariantSent = false
                if (videoSourceUrl != null) {
                    mediaItem?.localConfiguration?.uri?.let {
                        videoSourceUrl = it.toString()
                    }
                }
            }

            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                signalImaResponse()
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
                // The player's brief stop on content while a stuck break is reloaded is not reported
                if (recoveringGroup != null) {
                    lastPlaybackState = playbackState
                    // Content ready at the viewer's target after a recovered break: playing follows
                    if (recoveryResuming && !recoverySeek && playbackState == Player.STATE_READY) endRecovery(null)
                    return
                }
                syncAdState()

                when (playbackState) {
                    Player.STATE_READY -> {
                        isVideoPlaying = true
                        videoSourceHeight = exoPlayer.videoSize.height
                        videoSourceWidth = exoPlayer.videoSize.width
                        if (isBuffering) {
                            isBuffering = false
                            // Content that stalled after a break resumes here, with buffered then playing
                            cancelContentResume()
                            dispatchBufferedEvent()
                            // An ad that loaded after a stall is playing once its frames move
                            whenAdMoves(::dispatchPlayingEvent)
                        }
                        if (isSeeking) {
                            isSeeking = false
                            dispatchSeekedEvent()
                        }
                    }

                    Player.STATE_BUFFERING -> {
                        // Prepared again to play after an error or a stop (the app retrying once the
                        // network is back): that is the play. Waiting for isPlaying would send it
                        // only once a frame renders, inside the preroll the retry starts with, where
                        // it is not sent, and the time spent loading would count as paused
                        if (exoPlayer.playWhenReady &&
                            (currentEventState == PlayerEvent.ERROR || currentEventState == PlayerEvent.PAUSE) &&
                            lastPlaybackState == Player.STATE_IDLE
                        ) {
                            dispatchPlayEvent()
                        } else if (!isSeeking && !isBuffering && !endingAfterPostroll) {
                            isBuffering = true
                            dispatchBufferingEvent()
                        }
                    }

                    Player.STATE_IDLE -> {
                        dispatchPauseEvent()
                    }

                    Player.STATE_ENDED -> {
                        isEnded = true
                        endingAfterPostroll = false
                        reportReachedFailures(ended = true)
                        dispatchPauseEvent(exoPlayer.duration.toInt())
                        dispatchEndedEvent(exoPlayer.duration.toInt())
                    }
                }
                lastPlaybackState = playbackState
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
                if (recoveringGroup != null) {
                    continueRecovery(newPosition, reason)
                    return
                }
                // The viewer seeking away from the end plays on as usual
                if (reason == Player.DISCONTINUITY_REASON_SEEK) endingAfterPostroll = false
                syncAdState()
                if (!isSeeking && reason == Player.DISCONTINUITY_REASON_SEEK) {
                    isSeeking = true
                    val currentSeekPosition = oldPosition.positionMs.toInt()
                    // A seek is not a pause: dispatch seeking only, so paused time stays accurate
                    dispatchSeekingEvent(currentSeekPosition)
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (recoveringGroup != null) return
                // Play, pause and buffering inside an ad break are sent as usual; the SDK marks
                // them as ad time, and a playing inside the break is the ad's impression
                syncAdState()
                // Returning to the content's end after the postroll: it stops and starts only to end
                if (endingAfterPostroll) return
                if (isPlaying) {
                    isVideoPlaying = true
                    // A seek during playback carries on without a play; after a seek made while
                    // paused, playing again is the viewer pressing play
                    if (currentEventState != PlayerEvent.SEEKED || pausedByViewer) {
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
                    whenAdMoves(::dispatchPlayingEvent)
                } else {
                    isVideoPlaying = false
                    cancelAdStart()
                    // Playback stopping because it ended is not the viewer pausing; ended already
                    // sent its own pause
                    if (exoPlayer.playbackState != Player.STATE_ENDED) dispatchPauseEvent()
                }
            }

            override fun onRenderedFirstFrame() {
                // The ad reached the screen, for ads that start without a playing event of their own.
                // Between two ads of a pod the next ad's first frame is reported before the other
                // callbacks, so the ad position is brought up to date first: adPlay before the impression
                syncAdState()
                // Media3 shows an ad's first frame while it is still loading, before playback starts
                // (a preroll most of all). That is not the ad playing: the playing sent once it
                // starts is the impression then
                if (exoPlayer.isPlayingAd && exoPlayer.isPlaying) {
                    whenAdMoves { dispatchAdEvent(PlayerEventType.adImpression, currentAdSlot?.let(::adModel)) }
                }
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
                // The error ended any seek in progress; the retry's ready is not its seeked
                isSeeking = false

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
            pausedByViewer = false
            schedulePulseEvents()
            flushImaPlay()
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
            flushImaPlay()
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
            pausedByViewer = true
            cancelPulseEvent()
            if (currentPosition != null) {
                flushImaPlay()
                fastPixDataSDK?.dispatchEvent(PlayerEventType.pause, currentPosition)
            } else {
                flushImaPlay()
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
            flushImaPlay()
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
            flushImaPlay()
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
            flushImaPlay()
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
            flushImaPlay()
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
                flushImaPlay()
                fastPixDataSDK?.dispatchEvent(PlayerEventType.ended, currentPosition)
            } else {
                flushImaPlay()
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
            flushImaPlay()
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

    /** playerWidth and playerHeight are in dp; scaling needs the player's pixels on screen */
    override fun playerPixelDensity(): Float? = context.resources.displayMetrics.density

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
    override fun playHeadTime(): Int? =
        // While a stuck break is reloaded the player sits at its cue; the viewer is at their seek target
        contentPlayhead(recoveryResumeMs ?: exoPlayer.contentPosition, exoPlayer.contentDuration, exoPlayer.isCurrentMediaItemLive)

    override fun adPlayheadTime(): Long? = exoPlayer.takeIf { it.isPlayingAd }?.currentPosition

    /**
     * The source's type: the one the media item declares, else the one its URL names (.m3u8 is HLS,
     * .mpd DASH). Only then the tracks' container type, which for HLS is its segments' (video/mp4 for
     * fMP4) and changes with the tracks, so the same stream was reported as HLS or as mp4
     */
    override fun mimeType(): String? {
        val item = exoPlayer.currentMediaItem?.localConfiguration
        item?.mimeType?.let { return it }
        val fromUrl = when (item?.uri?.let(Util::inferContentType)) {
            C.CONTENT_TYPE_HLS -> MimeTypes.APPLICATION_M3U8
            C.CONTENT_TYPE_DASH -> MimeTypes.APPLICATION_MPD
            C.CONTENT_TYPE_SS -> MimeTypes.APPLICATION_SS
            else -> null
        }
        return fromUrl ?: mimeType
    }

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
        imaResponseSignalled = false
        dispatchAdEvent(PlayerEventType.adRequest, AdModel(tagUrl = tagUrl))
    }

    /**
     * Forward from ImaAdsLoader.Builder.setAdEventListener. IMA contributes the VAST metadata and
     * its own impression; breaks and ads themselves are read from the player
     */
    fun onImaAdEvent(event: ImaAdEvent) {
        event.ad?.let { currentImaAd = it }
        heldImaPlay?.let { slot -> if (imaAdFor(slot) != null) flushImaPlay() }
        when (event.type) {
            ImaAdEvent.AdEventType.STARTED ->
                dispatchAdEvent(PlayerEventType.adImpression, currentAdSlot?.let(::adModel))
            ImaAdEvent.AdEventType.FIRST_QUARTILE ->
                dispatchAdEvent(PlayerEventType.adFirstQuartile, currentAdSlot?.let(::adModel))
            ImaAdEvent.AdEventType.MIDPOINT ->
                dispatchAdEvent(PlayerEventType.adMidpoint, currentAdSlot?.let(::adModel))
            ImaAdEvent.AdEventType.THIRD_QUARTILE ->
                dispatchAdEvent(PlayerEventType.adThirdQuartile, currentAdSlot?.let(::adModel))
            ImaAdEvent.AdEventType.SKIPPED -> {
                skipReportedFor = currentAdSlot
                dispatchAdEvent(PlayerEventType.adSkipped, currentAdSlot?.let(::adModel))
            }
            // The viewer tapped "Learn more" (the click-through); a tap elsewhere on the ad is TAPPED
            ImaAdEvent.AdEventType.CLICKED ->
                dispatchAdEvent(PlayerEventType.adClick, currentAdSlot?.let(::adModel))
            else -> Unit
        }
    }

    /** Forward from ImaAdsLoader.Builder.setAdErrorListener */
    fun onImaAdError(event: AdErrorEvent) {
        val error = event.error
        // The ad request itself failed before content played: IMA requests ads before content
        // starts, so this was the preroll request, and there is no ad schedule to signal it from
        val prerollRequestFailed = error.errorType == AdError.AdErrorType.LOAD &&
            currentAdSlot == null && !prerollScheduledSignalled &&
            (currentAdPlaybackState()?.adGroupCount ?: 0) == 0 && exoPlayer.contentPosition <= 0L
        if (prerollRequestFailed) {
            prerollScheduledSignalled = true
            val preroll = AdModel(tagUrl = adTagUrl, breakPosition = "preroll")
            dispatchAdEvent(PlayerEventType.prerollScheduled, preroll)
            dispatchAdEvent(PlayerEventType.prerollRequested, preroll)
        }
        val fallback = AdModel(tagUrl = adTagUrl, breakPosition = if (prerollRequestFailed) "preroll" else null)
        val model = (currentAdSlot?.let(::adModel) ?: fallback).copy(
            errorCode = error.errorCodeNumber.toString(),
            errorMessage = error.message,
            errorSource = "ima",
            errorFatal = true, // an IMA ad error ends that ad by contract
        )
        dispatchAdEvent(PlayerEventType.adError, model)
    }

    /**
     * Register on the HlsInterstitialsAdsLoader (addListener) so FastPix sees the asset-list
     * requests, responses and failures of HLS interstitials
     */
    val hlsInterstitialsListener = object : HlsInterstitialsAdsLoader.Listener {
        override fun onStop(mediaItem: MediaItem, adsId: Any, adPlaybackState: AdPlaybackState) {
            // Prepared again, the loader starts over: no list has loaded, and none is loading
            listStartedGroups.clear()
            pendingAssetLists.clear()
            assetListsLoading = 0
        }

        override fun onStart(mediaItem: MediaItem, adsId: Any, adViewProvider: AdViewProvider) {
            // Prepared again, the loader tries the failed breaks again. Not in onStop: that also runs
            // when content stops with an error at a failed break, and the viewer who then leaves
            // must still get its adError (QA's view 422337be)
            heldAdErrors.clear()
        }

        override fun onContentTimelineChanged(mediaItem: MediaItem, adsId: Any, hlsContentTimeline: Timeline) {
            if (hlsContentTimeline.isEmpty) return
            val window = hlsContentTimeline.getWindow(0, Timeline.Window())
            val manifest = window.manifest as? HlsManifest ?: return
            mapInterstitialGroups(manifest.mediaPlaylist)
            requestsAwaitingPlaylist.toList().also { requestsAwaitingPlaylist.clear() }
                .forEach { (group, index) -> dispatchAssetListRequest(group, index) }
            manifest.mediaPlaylist.interstitials.forEach { interstitial ->
                // Only an asset list is requested like an ad tag; an ad stream URI is the asset itself
                interstitial.assetListUri?.let {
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
            assetListsLoading++
            interstitialsAdsId = adsId
            listStartedGroups += adGroupIndex
            failedBeforeOpened -= adGroupIndex
            if (adGroupIndex in playedAdGroups) return
            // The break the player is already in (its list loads once the player is there) stays
            // open: holding it now would close it as if its ad had played
            if (currentAdSlot?.first != adGroupIndex) pendingAssetLists += adGroupIndex
            // A preroll's list starts loading before the playlist is reported: sent once it is
            if (assetListBreak(adGroupIndex, adIndexInAdGroup) == null) {
                requestsAwaitingPlaylist += adGroupIndex to adIndexInAdGroup
                return
            }
            dispatchAssetListRequest(adGroupIndex, adIndexInAdGroup)
        }

        override fun onAssetListLoadCompleted(
            mediaItem: MediaItem,
            adsId: Any,
            adGroupIndex: Int,
            adIndexInAdGroup: Int,
            assetList: HlsInterstitialsAdsLoader.AssetList,
            assetListJson: org.json.JSONObject,
        ) {
            assetListLoadEnded(adGroupIndex)
            if (adGroupIndex in playedAdGroups) return
            val adsReturned = assetList.assets.size
            val response = when (val model = assetListBreak(adGroupIndex, adIndexInAdGroup)) {
                null -> AdModel(responseCount = adsReturned)
                else -> model.copy(requestId = model.breakId, responseCount = adsReturned)
            }
            dispatchAdEvent(PlayerEventType.adResponse, response)
            assetListSettled(adGroupIndex)
        }

        override fun onAssetListLoadFailed(
            mediaItem: MediaItem,
            adsId: Any,
            adGroupIndex: Int,
            adIndexInAdGroup: Int,
            ioException: IOException?,
            cancelled: Boolean,
        ) {
            assetListLoadEnded(adGroupIndex)
            if (adGroupIndex in playedAdGroups) return
            if (!cancelled) {
                reportAssetListFailed(adGroupIndex, adIndexInAdGroup, ioException)
                reportAdError(adGroupIndex to adIndexInAdGroup, ioException, fatal = true)
            }
            assetListSettled(adGroupIndex)
        }

        override fun onPrepareError(
            mediaItem: MediaItem,
            adsId: Any,
            adGroupIndex: Int,
            adIndexInAdGroup: Int,
            exception: IOException,
        ) {
            reportAdError(adGroupIndex to adIndexInAdGroup, exception, fatal = false)
        }
    }

    /** adRequest for an asset list, described by the ad schedule or, before it exists, the playlist */
    private fun dispatchAssetListRequest(adGroupIndex: Int, adIndexInAdGroup: Int) {
        val request = when (val model = assetListBreak(adGroupIndex, adIndexInAdGroup)) {
            null -> null
            else -> model.copy(requestId = model.breakId)
        }
        dispatchAdEvent(PlayerEventType.adRequest, request)
        if (request?.breakPosition == "preroll") dispatchAdEvent(PlayerEventType.prerollRequested, request)
    }

    /**
     * requestFailed for an asset list, so its adRequest does not stay open (QA's view e570964d).
     * Media3 loads these lists outside the player's own load events. The adError can come much later,
     * at the break's cue, or never, when a later try loads the list. The URL has no query, like the
     * other ad URLs
     */
    private fun reportAssetListFailed(adGroupIndex: Int, adIndexInAdGroup: Int, exception: IOException?) {
        val uri = assetListBreak(adGroupIndex, adIndexInAdGroup)?.tagUrl?.let(Uri::parse)
        bandwidthDispatcher.onAssetListFailed(uri?.host, uri?.encodedPath, exception)
    }

    /** The break an asset list belongs to: from the ad schedule, or from the playlist before the schedule exists */
    private fun assetListBreak(adGroupIndex: Int, adIndexInAdGroup: Int): AdModel? =
        adModel(adGroupIndex to adIndexInAdGroup) ?: interstitialGroups.getOrNull(adGroupIndex)


    private fun assetListLoadEnded(adGroupIndex: Int) {
        assetListsLoading = (assetListsLoading - 1).coerceAtLeast(0)
        // Only another break's list can leave this one stuck: this break's own list just came
        // back, and the player's timeline shows it for a moment after this callback
        if (adGroupIndex == exoPlayer.currentAdGroupIndex) return
        // Once Media3's loader is idle again: a seek made while it still counts the ended load as
        // running schedules nothing, which is how the break got stuck in the first place
        dispatcherScope.launch(Dispatchers.Main) {
            delay(AD_RECOVERY_START_DELAY_MS)
            recoverUnresolvedAd()
        }
    }

    /**
     * Media3 loads one asset list at a time. A seek made while one loads (the next break's,
     * prefetched) can land in a later break whose list then never loads: when the load ends,
     * Media3 only looks for lists after the content position, which is the seek target, past that
     * break. The player then waits on the break's ad forever (QA's view 705ede4c). Seeking to the
     * same position again runs Media3's seek path, which does load the list of the break the
     * player sits in
     */
    private fun recoverUnresolvedAd() {
        if (isReleased || recoveringGroup != null || assetListsLoading > 0 || !exoPlayer.isPlayingAd) return
        val loader = interstitialsAdsLoader ?: return
        val state = currentAdPlaybackState() ?: return
        val group = exoPlayer.currentAdGroupIndex
        val ad = exoPlayer.currentAdIndexInAdGroup
        if (group !in 0 until state.adGroupCount) return
        val states = state.getAdGroup(group).states
        if (ad !in states.indices || states[ad] != AdPlaybackState.AD_STATE_UNAVAILABLE) return
        // Stuck only if Media3 never started its list. One that loaded may still show unavailable in
        // the player's timeline for a moment (QA's view c92a4fe7: the 40 s list reloaded for nothing)
        if (group in listStartedGroups) return
        // A few tries per break; after that the SDK's 30 s timeout reports the ad as failed to start
        val tries = recoveryTries.getOrElse(group) { 0 }
        if (tries >= AD_RECOVERY_MAX_TRIES) return
        recoveryTries[group] = tries + 1
        // ExoPlayer ignores a seek while an ad plays, and Media3 resets only a skipped group. So:
        // skip the group (the player steps onto content at the seek target), reset its asset list,
        // and seek to the break's cue. Media3 finds the reset list by position from there; a seek
        // to the target would be judged on the player's timeline, which still shows the group
        // skipped, and load nothing. After the break, one more seek returns to the target. The
        // break stays open throughout, as one break, and neither seek is reported
        Logger.log(TAG, "AD_RECOVERY: break at group $group has no asset list loading; reloading it")
        if (recoveryResumeMs == null) recoveryResumeMs = exoPlayer.contentPosition
        recoveringGroup = group
        recoveryJob = dispatcherScope.launch(Dispatchers.Main) {
            delay(AD_RECOVERY_MAX_MS)
            endRecovery("timed out")
        }
        loader.setWithSkippedAdGroup(group)
    }

    /** The recovery's next step, on each position change it causes */
    private fun continueRecovery(newPosition: Player.PositionInfo, reason: Int) {
        val group = recoveringGroup ?: return
        when {
            // On the viewer's target after the recovered break; it ends once content is ready
            recoveryResuming && recoverySeek && reason == Player.DISCONTINUITY_REASON_SEEK -> recoverySeek = false
            // The seek to the cue, before the player moves into the break
            recoverySeek && reason == Player.DISCONTINUITY_REASON_SEEK -> recoverySeek = false
            // Back in the break, its asset list now loading
            !recoveryResuming && newPosition.adGroupIndex == group -> endRecovery(null)
            // Stepped onto content: reset the group's asset list and seek to its cue
            !recoverySeek && !recoveryResuming && newPosition.adGroupIndex == C.INDEX_UNSET -> {
                val adsId = interstitialsAdsId
                val cueMs = breakCueMs(group)
                if (adsId == null || cueMs == null || interstitialsAdsLoader?.setWithAssetListReset(adsId, group) != true) {
                    endRecovery("asset list could not be reset")
                    return
                }
                recoverySeek = true
                exoPlayer.seekTo(cueMs)
            }
        }
    }

    /** Where break [group]'s cue sits in the content, in ms */
    private fun breakCueMs(group: Int): Long? {
        val timeline = exoPlayer.currentTimeline
        if (timeline.isEmpty) return null
        val period = timeline.getPeriod(exoPlayer.currentPeriodIndex, Timeline.Period())
        val state = period.adPlaybackState
        if (group !in 0 until state.adGroupCount) return null
        val timeUs = state.getAdGroup(group).timeUs
        if (timeUs == C.TIME_END_OF_SOURCE) return null
        return (timeUs + period.positionInWindowUs) / 1000
    }

    /**
     * The recovered break ended: content would resume at its cue, behind where the viewer seeked
     * to, so seek on to that point. True when that seek was made
     */
    private fun resumeAfterRecovery(group: Int): Boolean {
        val resumeMs = recoveryResumeMs ?: return false
        recoveryResumeMs = null
        if (recoveryTries[group] == null) return false
        recoveringGroup = group
        recoveryResuming = true
        recoverySeek = true
        recoveryJob?.cancel()
        recoveryJob = dispatcherScope.launch(Dispatchers.Main) {
            delay(AD_RECOVERY_MAX_MS)
            endRecovery("content still loading after the break")
        }
        exoPlayer.seekTo(resumeMs)
        return true
    }

    /** Ends the recovery; [failure] says why it did not return into the break, which then closes */
    private fun endRecovery(failure: String?) {
        if (recoveringGroup == null) return
        failure?.let { Logger.log(TAG, "AD_RECOVERY: $it") }
        val group = recoveringGroup
        val resumed = recoveryResuming
        recoveringGroup = null
        recoverySeek = false
        recoveryResuming = false
        recoveryJob?.cancel()
        recoveryJob = null
        syncAdState()
        // Back on content after the break, by the resume seek or because it timed out
        if (resumed) {
            if (exoPlayer.playbackState == Player.STATE_BUFFERING && exoPlayer.playWhenReady) {
                // Still loading at the viewer's target: a stall like any other from here, so that
                // buffered and playing follow once it loads
                isBuffering = true
                dispatchBufferingEvent()
            } else {
                watchContentResume()
            }
            return
        }
        // Back in the break: check its list really started, or try again
        if (failure == null && group != null) {
            recoveryJob = dispatcherScope.launch(Dispatchers.Main) {
                delay(AD_RECOVERY_VERIFY_MS)
                if (!isReleased && group !in listStartedGroups) recoverUnresolvedAd()
            }
        }
    }

    /** The asset list for [adGroupIndex] came back or failed: a break held for it can start now */
    private fun assetListSettled(adGroupIndex: Int) {
        pendingAssetLists -= adGroupIndex
        syncAdState()
    }

    /** Fills [interstitialGroups] from the playlist the way Media3 builds its ad groups */
    private fun mapInterstitialGroups(playlist: HlsMediaPlaylist) {
        val startUs = playlist.startTimeUs
        val endUs = startUs + playlist.durationUs
        fun resolvedStartUs(interstitial: HlsMediaPlaylist.Interstitial) = when {
            interstitial.cue.contains(HlsMediaPlaylist.Interstitial.CUE_TRIGGER_PRE) -> startUs
            interstitial.cue.contains(HlsMediaPlaylist.Interstitial.CUE_TRIGGER_POST) -> endUs
            else -> interstitial.startDateUnixUs
        }
        interstitialGroups.clear()
        playlist.interstitials
            .groupBy(::resolvedStartUs)
            .toSortedMap()
            .forEach { (groupStartUs, interstitials) ->
                val first = interstitials.first()
                val position = when {
                    groupStartUs <= startUs -> "preroll"
                    groupStartUs >= endUs -> "postroll"
                    else -> "midroll"
                }
                interstitialGroups += AdModel(
                    breakId = first.id,
                    breakPosition = position,
                    timeOffset = ((groupStartUs - startUs) / 1000).coerceAtLeast(0),
                    tagUrl = first.assetListUri?.toString(),
                    adSystem = first.clientDefinedAttributes
                        .firstOrNull { it.name == "X-AD-SYSTEM" && it.type != HlsMediaPlaylist.ClientDefinedAttribute.TYPE_DOUBLE }
                        ?.textValue?.takeIf { it.isNotBlank() },
                )
            }
    }

    private fun reportAdError(slot: Pair<Int, Int>, exception: IOException?, fatal: Boolean) {
        val httpCode = (exception as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        // From the playlist when the player has no ad schedule yet: offline, a pre-roll's list fails
        // before it does, and held as a break of unknown position it was later dropped, the break
        // then showing as an adPlay with no adError
        val model = (assetListBreak(slot.first, slot.second) ?: AdModel()).copy(
            errorCode = httpCode?.toString() ?: exception?.javaClass?.simpleName,
            errorMessage = exception?.message,
            errorSource = "media3-hls",
            errorFatal = fatal,
        )
        val reached = exoPlayer.isPlayingAd && exoPlayer.currentAdGroupIndex == slot.first
        if (reached || currentAdSlot?.first == slot.first || model.breakPosition == "preroll") {
            // The asset list failed for a break not opened yet: the SDK reports it as a failed break
            if (fatal && currentAdSlot?.first != slot.first) failedBeforeOpened += slot.first
            dispatchAdEvent(PlayerEventType.adError, model)
            return
        }
        Logger.log(TAG, "AD_ERROR_HELD: ${model.breakId} failed before its cue")
        heldAdErrors[slot] = model
        if (heldAdErrorsJob?.isActive == true) return
        heldAdErrorsJob = dispatcherScope.launch(Dispatchers.Main) {
            while (heldAdErrors.isNotEmpty() && !isReleased) {
                delay(HELD_AD_ERROR_CHECK_MS)
                if (exoPlayer.isPlaying && !exoPlayer.isPlayingAd && !isSeeking) reportReachedFailures(ended = false)
            }
        }
    }

    /**
     * Sends the held failure of the break content has just gone past. Only the last break crossed
     * counts, as the player plays only that one. A moment past the cue, because content that also
     * failed to load stops right at it, and the retry then plays the break
     */
    private fun reportReachedFailures(ended: Boolean, pastCueMs: Long = HELD_AD_ERROR_PAST_CUE_MS) {
        if (heldAdErrors.isEmpty()) return
        val state = currentAdPlaybackState() ?: return
        val position = exoPlayer.contentPosition
        val last = (0 until state.adGroupCount).lastOrNull { group ->
            val cue = breakCueMs(group)
            if (cue == null) ended else cue + pastCueMs <= position
        } ?: return
        val failed = heldAdErrors.entries.firstOrNull { (slot, _) ->
            slot.first == last && state.getAdGroup(last).states.all { it == AdPlaybackState.AD_STATE_ERROR }
        }?.value
        heldAdErrors.keys.removeAll { it.first <= last }
        if (failed == null) return
        failedAdGroups += last
        dispatchAdEvent(PlayerEventType.adError, failed)
    }

    /**
     * Turns the player's ad position into ad events: a new ad group opens a break, each ad in it
     * is an attempt, and leaving the group closes the break. An ad that ran into the next period
     * played to its end; one left any other way (skipped, seeked past) did not
     */
    private fun syncAdState() {
        if (isReleased || recoveringGroup != null) return
        // A break whose asset list is still loading has not started: Media3 moves onto it while it
        // waits, but the ads are not known until the list comes back (Web: adRequest, adResponse,
        // then adBreakStart)
        val slot = if (exoPlayer.isPlayingAd && exoPlayer.currentAdGroupIndex !in pendingAssetLists &&
            exoPlayer.currentAdGroupIndex !in failedBeforeOpened
        ) {
            exoPlayer.currentAdGroupIndex to exoPlayer.currentAdIndexInAdGroup
        } else {
            null
        }
        val previous = currentAdSlot
        if (slot == previous) return
        // Prepared again after an error inside this break: the player sits on its first ad until the
        // asset list is back, then goes on with the ad it stopped in (see PlayedBreaksAdsLoader)
        if (slot != null && slot.first == previous?.first && adState(slot) == AdPlaybackState.AD_STATE_UNAVAILABLE) return
        currentAdSlot = slot
        val reason = lastDiscontinuityReason
        lastDiscontinuityReason = null

        previous?.let { leaveAd(it, next = slot, reason = reason) }
        slot?.let { enterAd(it, previous = previous) }
    }

    /** Leaving the ad at [slot]: it ended if it ran out on its own, and the break closes unless [next] is in it */
    private fun leaveAd(slot: Pair<Int, Int>, next: Pair<Int, Int>?, reason: Int?) {
        stopQuartiles()
        cancelAdStart()
        // Already reported with adError. The player leaves a failed ad as if it had played out or been skipped
        val failed = adState(slot) == AdPlaybackState.AD_STATE_ERROR
        // Skipped through the player (HLS interstitials: HlsInterstitialsAdsLoader.skipCurrentAd).
        // Media3 can leave the ad before it reports the skip transition, so the ad's own state is read too
        val skipped = !failed &&
            (reason == Player.DISCONTINUITY_REASON_SKIP || adState(slot) == AdPlaybackState.AD_STATE_SKIPPED)
        if (skipped) {
            // IMA reports its own skip, already sent
            if (skipReportedFor != slot) dispatchAdEvent(PlayerEventType.adSkipped, adModel(slot))
            if (resumeAfterSkip == slot) {
                // Skipped while paused: playback resumes. play is sent now, inside the break, so
                // the break does not end paused; the player's own play that follows is a repeat
                dispatchPlayEvent()
                exoPlayer.play()
            }
        } else if (!failed && reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
            dispatchAdEvent(PlayerEventType.adEnded, adModel(slot))
        } else if (!failed && reason != null) {
            // Left by a seek or a skip; an ad the source already reported as skipped is unaffected
            dispatchAdEvent(PlayerEventType.adCanceled, adModel(slot))
        }
        if (resumeAfterSkip == slot) resumeAfterSkip = null
        if (next?.first != slot.first) {
            val model = adModel(slot)
            dispatchAdEvent(PlayerEventType.adBreakEnd, model)
            playedAdGroups += slot.first
            // Every ad failed and was reported: a retry after a playback error must not start it again
            val states = currentAdPlaybackState()?.takeIf { slot.first < it.adGroupCount }?.getAdGroup(slot.first)?.states
            if (states != null && states.isNotEmpty() && states.all { it == AdPlaybackState.AD_STATE_ERROR }) failedAdGroups += slot.first
            // After a finished or skipped postroll only the content's ended is left; a seek out of
            // it is the viewer moving, and plays on as usual
            endingAfterPostroll = next == null && model?.breakPosition == "postroll" &&
                (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION || skipped || failed)
        }
        if (next == null && variantChangeAfterAd) {
            variantChangeAfterAd = false
            dispatchVariantChangeEvent()
        }
        // A break the recovery reloaded: return to where the viewer seeked to
        if (next == null && resumeAfterRecovery(slot.first)) return
        if (next == null && !endingAfterPostroll) watchContentResume()
    }

    /**
     * Content is back after an ad break. If it stalls first, buffered then playing follow as usual;
     * if Media3 rolls straight into it, the player's state never changes and nothing would mark
     * content as playing again, so playing is sent once content is seen running
     */
    private fun watchContentResume() {
        cancelContentResume()
        contentResumeJob = dispatcherScope.launch(Dispatchers.Main) {
            delay(CONTENT_RESUME_CHECK_MS)
            val running = exoPlayer.isPlaying && !exoPlayer.isPlayingAd &&
                exoPlayer.playbackState == Player.STATE_READY
            if (!isReleased && running && !isBuffering && !isSeeking) dispatchContentResumed()
        }
    }

    private fun cancelContentResume() {
        contentResumeJob?.cancel()
        contentResumeJob = null
    }

    /** The adapter's state is still the ad's playing, so the transition guard would refuse this one */
    private fun dispatchContentResumed() {
        if (fastPixDataSDK?.isInitialized() == false) return
        currentEventState = PlayerEvent.PLAYING
        Logger.log(TAG, "PLAYER_EVENT: playing (content resumed after the ad break)")
        schedulePulseEvents()
        flushImaPlay()
        fastPixDataSDK?.dispatchEvent(PlayerEventType.playing)
    }

    /** Seconds into an HLS interstitial ad after which it can be skipped; null for IMA (it reports its own) */
    private fun interstitialSkipOffsetSec(group: AdPlaybackState.AdGroup, adIndex: Int): Double? {
        if (adTagUrl != null) return null
        return InterstitialSkip.window(group, adIndex, exoPlayer.currentManifest).offsetMs / 1000.0
    }

    /** The ad's state in the player's ad schedule (AdPlaybackState.AD_STATE_*), or null when unknown */
    private fun adState(slot: Pair<Int, Int>): Int? {
        val timeline = exoPlayer.currentTimeline
        if (timeline.isEmpty) return null
        val adPlaybackState = timeline.getPeriod(exoPlayer.currentPeriodIndex, Timeline.Period()).adPlaybackState
        if (slot.first >= adPlaybackState.adGroupCount) return null
        return adPlaybackState.getAdGroup(slot.first).states.getOrNull(slot.second)
    }

    /** Entering the ad at [slot]: a new ad group opens a break, and every ad is an attempt */
    private fun enterAd(slot: Pair<Int, Int>, previous: Pair<Int, Int>?) {
        val model = adModel(slot)
        if (previous?.first != slot.first) {
            dispatchAdEvent(PlayerEventType.adBreakStart, model)
            // A single-asset break makes no asset-list request, so the preroll request is signalled here too
            if (model?.breakPosition == "preroll") dispatchAdEvent(PlayerEventType.prerollRequested, model)
            // Ads of this break that failed while it was loading ahead, unless a later try loaded them
            heldAdErrors.filterKeys { it.first == slot.first && adState(it) == AdPlaybackState.AD_STATE_ERROR }
                .values.forEach { dispatchAdEvent(PlayerEventType.adError, it) }
            heldAdErrors.keys.removeAll { it.first <= slot.first }
        }
        if (adTagUrl != null && imaAdFor(slot) == null) holdImaPlay(slot) else dispatchAdEvent(PlayerEventType.adPlay, model)
        watchQuartiles(slot)
        // A seek that lands in a break (Media3 plays the midroll it skipped) ends here, as the SDK
        // ends it at adBreakStart. Left open, the ad loading would go unreported (no buffering is
        // sent during a seek), and an ad that never loads would leave the view looking like playback
        if (isSeeking) {
            isSeeking = false
            dispatchSeekedEvent()
            // Only while it is set to play: after a seek made while paused, the viewer's play is next
            if (exoPlayer.playWhenReady && exoPlayer.playbackState == Player.STATE_BUFFERING && !isBuffering) {
                isBuffering = true
                dispatchBufferingEvent()
            }
        }
        // An ad that starts while playback is already running is on screen at once. Media3 rolls
        // from one ad of a pod into the next without a new playing event or a new first frame, so
        // this is the only impression signal the second and later ads of a pod get
        if (exoPlayer.isPlaying) whenAdMoves { dispatchAdEvent(PlayerEventType.adImpression, model) }
    }

    /**
     * Runs [action] once the ad now playing is seen moving. Media3 reports an ad playing, and its
     * first frame, before its position starts to advance: about 100 ms on most devices, but 0.5 to
     * 0.9 s on some (QA's OnePlus), and the ad's frames start moving only then. Outside an ad it
     * runs at once. If the ad stops (paused, stalled) or is left first, it never runs: the next
     * playing brings the ad's start again
     */
    private fun whenAdMoves(action: () -> Unit) {
        val slot = currentAdSlot
        if (slot == null || !exoPlayer.isPlayingAd) {
            action()
            return
        }
        pendingAdStart += action
        if (adStartJob?.isActive == true) return
        val from = exoPlayer.currentPosition
        val startedAt = System.currentTimeMillis()
        adStartJob = dispatcherScope.launch(Dispatchers.Main) {
            while (true) {
                delay(AD_MOVE_CHECK_MS)
                if (isReleased || currentAdSlot != slot || !exoPlayer.isPlaying) {
                    pendingAdStart.clear()
                    return@launch
                }
                // Past the limit it is sent anyway, as before, rather than never
                if (exoPlayer.currentPosition > from || System.currentTimeMillis() - startedAt >= AD_MOVE_MAX_WAIT_MS) break
            }
            val actions = pendingAdStart.toList()
            pendingAdStart.clear()
            actions.forEach { it() }
        }
    }

    /** IMA's ad for [slot]: its pod at the same break time, and its position in that pod */
    private fun imaAdFor(slot: Pair<Int, Int>): Ad? {
        val ad = currentImaAd ?: return null
        val info = ad.adPodInfo ?: return null
        val state = currentAdPlaybackState() ?: return null
        if (slot.first !in 0 until state.adGroupCount || info.adPosition - 1 != slot.second) return null
        val timeUs = state.getAdGroup(slot.first).timeUs
        // IMA's pod time offset is in seconds, -1 for the postroll
        val samePod = if (timeUs == C.TIME_END_OF_SOURCE) info.timeOffset < 0 else
            info.timeOffset >= 0 && abs(info.timeOffset * 1_000_000 - timeUs) < 1_000_000
        return ad.takeIf { samePod }
    }

    private fun holdImaPlay(slot: Pair<Int, Int>) {
        flushImaPlay()
        heldImaPlay = slot
        heldImaPlayJob = dispatcherScope.launch(Dispatchers.Main) {
            delay(IMA_DETAILS_MAX_WAIT_MS)
            flushImaPlay()
        }
    }

    /** Sends the held adPlay, with whatever IMA has described by now */
    private fun flushImaPlay() {
        val slot = heldImaPlay ?: return
        heldImaPlay = null
        heldImaPlayJob?.cancel()
        heldImaPlayJob = null
        dispatchAdEvent(PlayerEventType.adPlay, adModel(slot))
    }

    private fun cancelAdStart() {
        adStartJob?.cancel()
        adStartJob = null
        pendingAdStart.clear()
    }

    /**
     * IMA's ad response: Media3 builds the ad schedule from it, so the first schedule with breaks
     * after the request is the response arriving (Web's adResponse; IMA's AdsManagerLoadedEvent is
     * not exposed by ImaAdsLoader). The count is the ads it returned, when IMA knows them all;
     * with VMAP each break's ads are fetched later, so it is left out. HLS interstitials report
     * theirs from the asset list instead
     */
    private fun signalImaResponse() {
        if (adTagUrl == null || imaResponseSignalled) return
        val state = currentAdPlaybackState()?.takeIf { it.adGroupCount > 0 } ?: return
        imaResponseSignalled = true
        val counts = (0 until state.adGroupCount).map { state.getAdGroup(it).count }
        val adsReturned = counts.takeIf { c -> c.all { it >= 0 } }?.sum()
        dispatchAdEvent(PlayerEventType.adResponse, AdModel(tagUrl = adTagUrl, responseCount = adsReturned))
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
        // IMA leaves the count unset (-1) until it knows the pod's size
        val durationsUs = group.durationsUs.take(group.count.coerceAtLeast(0))
        val breakDurationMs = durationsUs
            .takeIf { it.isNotEmpty() && it.all { d -> d != C.TIME_UNSET && d > 0 } }
            ?.sum()?.div(1000)
        // Only the IMA ad that is this one: IMA describes the next ad before Media3 reaches it
        val ima = imaAdFor(slot)
        return AdModel(
            adId = ima?.adId,
            creativeId = ima?.creativeId,
            advertiserName = ima?.advertiserName,
            dealId = ima?.dealId,
            // IMA's from the VAST; an HLS interstitial's is when its skip button appears
            skipTimeOffset = ima?.skipTimeOffset?.takeIf { it >= 0 }
                ?: interstitialSkipOffsetSec(group, adIndex),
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
        flushImaPlay()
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
        bandWidthModel.requestStart = chunkDownloadData?.requestStart?.takeIf { it > 0 }
        bandWidthModel.requestResponseStart = chunkDownloadData?.requestResponseStart?.takeIf { it > 0 }
        bandWidthModel.requestResponseEnd = chunkDownloadData?.requestResponseEnd?.takeIf { it > 0 }
        bandWidthModel.requestBytesLoaded = chunkDownloadData?.requestBytesLoaded?.takeIf { it > 0 }
        bandWidthModel.requestLabeledBitrate = chunkDownloadData?.requestLabeledBitrate?.takeIf { it > 0 }
        return bandWidthModel
    }

    fun release() {
        Logger.log(
            TAG,
            "onPlayerRelease(): begin playerInstanceId=$playerInstanceId videoId=${videoIdForLogs ?: "none"}"
        )
        // Content reached a break whose ads failed to load and stopped there (the network was off),
        // and the viewer left before a retry could play it: the break failed, so it is reported
        // now, before viewCompleted (QA's view 422337be). A retry that loaded it would have
        // cleared the held failure
        try {
            reportReachedFailures(ended = false, pastCueMs = 0L)
        } catch (e: Exception) {
            Log.e(TAG, "Held ad failures not reported: ${e.message}")
        }
        isReleased = true
        recoveryJob?.cancel()
        heldAdErrorsJob?.cancel()
        heldAdErrors.clear()
        failedBeforeOpened.clear()
        recoveringGroup = null
        cancelPulseEvent()
        stopQuartiles()
        cancelContentResume()
        cancelAdStart()
        heldImaPlayJob?.cancel()
        heldImaPlay = null
        if (fastPixDataSDK != null) {
            FastPixAnalytics.release()
        }
        mimeType = null
        frameRate = null
        declaredFrameRate = null
        playerCodec = null
        currentEventState = null
        pausedByViewer = false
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
        /** When the load began: Media3 calls onLoadStarted as the download starts */
        var requestStart: Long = 0,
        /** When the response started arriving (its first byte), from [RequestTiming]; null without it */
        var requestResponseStart: Long? = null,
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
                requestStart = System.currentTimeMillis(),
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
            loadData.requestStart = System.currentTimeMillis()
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
            loadData.requestCancel = cancelReason(loadData.requestType)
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

    /** The cancel reason for what was being loaded, so a playlist abort isn't reported as a segment abort */
    private fun cancelReason(requestType: String?): String = when (requestType) {
        "manifest" -> "PlaylistLoadAborted"
        "video_init", "audio_init" -> "InitSegmentLoadAborted"
        "media" -> "FragLoadAborted"
        else -> "LoadAborted"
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

        /** Sent whatever the per-segment limit, since each one closes an adRequest */
        fun onAssetListFailed(host: String?, path: String?, e: IOException?) {
            dispatchRequestFailed(
                ChunkDownloadData(
                    requestResponseEnd = System.currentTimeMillis(),
                    requestUrl = path,
                    requestHostName = host,
                    requestType = "manifest",
                    requestError = e?.toString(),
                    requestErrorCode = -1,
                    requestErrorText = e?.message,
                )
            )
        }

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
            segmentMimeType: String,
            responseStartMs: Long? = null
        ) {
            val loadData: ChunkDownloadData? = currentBandwidthMetric().onLoadCompleted(
                loadTaskId,
                segmentUrl,
                bytesLoaded,
                trackFormat
            )
            if (loadData != null) {
                loadData.requestResponseStart = responseStartMs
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

    /**
     * HLS interstitials have no ad SDK to report quartiles, so they are read from the player: while
     * the ad at [slot] plays, its position against its own duration crosses 25, 50 and 75%, and
     * each is sent once. With IMA (an ad tag was requested) IMA's own quartile events are used
     */
    private fun watchQuartiles(slot: Pair<Int, Int>) {
        stopQuartiles()
        if (adTagUrl != null) return
        quartileJob = dispatcherScope.launch(Dispatchers.Main) {
            var sent = 0
            while (sent < AD_QUARTILES.size && !isReleased && currentAdSlot == slot) {
                val durationMs = exoPlayer.duration.takeIf { exoPlayer.isPlayingAd && it != C.TIME_UNSET && it > 0 }
                    ?: adModel(slot)?.assetDuration
                var waitMs = QUARTILE_CHECK_INTERVAL_MS
                if (durationMs != null && exoPlayer.isPlayingAd) {
                    val positionMs = exoPlayer.currentPosition
                    val fraction = positionMs.toDouble() / durationMs
                    while (sent < AD_QUARTILES.size && fraction >= AD_QUARTILES[sent].first) {
                        dispatchAdEvent(AD_QUARTILES[sent].second, adModel(slot))
                        sent++
                    }
                    // Wake exactly when the next quartile is due, not on the next fixed tick, which
                    // sent every quartile up to a tick late
                    AD_QUARTILES.getOrNull(sent)?.let { (next, _) ->
                        val dueInMs = (next * durationMs).toLong() - positionMs
                        if (exoPlayer.isPlaying) waitMs = dueInMs.coerceIn(QUARTILE_MIN_WAIT_MS, QUARTILE_CHECK_INTERVAL_MS)
                    }
                }
                delay(waitMs)
            }
        }
    }

    private fun stopQuartiles() {
        quartileJob?.cancel()
        quartileJob = null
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

        /**
         * The longest wait between checks of an interstitial's progress. Close to a quartile the check
         * is timed to it instead, so a quartile is sent within a few ms
         */
        private const val QUARTILE_CHECK_INTERVAL_MS = 250L
        private const val QUARTILE_MIN_WAIT_MS = 5L
        /** How often a playing ad is checked for its position starting to move */
        private const val AD_MOVE_CHECK_MS = 15L
        /** An ad still not moving after this long has its start sent anyway */
        private const val AD_MOVE_MAX_WAIT_MS = 3_000L
        /** How long reloading a stuck break's asset list may take to return into the break */
        private const val AD_RECOVERY_MAX_MS = 3_000L
        /** Wait after another break's list ends before checking for a stuck break, for Media3's loader to go idle */
        private const val AD_RECOVERY_START_DELAY_MS = 300L
        /** How long after a recovery its break's asset list must have started loading */
        private const val AD_RECOVERY_VERIFY_MS = 1_000L
        private const val AD_RECOVERY_MAX_TRIES = 3
        private const val HELD_AD_ERROR_CHECK_MS = 100L
        private const val HELD_AD_ERROR_PAST_CUE_MS = 500L
        /** IMA describes its ad within ~50 ms of Media3 starting it; an adPlay is not held longer than this */
        private const val IMA_DETAILS_MAX_WAIT_MS = 1_000L
        /**
         * Media3 reports a stall on returning to content within a few ms; this is past it, and short
         * enough that playing lands when content resumes (at 300 ms the playhead was ~500 ms on)
         */
        private const val CONTENT_RESUME_CHECK_MS = 100L
        private val AD_QUARTILES = listOf(
            0.25 to PlayerEventType.adFirstQuartile,
            0.50 to PlayerEventType.adMidpoint,
            0.75 to PlayerEventType.adThirdQuartile,
        )
        private const val REQUEST_CANCELLED = "requestCanceled"
        private const val REQUEST_COMPLETED = "requestCompleted"
    }
}