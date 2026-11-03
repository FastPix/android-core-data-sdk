package io.fastpix.compat.legacy

import io.fastpix.data.FastPixAnalytics
import io.fastpix.data.FastPixDataSDK
import io.fastpix.data.domain.SDKConfiguration
import io.fastpix.data.domain.listeners.PlayerListener
import io.fastpix.data.domain.model.BandwidthModel
import io.fastpix.data.domain.model.CustomDataDetails
import io.fastpix.data.domain.model.ErrorModel
import io.fastpix.data.domain.model.PlayerDataDetails
import io.fastpix.data.domain.model.VideoDataDetails

/**
 * A Kotlin integration written against SDK 1.3.1 and compiled against 1.3.1 only.
 * BinaryCompatibilityTest runs the compiled classes against the current SDK without recompiling.
 */
object LegacyKotlinConsumer {

    @JvmStatic
    fun run(): String {
        val listener = LegacyKotlinListener()
        // Default arguments compile to the synthetic default constructors
        val minimal = SDKConfiguration(workspaceId = "ws", playerListener = listener)
        val full = SDKConfiguration(
            PlayerDataDetails("player", "1.0"), "ws", "beacon.io",
            VideoDataDetails(videoId = "video-1", videoTitle = "Title"), listener, false,
            CustomDataDetails(customField1 = "c1"),
        )
        val copied = full.copy(workspaceId = "ws-2")
        val video = VideoDataDetails(videoId = "video-1").copy(videoSeries = "series")
        video.videoCDN = "cdn"
        val error = ErrorModel(errorCode = "1").copy(errorMessage = "message")
        val (code, message) = error
        val bandwidth = BandwidthModel(requestId = "r1").copy(requestUrl = "https://x")
        val initialized = FastPixDataSDK().isInitialized()
        FastPixAnalytics.getSDK()
        return listOf(
            minimal.workspaceId, minimal.enableLogging, copied.workspaceId, copied.enableLogging,
            copied.component5() === listener, video.videoSeries, video.videoCDN, code, message,
            bandwidth.requestUrl, initialized,
        ).joinToString(",")
    }
}

/** The 24 PlayerListener methods of SDK 1.3.1, and nothing else */
class LegacyKotlinListener : PlayerListener {
    override fun playerHeight(): Int? = 720
    override fun playerWidth(): Int? = 1280
    override fun videoSourceWidth(): Int? = 1920
    override fun videoSourceHeight(): Int? = 1080
    override fun playHeadTime(): Int? = 0
    override fun mimeType(): String? = "application/x-mpegURL"
    override fun sourceFps(): Int? = 24
    override fun sourceAdvertisedBitrate(): String? = "1500000"
    override fun sourceAdvertiseFrameRate(): Int? = 24
    override fun sourceDuration(): Int? = 60_000
    override fun isPause(): Boolean? = false
    override fun isAutoPlay(): Boolean? = false
    override fun preLoad(): Boolean? = false
    override fun isBuffering(): Boolean? = false
    override fun playerCodec(): String? = null
    override fun sourceHostName(): String? = "stream.example.com"
    override fun isLive(): Boolean? = false
    override fun sourceUrl(): String? = "https://stream.example.com/a.m3u8"
    override fun isFullScreen(): Boolean? = false
    override fun getBandWidthData(): BandwidthModel = BandwidthModel(requestId = "r1")
    override fun getPlayerError(): ErrorModel = ErrorModel("1", "message")
    override fun getVideoCodec(): String? = "avc1.64001f"
    override fun getSoftwareName(): String? = "legacy"
    override fun getSoftwareVersion(): String? = "1.3.1"
}
