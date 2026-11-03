package io.fastpix.data.domain.tracking

/** Features built but not active in this release */
internal object SdkFeatures {
    /**
     * Ad events (adbreakstart, adplay, ...) are processed but not sent as their own beacons until
     * the collector accepts them, matching Web. Ad fields are sent regardless, on the content events
     */
    const val AD_EVENT_BEACONS_ENABLED = false
}
