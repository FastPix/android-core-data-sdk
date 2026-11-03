package io.fastpix.data.domain.model

/**
 * Application and page context supplied by the integrating app.
 * All fields are pass-through: the SDK forwards them unchanged and never computes or defaults them.
 * Leave a field null when unknown; blank values are dropped and never sent.
 * Web's page fields (title, referrer, site domain) have no meaning in a native app and are not sent.
 */
data class ApplicationDataDetails(
    val applicationName: String? = null,
    val applicationVersion: String? = null,
    val pageType: String? = null,
    val contentId: String? = null,
    val deviceId: String? = null,
)
