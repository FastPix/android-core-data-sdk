package io.fastpix.data.domain.tracking

import io.fastpix.data.domain.tracking.AdTracker.AdEventType

/** Which ad fields each ad event carries. Every row is complete: it is never change-filtered */
internal object AdRowFields {

    /** Sent on every ad row, as 0 when nothing has been counted yet */
    val COUNTERS: Set<String> by lazy {
        setOf(
            AdTracker.BREAK_COUNT, AdTracker.ATTEMPT_COUNT, AdTracker.IMPRESSION_COUNT,
            AdTracker.COMPLETE_COUNT, AdTracker.ERROR_COUNT, AdTracker.BREAK_ERROR_COUNT,
            AdTracker.STARTUP_ERROR_COUNT, AdTracker.EXIT_BEFORE_START_COUNT, AdTracker.SKIP_COUNT,
            AdTracker.PAUSE_COUNT, AdTracker.CANCELED_COUNT, AdTracker.ABANDONED_COUNT,
            AdTracker.TIMED_OUT_COUNT, AdTracker.UNKNOWN_COUNT, AdTracker.REQUEST_COUNT,
            AdTracker.PLAYING_TIME, AdTracker.REBUFFER_COUNT, AdTracker.REBUFFER_DURATION,
        )
    }

    private val COMMON by lazy {
        COUNTERS + setOf(AdTracker.IS_AD_PLAYING, AdTracker.BREAK_ID, AdTracker.BREAK_POSITION, AdTracker.TIME_OFFSET)
    }

    private val ATTEMPT by lazy {
        setOf(AdTracker.ATTEMPT_ID, AdTracker.ASSET_ID, AdTracker.ASSET_INDEX, AdTracker.ASSET_DURATION)
    }

    private val ASSET_LOCATION by lazy { setOf(AdTracker.ASSET_URL, AdTracker.ASSET_HOSTNAME) }

    private val VAST by lazy {
        setOf(
            AdTracker.AD_ID, AdTracker.CREATIVE_ID, AdTracker.AD_SYSTEM, AdTracker.ADVERTISER_NAME,
            AdTracker.PARTNER, AdTracker.DEAL_ID, AdTracker.CLICK_URL, AdTracker.SKIP_TIME_OFFSET,
            AdTracker.WRAPPER_ID, AdTracker.WRAPPER_CREATIVE_IDS, AdTracker.WRAPPER_SYSTEMS,
        )
    }

    private val ERROR by lazy {
        setOf(AdTracker.ERROR_CODE, AdTracker.ERROR_MESSAGE, AdTracker.ERROR_SOURCE, AdTracker.ERROR_FATAL)
    }

    private val BY_EVENT: Map<AdEventType, Set<String>> by lazy {
        mapOf(
            AdEventType.REQUEST to setOf(AdTracker.TAG_URL, AdTracker.REQUEST_ID),
            AdEventType.RESPONSE to setOf(AdTracker.REQUEST_ID, AdTracker.RESPONSE_COUNT),
            AdEventType.BREAK_START to setOf(AdTracker.AD_DURATION),
            AdEventType.PLAY to ATTEMPT + ASSET_LOCATION + VAST,
            AdEventType.PLAYING to ATTEMPT + AdTracker.RESUMED,
            AdEventType.PAUSE to ATTEMPT,
            AdEventType.FIRST_QUARTILE to ATTEMPT,
            AdEventType.MIDPOINT to ATTEMPT,
            AdEventType.THIRD_QUARTILE to ATTEMPT,
            AdEventType.ENDED to ATTEMPT + AdTracker.OUTCOME,
            AdEventType.SKIPPED to ATTEMPT + AdTracker.OUTCOME,
            AdEventType.ERROR to ATTEMPT + ASSET_LOCATION + ERROR + AdTracker.OUTCOME,
            AdEventType.BREAK_END to setOf(AdTracker.AD_DURATION, AdTracker.BREAK_END_REASON),
            AdEventType.CLICK to ATTEMPT + AdTracker.CLICK_URL,
            AdEventType.BUFFERING to ATTEMPT,
            AdEventType.BUFFERED to ATTEMPT,
        )
    }

    fun keysFor(type: AdEventType): Set<String> = COMMON + BY_EVENT[type].orEmpty()
}
