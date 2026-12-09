package io.fastpix.data.domain.tracking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdUrlRedactorTest {

    @Test
    fun `a signed url keeps only scheme, host and path`() {
        assertEquals(
            "https://ads.example.com/mid/ad1.m3u8",
            AdUrlRedactor.redactUrl("https://user:secret@ads.example.com/mid/ad1.m3u8?sig=abc&uid=42#frag"),
        )
    }

    @Test
    fun `a token in the path is masked`() {
        val token = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
        assertEquals(
            "https://ads.example.com/${AdUrlRedactor.MARKER}/ad.m3u8",
            AdUrlRedactor.redactUrl("https://ads.example.com/$token/ad.m3u8"),
        )
    }

    @Test
    fun `a short path segment is kept`() {
        assertEquals("https://a.example.com/x/ad-1.mp4", AdUrlRedactor.redactUrl("https://a.example.com/x/ad-1.mp4"))
    }

    @Test
    fun `a value that is not an absolute url still loses its query`() {
        assertEquals("/ads/list.json", AdUrlRedactor.redactUrl("/ads/list.json?token=1"))
        assertNull(AdUrlRedactor.redactUrl(null))
    }

    @Test
    fun `a url inside an error message is redacted before the message is capped`() {
        val message = "Load failed: https://ads.example.com/ad.m3u8?sig=secret (404)"
        assertEquals("Load failed: https://ads.example.com/ad.m3u8 (404)", AdUrlRedactor.redactMessage(message))
    }

    @Test
    fun `a token near the cap cannot survive truncation`() {
        val message = "x".repeat(240) + " https://a.example.com/p?sig=" + "s".repeat(40)
        val redacted = AdUrlRedactor.redactMessage(message)!!
        assertTrue(redacted.length <= AdUrlRedactor.MAX_ERROR_MESSAGE_LENGTH)
        assertFalse(redacted.contains("sig="))
    }
}
