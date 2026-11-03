package io.fastpix.data.utils

import android.net.Uri

/**
 * Extracts the raw CMCD a player attached to one media request, for
 * [io.fastpix.data.domain.model.BandwidthModel.cmcdPayload]. Works with both CTA-5004 modes:
 * the decoded `CMCD` query argument, or the `CMCD-*` request header values joined with commas.
 *
 * With Media3, pass `loadEventInfo.dataSpec.uri` and `loadEventInfo.dataSpec.httpRequestHeaders`
 * from `onLoadCompleted`, `onLoadError` or `onLoadCanceled`.
 */
object CmcdPayload {

    fun from(uri: Uri?, requestHeaders: Map<String, String>): String? {
        val query = try {
            uri?.getQueryParameter("CMCD")
        } catch (e: UnsupportedOperationException) {
            null // opaque URI: no query
        }
        if (!query.isNullOrBlank()) return query
        return requestHeaders
            .filterKeys { it.startsWith("CMCD-", ignoreCase = true) }
            .values
            .filter { it.isNotBlank() }
            .joinToString(",")
            .takeIf { it.isNotEmpty() }
    }
}
