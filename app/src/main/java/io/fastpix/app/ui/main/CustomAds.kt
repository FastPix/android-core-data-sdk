package io.fastpix.app.ui.main

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Where an ad break plays */
enum class BreakPosition(val label: String) { PREROLL("Preroll"), MIDROLL("Midroll"), POSTROLL("Postroll") }

/**
 * How the break names its ads: one ad stream (X-ASSET-URI), or an asset list of ads (X-ASSET-LIST),
 * given as the list's URL (.json) or as the ad streams (.m3u8) to make one from
 */
enum class AdSource(val label: String) { ASSET_URI("Ad stream URL"), ASSET_LIST("Asset list (.json URL or .m3u8 URLs)") }

/**
 * One ad break QA sets up. Breaks at the same position (and, for midrolls, the same time) play
 * back to back as one pod
 */
data class CustomAdBreak(
    val position: BreakPosition,
    /** Midrolls only: seconds into the content */
    val startSec: Double = 0.0,
    val source: AdSource,
    /** One URL; for an asset list made from ad streams, one .m3u8 URL per ad, a line each */
    val url: String,
    /**
     * Written as X-PLAYOUT-LIMIT when set: the break stops after this many seconds. Media3 1.11 applies
     * it to ad stream (X-ASSET-URI) breaks only; asset lists replace it with each ad's own DURATION
     * until 1.12. Without it the ads play their full length
     */
    val durationSec: Double? = null,
    /**
     * Written as X-SKIP-CONTROL-OFFSET when set: the skip button appears this many seconds into each
     * ad of the break, and the viewer can skip that ad. Without it the ads can't be skipped
     */
    val skipAfterSec: Double? = null,
)

/**
 * The custom-ads setup, saved between runs, and the HLS playlist made from it: Apple's interstitial
 * sample content (the same rendition as "Video with broken Ads") with QA's breaks as interstitials
 */
object CustomAds {

    const val VIDEO_ID = "custom-ads-sample"

    /** Content length; a midroll must start before it */
    const val CONTENT_DURATION_SEC = 98.0

    private const val TEMPLATE_ASSET = "broken_ads.m3u8"
    private const val PLAYLIST_FILE = "custom_ads.m3u8"
    /** The template's EXT-X-PROGRAM-DATE-TIME, 2025-01-01T05:00:00.000Z: content time 0 */
    private const val CONTENT_START_MS = 1_735_707_600_000L
    private const val PREFS = "fastpix_sample_custom_ads"
    private const val KEY_BREAKS = "breaks"

    /** asset:/// reads a file bundled in the app, such as [ONE_AD_ASSET_LIST] */
    private val URL_SCHEMES = listOf("http://", "https://", "asset:///")

    /** An asset list with a single 10s ad, bundled in the app (Apple's ads.json has two) */
    const val ONE_AD_ASSET_LIST = "asset:///one_ad.json"

    private const val APPLE_SAMPLE = "https://devstreaming-cdn.apple.com/videos/streaming/examples/interstitial-sample"

    /** One of each kind, all from Apple's public sample, which QA can then change */
    val DEFAULT_BREAKS = listOf(
        CustomAdBreak(BreakPosition.PREROLL, source = AdSource.ASSET_URI, url = "$APPLE_SAMPLE/bipbop_preroll-1/main.m3u8"),
        CustomAdBreak(BreakPosition.MIDROLL, startSec = 20.0, source = AdSource.ASSET_LIST, url = "$APPLE_SAMPLE/ads.json", skipAfterSec = 5.0),
        CustomAdBreak(BreakPosition.POSTROLL, source = AdSource.ASSET_URI, url = "$APPLE_SAMPLE/bipbop_preroll-1/main.m3u8"),
    )

    fun load(context: Context): List<CustomAdBreak> {
        val saved = prefs(context).getString(KEY_BREAKS, null) ?: return DEFAULT_BREAKS
        return try {
            val array = JSONArray(saved)
            (0 until array.length()).map { fromJson(array.getJSONObject(it)) }
        } catch (e: Exception) {
            DEFAULT_BREAKS
        }
    }

    fun save(context: Context, breaks: List<CustomAdBreak>) {
        val array = JSONArray().apply { breaks.forEach { put(toJson(it)) } }
        prefs(context).edit().putString(KEY_BREAKS, array.toString()).apply()
    }

    /** The URLs in a break's URL field, separated by commas (new lines and spaces also work) */
    fun urls(adBreak: CustomAdBreak): List<String> =
        adBreak.url.split(Regex("[\\s,]+")).filter { it.isNotEmpty() }

    /** The ad streams an asset list is made from, or null when the break doesn't make one */
    fun streamList(adBreak: CustomAdBreak): List<String>? =
        urls(adBreak).takeIf { adBreak.source == AdSource.ASSET_LIST && it.isNotEmpty() && it.all(::isStream) }

    /** The ad streams whose lengths [writePlaylist] needs, to make the breaks' asset lists */
    fun streamsToMeasure(breaks: List<CustomAdBreak>): Set<String> =
        breaks.mapNotNull(::streamList).flatten().toSet()

    private fun isStream(url: String) = Uri.parse(url).path.orEmpty().lowercase().endsWith(".m3u8")

    /** What is wrong with [breaks], or null when they can be played */
    fun validate(breaks: List<CustomAdBreak>): String? {
        breaks.forEachIndexed { index, adBreak ->
            val name = "Break ${index + 1}"
            val urls = urls(adBreak)
            if (urls.isEmpty()) return "$name: give a URL"
            urls.forEach { url ->
                if (URL_SCHEMES.none { url.startsWith(it) }) return "$name: each URL must start with http://, https:// or asset:///"
                if (url.contains('"')) return "$name: a URL cannot contain quotes"
            }
            // The player reads an asset list as JSON and an ad stream as HLS; the wrong kind skips the break
            if (adBreak.source == AdSource.ASSET_URI) {
                if (urls.size > 1) return "$name: an ad stream break takes one URL. For several ads, choose \"${AdSource.ASSET_LIST.label}\""
                if (Uri.parse(urls[0]).path.orEmpty().lowercase().endsWith(".json")) {
                    return "$name: this URL is an asset list (.json). Choose \"${AdSource.ASSET_LIST.label}\", or give an ad stream (.m3u8)"
                }
            }
            if (adBreak.source == AdSource.ASSET_LIST && streamList(adBreak) == null && urls.size > 1) {
                return "$name: give one asset list URL (.json), or ad stream URLs (.m3u8) only, separated by commas"
            }
            if (adBreak.position == BreakPosition.MIDROLL &&
                (adBreak.startSec <= 0.0 || adBreak.startSec >= CONTENT_DURATION_SEC)
            ) {
                return "$name: a midroll must start between 0 and ${CONTENT_DURATION_SEC.toInt()} seconds"
            }
            if (adBreak.durationSec != null && adBreak.durationSec <= 0.0) return "$name: the play limit must be more than 0"
            if (adBreak.skipAfterSec != null && adBreak.skipAfterSec < 0.0) return "$name: the skip time cannot be negative"
        }
        return null
    }

    /**
     * Writes the playlist for [breaks] and returns its URI, for a media item with HLS interstitials.
     * A break made from ad streams gets an asset list written next to it, with each ad's length
     * from [streamSeconds] (see [streamsToMeasure])
     */
    fun writePlaylist(context: Context, breaks: List<CustomAdBreak>, streamSeconds: Map<String, Double> = emptyMap()): Uri {
        val template = context.assets.open(TEMPLATE_ASSET).bufferedReader().use { it.readLines() }
        val interstitials = breaks.mapIndexed { index, adBreak ->
            val list = streamList(adBreak)?.let { streams ->
                val file = File(context.filesDir, "custom_list_${index + 1}.json")
                file.writeText(assetList(streams, streamSeconds, adBreak.skipAfterSec))
                Uri.fromFile(file).toString()
            }
            dateRange(index, adBreak, list)
        }
        val playlist = buildList {
            add("#EXTM3U")
            add("# FastPix sample: custom ads set up in the app")
            template.drop(1)
                // The template's own comments and interstitials are replaced by QA's
                .filterNot { it.startsWith("# ") || it == "#" || it.startsWith("#EXT-X-DATERANGE") }
                .forEach { line ->
                    add(line)
                    if (line.startsWith("#EXT-X-PROGRAM-DATE-TIME")) addAll(interstitials)
                }
        }
        val file = File(context.filesDir, PLAYLIST_FILE)
        file.writeText(playlist.joinToString("\n", postfix = "\n"))
        return Uri.fromFile(file)
    }

    /**
     * An asset list of [streams]. Media3 gives an asset list's ads only the list's own skip control,
     * not the break's X-SKIP-CONTROL-OFFSET, so the break's skip time is written into the list too
     */
    fun assetList(streams: List<String>, streamSeconds: Map<String, Double>, skipAfterSec: Double?): String =
        JSONObject().apply {
            put("ASSETS", JSONArray().apply {
                streams.forEach { url ->
                    val seconds = streamSeconds[url] ?: throw IllegalArgumentException("no length for $url")
                    put(JSONObject().put("URI", url).put("DURATION", seconds))
                }
            })
            skipAfterSec?.let { put("SKIP-CONTROL", JSONObject().put("OFFSET", it)) }
        }.toString(2)

    /** [listUrl]: the asset list made for the break from its ad streams, if it has one */
    private fun dateRange(index: Int, adBreak: CustomAdBreak, listUrl: String?): String {
        val startSec = if (adBreak.position == BreakPosition.MIDROLL) adBreak.startSec else 0.0
        val startDate = isoDate(CONTENT_START_MS + (startSec * 1000).toLong())
        val attributes = buildList {
            add("ID=\"custom-${index + 1}-${adBreak.position.name.lowercase()}\"")
            add("CLASS=\"com.apple.hls.interstitial\"")
            add("START-DATE=\"$startDate\"")
            adBreak.durationSec?.let { add("X-PLAYOUT-LIMIT=${formatSeconds(it)}") }
            adBreak.skipAfterSec?.let { add("X-SKIP-CONTROL-OFFSET=${formatSeconds(it)}") }
            when (adBreak.source) {
                AdSource.ASSET_URI -> add("X-ASSET-URI=\"${urls(adBreak).first()}\"")
                AdSource.ASSET_LIST -> add("X-ASSET-LIST=\"${listUrl ?: urls(adBreak).first()}\"")
            }
            when (adBreak.position) {
                BreakPosition.PREROLL -> add("CUE=\"PRE\"")
                BreakPosition.POSTROLL -> add("CUE=\"POST\"")
                BreakPosition.MIDROLL -> Unit
            }
            add("X-RESUME-OFFSET=0")
        }
        return "#EXT-X-DATERANGE:" + attributes.joinToString(",")
    }

    private fun isoDate(epochMs: Long): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date(epochMs))

    private fun formatSeconds(value: Double): String =
        if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()

    private fun toJson(adBreak: CustomAdBreak) = JSONObject().apply {
        put("position", adBreak.position.name)
        put("startSec", adBreak.startSec)
        put("source", adBreak.source.name)
        put("url", adBreak.url)
        adBreak.durationSec?.let { put("durationSec", it) }
        adBreak.skipAfterSec?.let { put("skipAfterSec", it) }
    }

    private fun fromJson(json: JSONObject) = CustomAdBreak(
        position = BreakPosition.valueOf(json.getString("position")),
        startSec = json.optDouble("startSec", 0.0),
        source = AdSource.valueOf(json.getString("source")),
        url = json.getString("url"),
        durationSec = if (json.has("durationSec")) json.getDouble("durationSec") else null,
        skipAfterSec = if (json.has("skipAfterSec")) json.getDouble("skipAfterSec") else null,
    )

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
