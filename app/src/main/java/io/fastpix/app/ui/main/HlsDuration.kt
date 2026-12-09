package io.fastpix.app.ui.main

import android.content.Context
import android.net.Uri
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/**
 * The length of an HLS ad stream, read from its playlist: an asset list must give every ad's
 * DURATION, and Media3 plays each ad for that long
 */
object HlsDuration {

    private const val TIMEOUT_MS = 10_000
    /** A multivariant playlist leads to a media playlist; one more hop than that is not HLS */
    private const val MAX_HOPS = 2

    /** What a playlist says: its total length, or the media playlist to read for it */
    sealed interface Parsed {
        data class Length(val seconds: Double) : Parsed
        data class Variant(val url: String) : Parsed
    }

    /** Reads [url]'s playlist (http, https or asset:///), following a multivariant playlist to its first variant */
    @Throws(IOException::class)
    fun fetch(context: Context, url: String): Double {
        var current = url
        repeat(MAX_HOPS) {
            when (val parsed = parse(read(context, current), current)) {
                is Parsed.Length -> return parsed.seconds
                is Parsed.Variant -> current = parsed.url
            }
        }
        throw IOException("no media playlist found")
    }

    /** The length of a media playlist (its segments' EXTINF), or a multivariant playlist's first variant */
    fun parse(playlist: String, baseUrl: String): Parsed {
        val lines = playlist.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.firstOrNull() != "#EXTM3U") throw IOException("not an HLS playlist")
        val variant = lines.indexOfFirst { it.startsWith("#EXT-X-STREAM-INF") }
        if (variant >= 0) {
            val uri = lines.drop(variant + 1).firstOrNull { !it.startsWith("#") }
                ?: throw IOException("variant without a URI")
            return Parsed.Variant(resolve(baseUrl, uri))
        }
        val seconds = lines.filter { it.startsWith("#EXTINF:") }
            .sumOf { it.removePrefix("#EXTINF:").substringBefore(',').trim().toDoubleOrNull() ?: 0.0 }
        if (seconds <= 0.0) throw IOException("no segments")
        return Parsed.Length(seconds)
    }

    private fun resolve(base: String, relative: String): String =
        if (base.startsWith("asset:///")) {
            "asset:///" + URI("file:///" + base.removePrefix("asset:///")).resolve(relative).path.removePrefix("/")
        } else {
            URI(base).resolve(relative).toString()
        }

    private fun read(context: Context, url: String): String =
        if (url.startsWith("asset:///")) {
            context.assets.open(Uri.parse(url).path.orEmpty().removePrefix("/")).bufferedReader().use { it.readText() }
        } else {
            val connection = URL(url).openConnection() as HttpURLConnection
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            try {
                if (connection.responseCode !in 200..299) throw IOException("HTTP ${connection.responseCode}")
                connection.inputStream.bufferedReader().use { it.readText() }
            } finally {
                connection.disconnect()
            }
        }
}
