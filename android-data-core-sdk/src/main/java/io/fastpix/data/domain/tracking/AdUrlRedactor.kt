package io.fastpix.data.domain.tracking

/**
 * Removes what ad URLs carry beyond the address: signed tokens, user identifiers and targeting
 * parameters sit in the userinfo, query, fragment and sometimes the path.
 */
internal object AdUrlRedactor {

    const val MARKER = "redacted"
    const val MAX_ERROR_MESSAGE_LENGTH = 256

    private val ABSOLUTE_URL = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*://)(?:[^/?#]*@)?([^/?#]*)([^?#]*)")
    private val TOKEN_SEGMENT = Regex("^[A-Za-z0-9+_=-]{32,}$")
    private val URL_IN_TEXT = Regex("[a-zA-Z][a-zA-Z0-9+.-]*://[^\\s\"'<>]+")

    /** Scheme, host and path only, with token-like path segments replaced by [MARKER] */
    fun redactUrl(url: String?): String? {
        if (url == null) return null
        val match = ABSOLUTE_URL.find(url)
            ?: return maskTokens(url.substringBefore('#').substringBefore('?'))
        val (scheme, host, path) = match.destructured
        return scheme + host + maskTokens(path)
    }

    /** Embedded URLs are redacted first: truncating first could leave a whole token under the cap */
    fun redactMessage(message: String?): String? =
        message?.replace(URL_IN_TEXT) { redactUrl(it.value).orEmpty() }?.take(MAX_ERROR_MESSAGE_LENGTH)

    private fun maskTokens(path: String): String =
        path.split('/').joinToString("/") { if (TOKEN_SEGMENT.matches(it)) MARKER else it }
}
