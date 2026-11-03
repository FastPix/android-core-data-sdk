package io.fastpix.data.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UtilsTest {

    @Test
    fun `language tags keep their region and normalize only form`() {
        assertEquals("en-US", Utils.normalizeLanguageTag("en-US"))
        assertEquals("en-US", Utils.normalizeLanguageTag("en_US"))
        assertEquals("en", Utils.normalizeLanguageTag("eng"))
        assertEquals("pt-BR", Utils.normalizeLanguageTag("pt-br"))
        assertEquals("hi", Utils.normalizeLanguageTag("hi"))
        assertNull(Utils.normalizeLanguageTag("und"))
        assertNull(Utils.normalizeLanguageTag(" "))
        assertNull(Utils.normalizeLanguageTag(null))
    }

    @Test
    fun `codecs map to the shared vocabulary and unmapped ones are dropped`() {
        assertEquals("h264", Utils.videoCodecName("avc1.64001f"))
        assertEquals("h265", Utils.videoCodecName("hev1.1.6.L93.B0"))
        assertEquals("av1", Utils.videoCodecName("av01.0.05M.08"))
        assertEquals("h264", Utils.videoCodecName("avc1.4d401f,mp4a.40.2"))
        assertNull(Utils.videoCodecName("vp09.00.10.08"))
        assertEquals("aac", Utils.audioCodecName("mp4a.40.2"))
        assertEquals("eac3", Utils.audioCodecName("ec-3"))
        assertEquals("ac3", Utils.audioCodecName("ac-3"))
        assertNull(Utils.audioCodecName("opus"))
        assertNull(Utils.audioCodecName(null))
    }

    @Test
    fun `stream protocol is uppercase`() {
        assertEquals("HLS", Utils.streamProtocol("https://x.io/a.m3u8", null))
        assertEquals("DASH", Utils.streamProtocol(null, "application/dash+xml"))
        assertEquals("PROGRESSIVE", Utils.streamProtocol("https://x.io/a.mp4", "video/mp4"))
        assertEquals("PROGRESSIVE", Utils.streamProtocol("https://x.io/a.MOV?token=1", null))
        // An fMP4 HLS stream reports video/mp4 segments; the URL decides
        assertEquals("HLS", Utils.streamProtocol("https://x.io/a.m3u8", "video/mp4"))
        assertNull(Utils.streamProtocol("https://x.io/stream", "video/mp4"))
    }

    @Test
    fun `Dolby Vision codecs map to the codec they are carried in`() {
        assertEquals("h265", Utils.videoCodecName("dvh1.05.06"))
        assertEquals("h265", Utils.videoCodecName("dvhe.08.07"))
        assertEquals("av1", Utils.videoCodecName("dav1.10.09"))
    }

    @Test
    fun `source domain is the last two labels of the host, as on Web`() {
        assertEquals("fastpix.io", Utils.getSourceDomain("https://stream.fastpix.io/abc.m3u8"))
        assertEquals("apple.com", Utils.getSourceDomain("https://devstreaming-cdn.apple.com/a/b.m3u8"))
        assertEquals("fastpix.io", Utils.getSourceDomain("https://fastpix.io/abc.m3u8"))
        assertEquals("192.168.1.10", Utils.getSourceDomain("http://192.168.1.10:8080/live.m3u8"))
        assertNull(Utils.getSourceDomain("asset:///broken_ads.m3u8"))
        assertNull(Utils.getSourceDomain(null))
    }
}
