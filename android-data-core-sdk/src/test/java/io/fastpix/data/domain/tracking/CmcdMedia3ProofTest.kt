package io.fastpix.data.domain.tracking

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.upstream.CmcdConfiguration
import androidx.media3.test.utils.robolectric.CapturingRenderersFactory
import androidx.media3.test.utils.FakeClock
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper
import androidx.test.core.app.ApplicationProvider
import io.fastpix.data.utils.CmcdPayload
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Collections
import java.util.concurrent.TimeUnit

/**
 * Proof for the Media3 version FastPix supports (1.8.0): the DataSpec exposed by the load
 * callbacks carries the final, outgoing CMCD in both transmission modes. If a callback ever saw
 * a DataSpec from before CMCD was applied, the SDK would silently report nothing; these tests
 * fail instead. Media is a tiny local HLS (TS) and DASH (fMP4) stream served by a mock server.
 */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CmcdMedia3ProofTest {

    @get:Rule
    val mediaCodecConfig: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    private lateinit var context: Context
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl!!.encodedPath.removePrefix("/")
                val stream = javaClass.classLoader!!.getResourceAsStream("cmcd/$path")
                    ?: return MockResponse().setResponseCode(404)
                return MockResponse().setBody(Buffer().readFrom(stream)).setHeader("Content-Type", contentType(path))
            }
        }
        server.start()
    }

    @After
    fun tearDown() = server.shutdown()

    private fun contentType(path: String) = when {
        path.endsWith(".m3u8") -> "application/vnd.apple.mpegurl"
        path.endsWith(".mpd") -> "application/dash+xml"
        path.endsWith(".ts") -> "video/mp2t"
        else -> "video/iso.segment"
    }

    private fun isMediaSegment(path: String) = path.endsWith(".ts") || path.endsWith(".m4s")

    /** Plays [path] to the end and returns what the load callbacks saw and what the server received */
    private fun play(path: String, mode: Int): Pair<List<LoadEventInfo>, List<RecordedRequest>> {
        val cmcd = CmcdConfiguration.Factory {
            CmcdConfiguration("session-1", "content-1", object : CmcdConfiguration.RequestConfig {}, mode)
        }
        val clock = FakeClock(/* isAutoAdvancing= */ true)
        val player = ExoPlayer.Builder(context, CapturingRenderersFactory(context, clock))
            .setClock(clock)
            .setMediaSourceFactory(DefaultMediaSourceFactory(context).setCmcdConfigurationFactory(cmcd))
            .build()
        val loads = Collections.synchronizedList(mutableListOf<LoadEventInfo>())
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onLoadCompleted(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: LoadEventInfo,
                mediaLoadData: MediaLoadData,
            ) {
                loads += loadEventInfo
            }
        })
        player.setMediaItem(MediaItem.fromUri(server.url("/$path").toString()))
        player.prepare()
        player.play()
        TestPlayerRunHelper.run(player).untilState(Player.STATE_ENDED)
        player.release()

        val requests = mutableListOf<RecordedRequest>()
        while (true) requests += server.takeRequest(100, TimeUnit.MILLISECONDS) ?: break
        return loads.toList() to requests
    }

    private fun cmcdHeaders(headers: Map<String, String>) = headers.filterKeys { it.startsWith("CMCD-", true) }

    private fun assertSegmentsCarryCmcd(path: String, mode: Int) {
        val (loads, requests) = play(path, mode)
        val segmentLoads = loads.filter { isMediaSegment(it.dataSpec.uri.path.orEmpty()) }
        assertTrue("no media segments were loaded", segmentLoads.isNotEmpty())

        segmentLoads.forEach { load ->
            val loadPath = load.dataSpec.uri.path!!
            val received = requests.single { it.requestUrl!!.encodedPath == loadPath }
            val payload = CmcdPayload.from(load.dataSpec.uri, load.dataSpec.httpRequestHeaders)
            assertNotNull("the load callback exposed no CMCD for $loadPath", payload)

            if (mode == CmcdConfiguration.MODE_REQUEST_HEADER) {
                val sent = cmcdHeaders(load.dataSpec.httpRequestHeaders)
                val got = received.headers.names().filter { it.startsWith("CMCD-", true) }
                    .associateWith { received.getHeader(it)!! }
                assertTrue("server received no CMCD headers for $loadPath", got.isNotEmpty())
                assertEquals("headers differ for $loadPath", got.mapKeys { it.key.lowercase() }, sent.mapKeys { it.key.lowercase() })
                assertEquals(null, received.requestUrl!!.queryParameter("CMCD"))
            } else {
                val got = received.requestUrl!!.queryParameter("CMCD")
                assertNotNull("server received no CMCD query for $loadPath", got)
                assertEquals("query differs for $loadPath", got, payload)
                assertTrue(cmcdHeaders(received.headers.toMap()).isEmpty())
            }

            val fields = CmcdParser.parse(payload)
            assertEquals(JsonPrimitive("session-1"), fields["rqmcsnid"])
            assertEquals(JsonPrimitive("content-1"), fields["rqmcctid"])
            // HLS TS segments mux audio and video, so Media3 sends no single object type (ot) for them
            if (loadPath.endsWith(".m4s")) assertTrue("no object type for $loadPath", fields.containsKey("rqmcobty"))
            println("CMCD ${if (mode == CmcdConfiguration.MODE_REQUEST_HEADER) "header" else "query"} $loadPath -> $payload")
        }
    }

    @Test
    fun `HLS - header mode - callbacks expose the CMCD headers the server received`() =
        assertSegmentsCarryCmcd("hls/playlist.m3u8", CmcdConfiguration.MODE_REQUEST_HEADER)

    @Test
    fun `HLS - query mode - callbacks expose the CMCD query the server received`() =
        assertSegmentsCarryCmcd("hls/playlist.m3u8", CmcdConfiguration.MODE_QUERY_PARAMETER)

    @Test
    fun `DASH - header mode - callbacks expose the CMCD headers the server received`() =
        assertSegmentsCarryCmcd("dash/manifest.mpd", CmcdConfiguration.MODE_REQUEST_HEADER)

    @Test
    fun `DASH - query mode - callbacks expose the CMCD query the server received`() =
        assertSegmentsCarryCmcd("dash/manifest.mpd", CmcdConfiguration.MODE_QUERY_PARAMETER)
}
