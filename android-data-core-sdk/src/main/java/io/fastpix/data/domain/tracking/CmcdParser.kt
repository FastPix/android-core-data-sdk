package io.fastpix.data.domain.tracking

import io.fastpix.data.domain.registry.FastPixParameterKey
import kotlinx.serialization.json.JsonPrimitive
import java.net.URLDecoder

/**
 * Parses a CTA-5004 (CMCD) payload into the request_cmcd_* wire keys.
 * Accepts the header form (values joined with commas) or the decoded query form.
 * Unknown keys and malformed entries are dropped; the rest of the payload is kept.
 */
object CmcdParser {

    private enum class Kind { INTEGER, DECIMAL, BOOLEAN, TOKEN, STRING, URL_ENCODED_STRING }

    private data class Field(val key: FastPixParameterKey, val kind: Kind) {
        val wireKey: String get() = key.wireKey
    }

    private val FIELDS: Map<String, Field> = mapOf(
        "br" to Field(FastPixParameterKey.REQUEST_CMCD_BITRATE, Kind.INTEGER),
        "tb" to Field(FastPixParameterKey.REQUEST_CMCD_MAX_BITRATE, Kind.INTEGER),
        "bl" to Field(FastPixParameterKey.REQUEST_CMCD_BUFFER_LENGTH, Kind.INTEGER),
        "bs" to Field(FastPixParameterKey.REQUEST_CMCD_BUFFER_STARVATION, Kind.BOOLEAN),
        "mtp" to Field(FastPixParameterKey.REQUEST_CMCD_THROUGHPUT, Kind.INTEGER),
        "rtp" to Field(FastPixParameterKey.REQUEST_CMCD_REQUESTED_THROUGHPUT, Kind.INTEGER),
        "dl" to Field(FastPixParameterKey.REQUEST_CMCD_DEADLINE, Kind.INTEGER),
        "ot" to Field(FastPixParameterKey.REQUEST_CMCD_OBJECT_TYPE, Kind.TOKEN),
        "d" to Field(FastPixParameterKey.REQUEST_CMCD_OBJECT_DURATION, Kind.INTEGER),
        "nor" to Field(FastPixParameterKey.REQUEST_CMCD_NEXT_OBJECT, Kind.URL_ENCODED_STRING),
        "nrr" to Field(FastPixParameterKey.REQUEST_CMCD_NEXT_RANGE, Kind.STRING),
        "cid" to Field(FastPixParameterKey.REQUEST_CMCD_CONTENT_ID, Kind.STRING),
        "sid" to Field(FastPixParameterKey.REQUEST_CMCD_SESSION_ID, Kind.STRING),
        "sf" to Field(FastPixParameterKey.REQUEST_CMCD_STREAM_FORMAT, Kind.TOKEN),
        "st" to Field(FastPixParameterKey.REQUEST_CMCD_STREAM_TYPE, Kind.TOKEN),
        "su" to Field(FastPixParameterKey.REQUEST_CMCD_STARTUP, Kind.BOOLEAN),
        "pr" to Field(FastPixParameterKey.REQUEST_CMCD_PLAYBACK_RATE, Kind.DECIMAL),
        "v" to Field(FastPixParameterKey.REQUEST_CMCD_VERSION, Kind.INTEGER),
    )

    /** Every wire key the parser can emit */
    val KEYS: Set<String> = FIELDS.values.map { it.wireKey }.toSet()

    fun parse(payload: String?): Map<String, JsonPrimitive> {
        if (payload.isNullOrBlank()) return emptyMap()
        val result = mutableMapOf<String, JsonPrimitive>()
        for (entry in splitEntries(payload)) {
            val separator = entry.indexOf('=')
            val key = (if (separator < 0) entry else entry.substring(0, separator)).trim()
            val field = FIELDS[key] ?: continue
            val raw = if (separator < 0) null else entry.substring(separator + 1).trim()
            convert(raw, field.kind)?.let { result[field.wireKey] = it }
        }
        return result
    }

    private fun convert(raw: String?, kind: Kind): JsonPrimitive? = when (kind) {
        // A boolean key present without a value is true
        Kind.BOOLEAN -> when (raw) {
            null, "true" -> JsonPrimitive(true)
            "false" -> JsonPrimitive(false)
            else -> null
        }
        Kind.INTEGER -> raw?.toLongOrNull()?.let(::JsonPrimitive)
        Kind.DECIMAL -> raw?.toDoubleOrNull()?.takeIf { it.isFinite() }?.let(::JsonPrimitive)
        Kind.TOKEN -> raw?.takeIf { it.isNotEmpty() && !it.startsWith('"') }?.let(::JsonPrimitive)
        Kind.STRING -> raw?.let(::unquote)?.let(::JsonPrimitive)
        // CTA-5004 URL-encodes nor; it is sent decoded so it reads as the relative path it is
        Kind.URL_ENCODED_STRING -> raw?.let(::unquote)?.let(::urlDecode)?.let(::JsonPrimitive)
    }

    /** Splits on commas that are not inside a quoted string */
    private fun splitEntries(payload: String): List<String> {
        val entries = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var escaped = false
        for (c in payload) {
            when {
                escaped -> { current.append(c); escaped = false }
                c == '\\' && inQuotes -> { current.append(c); escaped = true }
                c == '"' -> { current.append(c); inQuotes = !inQuotes }
                c == ',' && !inQuotes -> { entries += current.toString(); current.clear() }
                else -> current.append(c)
            }
        }
        entries += current.toString()
        return entries.map { it.trim() }.filter { it.isNotEmpty() }
    }

    /** Percent-decodes; a literal '+' stays '+'. Null when the encoding is malformed */
    private fun urlDecode(value: String): String? = try {
        URLDecoder.decode(value.replace("+", "%2B"), "UTF-8").takeIf { it.isNotEmpty() }
    } catch (e: IllegalArgumentException) {
        null
    }

    /** Removes surrounding quotes and unescapes \" and \; null when not a well-formed quoted string */
    private fun unquote(raw: String): String? {
        if (raw.length < 2 || !raw.startsWith('"') || !raw.endsWith('"')) return null
        val inner = raw.substring(1, raw.length - 1)
        val out = StringBuilder()
        var escaped = false
        for (c in inner) {
            if (escaped) { out.append(c); escaped = false }
            else if (c == '\\') escaped = true
            else out.append(c)
        }
        return out.toString().takeIf { it.isNotEmpty() }
    }
}
