package io.fastpix.data.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The same names the Web SDK's buildRenditionName gives */
class RenditionNameTest {

    @Test
    fun `tiers by the shorter side`() {
        assertEquals("1080p FHD", RenditionName.from(1920, 1080))
        assertEquals("720p HD", RenditionName.from(1280, 720))
        assertEquals("1440p QHD", RenditionName.from(2560, 1440))
        assertEquals("2160p 4K", RenditionName.from(3840, 2160))
        assertEquals("480p", RenditionName.from(854, 480))
    }

    @Test
    fun `portrait video is named by its shorter side`() {
        assertEquals("1080p FHD", RenditionName.from(1080, 1920))
    }

    @Test
    fun `dynamic range is added unless it is SDR`() {
        assertEquals("2160p 4K PQ", RenditionName.from(3840, 2160, "PQ"))
        assertEquals("1080p FHD HLG", RenditionName.from(1920, 1080, "HLG"))
        assertEquals("1080p FHD", RenditionName.from(1920, 1080, "SDR"))
    }

    @Test
    fun `no size means no name`() {
        assertNull(RenditionName.from(null, 1080))
        assertNull(RenditionName.from(1920, 0))
    }
}
