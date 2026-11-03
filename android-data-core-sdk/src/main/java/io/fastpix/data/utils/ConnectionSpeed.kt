package io.fastpix.data.utils

import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager

/**
 * viewer_connection_speed on Android: `wifi`, or the cellular generation the device is on:
 * `2g`, `3g`, `LTE`, `4g` (LTE-Advanced, shown as 4G+) or `5g`. Other links (Ethernet) report nothing.
 */
object ConnectionSpeed {

    const val G2 = "2g"
    const val G3 = "3g"
    const val LTE = "LTE"
    const val G4 = "4g"
    const val G5 = "5g"
    const val WIFI = "wifi"

    /** TelephonyManager.NETWORK_TYPE_LTE_CA: hidden in the SDK, but some devices report it */
    private const val NETWORK_TYPE_LTE_CA = 19

    /**
     * From the radio. [overrideType] is TelephonyDisplayInfo's override, which is what tells
     * LTE-Advanced and 5G NSA apart from plain LTE; null when it can't be read
     */
    fun fromRadio(networkType: Int, overrideType: Int?): String? {
        when (overrideType) {
            TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA,
            @Suppress("DEPRECATION") TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA_MMWAVE,
            TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED -> return G5

            TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_CA,
            TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_ADVANCED_PRO -> return G4
        }
        return when (networkType) {
            TelephonyManager.NETWORK_TYPE_GPRS,
            TelephonyManager.NETWORK_TYPE_EDGE,
            TelephonyManager.NETWORK_TYPE_CDMA,
            TelephonyManager.NETWORK_TYPE_1xRTT,
            TelephonyManager.NETWORK_TYPE_IDEN,
            TelephonyManager.NETWORK_TYPE_GSM -> G2

            TelephonyManager.NETWORK_TYPE_UMTS,
            TelephonyManager.NETWORK_TYPE_EVDO_0,
            TelephonyManager.NETWORK_TYPE_EVDO_A,
            TelephonyManager.NETWORK_TYPE_EVDO_B,
            TelephonyManager.NETWORK_TYPE_HSDPA,
            TelephonyManager.NETWORK_TYPE_HSUPA,
            TelephonyManager.NETWORK_TYPE_HSPA,
            TelephonyManager.NETWORK_TYPE_EHRPD,
            TelephonyManager.NETWORK_TYPE_HSPAP,
            TelephonyManager.NETWORK_TYPE_TD_SCDMA -> G3

            TelephonyManager.NETWORK_TYPE_LTE -> LTE
            NETWORK_TYPE_LTE_CA -> G4
            TelephonyManager.NETWORK_TYPE_NR -> G5
            else -> null
        }
    }

    /**
     * Fallback when the radio type can't be read (no phone-state permission on older Android):
     * the OS bandwidth estimate for the cellular link. It can tell 2G, 3G and LTE apart, not
     * LTE-Advanced or 5G
     */
    fun fromCellularBandwidth(downlinkKbps: Int): String? = when {
        downlinkKbps <= 0 -> null
        downlinkKbps <= 150 -> G2
        downlinkKbps <= 15_000 -> G3
        else -> LTE
    }
}
