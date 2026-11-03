package io.fastpix.data.utils

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.os.Build
import androidx.annotation.RequiresApi
import android.telephony.TelephonyManager
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyCallback
import android.net.NetworkCapabilities
import java.util.TimeZone

/**
 * Utility class to gather device information for the Android Data SDK
 */
class DeviceInfoUtility(
    private val context: Context
) {



    val deviceTypeMobile: String = "Mobile"
    val OSMobile: String = "Android"

    /**
     * Data class to hold device information
     */
    data class DeviceInfo(
        val os: String,
        val osVersion: String,
        val browser: String,
        val browserVersion: String,
        val deviceManufacturer: String,
        val deviceModel: String,
        val deviceName: String,
        val deviceType: String
    )

    /**
     * Get the operating system name
     * @return "Android" as the OS
     */

    fun getOS(): String {
        return OSMobile
    }

    /**
     * Get the Android OS version
     * @return Android version name (e.g., "Android 13")
     */
    fun getOSVersion(): String {
        return Build.VERSION.RELEASE
    }

    /**
     * Get the browser/app package name that is using this SDK
     * @return Package name of the app (e.g., "com.aaonxt.android")
     */
    fun getBrowser(): String {
        return context.applicationContext.packageName
    }

    /**
     * Get the browser/app version name that is using this SDK
     * @return Version name of the app (e.g., "com.aaonxt.android 2.1.4")
     */
    fun getBrowserVersion(): String? {
        return try {
            val packageInfo = context.applicationContext.packageManager.getPackageInfo(
                context.applicationContext.packageName,
                0
            )
            packageInfo.versionName
        } catch (e: PackageManager.NameNotFoundException) {
            null
        }
    }

    /**
     * Get the device manufacturer
     * @return Device manufacturer (e.g., "INFINIX")
     */
    fun getDeviceManufacturer(): String {
        return Build.MANUFACTURER
    }

    /**
     * Get the device model
     * @return Device model (e.g., "Infinix X6832")
     */
    fun getDeviceModel(): String {
        return Build.MODEL
    }

    /**
     * Get the device name
     * @return Device name (e.g., "Infinix")
     */
    fun getDeviceName(): String {
        return "${Build.DEVICE}"
    }

    /**
     * Get the device type
     * @return "Mobile" as the device type
     */
    fun getDeviceType(): String {
        return deviceTypeMobile
    }

    /**
     * Check if device is a tablet
     * @return true if device is a tablet, false otherwise
     */
    fun isTablet(): Boolean {
        return context.resources.configuration.screenLayout and
                Configuration.SCREENLAYOUT_SIZE_MASK >=
                Configuration.SCREENLAYOUT_SIZE_LARGE
    }

    /**
     * Get screen density DPI
     * @return Screen density DPI
     */
    fun getScreenDensity(): Int {
        return context.resources.displayMetrics.densityDpi
    }

    /**
     * Get screen resolution
     * @return Pair of width and height in pixels
     */
    fun getScreenResolution(): Pair<Int, Int> {
        val displayMetrics = context.resources.displayMetrics
        return Pair(displayMetrics.widthPixels, displayMetrics.heightPixels)
    }

    /**
     * Get device category
     */
    fun getDeviceCategory(): String {
        return getDeviceType()
    }

    /**
     * Get software name
     */
    fun getSoftwareName(): String {
        return getOS()
    }

    /**
     * Get software version
     */
    fun getSoftwareVersion(): String {
        return getOSVersion()
    }

    /**
     * Get OS name
     */
    fun getOSName(): String {
        return getOS()
    }

    /**
     * Get the IANA timezone name
     * @return Timezone name (e.g., "Asia/Kolkata")
     */
    fun getTimezoneName(): String? {
        return TimeZone.getDefault().id
    }

    /**
     * Get the current orientation
     * @return "portrait", "landscape", or null when undefined
     */
    fun getDeviceOrientation(): String? {
        return when (context.resources.configuration.orientation) {
            Configuration.ORIENTATION_PORTRAIT -> "portrait"
            Configuration.ORIENTATION_LANDSCAPE -> "landscape"
            else -> null
        }
    }

    /** The latest display info override (LTE-Advanced, 5G NSA), kept by a listener on Android 12+ */
    @Volatile
    private var displayOverride: Int? = null
    @Volatile
    private var displayNetworkType: Int? = null
    private var displayListenerRegistered = false

    /**
     * "wifi", or the cellular generation: "2g", "3g", "LTE", "4g" (LTE-Advanced) or "5g"; null on
     * Ethernet or when unknown. Read from the radio, which tells LTE-Advanced and 5G apart; when
     * the radio type can't be read (no READ_PHONE_STATE on older Android), from the OS bandwidth
     * estimate of the cellular link, which can't
     */
    fun getConnectionSpeed(): String? {
        return try {
            val connectivityManager =
                context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val capabilities =
                connectivityManager.getNetworkCapabilities(connectivityManager.activeNetwork)
                    ?: return null
            if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return ConnectionSpeed.WIFI
            if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return null
            listenForDisplayInfo()
            val networkType = displayNetworkType ?: dataNetworkType()
            networkType?.let { ConnectionSpeed.fromRadio(it, displayOverride) }
                ?: ConnectionSpeed.fromCellularBandwidth(capabilities.linkDownstreamBandwidthKbps)
        } catch (e: Exception) {
            null
        }
    }

    /** The data radio type; null without READ_PHONE_STATE */
    @SuppressLint("MissingPermission") // a missing permission is caught: the bandwidth fallback is used
    private fun dataNetworkType(): Int? = try {
        val telephony = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        telephony?.dataNetworkType?.takeIf { it != TelephonyManager.NETWORK_TYPE_UNKNOWN }
    } catch (e: SecurityException) {
        null
    }

    /** Display info is the only public way to tell LTE-Advanced and 5G NSA from LTE */
    @SuppressLint("MissingPermission") // a missing permission is caught: the radio type alone is used
    @Synchronized
    private fun listenForDisplayInfo() {
        if (displayListenerRegistered || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        displayListenerRegistered = true
        try {
            val telephony = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return
            telephony.registerTelephonyCallback(context.mainExecutor, DisplayInfoCallback())
        } catch (e: SecurityException) {
            // Without the permission on this device: the radio type alone is used
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private inner class DisplayInfoCallback : TelephonyCallback(), TelephonyCallback.DisplayInfoListener {
        override fun onDisplayInfoChanged(telephonyDisplayInfo: TelephonyDisplayInfo) {
            displayNetworkType = telephonyDisplayInfo.networkType.takeIf { it != TelephonyManager.NETWORK_TYPE_UNKNOWN }
            displayOverride = telephonyDisplayInfo.overrideNetworkType
        }
    }
}
