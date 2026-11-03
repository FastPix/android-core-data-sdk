package io.fastpix.data.domain.tracking

import android.content.Context
import android.net.Uri
import android.widget.FrameLayout
import androidx.media3.common.AdPlaybackState
import androidx.media3.common.AdViewProvider
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsInterstitialsAdsLoader
import androidx.media3.exoplayer.hls.HlsManifest
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.test.utils.CapturingRenderersFactory
import androidx.media3.test.utils.FakeClock
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper
import androidx.test.core.app.ApplicationProvider
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

/**
 * Proof, for the Media3 version FastPix supports (1.8.0), of what the integration's ad bridge
 * reads from the player for HLS interstitials: a new ad group opens a break, each ad is a new
 * (group, index), an ad that played out leaves with an auto transition and a failed one does not,
 * a preroll sits at time 0 under its interstitial ID, and asset lists are reported as requested
 * and answered. Media is a local playlist with a single-asset preroll and a two-ad X-ASSET-LIST midroll.
 */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HlsInterstitialsMedia3ProofTest {

    @get:Rule
    val mediaCodecConfig: ShadowMediaCodecConfig = ShadowMediaCodecConfig.forAllSupportedMimeTypes()

    private lateinit var context: Context
    private lateinit var server: MockWebServer

    /** One change of the ad position, which the bridge turns into ad events */
    private data class Transition(val from: Pair<Int, Int>?, val to: Pair<Int, Int>?, val reason: Int?)

    private class Run(
        val transitions: List<Transition>,
        val groups: Map<Int, AdPlaybackState.AdGroup>,
        val loaderCalls: List<String>,
        val interstitialUris: Map<String, String?>,
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl!!.encodedPath.removePrefix("/")
                val stream = javaClass.classLoader!!.getResourceAsStream("ads/$path")
                    ?: return MockResponse().setResponseCode(404)
                if (path.endsWith(".ts")) {
                    return MockResponse().setBody(Buffer().readFrom(stream)).setHeader("Content-Type", "video/mp2t")
                }
                // Media3 does not resolve interstitial URIs against the playlist, so fixtures name {BASE}
                val text = stream.bufferedReader().readText().replace("{BASE}", server.url("/hls/").toString())
                val type = if (path.endsWith(".json")) "application/json" else "application/vnd.apple.mpegurl"
                return MockResponse().setBody(text).setHeader("Content-Type", type)
            }
        }
        server.start()
    }

    @After
    fun tearDown() = server.shutdown()

    private fun play(playlist: String): Run {
        val loader = HlsInterstitialsAdsLoader(context)
        val loaderCalls = mutableListOf<String>()
        val interstitialUris = mutableMapOf<String, String?>()
        loader.addListener(object : HlsInterstitialsAdsLoader.Listener {
            override fun onContentTimelineChanged(mediaItem: MediaItem, adsId: Any, hlsContentTimeline: Timeline) {
                val manifest = hlsContentTimeline.getWindow(0, Timeline.Window()).manifest as HlsManifest
                manifest.mediaPlaylist.interstitials.forEach {
                    interstitialUris[it.id] = (it.assetListUri ?: it.assetUri)?.lastPathSegment
                }
            }

            override fun onAssetListLoadStarted(mediaItem: MediaItem, adsId: Any, adGroupIndex: Int, adIndexInAdGroup: Int) {
                loaderCalls += "requested $adGroupIndex/$adIndexInAdGroup"
            }

            override fun onAssetListLoadCompleted(
                mediaItem: MediaItem,
                adsId: Any,
                adGroupIndex: Int,
                adIndexInAdGroup: Int,
                assetList: HlsInterstitialsAdsLoader.AssetList,
            ) {
                loaderCalls += "answered $adGroupIndex/$adIndexInAdGroup with ${assetList.assets.size}"
            }

            override fun onPrepareError(
                mediaItem: MediaItem,
                adsId: Any,
                adGroupIndex: Int,
                adIndexInAdGroup: Int,
                exception: IOException,
            ) {
                loaderCalls += "failed $adGroupIndex/$adIndexInAdGroup"
            }
        })
        val adViewProvider = AdViewProvider { FrameLayout(context) }
        val player = ExoPlayer.Builder(context, CapturingRenderersFactory(context))
            .setClock(FakeClock(/* isAutoAdvancing= */ true))
            // Media3's own factory: it prepares the content up front, which the interstitials loader
            // needs. DefaultMediaSourceFactory's ads path prepares it lazily, and playback never starts
            .setMediaSourceFactory(
                HlsInterstitialsAdsLoader.AdsMediaSourceFactory(loader, adViewProvider, DefaultMediaSourceFactory(context))
            )
            .build()
        loader.setPlayer(player)

        val transitions = mutableListOf<Transition>()
        val groups = mutableMapOf<Int, AdPlaybackState.AdGroup>()
        var slot: Pair<Int, Int>? = null
        var reason: Int? = null
        player.addListener(object : Player.Listener {
            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                discontinuityReason: Int,
            ) {
                reason = discontinuityReason
            }

            override fun onEvents(p: Player, events: Player.Events) {
                val now = if (p.isPlayingAd) p.currentAdGroupIndex to p.currentAdIndexInAdGroup else null
                if (now == slot) return
                if (now != null) {
                    val period = p.currentTimeline.getPeriod(p.currentPeriodIndex, Timeline.Period())
                    groups[now.first] = period.adPlaybackState.getAdGroup(now.first)
                }
                transitions += Transition(slot, now, reason)
                slot = now
                reason = null
            }
        })

        player.setMediaItem(
            MediaItem.Builder()
                .setUri(server.url("/hls/$playlist").toString())
                .setAdsConfiguration(
                    MediaItem.AdsConfiguration.Builder(Uri.parse("hls://interstitials")).setAdsId(playlist).build()
                )
                .build()
        )
        player.prepare()
        player.play()
        TestPlayerRunHelper.run(player).ignoringNonFatalErrors().untilState(Player.STATE_ENDED)
        player.release()
        loader.release()
        return Run(transitions, groups, loaderCalls, interstitialUris)
    }

    @Test
    fun `breaks, ads and asset lists read as the ad bridge expects`() {
        val run = play("content.m3u8")
        val auto = Player.DISCONTINUITY_REASON_AUTO_TRANSITION

        // The preroll plays out into content, then the midroll's two ads play back to back
        assertEquals(
            listOf(null to (0 to 0), (0 to 0) to null, null to (1 to 0), (1 to 0) to (1 to 1), (1 to 1) to null),
            run.transitions.map { it.from to it.to },
        )
        // Every ad that played out leaves with an auto transition, which is what the bridge reads as
        // adEnded. How content enters an ad varies between runs and is not read
        run.transitions.filter { it.from != null }.forEach { assertEquals("$it", auto, it.reason) }
        // The preroll sits at time 0 and the midroll later, each under its interstitial ID
        assertEquals(0L, run.groups.getValue(0).timeUs)
        assertEquals("pre", run.groups.getValue(0).ids.first())
        assertTrue(run.groups.getValue(1).timeUs > 0)
        assertEquals("mid", run.groups.getValue(1).ids.first())

        // Only the midroll has an asset list: requested, and answered with both ads
        assertEquals(listOf("requested 1/0", "answered 1/0 with 2"), run.loaderCalls)
        assertEquals(mapOf("pre" to "ad.m3u8", "mid" to "assets.json"), run.interstitialUris)
    }

    @Test
    fun `an ad that fails to load is reported and skipped, not played out`() {
        val run = play("broken-preroll.m3u8")

        assertEquals(listOf("failed 0/0"), run.loaderCalls)
        // Left without an auto transition, so the bridge sends no adEnded for it
        run.transitions.filter { it.from == 0 to 0 }
            .forEach { assertTrue("$it", it.reason != Player.DISCONTINUITY_REASON_AUTO_TRANSITION) }
    }
}
