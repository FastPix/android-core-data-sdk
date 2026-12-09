package io.fastpix.data.domain.model.events

import io.fastpix.data.di.DependencyContainer
import io.fastpix.data.domain.SDKConfiguration
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
class RequestCompletedEvent(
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
    @SerialName("rqid") var requestId: String? = null,
    @SerialName("rqur") var requestUrl: String? = null,
    @SerialName("rqty") var requestMethod: String? = null,
    @SerialName("rqrphs") var requestResponseHeaders: String? = null,
    @SerialName("rqhn") var requestHostName: String? = null,
    @SerialName("rqca") var requestCancel: String? = null,
    @SerialName("vdsoaobi") var audioBitrate: Int? = null,
    @SerialName("rqst") var requestStart: Long? = null,
    @SerialName("rqrpst") var requestResponseStart: Long? = null,
    @SerialName("rqrped") var requestResponseEnd: Long? = null,
    @SerialName("rqbyld") var requestBytesLoaded: Long? = null,
    @SerialName("rqlbbi") var requestLabeledBitrate: Int? = null,
) : BaseEvent

object RequestCompletedEventBuilder {
    fun build(configService: SDKConfiguration): RequestCompletedEvent {
        val sdkStateService = DependencyContainer.getSDKStateService()
        val bandWidthModel = sdkStateService.sdkState.value.playerListener?.getBandWidthData()
        val base = BaseEventFactory.create(configService)
        return RequestCompletedEvent(
            workSpaceId = base.workSpaceId,
            viewId = base.viewId,
            viewSequenceNumber = base.viewSequenceNumber,
            playerSequenceNumber = base.playerSequenceNumber,
            beaconDomain = base.beaconDomain,
            playheadTime = base.playheadTime,
            viewerTimeStamp = base.viewerTimeStamp,
            playerInstanceId = base.playerInstanceId,
            viewWatchTime = base.viewWatchTime,
            connectionType = base.connectionType,
            isPlayerFullScreen = base.isPlayerFullScreen,
            requestId = bandWidthModel?.requestId,
            requestUrl = bandWidthModel?.requestUrl,
            requestMethod = bandWidthModel?.requestMethod,
            requestResponseHeaders = bandWidthModel?.requestResponseHeaders.toString(),
            requestHostName = bandWidthModel?.requestHostName,
            requestCancel = bandWidthModel?.requestCancel,
            // HLS audio is measured from its segments, which load after the first variantChanged
            // has gone out, so the value also rides each request, as on Web
            audioBitrate = configService.playerListener.audioBitrate()?.takeIf { it > 0 },
            // Timing and size, from which request latency, throughput and bitrate are calculated
            requestStart = bandWidthModel?.requestStart?.takeIf { it > 0 },
            requestResponseStart = bandWidthModel?.requestResponseStart?.takeIf { it > 0 },
            requestResponseEnd = bandWidthModel?.requestResponseEnd?.takeIf { it > 0 },
            requestBytesLoaded = bandWidthModel?.requestBytesLoaded?.takeIf { it > 0 },
            requestLabeledBitrate = bandWidthModel?.requestLabeledBitrate?.takeIf { it > 0 },
            eventName = "requestCompleted"
        )
    }
}
