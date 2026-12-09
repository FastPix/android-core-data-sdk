package io.fastpix.data.domain.model

/**
 * The ad details of a view, supplied by the integrating app (from its ad server or VAST), sent
 * on viewBegin and viewCompleted. All fields are pass-through: the SDK forwards them unchanged.
 * Leave a field null when unknown; blank values are dropped and never sent.
 *
 * When a field is left null and an ad SDK (e.g. Google IMA, through
 * [io.fastpix.data.domain.listeners.PlayerListener.currentAd]) reports it during the view, that
 * reported value is sent on viewCompleted instead.
 */
data class AdDataDetails(
    /** The industry Ad ID (VAST <Ad id>), not the player's asset id */
    val adId: String? = null,
    val creativeId: String? = null,
    val advertiserName: String? = null,
    val partner: String? = null,
    val dealId: String? = null,
    val clickUrl: String? = null,
    /** Seconds into the ad after which it can be skipped; sent in milliseconds */
    val skipTimeOffset: Double? = null,
    /** The redirect chain between ad servers, outermost first; sent comma-separated */
    val wrapperAdIds: List<String>? = null,
    val wrapperCreativeIds: List<String>? = null,
    val wrapperSystems: List<String>? = null,
)
