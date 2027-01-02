package io.tripventory.offlinemaps

import jakarta.servlet.http.HttpServletRequest
import org.slf4j.LoggerFactory
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

@RestController
class OfflineMapRelayController internal constructor(
    private val catalogue: OfflineMapRelayCatalogue,
    private val relay: OfflineMapRelay,
) {
    constructor() : this(loadCatalogue(), OfflineMapRelay(GitHubRangeUpstream()))

    companion object {
        private fun loadCatalogue() = runCatching { OfflineMapRelayCatalogue.bundled() }.getOrElse {
            // Invalid/duplicate published metadata disables the route without exposing private/signed URLs.
            LoggerFactory.getLogger(OfflineMapRelayController::class.java).warn("Offline map relay disabled: reviewed index is invalid")
            OfflineMapRelayCatalogue.disabled()
        }
    }

    @GetMapping("$OFFLINE_MAP_RELAY_PATH/{edition}/{key}.pack")
    fun country(@PathVariable edition: String, @PathVariable key: String, request: HttpServletRequest): ResponseEntity<ByteArray> {
        if (request.method != "GET") return empty(405)
        if (request.queryString != null) return empty(400)
        val pack = catalogue.find(edition, key) ?: return empty(404)
        val range = PackRange.parse(request.getHeaders(HttpHeaders.RANGE).asSequence().toList(), pack.bytes)
            ?: return ResponseEntity.status(416).header(HttpHeaders.CONTENT_RANGE, "bytes */${pack.bytes}")
                .header(HttpHeaders.CACHE_CONTROL, "no-store").body(ByteArray(0))
        val result = relay.read(pack, range)
        if (result.status != 206) return empty(result.status, result.retryAfter)
        return ResponseEntity.status(206)
            .header(HttpHeaders.CONTENT_RANGE, range.contentRange)
            .header(HttpHeaders.ACCEPT_RANGES, "bytes")
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .header("Referrer-Policy", "no-referrer")
            .contentType(MediaType.APPLICATION_OCTET_STREAM)
            .contentLength(range.length.toLong())
            .body(result.body)
    }

    private fun empty(status: Int, retryAfter: String? = null): ResponseEntity<ByteArray> {
        val response = ResponseEntity.status(status).header(HttpHeaders.CACHE_CONTROL, "no-store")
        retryAfter?.let { response.header(HttpHeaders.RETRY_AFTER, it) }
        return response.body(ByteArray(0))
    }
}
