package io.fastpix.data.utils

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import io.fastpix.data.di.DependencyContainer
import java.net.URI
import java.util.Locale
import java.util.UUID

object Utils {

    fun randomV4(): String {
        return UUID.randomUUID().toString()
    }

    fun currentTimeStamp(): Long {
        return System.currentTimeMillis()
    }

    /** Returns null for null or blank values so the key is omitted from the beacon. */
    fun nonBlank(value: String?): String? = value?.takeIf { it.isNotBlank() }

    /**
     * Stream protocol from the MIME type, falling back to the URL extension
     * @return "HLS", "DASH", or null for progressive or unknown sources
     */
    private val PROGRESSIVE_EXTENSIONS = listOf(".mp4", ".webm", ".ogv", ".mov", ".m4v")

    fun streamProtocol(url: String?, mimeType: String?): String? {
        val mime = mimeType?.lowercase()
        val path = try {
            url?.let { URI(it).path }?.lowercase()
        } catch (ex: Exception) {
            null
        }
        return when {
            mime?.contains("mpegurl") == true || path?.endsWith(".m3u8") == true -> "HLS"
            mime?.contains("dash") == true || path?.endsWith(".mpd") == true -> "DASH"
            // By extension only, as Web does: HLS and DASH segments are often video/mp4 too
            PROGRESSIVE_EXTENSIONS.any { path?.endsWith(it) == true } -> "PROGRESSIVE"
            else -> null
        }
    }

    private val iso3ToIso2: Map<String, String> by lazy {
        Locale.getISOLanguages().mapNotNull { iso2 ->
            runCatching { Locale.forLanguageTag(iso2).isO3Language }.getOrNull()?.takeIf { it.isNotEmpty() }
                ?.let { it to iso2 }
        }.toMap()
    }

    /**
     * Normalizes a language tag to BCP-47 form without dropping detail: "en_US" -> "en-US",
     * "eng" -> "en", "en-US" stays "en-US". Returns null for blank, invalid or "und" tags
     */
    fun normalizeLanguageTag(tag: String?): String? {
        val raw = nonBlank(tag)?.trim()?.replace('_', '-') ?: return null
        val locale = Locale.forLanguageTag(raw)
        val language = locale.language
        if (language.isEmpty() || language == "und") return null
        val twoLetter = if (language.length == 3) iso3ToIso2[language] ?: language else language
        return try {
            Locale.Builder().setLocale(locale).setLanguage(twoLetter).build().toLanguageTag()
        } catch (e: Exception) {
            null
        }
    }

    private val VIDEO_CODECS = mapOf(
        "avc1" to "h264", "avc3" to "h264", "hvc1" to "h265", "hev1" to "h265", "av01" to "av1",
        // Dolby Vision is carried in HEVC (dvh1, dvhe) or AV1 (dav1, dva1)
        "dvh1" to "h265", "dvhe" to "h265", "dav1" to "av1", "dva1" to "av1",
    )
    private val AUDIO_CODECS = mapOf("ec-3" to "eac3", "ac-3" to "ac3")

    /** Maps an RFC 6381 codecs string to the shared video codec vocabulary; null when unmapped */
    fun videoCodecName(codecs: String?): String? = codecEntries(codecs)
        .firstNotNullOfOrNull { VIDEO_CODECS[it.substringBefore('.')] }

    /** Maps an RFC 6381 codecs string to the shared audio codec vocabulary; null when unmapped */
    fun audioCodecName(codecs: String?): String? = codecEntries(codecs).firstNotNullOfOrNull {
        when {
            it.startsWith("mp4a.40.") || it == "mp4a" -> "aac"
            else -> AUDIO_CODECS[it.substringBefore('.')]
        }
    }

    private fun codecEntries(codecs: String?): List<String> =
        codecs?.split(',')?.map { it.trim().lowercase() }?.filter { it.isNotEmpty() }.orEmpty()

    fun getDomain(url: String?): String? {
        return try {
            URI(url).host
        } catch (ex: Exception) {
            null
        }
    }

    /**
     * video_source_domain: the last two labels of the URL's host, as the Web SDK reports it
     * ("stream.fastpix.io" -> "fastpix.io"). An IP address is returned whole; null without a host
     */
    fun getSourceDomain(url: String?): String? {
        val host = getDomain(url)?.takeIf { it.isNotBlank() } ?: return null
        val isIpAddress = ':' in host || host.all { it.isDigit() || it == '.' }
        return if (isIpAddress) host else host.split('.').takeLast(2).joinToString(".")
    }

    /**
     * Check the current network type
     * This is equivalent to the Dart Utils.checkNetworkType() method
     */
    fun checkNetworkType(): String? {
        return try {
            val context = DependencyContainer.getContext()
            val connectivityManager =
                context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val currentNetwork = connectivityManager.activeNetwork
            val capabilities = connectivityManager.getNetworkCapabilities(currentNetwork)

            val connectionType = when {
                capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "wifi"
                capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "cellular"
                capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "ethernet"
                else -> null
            }

            // Update the SDK state with the connection type
            val sdkStateService = DependencyContainer.getSDKStateService()
            sdkStateService.updateConnectionType(connectionType)

            connectionType
        } catch (e: Exception) {
            null
        }
    }
}