package io.fastpix.data.domain.tracking

import io.fastpix.data.domain.listeners.PlayerListener
import io.fastpix.data.domain.model.BandwidthModel
import io.fastpix.data.domain.model.ErrorModel

class FakePlayer : PlayerListener {
    var muted: Boolean? = false
    var volume: Double? = 1.0
    var subtitlesLanguage: String? = null
    var audioLanguage: String? = null
    var subtitlesOn: Boolean? = null
    var rate: Double? = 1.0
    var pip: Boolean? = false
    var buffer: Long? = 4000L
    var live: Boolean? = false
    var pdt: Long? = null
    var url: String? = "https://stream.example.com/abc.m3u8?token=x"
    var bitrate: String? = null
    var fps: Int? = null
    var declaredFps: Double? = null
    var width: Int? = null
    var height: Int? = null
    var videoCodecValue: String? = null
    var audioCodecValue: String? = null
    var cmcd: String? = null
    var error: ErrorModel = ErrorModel()
    var audioBitrateValue: Int? = null
    var renditionNameValue: String? = null
    var dynamicRangeValue: String? = null
    var looping: Boolean? = null
    var controls: Boolean? = null

    override fun isMuted() = muted
    override fun isLooping() = looping
    override fun areControlsEnabled() = controls
    override fun declaredFrameRate() = declaredFps
    override fun volumeLevel() = volume
    override fun subtitlesLanguageCode() = subtitlesLanguage
    override fun audioLanguageCode() = audioLanguage
    override fun isSubtitlesOn() = subtitlesOn
    override fun playbackRate() = rate
    override fun isPictureInPicture() = pip
    override fun bufferLength() = buffer
    override fun programDateTime() = pdt
    override fun isLive() = live
    override fun sourceUrl() = url

    var playerHeightValue: Int? = null
    var playerWidthValue: Int? = null
    var playhead: Int? = null
    override fun playerHeight(): Int? = playerHeightValue
    override fun playerWidth(): Int? = playerWidthValue
    override fun videoSourceWidth(): Int? = width
    override fun videoSourceHeight(): Int? = height
    override fun playHeadTime(): Int? = playhead
    var mimeTypeValue: String? = null
    override fun mimeType(): String? = mimeTypeValue
    override fun sourceFps(): Int? = null
    override fun sourceAdvertisedBitrate(): String? = bitrate
    override fun sourceAdvertiseFrameRate(): Int? = fps
    override fun sourceDuration(): Int? = null
    override fun isPause(): Boolean? = null
    override fun isAutoPlay(): Boolean? = null
    override fun preLoad(): Boolean? = null
    override fun isBuffering(): Boolean? = null
    override fun playerCodec(): String? = null
    override fun sourceHostName(): String? = null
    override fun isFullScreen(): Boolean? = null
    var bandwidth: BandwidthModel? = null
    override fun getBandWidthData() = bandwidth ?: BandwidthModel(cmcdPayload = cmcd)
    override fun getPlayerError() = error
    override fun audioBitrate() = audioBitrateValue
    override fun renditionName() = renditionNameValue
    override fun dynamicRangeType() = dynamicRangeValue
    override fun getVideoCodec(): String? = videoCodecValue
    override fun audioCodec(): String? = audioCodecValue
    override fun getSoftwareName(): String? = null
    override fun getSoftwareVersion(): String? = null
}
