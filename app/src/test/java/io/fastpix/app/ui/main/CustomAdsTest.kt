package io.fastpix.app.ui.main

import android.content.Context
import androidx.media3.common.C
import android.net.Uri
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CustomAdsTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    /** The playlist as Media3 reads it, so its interstitials are exactly what the player will play */
    private fun parse(uri: Uri): HlsMediaPlaylist =
        File(uri.path!!).inputStream().use { HlsPlaylistParser().parse(uri, it) } as HlsMediaPlaylist

    @Test
    fun `each break becomes an interstitial Media3 reads with its position and source`() {
        val breaks = listOf(
            CustomAdBreak(BreakPosition.PREROLL, source = AdSource.ASSET_URI, url = "https://ads.example/pre.m3u8"),
            CustomAdBreak(BreakPosition.MIDROLL, 20.0, AdSource.ASSET_LIST, "https://ads.example/mid.json", durationSec = 25.0),
            CustomAdBreak(BreakPosition.MIDROLL, 45.5, AdSource.ASSET_URI, "https://ads.example/mid2.m3u8"),
            CustomAdBreak(BreakPosition.POSTROLL, source = AdSource.ASSET_LIST, url = "https://ads.example/post.json"),
        )
        val playlist = parse(CustomAds.writePlaylist(context, breaks))

        val interstitials = playlist.interstitials
        assertEquals(4, interstitials.size)
        val (pre, mid, mid2, post) = interstitials
        val contentStartUs = interstitials.first().startDateUnixUs

        assertTrue(HlsMediaPlaylist.Interstitial.CUE_TRIGGER_PRE in pre.cue)
        assertEquals("https://ads.example/pre.m3u8", pre.assetUri.toString())
        assertNull(pre.assetListUri)

        assertEquals(20_000_000L, mid.startDateUnixUs - contentStartUs)
        assertEquals("https://ads.example/mid.json", mid.assetListUri.toString())
        assertNull(mid.assetUri)
        assertEquals(25_000_000L, mid.playoutLimitUs)

        assertEquals(45_500_000L, mid2.startDateUnixUs - contentStartUs)
        assertEquals("https://ads.example/mid2.m3u8", mid2.assetUri.toString())

        assertTrue(HlsMediaPlaylist.Interstitial.CUE_TRIGGER_POST in post.cue)
        assertEquals("https://ads.example/post.json", post.assetListUri.toString())

        // The content itself is the template's, untouched
        assertTrue(playlist.hasEndTag)
        assertTrue(playlist.segments.size > 10)
    }

    @Test
    fun `no breaks plays the content without ads`() {
        val playlist = parse(CustomAds.writePlaylist(context, emptyList()))
        assertTrue(playlist.interstitials.isEmpty())
        assertTrue(playlist.segments.size > 10)
    }

    @Test
    fun `the default setup is valid and is what a first run shows`() {
        assertNull(CustomAds.validate(CustomAds.DEFAULT_BREAKS))
        context.getSharedPreferences("fastpix_sample_custom_ads", Context.MODE_PRIVATE).edit().clear().commit()
        assertEquals(CustomAds.DEFAULT_BREAKS, CustomAds.load(context))
    }

    @Test
    fun `a saved setup comes back as it was`() {
        val breaks = listOf(
            CustomAdBreak(BreakPosition.POSTROLL, source = AdSource.ASSET_LIST, url = "https://ads.example/a.json"),
            CustomAdBreak(BreakPosition.MIDROLL, 12.5, AdSource.ASSET_URI, "https://ads.example/b.m3u8", durationSec = 6.0),
        )
        CustomAds.save(context, breaks)
        assertEquals(breaks, CustomAds.load(context))
    }

    @Test
    fun `a skip time becomes the interstitial's skip control, which Media3 reads`() {
        val breaks = listOf(
            CustomAdBreak(BreakPosition.PREROLL, source = AdSource.ASSET_URI, url = "https://ads.example/pre.m3u8", skipAfterSec = 5.0),
            CustomAdBreak(BreakPosition.MIDROLL, 20.0, AdSource.ASSET_LIST, "https://ads.example/mid.json", skipAfterSec = 2.5),
            CustomAdBreak(BreakPosition.POSTROLL, source = AdSource.ASSET_URI, url = "https://ads.example/post.m3u8"),
        )
        val (pre, mid, post) = parse(CustomAds.writePlaylist(context, breaks)).interstitials

        assertEquals(5_000_000L, pre.skipControlOffsetUs)
        assertEquals(2_500_000L, mid.skipControlOffsetUs)
        assertEquals("no skip time: not skippable", C.TIME_UNSET, post.skipControlOffsetUs)
    }

    @Test
    fun `the skip time is saved with the break`() {
        val breaks = listOf(CustomAdBreak(BreakPosition.PREROLL, source = AdSource.ASSET_URI, url = "https://ads.example/pre.m3u8", skipAfterSec = 3.0))
        CustomAds.save(context, breaks)
        assertEquals(breaks, CustomAds.load(context))
    }

    @Test
    fun `invalid breaks are explained`() {
        fun error(adBreak: CustomAdBreak) = CustomAds.validate(listOf(adBreak))
        val ok = CustomAdBreak(BreakPosition.MIDROLL, 10.0, AdSource.ASSET_URI, "https://ads.example/a.m3u8")
        assertNull(error(ok))
        assertNotNull(error(ok.copy(url = "ads.example/a.m3u8")))
        assertNotNull(error(ok.copy(url = "https://ads.example/a \"b\".m3u8")))
        assertNotNull(error(ok.copy(startSec = 0.0)))
        assertNotNull(error(ok.copy(startSec = CustomAds.CONTENT_DURATION_SEC)))
        assertNotNull(error(ok.copy(durationSec = 0.0)))
        assertNotNull(error(ok.copy(skipAfterSec = -1.0)))
        assertNull(error(ok.copy(skipAfterSec = 0.0)))
        // Ad streams given as an asset list: the app makes the list from them
        assertNull(error(ok.copy(source = AdSource.ASSET_LIST)))
        assertNull(error(ok.copy(source = AdSource.ASSET_LIST, url = "https://ads.example/a.m3u8\nhttps://ads.example/b.m3u8")))
        assertNotNull(error(ok.copy(source = AdSource.ASSET_LIST, url = "https://ads.example/a.m3u8\nhttps://ads.example/list.json")))
        assertNotNull(error(ok.copy(url = "https://ads.example/a.m3u8\nhttps://ads.example/b.m3u8"))) // one ad stream per break
        assertNotNull(error(ok.copy(url = "")))
        // An asset list given as an ad stream would be skipped by the player
        assertNotNull(error(ok.copy(url = "https://ads.example/list.json?x=1")))
        assertNull(error(ok.copy(source = AdSource.ASSET_LIST, url = "https://ads.example/list.json")))
        // The bundled one-ad asset list
        assertNull(error(ok.copy(source = AdSource.ASSET_LIST, url = CustomAds.ONE_AD_ASSET_LIST)))
        assertNotNull(error(ok.copy(url = "file:///sdcard/a.m3u8")))
        // Preroll and postroll ignore the start time
        assertNull(error(ok.copy(position = BreakPosition.PREROLL, startSec = 0.0)))
    }

    @Test
    fun `ad stream URLs become an asset list with each ad's length and the break's skip time`() {
        val streams = "https://ads.example/a/main.m3u8\nhttps://ads.example/b.m3u8"
        val breaks = listOf(CustomAdBreak(BreakPosition.PREROLL, source = AdSource.ASSET_LIST, url = streams, skipAfterSec = 3.0))
        assertEquals(setOf("https://ads.example/a/main.m3u8", "https://ads.example/b.m3u8"), CustomAds.streamsToMeasure(breaks))

        val seconds = mapOf("https://ads.example/a/main.m3u8" to 10.0, "https://ads.example/b.m3u8" to 15.5)
        val pre = parse(CustomAds.writePlaylist(context, breaks, seconds)).interstitials.single()
        val listUri = pre.assetListUri!!
        assertEquals("file", listUri.scheme)

        val list = org.json.JSONObject(File(listUri.path!!).readText())
        val assets = list.getJSONArray("ASSETS")
        assertEquals(2, assets.length())
        assertEquals("https://ads.example/a/main.m3u8", assets.getJSONObject(0).getString("URI"))
        assertEquals(10.0, assets.getJSONObject(0).getDouble("DURATION"), 0.0)
        assertEquals(15.5, assets.getJSONObject(1).getDouble("DURATION"), 0.0)
        // Media3 gives an asset list's ads only the list's own skip control
        assertEquals(3.0, list.getJSONObject("SKIP-CONTROL").getDouble("OFFSET"), 0.0)
    }

    @Test
    fun `an asset list URL is used as given`() {
        val breaks = listOf(CustomAdBreak(BreakPosition.PREROLL, source = AdSource.ASSET_LIST, url = "https://ads.example/list.json"))
        assertTrue(CustomAds.streamsToMeasure(breaks).isEmpty())
        assertEquals("https://ads.example/list.json", parse(CustomAds.writePlaylist(context, breaks)).interstitials.single().assetListUri.toString())
    }

    @Test
    fun `a stream's length is its segments' total, through its multivariant playlist`() {
        val master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000\nlow/index.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=2000000\nhigh/index.m3u8\n"
        assertEquals(
            HlsDuration.Parsed.Variant("https://ads.example/ad/low/index.m3u8"),
            HlsDuration.parse(master, "https://ads.example/ad/main.m3u8"),
        )
        val media = "#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6.0,\na.ts\n#EXTINF:4.006,\nb.ts\n#EXT-X-ENDLIST\n"
        val length = HlsDuration.parse(media, "https://ads.example/ad/low/index.m3u8") as HlsDuration.Parsed.Length
        assertEquals(10.006, length.seconds, 1e-9)
        assertEquals(
            HlsDuration.Parsed.Variant("asset:///ads/low.m3u8"),
            HlsDuration.parse(master.replace("low/index.m3u8", "low.m3u8"), "asset:///ads/main.m3u8"),
        )
    }
}
