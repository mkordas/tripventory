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
    private val problems: ApiExceptionHandler,
    private val objectMapper: ObjectMapper,
) : OncePerRequestFilter() {
    private val authLimiter = TokenBucketIpLimiter(
        properties.authSessions.capacity,
        properties.authSessions.refillPerMinute
    )
    private val snapshotLimiter = TokenBucketIpLimiter(
        properties.publicSnapshots.capacity,
        properties.publicSnapshots.refillPerMinute
    )
    private val connectLimiter = TokenBucketIpLimiter(
        properties.connectEndpoints.capacity,
        properties.connectEndpoints.refillPerMinute
    )

    override fun shouldNotFilter(request: HttpServletRequest): Boolean {
        val path = request.servletPath
        val method = request.method
        return when {
            path.startsWith("/api/v1/public/snapshots/") && method == "GET" -> false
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
        filterChain: FilterChain
    ) {
        val identity = clientIdentity(request) ?: run {
            filterChain.doFilter(request, response)
            return
        }
        val path = request.servletPath
        val limiter = when {
            path.startsWith("/api/v1/public/snapshots/") -> snapshotLimiter
            path == "/mcp" || path == "/oauth2/register" || path == "/oauth2/token" -> connectLimiter
            else -> authLimiter
        }
        val retryAfter = limiter.tryConsume(TokenBucketIpLimiter.hashClientAddress(identity))
        if (retryAfter != null) {
            writeTooManyRequests(response, request, retryAfter)
            return
        }
        filterChain.doFilter(request, response)
    }

    private fun clientIdentity(request: HttpServletRequest): String? {
        val remote = request.remoteAddr?.trim().orEmpty()
        if (remote.isEmpty()) return null
        val forwarded = request.getHeader("X-Forwarded-For")?.substringBefore(',')?.trim().orEmpty()
        return if (properties.trustedProxies.contains(remote) && forwarded.isNotEmpty()) forwarded else remote
    }

    private fun writeTooManyRequests(response: HttpServletResponse, request: HttpServletRequest, retryAfter: Long) {
        val entity = problems.tooManyRequests(retryAfter, request, reason = null)
        response.status = entity.statusCode.value()
        response.setHeader(HttpHeaders.RETRY_AFTER, retryAfter.toString())
        entity.headers.forEach { name, values -> values.forEach { response.addHeader(name, it) } }
        response.contentType = MediaType.APPLICATION_PROBLEM_JSON_VALUE
        objectMapper.writeValue(response.writer, entity.body)
    }
}