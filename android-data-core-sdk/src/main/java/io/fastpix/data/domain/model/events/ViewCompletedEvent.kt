package io.fastpix.data.domain.model.events

import io.fastpix.data.domain.SDKConfiguration
import io.fastpix.data.domain.tracking.RenditionTracker
import io.fastpix.data.di.DependencyContainer
import io.fastpix.data.scalingTracker
import io.fastpix.data.utils.Utils
import io.fastpix.data.domain.tracking.AdTracker
import io.fastpix.data.domain.tracking.PlaybackTracker
import io.fastpix.data.domain.tracking.PlayerViewCounter
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
class ViewCompletedEvent(
    @SerialName("wsid") override var workSpaceId: String? = null,
    @SerialName("veid") override var viewId: String? = null,
    @SerialName("vesqnu") override var viewSequenceNumber: String? = null,
    @SerialName("plsqnu") override var playerSequenceNumber: Int? = null,
    @SerialName("bedn") override var beaconDomain: String? = null,
    @SerialName("plphti") override var playheadTime: Int? = null,
    @SerialName("vitp") override var viewerTimeStamp: Long? = null,
    @SerialName("plinid") override var playerInstanceId: String? = null,
    @SerialName("vewati") override var viewWatchTime: String? = null,
    @SerialName("vicity") override var connectionType: String? = null,
    @SerialName("evna") override var eventName: String? = null,
    @SerialName("plisfl") override var isPlayerFullScreen: String? = null,
    @SerialName(TRACKED_FIELDS) override var trackedFields: JsonObject? = null,
    @SerialName("vectpbti") var videoContentPlaybackTime: String? = null,
    @SerialName("vetlctpbti") var viewTotalContentPlayBackTime: String? = null,
    @SerialName("verbdu") var viewRebufferDuration: String? = null,
    @SerialName("verbfq") var viewBufferFrequency: String? = null,
    @SerialName("verbpg") var viewBufferPercentage: String? = null,
    @SerialName("vemauppg") var viewMaxUpScalePercentage: Double? = null,
    @SerialName("vemadopg") var viewMaxDownScalePercentage: Double? = null,
    @SerialName("vetlug") var viewTotalUpScaling: Double? = null,
    @SerialName("vetldg") var viewTotalDownScaling: Double? = null,
    @SerialName("vdsodu") var videoDuration: String? = null,
    @SerialName("plwt") var playerWidth: String? = null,
    @SerialName("plht") var playerHeight: String? = null,
    @SerialName("rqvdwt") var videoWidth: String? = null,
    @SerialName("rqvdht") var videoHeight: String? = null,
    @SerialName("apna") var hostApplicationName: String? = null,
    @SerialName("apvn") var hostApplicationVersion: String? = null,
    @SerialName("paty") var pageType: String? = null,
    @SerialName("ctid") var contentId: String? = null,
    @SerialName("deid") var deviceId: String? = null,
    @SerialName("vipk") var viewerPlan: String? = null,
    @SerialName("vipkcg") var viewerPlanCategory: String? = null,
    @SerialName("vipkss") var viewerPlanStatus: String? = null,
    @SerialName("vitzna") var viewerTimezoneName: String? = null,
    @SerialName("vicisf") var viewerConnectionSpeed: String? = null,
    @SerialName("videor") var viewerDeviceOrientation: String? = null,
    @SerialName("vdsodn") var videoSourceDomain: String? = null,
    @SerialName("plpo") var playerPoster: String? = null,
    @SerialName("vdbd") var videoBrand: String? = null,
    @SerialName("vdaf") var videoAffiliate: String? = null,
    @SerialName("vdcwid") var videoCreatorId: String? = null,
    @SerialName("vddc") var videoDescription: String? = null,
    @SerialName("vdmets") var videoMediaTags: String? = null,
    @SerialName("vdcc") var declaredVideoCodec: String? = null,
    @SerialName("vdaocc") var declaredAudioCodec: String? = null,
    @SerialName("vddyrgty") var videoDynamicRangeType: String? = null,
    @SerialName("vedmle") var viewDrmLevel: String? = null,
    @SerialName("vecnegpf") var viewCdnEdgePop: String? = null,
    @SerialName("vernufco") var viewRenditionUpshiftCount: Int? = null,
    @SerialName("verndsco") var viewRenditionDownshiftCount: Int? = null,
    @SerialName("velarnchti") var viewLastRenditionChangedTime: Long? = null,
    @SerialName("vepudu") var viewPausedDuration: Long? = null,
    @SerialName("vectpudu") var viewContentPausedDuration: Long? = null,
    @SerialName("vepyco") var viewPlayedCount: Int? = null,
    @SerialName("veevco") var viewEventCount: Int? = null,
    @SerialName("velarbstti") var viewLastRebufferStartTime: Long? = null,
    @SerialName("vepbfa") var viewPlaybackFailed: Boolean? = null,
    @SerialName("vepbbuxc") var viewPlaybackBusinessException: Boolean? = null,
    @SerialName("vespbuxc") var viewStartupBusinessException: Boolean? = null,
    /** player_view_count: the views started on this player, this one included */
    @SerialName("plveco") var playerViewCount: Int? = null,
) : BaseEvent

object ViewCompletedEventBuilder {
    fun build(
        configService: SDKConfiguration,
        playheadTimeOverride: Int? = null
    ): ViewCompletedEvent {
        val sdkStateService = DependencyContainer.getSDKStateService()
        val eventDataCalculator = DependencyContainer.getEventDataCalculator()
        val deviceInfoUtility = DependencyContainer.getDeviceInfoUtility()
        val base = BaseEventFactory.create(configService)
        AdTracker.onViewEnd()
        PlaybackTracker.onViewEnd()
        // A content stall still open (the viewer left while it loaded) counts up to here, as an
        // open pause does. An ad's stall is the ad's, closed by AdTracker.onViewEnd
        eventDataCalculator.onBufferedEvent()
        val playback = PlaybackTracker.summary()
        val switches = RenditionTracker.switches(configService)
        val playheadTime = playheadTimeOverride ?: base.playheadTime
        scalingTracker.calculateScalingForCurrentInterval((playheadTime?.toLong() ?: 0))

        return ViewCompletedEvent(
            workSpaceId = base.workSpaceId,
            viewId = base.viewId,
            viewSequenceNumber = base.viewSequenceNumber,
            playerSequenceNumber = base.playerSequenceNumber,
            beaconDomain = base.beaconDomain,
            playheadTime = playheadTime,
            viewerTimeStamp = base.viewerTimeStamp,
            playerInstanceId = base.playerInstanceId,
            viewWatchTime = base.viewWatchTime,
            connectionType = base.connectionType,
            isPlayerFullScreen = base.isPlayerFullScreen,
            playerViewCount = PlayerViewCounter.count.takeIf { it > 0 },
            eventName = "viewCompleted",
            videoContentPlaybackTime = scalingTracker.totalPlaybackTime.toString(),
            viewTotalContentPlayBackTime = scalingTracker.totalPlaybackTime.toString(),
            viewRebufferDuration = eventDataCalculator.calculateRebufferDuration(),
            viewBufferFrequency = eventDataCalculator.calculateBufferFrequency(),
            viewBufferPercentage = eventDataCalculator.calculateBufferPercentage(),
            viewMaxUpScalePercentage = scalingTracker.currentMaxUpscale,
            viewMaxDownScalePercentage = scalingTracker.currentMaxDownscale,
            viewTotalUpScaling = scalingTracker.totalUpscalingTimeWeighted,
            viewTotalDownScaling = scalingTracker.totalDownscalingTimeWeighted,
            videoDuration = sdkStateService.sdkState.value.playerListener?.sourceDuration()
                ?.toString(),
            playerWidth = sdkStateService.sdkState.value.playerListener?.playerWidth()
                ?.toString(),
            playerHeight = sdkStateService.sdkState.value.playerListener?.playerHeight()
                ?.toString(),
            videoWidth = sdkStateService.sdkState.value.playerListener?.videoSourceWidth()
                ?.toString(),
            videoHeight = sdkStateService.sdkState.value.playerListener?.videoSourceHeight()
                ?.toString(),
            hostApplicationName = configService.applicationData?.applicationName,
            hostApplicationVersion = configService.applicationData?.applicationVersion,
            pageType = configService.applicationData?.pageType,
            contentId = configService.applicationData?.contentId,
            deviceId = configService.applicationData?.deviceId,
            viewerPlan = configService.viewerData?.viewerPlan,
            viewerPlanCategory = configService.viewerData?.viewerPlanCategory,
            viewerPlanStatus = configService.viewerData?.viewerPlanStatus,
            viewerTimezoneName = deviceInfoUtility.getTimezoneName(),
            viewerConnectionSpeed = deviceInfoUtility.getConnectionSpeed(),
            viewerDeviceOrientation = deviceInfoUtility.getDeviceOrientation(),
            playerPoster = configService.playerData?.playerPoster,
            videoSourceDomain = Utils.getSourceDomain(
                configService.videoData?.videoSourceUrl
                    ?: sdkStateService.sdkState.value.playerListener?.sourceUrl()
            ),
            videoBrand = configService.videoData?.videoBrand,
            videoAffiliate = configService.videoData?.videoAffiliate,
            videoCreatorId = configService.videoData?.videoCreatorId,
            videoDescription = configService.videoData?.videoDescription,
            videoMediaTags = configService.videoData?.videoMediaTags,
            declaredVideoCodec = configService.videoData?.videoCodec,
            declaredAudioCodec = configService.videoData?.videoAudioCodec,
            videoDynamicRangeType = configService.videoData?.videoDynamicRangeType,
            viewDrmLevel = configService.videoData?.videoDrmLevel,
            viewCdnEdgePop = configService.videoData?.videoCdnEdgePop,
            viewRenditionUpshiftCount = switches?.upshiftCount,
            viewRenditionDownshiftCount = switches?.downshiftCount,
            viewLastRenditionChangedTime = switches?.lastChangedTime
        ).apply {
            viewPausedDuration = playback.pausedDuration
            viewContentPausedDuration = playback.contentPausedDuration
            viewPlayedCount = playback.playedCount
            viewEventCount = playback.eventCount
            viewLastRebufferStartTime = playback.lastRebufferStartTime
            viewPlaybackFailed = playback.errors.playbackFailed
            viewPlaybackBusinessException = playback.errors.playbackBusinessException
            viewStartupBusinessException = playback.errors.startupBusinessException
        }
    }
}
