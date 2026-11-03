package io.fastpix.data.domain.model

data class VideoDataDetails(
    val videoId: String? = null,
    val videoTitle: String? = null,
    var videoDuration: String? = null,
    var videoThumbnail: String? = null,
    var videoSourceUrl: String? = null,
    var videoSeries: String? = null,
    var videoProducer: String? = null,
    var videoContentType: String? = null,
    var videoVariant: String? = null,
    var videoLanguage: String? = null,
    var videoDrmType: String? = null,
    var videoCDN: String? = null,
    var fpPlaybackId: String? = null,
    var foMediaId: String? = null,
    var fpLiveStreamId: String? = null,
    var videoBrand: String? = null,
    var videoAffiliate: String? = null,
    var videoCreatorId: String? = null,
    var videoDescription: String? = null,
    /** Comma-separated string, e.g. "sports,live,football" */
    var videoMediaTags: String? = null,
    /** Declared by the app, not measured from the stream */
    var videoCodec: String? = null,
    /** Declared by the app, not measured from the stream */
    var videoAudioCodec: String? = null,
    /** Declared by the app, e.g. "SDR" or "HDR" */
    var videoDynamicRangeType: String? = null,
    /** DRM security level, e.g. "L1" or "L3". Pass-through: sent only when the app supplies it */
    var videoDrmLevel: String? = null,
    var videoCdnEdgePop: String? = null,
) {
    /**
     * Binary compatibility with SDK 1.3.1: the constructor as 1.3.1 compiled it. Hidden from source.
     * The parameter list is the 1.3.1 signature and cannot be shortened
     */
    @Suppress("kotlin:S107")
    @Deprecated("Kept for binaries compiled against 1.3.1", level = DeprecationLevel.HIDDEN)
    constructor(
        videoId: String? = null,
        videoTitle: String? = null,
        videoDuration: String? = null,
        videoThumbnail: String? = null,
        videoSourceUrl: String? = null,
        videoSeries: String? = null,
        videoProducer: String? = null,
        videoContentType: String? = null,
        videoVariant: String? = null,
        videoLanguage: String? = null,
        videoDrmType: String? = null,
        videoCDN: String? = null,
        fpPlaybackId: String? = null,
        foMediaId: String? = null,
        fpLiveStreamId: String? = null,
    ) : this(videoId, videoTitle, videoDuration, videoThumbnail, videoSourceUrl, videoSeries, videoProducer, videoContentType, videoVariant, videoLanguage, videoDrmType, videoCDN, fpPlaybackId, foMediaId, fpLiveStreamId)

    /**
     * Binary compatibility with SDK 1.3.1: copy as 1.3.1 compiled it; keeps the newer fields.
     * The parameter list is the 1.3.1 signature and cannot be shortened
     */
    @Suppress("kotlin:S107")
    @Deprecated("Kept for binaries compiled against 1.3.1", level = DeprecationLevel.HIDDEN)
    fun copy(
        videoId: String? = this.videoId,
        videoTitle: String? = this.videoTitle,
        videoDuration: String? = this.videoDuration,
        videoThumbnail: String? = this.videoThumbnail,
        videoSourceUrl: String? = this.videoSourceUrl,
        videoSeries: String? = this.videoSeries,
        videoProducer: String? = this.videoProducer,
        videoContentType: String? = this.videoContentType,
        videoVariant: String? = this.videoVariant,
        videoLanguage: String? = this.videoLanguage,
        videoDrmType: String? = this.videoDrmType,
        videoCDN: String? = this.videoCDN,
        fpPlaybackId: String? = this.fpPlaybackId,
        foMediaId: String? = this.foMediaId,
        fpLiveStreamId: String? = this.fpLiveStreamId,
    ): VideoDataDetails = copy(videoId = videoId, videoTitle = videoTitle, videoDuration = videoDuration, videoThumbnail = videoThumbnail, videoSourceUrl = videoSourceUrl, videoSeries = videoSeries, videoProducer = videoProducer, videoContentType = videoContentType, videoVariant = videoVariant, videoLanguage = videoLanguage, videoDrmType = videoDrmType, videoCDN = videoCDN, fpPlaybackId = fpPlaybackId, foMediaId = foMediaId, fpLiveStreamId = fpLiveStreamId)
}
