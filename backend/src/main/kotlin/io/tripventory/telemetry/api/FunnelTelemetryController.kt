package io.tripventory.telemetry.api

import io.tripventory.shared.auth.SessionTokenRules
import io.tripventory.telemetry.application.FunnelAbuseLimiter
import io.tripventory.telemetry.application.FunnelIngestOutcome
import io.tripventory.telemetry.application.FunnelTelemetryService
import io.tripventory.telemetry.domain.FunnelTelemetryProperties
import io.tripventory.telemetry.domain.StrictFunnelPayloadParser
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets

/**
 * First-party anonymous aggregate funnel ingestion endpoint: `POST /api/v1/telemetry/funnels`.
 *
 * Strictly enforces TV-716 section 4:
 * - Disabled by default (404 without storage or parsing).
 * - Rejects unsolicited credentials (Authorization, Cookie, CSRF/session headers) generically without logging.
 * - Rejects compressed request bodies (415), non-JSON Content-Type (415), oversized bodies > 256 bytes (413).
 * - Enforces bounded per-source + global rate limits (429) and bounded DB concurrency (503).
 * - Zero per-request logs, zero echoed untrusted input, `Cache-Control: no-store` on every response.
 */
@RestController
class FunnelTelemetryController(
    private val properties: FunnelTelemetryProperties,
    private val service: FunnelTelemetryService,
    private val limiter: FunnelAbuseLimiter,
) {
    @RequestMapping(INGEST_PATH)
    fun ingest(request: HttpServletRequest): ResponseEntity<Void> {
        if (!service.isEnabled()) {
            service.recordOutcomeMetric(FunnelIngestOutcome.DISABLED)
            return response(HttpStatus.NOT_FOUND)
        }

        if (!HttpMethod.POST.matches(request.method)) {
            return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.ALLOW, HttpMethod.POST.name())
                .build()
        }

        if (hasUnsolicitedCredentials(request)) {
            service.recordOutcomeMetric(FunnelIngestOutcome.UNSOLICITED_CREDENTIALS)
            return response(HttpStatus.BAD_REQUEST)
        }

        val contentEncoding = request.getHeader(HttpHeaders.CONTENT_ENCODING)?.trim()
        if (!contentEncoding.isNullOrEmpty() && !contentEncoding.equals("identity", ignoreCase = true)) {
            service.recordOutcomeMetric(FunnelIngestOutcome.UNSUPPORTED_MEDIA)
            return response(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
        }

        if (!isStrictJsonContentType(request.contentType)) {
            service.recordOutcomeMetric(FunnelIngestOutcome.UNSUPPORTED_MEDIA)
            return response(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
        }

        val declaredLength = request.contentLengthLong
        if (declaredLength > StrictFunnelPayloadParser.MAX_BODY_BYTES) {
            service.recordOutcomeMetric(FunnelIngestOutcome.PAYLOAD_TOO_LARGE)
            return response(STATUS_PAYLOAD_TOO_LARGE)
        }

        val rawBytes = readBoundedBytes(request.inputStream, StrictFunnelPayloadParser.MAX_BODY_BYTES)
        if (rawBytes == null) {
            service.recordOutcomeMetric(FunnelIngestOutcome.PAYLOAD_TOO_LARGE)
            return response(STATUS_PAYLOAD_TOO_LARGE)
        }

        if (!limiter.tryAcquireRateLimit(resolveTrustedSourceIdentity(request))) {
            service.recordOutcomeMetric(FunnelIngestOutcome.RATE_LIMITED)
            return response(HttpStatus.TOO_MANY_REQUESTS)
        }

        val parsed = StrictFunnelPayloadParser.parse(rawBytes, service.isShareEventApproved(), service.isFounderEventApproved())
        val event = when (parsed) {
            is StrictFunnelPayloadParser.ParseResult.Valid -> parsed.event
            StrictFunnelPayloadParser.ParseResult.PayloadTooLarge -> {
                service.recordOutcomeMetric(FunnelIngestOutcome.PAYLOAD_TOO_LARGE)
                return response(STATUS_PAYLOAD_TOO_LARGE)
            }
            StrictFunnelPayloadParser.ParseResult.Invalid -> {
                service.recordOutcomeMetric(FunnelIngestOutcome.INVALID_PAYLOAD)
                return response(HttpStatus.BAD_REQUEST)
            }
        }

        if (!limiter.tryAcquireConcurrencyPermit()) {
            service.recordOutcomeMetric(FunnelIngestOutcome.UNAVAILABLE)
            return response(HttpStatus.SERVICE_UNAVAILABLE)
        }
        return try {
            when (service.ingest(event)) {
                FunnelIngestOutcome.ACCEPTED -> response(HttpStatus.NO_CONTENT)
                FunnelIngestOutcome.DISABLED -> response(HttpStatus.NOT_FOUND)
                FunnelIngestOutcome.INVALID_PAYLOAD,
                FunnelIngestOutcome.UNSOLICITED_CREDENTIALS -> response(HttpStatus.BAD_REQUEST)
                FunnelIngestOutcome.PAYLOAD_TOO_LARGE -> response(STATUS_PAYLOAD_TOO_LARGE)
                FunnelIngestOutcome.UNSUPPORTED_MEDIA -> response(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
                FunnelIngestOutcome.RATE_LIMITED -> response(HttpStatus.TOO_MANY_REQUESTS)
                FunnelIngestOutcome.UNAVAILABLE -> response(HttpStatus.SERVICE_UNAVAILABLE)
            }
        } finally {
            limiter.releaseConcurrencyPermit()
        }
    }

    private fun hasUnsolicitedCredentials(request: HttpServletRequest): Boolean {
        if (!request.getHeader(HttpHeaders.AUTHORIZATION).isNullOrBlank()) return true
        if (!request.getHeader(HttpHeaders.PROXY_AUTHORIZATION).isNullOrBlank()) return true
        if (!request.getHeader(HttpHeaders.COOKIE).isNullOrBlank()) return true
        if (!request.cookies.isNullOrEmpty()) return true
        if (!request.getHeader(SessionTokenRules.SESSION_CSRF_HEADER).isNullOrBlank()) return true
        return false
    }

    private fun isStrictJsonContentType(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return false
        val parsed = runCatching { MediaType.parseMediaType(raw) }.getOrNull() ?: return false
        if (!parsed.type.equals("application", ignoreCase = true) || !parsed.subtype.equals("json", ignoreCase = true)) {
            return false
        }
        val charset = parsed.charset
        return charset == null || charset == StandardCharsets.UTF_8
    }

    /** Reads at most [maxBytes] + 1 bytes; returns null if the stream exceeds [maxBytes] (works for chunked bodies). */
    private fun readBoundedBytes(stream: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream(maxBytes)
        val buffer = ByteArray(maxBytes + 1)
        var total = 0
        while (true) {
            val remaining = (maxBytes + 1) - total
            val read = stream.read(buffer, 0, remaining)
            if (read == -1) break
            total += read
            if (total > maxBytes) return null
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun resolveTrustedSourceIdentity(request: HttpServletRequest): String? {
        val remote = request.remoteAddr?.trim().orEmpty()
        if (remote.isEmpty()) return null
        // Until TV-718 verifies a sanitized forwarding chain at the actual ingress,
        // never trust a caller-supplied forwarding header. A trusted proxy shares a
        // conservative bucket; do not exchange privacy or abuse safety for reach.
        return remote
    }

    private fun response(status: HttpStatus): ResponseEntity<Void> =
        ResponseEntity.status(status)
            .cacheControl(CacheControl.noStore())
            .build()

    companion object {
        const val INGEST_PATH: String = "/api/v1/telemetry/funnels"
        private val STATUS_PAYLOAD_TOO_LARGE: HttpStatus = HttpStatus.valueOf(413)
    }
}
