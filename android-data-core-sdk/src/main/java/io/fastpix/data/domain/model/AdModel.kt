package io.fastpix.data.domain.model

/**
 * The ad the player is currently requesting, loading or playing, returned by
 * [io.fastpix.data.domain.listeners.PlayerListener.currentAd] and read on every ad event.
 * All fields are optional; leave a field null when the ad source does not provide it.
 */
data class AdModel(
    // VAST metadata. Never present in a manifest, so only a client-side ad SDK (e.g. Google IMA) knows it
    val adId: String? = null,
    val creativeId: String? = null,
    val advertiserName: String? = null,
    val partner: String? = null,
    val dealId: String? = null,
    val clickUrl: String? = null,
    /** Seconds into the ad after which it can be skipped, as VAST and IMA report it; sent in milliseconds */
    val skipTimeOffset: Double? = null,
    val wrapperAdIds: List<String>? = null,
    val wrapperCreativeIds: List<String>? = null,
    val wrapperSystems: List<String>? = null,

    // Break placement
    val breakId: String? = null,
    /** "preroll", "midroll" or "postroll". When null, the SDK derives it from [timeOffset] */
    val breakPosition: String? = null,
    /** Where the break interrupts the content timeline, ms; 0 for a preroll */
    val timeOffset: Long? = null,
    /** Length of the whole break, ms: what the schedule declares, or the settled figure at break end */
    val breakDuration: Long? = null,
    /** Ad tag or asset-list URL that was requested */
    val tagUrl: String? = null,
    val adSystem: String? = null,

    // Ad request
    /** Correlates an ad request with its response */
    val requestId: String? = null,
    /** Ads the response returned; 0 is a no-fill. Read on adResponse */
    val responseCount: Int? = null,

    // Ad media
    /** Player-generated identifier of the ad media; not a VAST Ad ID */
    val assetId: String? = null,
    val assetUrl: String? = null,
    /** Position of the ad within its break, starting at 0 */
    val assetIndex: Int? = null,
    /** Declared duration of this one ad, ms */
    val assetDuration: Long? = null,

    // Error, read on adError
    val errorCode: String? = null,
    val errorMessage: String? = null,
    /** Component that raised the error, e.g. "ima" or "media3-hls" */
    val errorSource: String? = null,
    /** Whether the source says the failure is final, for example an IMA ad error */
    val errorFatal: Boolean? = null,
)
