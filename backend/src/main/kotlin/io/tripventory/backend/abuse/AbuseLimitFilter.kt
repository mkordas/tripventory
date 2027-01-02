package io.tripventory.backend.abuse

import io.tripventory.common.ApiExceptionHandler
import io.tripventory.privacy.domain.SnapshotTokenCodec
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.web.filter.OncePerRequestFilter
import tools.jackson.databind.ObjectMapper

class AbuseLimitFilter(
    private val properties: AbuseLimitProperties,
    private val limiter: IpRateLimiter,
    private val problems: ApiExceptionHandler,
    private val objectMapper: ObjectMapper,
) : OncePerRequestFilter() {
    private val trustedProxies: Set<String> = properties.trustedProxies
        .mapNotNull { it.trim().takeIf(String::isNotEmpty)?.let(ClientAddressNormalizer::normalize) }
        .toSet()

    override fun shouldNotFilter(request: HttpServletRequest): Boolean {
        val path = request.servletPath
        val method = request.method
        return when {
            path.startsWith("/api/v1/offline-maps/countries/") && method == "GET" -> false
            path == LIVE_PATH && (method == "GET" || method == "HEAD") -> false
            path.startsWith("/api/v1/public/snapshots/") && (method == "GET" || method == "HEAD") -> false
            isFlightPage(path) && (method == "GET" || method == "HEAD") -> false
            path.startsWith("/api/v1/public/flights/") && (method == "GET" || method == "HEAD" || method == "POST" || method == "DELETE") -> false
            path == "/api/v1/flight-shares/join-request" && method == "POST" -> false
            path == "/api/v1/flight-shares/resolve-code" && method == "POST" -> false
            path.startsWith("/api/v1/public/web/") && (method == "GET" || method == "HEAD") -> false
            path.startsWith("/api/v1/public/compare-invitations") && method == "POST" -> false
            path == io.tripventory.identity.demo.DemoSessions.BASE && method == "POST" -> false
            path == "/api/v1/auth/sessions/google" && method == "POST" -> false
            path == "/api/v1/auth/sessions/refresh" && method == "POST" -> false
            path == "/api/v1/auth/sessions/logout" && method == "POST" -> false
            path == "/oauth2/register" && method == "POST" -> false
            path == "/oauth2/token" && method == "POST" -> false
            path == "/mcp" && method == "POST" -> false
            else -> true
        }
    }

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        val live = request.servletPath == LIVE_PATH
        val publicFlight = isFlightPage(request.servletPath) || request.servletPath.startsWith("/api/v1/public/flights/")
        if (live) {
            response.setHeader("Cache-Control", "no-store")
            response.setHeader("X-Robots-Tag", "noindex")
            response.setHeader("Referrer-Policy", "no-referrer")
            response.setHeader("Content-Security-Policy", "default-src 'self'")
        } else if (publicFlight) {
            response.setHeader("Cache-Control", "no-store")
            response.setHeader("X-Robots-Tag", "noindex, nofollow")
            response.setHeader("Referrer-Policy", "no-referrer")
        }
        val identity = ClientAddressNormalizer.resolveClientIdentity(
            remoteAddr = request.remoteAddr,
            forwardedHeaders = request.getHeaders("X-Forwarded-For"),
            normalizedTrustedProxies = trustedProxies,
        )
        val (scope, limits) = resolveScopeAndLimits(request.servletPath)
        val identityHash = TokenBucketIpLimiter.hashClientIdentity(
            scope = scope.storageKey,
            normalizedAddress = identity,
            hashKey = properties.hashKey,
        )
        val retryAfter = limiter.tryConsume(scope, identityHash, limits)
        if (retryAfter != null) {
            if (scope == AbuseLimitScope.OFFLINE_MAP_IP) writeOfflineMapBusy(response, retryAfter)
            else writeTooManyRequests(response, request, retryAfter)
            return
        }
        // A public binary relay must also have a deployment-wide ceiling, not only per-IP limits.
        if (scope == AbuseLimitScope.OFFLINE_MAP_IP) {
            val globalKey = TokenBucketIpLimiter.hashClientIdentity(
                AbuseLimitScope.OFFLINE_MAP_GLOBAL.storageKey, "offline-map-global", properties.hashKey,
            )
            limiter.tryConsume(AbuseLimitScope.OFFLINE_MAP_GLOBAL, globalKey,
                AbuseLimitProperties.IpBucketLimits(capacity = 60, refillPerMinute = 60))?.let {
                writeOfflineMapBusy(response, it)
                return
            }
        }
        // A distributed attempt stream must not bypass the deployment-wide demo-code budget.
        // Never derive this bucket from the supplied code or store any credential material.
        if (request.servletPath == io.tripventory.identity.demo.DemoSessions.BASE) {
            val demoKey = TokenBucketIpLimiter.hashClientIdentity(
                AbuseLimitScope.DEMO_CODE.storageKey, "demo-code", properties.hashKey,
            )
            limiter.tryConsume(AbuseLimitScope.DEMO_CODE, demoKey, properties.authSessions)?.let {
                writeTooManyRequests(response, request, it)
                return
            }
        }
        if (live) {
            // Reject the wrong authentication channel even without a JWT decoder.
            if (request.getHeaders("Authorization").asSequence().any {
                    it.startsWith("Bearer ", ignoreCase = true) &&
                        it.substringAfter(' ').trimStart().startsWith(SnapshotTokenCodec.TOKEN_PREFIX)
                }) {
                response.status = HttpServletResponse.SC_UNAUTHORIZED
                return
            }
            // The IP bucket applies to every attempt. Malformed or repeated headers
            // cannot represent a real link and must not allocate a link bucket.
            val token = request.getHeaders(LIVE_HEADER).asSequence().singleOrNull().orEmpty()
            if (SnapshotTokenCodec.isSyntacticallyValid(token)) {
                // A link is high entropy; isolate its bucket even without the optional IP HMAC key.
                val linkKey = SnapshotTokenCodec.sha256Hex("live_link:$token")
                limiter.tryConsume(AbuseLimitScope.LIVE_LINK, linkKey, limits)?.let {
                    writeTooManyRequests(response, request, it)
                    return
                }
            }
        }
        filterChain.doFilter(request, response)
    }

    companion object {
        const val LIVE_PATH = "/api/v1/public/live"
        const val LIVE_HEADER = "Tripventory-Live-Link"
    }

    private fun resolveScopeAndLimits(path: String): Pair<AbuseLimitScope, AbuseLimitProperties.IpBucketLimits> =
        when {
            path == io.tripventory.identity.demo.DemoSessions.BASE -> AbuseLimitScope.DEMO_IP to properties.authSessions
            path == LIVE_PATH -> AbuseLimitScope.LIVE_IP to properties.publicSnapshots
            path.startsWith("/api/v1/offline-maps/countries/") ->
                AbuseLimitScope.OFFLINE_MAP_IP to AbuseLimitProperties.IpBucketLimits(capacity = 30, refillPerMinute = 30)
            path.startsWith("/api/v1/public/snapshots/") -> AbuseLimitScope.PUBLIC_SNAPSHOTS to properties.publicSnapshots
            isFlightPage(path) || path.startsWith("/api/v1/public/flights/") ->
                AbuseLimitScope.FLIGHT_SHARE_PUBLIC to properties.publicSnapshots
            path == "/api/v1/flight-shares/join-request" || path == "/api/v1/flight-shares/resolve-code" ->
                AbuseLimitScope.FLIGHT_SHARE_CODE to properties.authSessions
            path.startsWith("/api/v1/public/web/") || path.startsWith("/api/v1/public/compare-invitations") ->
                AbuseLimitScope.PUBLIC_WEB_API to properties.publicSnapshots
            path == "/mcp" || path == "/oauth2/register" || path == "/oauth2/token" ->
                AbuseLimitScope.CONNECT_ENDPOINTS to properties.connectEndpoints
            else -> AbuseLimitScope.AUTH_SESSIONS to properties.authSessions
        }

    // Only owner-controlled relay saturation is retryable. Upstream GitHub 429 remains a terminal denial.
    private fun writeOfflineMapBusy(response: HttpServletResponse, retryAfter: Long) {
        response.status = HttpServletResponse.SC_SERVICE_UNAVAILABLE
        response.setHeader(HttpHeaders.RETRY_AFTER, retryAfter.coerceIn(1L, 60L).toString())
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store")
    }

    private fun writeTooManyRequests(response: HttpServletResponse, request: HttpServletRequest, retryAfter: Long) {
        val entity = problems.tooManyRequests(retryAfter, request, reason = null)
        response.status = entity.statusCode.value()
        entity.headers.forEach { name, values ->
            values.forEachIndexed { index, value ->
                if (index == 0) response.setHeader(name, value) else response.addHeader(name, value)
            }
        }
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store")
        response.characterEncoding = Charsets.UTF_8.name()
        response.contentType = MediaType.APPLICATION_PROBLEM_JSON_VALUE
        if (request.method != "HEAD") {
            objectMapper.writeValue(response.writer, entity.body)
        }
    }
}

private fun isFlightPage(path: String): Boolean =
    path.startsWith("/f/") || path.startsWith("/s/flight/") || path.startsWith("/pl/s/flight/")
