package io.tripventory.backend.abuse

import io.tripventory.common.ApiExceptionHandler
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
            path.startsWith("/api/v1/public/snapshots/") && (method == "GET" || method == "HEAD") -> false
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
            writeTooManyRequests(response, request, retryAfter)
            return
        }
        filterChain.doFilter(request, response)
    }

    private fun resolveScopeAndLimits(path: String): Pair<AbuseLimitScope, AbuseLimitProperties.IpBucketLimits> =
        when {
            path.startsWith("/api/v1/public/snapshots/") -> AbuseLimitScope.PUBLIC_SNAPSHOTS to properties.publicSnapshots
            path == "/mcp" || path == "/oauth2/register" || path == "/oauth2/token" ->
                AbuseLimitScope.CONNECT_ENDPOINTS to properties.connectEndpoints
            else -> AbuseLimitScope.AUTH_SESSIONS to properties.authSessions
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
