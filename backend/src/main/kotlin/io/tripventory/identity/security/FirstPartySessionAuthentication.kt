package io.tripventory.identity.security

import io.tripventory.backend.observability.RequestCorrelationFilter
import io.tripventory.common.ApiErrorCode
import io.tripventory.common.ApiErrorMessages
import io.tripventory.identity.application.AuthenticatedSessionPrincipal
import io.tripventory.identity.application.FirstPartySessionService
import io.tripventory.shared.auth.SessionTokenRules
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletRequestWrapper
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.MDC
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ProblemDetail
import org.springframework.security.authentication.AbstractAuthenticationToken
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.filter.OncePerRequestFilter
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.util.Collections
import java.util.Enumeration

class FirstPartySessionAuthenticationToken(
    val sessionPrincipal: AuthenticatedSessionPrincipal
) : AbstractAuthenticationToken(listOf(SimpleGrantedAuthority("ROLE_USER"))) {
    init {
        isAuthenticated = true
    }

    override fun getCredentials(): Any? = null
    override fun getPrincipal(): Any = sessionPrincipal
    override fun getName(): String = sessionPrincipal.userId.toString()
}

/**
 * Authenticates first-party opaque access tokens (`tvs_at_*`) before Spring's OAuth2 Resource Server
 * JWT filter runs. Non-prefixed Bearer tokens fall through untouched to Google JWKS validation.
 */
class FirstPartySessionAuthenticationFilter(
    private val sessions: FirstPartySessionService,
    private val objectMapper: ObjectMapper
) : OncePerRequestFilter() {

    override fun shouldNotFilter(request: HttpServletRequest): Boolean {
        val path = request.servletPath
        return path == "/api/v1/auth/sessions/google" || path == "/api/v1/auth/sessions/refresh"
    }

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain
    ) {
        val header = request.getHeader(HttpHeaders.AUTHORIZATION)
        if (header == null || !header.startsWith("Bearer ", ignoreCase = true)) {
            filterChain.doFilter(request, response)
            return
        }
        val token = header.substring(7).trim()
        if (!token.startsWith(SessionTokenRules.ACCESS_TOKEN_PREFIX)) {
            filterChain.doFilter(request, response)
            return
        }

        // Strip Authorization downstream so Spring's BearerTokenAuthenticationFilter does not
        // attempt to parse our opaque first-party token as a Google RS256 JWT.
        val strippedRequest = StripAuthorizationHeaderRequestWrapper(request)
        val principal = sessions.authenticateAccessToken(token)
        if (principal != null) {
            SecurityContextHolder.getContext().authentication = FirstPartySessionAuthenticationToken(principal)
            filterChain.doFilter(strippedRequest, response)
            return
        }

        // Allow logout to revoke the presented refresh token and clear cookies even if the
        // short-lived access token already expired.
        if (request.servletPath == "/api/v1/auth/sessions/logout") {
            filterChain.doFilter(strippedRequest, response)
            return
        }

        SecurityContextHolder.clearContext()
        response.status = HttpStatus.UNAUTHORIZED.value()
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, """Bearer error="invalid_token"""")
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store")
        response.contentType = MediaType.APPLICATION_PROBLEM_JSON_VALUE
        response.characterEncoding = Charsets.UTF_8.name() // localized detail (TV-281) is not ISO-8859-1
        val detail = ApiErrorMessages.message(ApiErrorCode.UNAUTHORIZED, request.getHeader(HttpHeaders.ACCEPT_LANGUAGE))
        val problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, detail).apply {
            type = URI.create("https://tripventory.app/problems/401")
            title = HttpStatus.UNAUTHORIZED.reasonPhrase
            setProperty("code", ApiErrorCode.UNAUTHORIZED.key)
            setProperty("reason", "Session access token is invalid or expired")
            MDC.get(RequestCorrelationFilter.MDC_KEY)?.let { setProperty("requestId", it) }
        }
        response.writer.write(objectMapper.writeValueAsString(problem))
    }

    private class StripAuthorizationHeaderRequestWrapper(request: HttpServletRequest) : HttpServletRequestWrapper(request) {
        override fun getHeader(name: String): String? =
            if (name.equals(HttpHeaders.AUTHORIZATION, ignoreCase = true)) null else super.getHeader(name)

        override fun getHeaders(name: String): Enumeration<String> =
            if (name.equals(HttpHeaders.AUTHORIZATION, ignoreCase = true)) Collections.emptyEnumeration() else super.getHeaders(name)

        override fun getHeaderNames(): Enumeration<String> =
            Collections.enumeration(
                super.getHeaderNames().toList().filterNot { it.equals(HttpHeaders.AUTHORIZATION, ignoreCase = true) }
            )
    }
}
