package io.fastpix.data.domain.listeners

import io.fastpix.data.domain.model.AdModel
import io.fastpix.data.domain.model.BandwidthModel
import io.fastpix.data.domain.model.ErrorModel

interface PlayerListener {
    fun playerHeight(): Int?
    fun playerWidth(): Int?

    /**
     * Screen pixels per unit of [playerWidth] and [playerHeight]: Android's display density when
     * they are reported in dp. Upscaling and downscaling compare the player's size on screen, in
     * pixels, with the video's size in pixels. Null (the default) when they are already in pixels
     */
    fun playerPixelDensity(): Float? = null

    fun videoSourceWidth(): Int?
    fun videoSourceHeight(): Int?
    fun playHeadTime(): Int?
    fun mimeType(): String?
    fun sourceFps(): Int?
    fun sourceAdvertisedBitrate(): String?
    fun sourceAdvertiseFrameRate(): Int?
    fun sourceDuration(): Int?
    fun isPause(): Boolean?
    fun isAutoPlay(): Boolean?
    fun preLoad(): Boolean?
    fun isBuffering(): Boolean?
    fun playerCodec(): String?
    fun sourceHostName(): String?
    fun isLive(): Boolean?
    fun sourceUrl(): String?
    fun isFullScreen(): Boolean?
    fun getBandWidthData(): BandwidthModel
    fun getPlayerError(): ErrorModel
    fun getVideoCodec(): String?
    fun getSoftwareName(): String?
    fun getSoftwareVersion(): String?

    // Player state. Sampled on every event; return null when unknown so the key is omitted.

    /** True when the player is muted. Null when unknown; never inferred from volume */
    fun isMuted(): Boolean? = null

    /** Player volume, 0.0 to 1.0 (e.g. ExoPlayer.getVolume()) */
    fun volumeLevel(): Double? = null

    /** Current playback speed (e.g. playbackParameters.speed) */
    fun playbackRate(): Double? = null

    /** True when the player repeats the content (e.g. repeatMode != REPEAT_MODE_OFF) */
    fun isLooping(): Boolean? = null

    /**
     * True when the player's controls are enabled. For a standard PlayerView use useController;
     * with a custom UI return the app's own value, or null if it is unknown. Never return false
     * only because the controls can't be seen
     */
    fun areControlsEnabled(): Boolean? = null

    /** True while in picture-in-picture. The SDK keeps it true for the rest of the view once seen */
    fun isPictureInPicture(): Boolean? = null

    /** True when the viewer enabled a subtitle or caption track. A forced-only track does not count */
    fun isSubtitlesOn(): Boolean? = null

    /** Language of the viewer-enabled subtitle track, as declared (e.g. "en-US"); null when subtitles are off */
    fun subtitlesLanguageCode(): String? = null

    /** Language of the active audio track, as declared (e.g. "en-US") */
    fun audioLanguageCode(): String? = null

    /** Forward buffer from the playhead, in ms (e.g. bufferedPosition - currentPosition) */
    fun bufferLength(): Long? = null

    /**
     * Wall-clock time of the current frame, epoch ms. Return it only when the timeline has a valid
     * epoch start (window.windowStartTimeMs != C.TIME_UNSET), as windowStartTimeMs + currentPosition;
     * otherwise null. Never derive it from a relative live position
     */
    fun programDateTime(): Long? = null

    // Rendition. Read on every event; the SDK captures the first real rendition and tracks switches.

    /**
     * Declared frame rate of the current video format, unrounded (e.g. Format.frameRate = 23.976).
     * Preferred over sourceAdvertiseFrameRate(), which is an Int and truncates fractional rates
     */
    fun declaredFrameRate(): Double? = null

    /** Codec string of the active audio track (e.g. "mp4a.40.2"); the SDK maps it to the shared vocabulary */
    fun audioCodec(): String? = null

    /** Bitrate of the active audio track, bits per second */
    fun audioBitrate(): Int? = null

    /** "SDR" or "HDR" for the active video track */
    fun dynamicRangeType(): String? = null

    /** Label of the active rendition from the manifest (e.g. Format.label) */
    fun renditionName(): String? = null

    // Ads. Reserved for the ad analytics release; not read in this version.

    /** The current ad, or null when no ad is active */
    fun currentAd(): AdModel? = null

    /**
     * Position within the ad now playing, in milliseconds (Media3: currentPosition while
     * isPlayingAd), or null when no ad is playing or it is not known. Lets the SDK tell an ad that
     * is advancing from one frozen in the playing state
     */
    fun adPlayheadTime(): Long? = null
}