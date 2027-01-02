package io.tripventory.briefing

import io.tripventory.shared.domain.briefing.SpeedtestUrlParser
import org.springframework.stereotype.Component
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI

data class SpeedtestImportResult(
    val status: String, // DISABLED_BY_POLICY | PARSED_URL_ONLY | FETCHED_CARD | INVALID_URL | BLOCKED_TARGET | FETCH_ERROR
    val resultId: String? = null,
    val canonicalUrl: String? = null,
    val ogImageUrl: String? = null,
    val requestsMade: Int = 0,
    val reason: String? = null,
)

/**
 * Speedtest share-link adapter (TV-1198 Section 3C).
 * External HTTP fetching is DISABLED by default until commercial Ookla permission is confirmed.
 * In unit/E2E tests, an explicit allowlist of local synthetic hosts may be passed via constructor.
 */
@Component
class SpeedtestImportAdapter(
    private val flags: BriefingFeatureFlags,
) {
    private val ogImageRegex = Regex("""<meta[^>]+property=["']og:image["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val maxHtmlBytes = 1024 * 1024
    private val maxRedirects = 3

    fun inspectSharedText(
        sharedText: String,
        allowExternalOverride: Boolean = flags.speedtestExternalImport,
        allowedHosts: Set<String> = setOf("www.speedtest.net"),
        allowLoopbackForTest: Boolean = false,
    ): SpeedtestImportResult {
        val parsed = if (allowLoopbackForTest) {
            parseAnyAllowedHost(sharedText, allowedHosts)
        } else {
            SpeedtestUrlParser.parseFromSharedText(sharedText).firstOrNull()
        } ?: return SpeedtestImportResult("INVALID_URL", requestsMade = 0, reason = "No recognized Speedtest result URL found")

        if (!allowExternalOverride) {
            return SpeedtestImportResult(
                status = "DISABLED_BY_POLICY",
                resultId = parsed.resultId,
                canonicalUrl = parsed.canonicalUrl,
                requestsMade = 0,
                reason = "External Speedtest fetching is disabled pending commercial license confirmation",
            )
        }

        var currentUri = URI(parsed.canonicalUrl)
        var requests = 0
        repeat(maxRedirects + 1) {
            if (!isSafeTarget(currentUri, allowedHosts, allowLoopbackForTest)) {
                return SpeedtestImportResult("BLOCKED_TARGET", parsed.resultId, parsed.canonicalUrl, requestsMade = requests, reason = "Disallowed redirect or target host")
            }
            requests++
            val conn = (currentUri.toURL().openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = "GET"
                connectTimeout = 5000
                readTimeout = 5000
                setRequestProperty("User-Agent", "Tripventory-LinkCheck/1.0")
            }
            try {
                val code = conn.responseCode
                if (code in 301..308) {
                    val loc = conn.getHeaderField("Location") ?: return SpeedtestImportResult("FETCH_ERROR", parsed.resultId, parsed.canonicalUrl, requestsMade = requests, reason = "Redirect missing Location")
                    currentUri = currentUri.resolve(loc)
                    return@repeat
                }
                if (code == 403 || code == 429) {
                    return SpeedtestImportResult("FETCH_ERROR", parsed.resultId, parsed.canonicalUrl, requestsMade = requests, reason = "Upstream returned HTTP $code")
                }
                if (code != 200) {
                    return SpeedtestImportResult("FETCH_ERROR", parsed.resultId, parsed.canonicalUrl, requestsMade = requests, reason = "Unexpected HTTP $code")
                }
                val bytes = conn.inputStream.use { it.readNBytes(maxHtmlBytes) }
                val html = String(bytes, Charsets.UTF_8)
                val ogImage = ogImageRegex.find(html)?.groupValues?.get(1)
                    ?: return SpeedtestImportResult("PARSED_URL_ONLY", parsed.resultId, currentUri.toString(), requestsMade = requests, reason = "No og:image found in HTML")
                val ogUri = runCatching { currentUri.resolve(ogImage) }.getOrNull()
                    ?: return SpeedtestImportResult("BLOCKED_TARGET", parsed.resultId, currentUri.toString(), requestsMade = requests, reason = "Invalid og:image URI")
                if (!isSafeTarget(ogUri, allowedHosts, allowLoopbackForTest) || !ogUri.path.contains(parsed.resultId)) {
                    return SpeedtestImportResult("BLOCKED_TARGET", parsed.resultId, currentUri.toString(), requestsMade = requests, reason = "og:image host or ID mismatch")
                }
                return SpeedtestImportResult(
                    status = "FETCHED_CARD",
                    resultId = parsed.resultId,
                    canonicalUrl = currentUri.toString(),
                    ogImageUrl = ogUri.toString(),
                    requestsMade = requests,
                )
            } finally {
                conn.disconnect()
            }
        }
        return SpeedtestImportResult("FETCH_ERROR", parsed.resultId, parsed.canonicalUrl, requestsMade = requests, reason = "Exceeded max redirects")
    }

    private fun parseAnyAllowedHost(text: String, allowedHosts: Set<String>): SpeedtestUrlParser.ParsedResult? {
        val m = Regex("""https?://([^/\s]+)/(?:my-result|result)/a/(\d+)""").find(text) ?: return null
        val hostPort = m.groupValues[1]
        val host = hostPort.substringBefore(":")
        if (host !in allowedHosts) return null
        return SpeedtestUrlParser.ParsedResult("speedtest", "a", m.groupValues[2], m.value)
    }

    private fun isSafeTarget(uri: URI, allowedHosts: Set<String>, allowLoopbackForTest: Boolean): Boolean {
        val host = uri.host ?: return false
        if (uri.userInfo != null) return false
        if (host !in allowedHosts) return false
        if (!allowLoopbackForTest) {
            if (uri.scheme != "https" || (uri.port != -1 && uri.port != 443)) return false
            val addrs = runCatching { InetAddress.getAllByName(host) }.getOrNull() ?: return false
            if (addrs.any { it.isLoopbackAddress || it.isSiteLocalAddress || it.isLinkLocalAddress || it.isAnyLocalAddress }) {
                return false
            }
        }
        return true
    }
}
