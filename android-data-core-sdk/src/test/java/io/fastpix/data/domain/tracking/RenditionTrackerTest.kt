package io.fastpix.data.domain.tracking

import io.fastpix.data.domain.SDKConfiguration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class RenditionTrackerTest {

    private lateinit var player: FakePlayer
    private lateinit var config: SDKConfiguration

    @Before
    fun setUp() {
        player = FakePlayer()
        config = SDKConfiguration(workspaceId = "ws", playerListener = player)
        RenditionTracker.reset()
    }

    @Test
    fun `initial rendition waits for a non-zero bitrate`() {
        player.bitrate = "null"
        RenditionTracker.observe(config)
        assertNull(RenditionTracker.initial())

        player.bitrate = "1500000"
        player.fps = 30
        player.width = 1280
        player.height = 720
        player.videoCodecValue = "avc1.64001f"
        player.audioCodecValue = "mp4a.40.2"
        RenditionTracker.observe(config)

        val initial = RenditionTracker.initial()!!
        assertEquals(1_500_000L, initial.bitrate)
        assertEquals(30.0, initial.fps!!, 0.0)
        assertEquals(720, initial.height)
        assertEquals("h264", initial.videoCodec)
        assertEquals("aac", initial.audioCodec)
    }

    @Test
    fun `a single-rendition playlist without a bitrate gets its initial rendition from the first variantChanged`() {
        player.bitrate = "null"
        player.width = 1024
        player.height = 576
        player.videoCodecValue = "avc1.64001f"
        // Any other event: the size may still be a preroll's, so nothing is captured yet
        RenditionTracker.observe(config)
        assertNull(RenditionTracker.initial())

        val first = RenditionTracker.onVariantChanged(config)!!
        assertNull(first.bitrateShift)
        val initial = RenditionTracker.initial()!!
        assertNull(initial.bitrate)
        assertEquals(1024, initial.width)
        assertEquals(576, initial.height)
        assertEquals("h264", initial.videoCodec)
    }

    @Test
    fun `initial rendition is captured only once`() {
        player.bitrate = "1500000"
        RenditionTracker.observe(config)
        player.bitrate = "3000000"
        RenditionTracker.observe(config)

        assertEquals(1_500_000L, RenditionTracker.initial()!!.bitrate)
    }

    @Test
    fun `switches are signed and counted by direction`() {
        player.bitrate = "1500000"
        RenditionTracker.observe(config)
        assertEquals(RenditionTracker.Switches(0, 0, null), RenditionTracker.switches(config))

        player.bitrate = "3000000"
        val up = RenditionTracker.onVariantChanged(config)!!
        assertEquals(1_500_000L, up.bitrateShift)
        assertEquals(1, up.switches.upshiftCount)
        assertNotNull(up.switches.lastChangedTime)

        player.bitrate = "800000"
        val down = RenditionTracker.onVariantChanged(config)!!
        assertEquals(-2_200_000L, down.bitrateShift)
        assertEquals(1, down.switches.upshiftCount)
        assertEquals(1, down.switches.downshiftCount)
    }

    @Test
    fun `the first variantChanged is the first rendition, not a switch`() {
        player.bitrate = "1500000"
        val first = RenditionTracker.onVariantChanged(config)!!
        assertNull(first.bitrateShift)
        assertEquals(0, first.switches.upshiftCount)
        assertEquals(0, first.switches.downshiftCount)
        assertNotNull("stamped on the first rendition too", first.switches.lastChangedTime)

        player.bitrate = "3000000"
        val up = RenditionTracker.onVariantChanged(config)!!
        assertEquals(1_500_000L, up.bitrateShift)
        assertEquals(1, up.switches.upshiftCount)
    }

    @Test
    fun `same bitrate is not a switch`() {
        player.bitrate = "1500000"
        RenditionTracker.observe(config)

        val same = RenditionTracker.onVariantChanged(config)!!
        assertNull(same.bitrateShift)
        assertEquals(0, same.switches.upshiftCount)
        assertEquals(0, same.switches.downshiftCount)
        assertNotNull(same.switches.lastChangedTime) // every variantChanged is stamped
    }

    @Test
    fun `declared fractional frame rate is kept, not truncated`() {
        player.bitrate = "1500000"
        player.declaredFps = 23.976023976
        RenditionTracker.observe(config)
        assertEquals(23.976, RenditionTracker.initial()!!.fps!!, 0.0)
    }

    @Test
    fun `codecs are mapped to the shared vocabulary`() {
        player.bitrate = "1500000"
        player.videoCodecValue = "hvc1.1.6.L93.B0"
        player.audioCodecValue = "ec-3"
        RenditionTracker.observe(config)

        val initial = RenditionTracker.initial()!!
        assertEquals("h265", initial.videoCodec)
        assertEquals("eac3", initial.audioCodec)
    }

    @Test
    fun `an unmapped codec is omitted, never sent raw`() {
        player.bitrate = "1500000"
        player.videoCodecValue = "vp09.00.10.08"
        RenditionTracker.observe(config)
        assertNull(RenditionTracker.initial()!!.videoCodec)
    }

    @Test
    fun `progressive sources capture media fields but never switches`() {
        player.url = "https://cdn.example.com/video.mp4"
        player.width = 1920
        player.height = 1080
        player.fps = 30
        player.videoCodecValue = "avc1.640028"
        RenditionTracker.observe(config)

        val initial = RenditionTracker.initial()!!
        assertNull(initial.bitrate)
        assertEquals(1080, initial.height)
        assertEquals("h264", initial.videoCodec)
        assertEquals(30.0, initial.fps!!, 0.0)
        assertNull(RenditionTracker.switches(config))
        assertNull(RenditionTracker.onVariantChanged(config))
    }

    @Test
    fun `progressive capture waits for a known video format`() {
        player.url = "https://cdn.example.com/video.mp4"
        RenditionTracker.observe(config)
        assertNull(RenditionTracker.initial())
    }
}
