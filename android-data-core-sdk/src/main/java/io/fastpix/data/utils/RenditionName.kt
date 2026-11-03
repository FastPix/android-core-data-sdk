package io.fastpix.data.utils

/**
 * video_source_rendition_name built from the rendition itself, as the Web SDK does
 * (buildRenditionName), for manifests that name no rendition: the shorter side plus "p", a tier
 * (4K, QHD, FHD, HD) and the dynamic range unless it is SDR. "1080p FHD", "2160p 4K PQ", "480p"
 */
object RenditionName {

    /** Null when the size is unknown, so the field is left out */
    @JvmStatic
    fun from(width: Int?, height: Int?, dynamicRange: String? = null): String? {
        val w = width?.takeIf { it > 0 } ?: return null
        val h = height?.takeIf { it > 0 } ?: return null
        // The shorter side, so a portrait 1080x1920 clip is 1080p, not 1920p
        val lines = minOf(w, h)
        val tier = when {
            lines >= 2160 -> "4K"
            lines >= 1440 -> "QHD"
            lines >= 1080 -> "FHD"
            lines >= 720 -> "HD"
            else -> null
        }
        val range = dynamicRange?.trim()?.takeIf { it.isNotEmpty() && !it.equals("SDR", ignoreCase = true) }
        return listOfNotNull("${lines}p", tier, range).joinToString(" ")
    }
}
