package io.tripventory.publicweb.seo

import io.tripventory.publicweb.catalogue.PublicLocale
import io.tripventory.publicweb.config.PublicWebProperties
import org.springframework.stereotype.Component
import java.net.URI

/**
 * Generates deterministic absolute canonical URLs from the trusted configured origin
 * (never from HTTP Host headers), strips tracking parameters, and validates local return paths.
 */
@Component
class PublicUrlCanonicalizer(
    private val properties: PublicWebProperties,
) {
    fun canonicalUrl(path: String, query: String? = null): String {
        val cleanPath = normalizePath(path)
        val cleanQuery = if (query.isNullOrBlank()) "" else "?$query"
        return "${properties.normalizedBaseUrl}$cleanPath$cleanQuery"
    }

    fun localizedPath(locale: PublicLocale, logicalPath: String): String {
        val normalized = normalizePath(logicalPath)
        return when {
            locale == PublicLocale.EN -> normalized
            normalized == "/" -> "/pl/"
            else -> "/pl$normalized"
        }
    }

    fun normalizePath(path: String): String {
        val trimmed = path.trim()
        if (trimmed.isEmpty() || trimmed == "/") return "/"
        if (trimmed == "/pl" || trimmed == "/pl/") return "/pl/"
        val withLead = if (trimmed.startsWith("/")) trimmed else "/$trimmed"
        return withLead.replace(MULTI_SLASH, "/").trimEnd('/').ifEmpty { "/" }
    }

    /** Rejects external origins, protocol-relative URLs, and javascript:/data: schemes. */
    fun safeLocalReturnTo(candidate: String?): String? {
        if (candidate.isNullOrBlank()) return null
        val t = candidate.trim()
        if (!t.startsWith("/") || t.startsWith("//") || t.contains('\\') || t.contains('\r') || t.contains('\n')) {
            return null
        }
        val parsed = runCatching { URI(t) }.getOrNull() ?: return null
        if (parsed.scheme != null || parsed.host != null || parsed.userInfo != null) return null
        return t
    }

    fun stripTrackingParams(params: Map<String, Array<String>>): Map<String, String> =
        params.entries
            .filter { (k, v) ->
                val lk = k.lowercase()
                !lk.startsWith("utm_") && lk !in TRACKING_PARAMS && v.isNotEmpty()
            }
            .associate { (k, v) -> k to v.first() }

    companion object {
        private val MULTI_SLASH = Regex("/+")
        private val TRACKING_PARAMS = setOf("fbclid", "gclid", "dclid", "msclkid", "ref", "mc_cid", "mc_eid")
    }
}
