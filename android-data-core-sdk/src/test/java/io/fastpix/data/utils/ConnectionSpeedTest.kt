package io.fastpix.data.utils

import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConnectionSpeedTest {

    @Test
    fun `radio types map to their generation`() {
        assertEquals("2g", ConnectionSpeed.fromRadio(TelephonyManager.NETWORK_TYPE_EDGE, null))
        assertEquals("3g", ConnectionSpeed.fromRadio(TelephonyManager.NETWORK_TYPE_HSPAP, null))
        assertEquals("LTE", ConnectionSpeed.fromRadio(TelephonyManager.NETWORK_TYPE_LTE, null))
        assertEquals("5g", ConnectionSpeed.fromRadio(TelephonyManager.NETWORK_TYPE_NR, null))
        assertNull(ConnectionSpeed.fromRadio(TelephonyManager.NETWORK_TYPE_UNKNOWN, null))
    }

    @Test
    fun `the display override tells LTE-Advanced and 5G NSA apart from LTE`() {
        val lte = TelephonyManager.NETWORK_TYPE_LTE
        assertEquals("LTE", ConnectionSpeed.fromRadio(lte, TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NONE))
        assertEquals("4g", ConnectionSpeed.fromRadio(lte, TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_CA))
        assertEquals("4g", ConnectionSpeed.fromRadio(lte, TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_ADVANCED_PRO))
        assertEquals("5g", ConnectionSpeed.fromRadio(lte, TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA))
        assertEquals("5g", ConnectionSpeed.fromRadio(lte, TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED))
    }

    @Test
    fun `without the radio type, the cellular bandwidth estimate gives 2g, 3g or LTE`() {
        assertNull(ConnectionSpeed.fromCellularBandwidth(0))
        assertEquals("2g", ConnectionSpeed.fromCellularBandwidth(100))
        assertEquals("3g", ConnectionSpeed.fromCellularBandwidth(8_000))
        assertEquals("LTE", ConnectionSpeed.fromCellularBandwidth(40_000))
    }
}
