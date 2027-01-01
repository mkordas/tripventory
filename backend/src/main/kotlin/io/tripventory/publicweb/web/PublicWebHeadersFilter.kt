package io.tripventory.publicweb.web

import io.tripventory.publicweb.config.PublicWebProperties
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.http.HttpHeaders
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

/**
 * Enforces independent access, caching, and indexing headers on all public-web responses:
 * - Environment `X-Robots-Tag: noindex, nofollow` when `tripventory.public-web.indexable=false`.
 * - `private, no-store` whenever a request carries auth/session credentials OR targets share/demo/search/profile paths.
 * - `Referrer-Policy: no-referrer` on tokenised share paths so secrets never leak in referrers.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
class PublicWebHeadersFilter(
    private val properties: PublicWebProperties,
) : OncePerRequestFilter() {

    override fun shouldNotFilter(request: HttpServletRequest): Boolean {
        val path = request.servletPath
        return path.startsWith("/api/") && !path.startsWith("/api/v1/public/web/")
    }

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        val path = request.servletPath
        val isPrivatePath = PRIVATE_PREFIXES.any { path.startsWith(it) } ||
            PRIVATE_EXACT.any { path == it || path == "/pl$it" }
        val isSharePath = SHARE_PREFIXES.any { path.startsWith(it) }
        val hasCredentials = !request.getHeader(HttpHeaders.AUTHORIZATION).isNullOrBlank() ||
            request.cookies?.any { it.name.contains("tripventory", ignoreCase = true) || it.name.contains("session", ignoreCase = true) } == true

        response.setHeader("X-Content-Type-Options", "nosniff")
        response.setHeader("X-Frame-Options", "SAMEORIGIN")
        if (isSharePath) {
            response.setHeader("Referrer-Policy", "no-referrer")
            response.setHeader("X-Robots-Tag", "noindex, nofollow")
            response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store, max-age=0")
        } else {
            response.setHeader("Referrer-Policy", "strict-origin-when-cross-origin")
            if (!properties.indexable) {
                response.setHeader("X-Robots-Tag", "noindex, nofollow")
            }
            if (isPrivatePath || hasCredentials) {
                response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store")
            }
        }
        filterChain.doFilter(request, response)
    }

    companion object {
        private val SHARE_PREFIXES = listOf("/s/", "/pl/s/", "/trips/", "/pl/trips/", "/u/", "/pl/u/")
        private val PRIVATE_PREFIXES = listOf("/s/", "/pl/s/", "/trips/", "/pl/trips/", "/u/", "/pl/u/")
        private val PRIVATE_EXACT = setOf("/demo", "/search", "/privacy", "/terms")
    }
}
