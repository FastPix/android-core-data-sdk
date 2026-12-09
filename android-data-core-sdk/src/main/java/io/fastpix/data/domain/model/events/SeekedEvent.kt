package io.fastpix.data.domain.model.events

import io.fastpix.data.domain.SDKConfiguration
import io.fastpix.data.domain.wallclock.ViewWatchCounter
import io.fastpix.data.di.DependencyContainer
import io.fastpix.data.domain.tracking.PlaybackTracker
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject


@Serializable
class SeekedEvent(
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
    @SerialName("vesedu") var viewSeekDuration: Long? = null,
    @SerialName("vemaseti") var viewMaxSeekDuration: Long? = null,
    @SerialName("veseco") var viewSeekCount: String? = null,
) : BaseEvent

object SeekedEventBuilder {

    fun build(
        configService: SDKConfiguration,
        playheadTimeOverride: Int? = null
    ): SeekedEvent {
        val eventDataCalculator = DependencyContainer.getEventDataCalculator()
        // Paused only when the viewer seeked while paused. The player is never playing at the seeked
        // moment (it is loading the new position, or an ad the seek landed in), which is still watch time
        if (PlaybackTracker.isSeekFromPause()) {
            ViewWatchCounter.pause()
        } else {
            ViewWatchCounter.start()
        }
        val base = BaseEventFactory.create(configService)
        PlaybackTracker.onSeeked()
        eventDataCalculator.onSeekedEvent()
        val playheadTime = playheadTimeOverride ?: base.playheadTime
        val seekDuration = eventDataCalculator.calculateTotalSeekDuration()
        val seekCount = eventDataCalculator.calculateSeekCount()
        return SeekedEvent(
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
            viewSeekDuration = seekDuration,
            viewMaxSeekDuration = seekDuration,
            viewSeekCount = seekCount,
            eventName = "seeked"
        )
    }
}
