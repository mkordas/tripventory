package io.tripventory.connect.security

import io.tripventory.connect.application.ConnectOAuthService
import io.tripventory.connect.domain.ConnectPrincipal
import io.tripventory.connect.domain.ConnectProperties
import io.tripventory.connect.domain.ConnectTokenCrypto
import io.tripventory.identity.security.StripAuthorizationHeaderRequestWrapper
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.security.authentication.AbstractAuthenticationToken
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.filter.OncePerRequestFilter
import tools.jackson.databind.ObjectMapper

class ConnectAuthenticationToken(
    val connectPrincipal: ConnectPrincipal
) : AbstractAuthenticationToken(
    connectPrincipal.scopes.map { SimpleGrantedAuthority("SCOPE_$it") } +
        SimpleGrantedAuthority("ROLE_CONNECT_CLIENT")
) {
    init {
        isAuthenticated = true
    }

    override fun getCredentials(): Any? = null
    override fun getPrincipal(): Any = connectPrincipal
    override fun getName(): String = connectPrincipal.userId.toString()
}

/**
 * Enforces strict token isolation between Tripventory Connect (`tvc_at_*`) and the first-party REST API:
 * - On `/mcp` and `/oauth2/userinfo`: validates `tvc_at_*` and returns RFC 9728 `WWW-Authenticate` on 401.
 * - On `/api/...`: rejects `tvc_at_*` immediately with 401 (prevents token passthrough / confused-deputy abuse).
 */
class ConnectBearerAuthenticationFilter(
    private val oauthService: ConnectOAuthService,
    private val properties: ConnectProperties,
    private val objectMapper: ObjectMapper
) : OncePerRequestFilter() {

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain
    ) {
        val path = request.servletPath
        val isConnectEndpoint = path == "/mcp" || path == "/oauth2/userinfo"
        val isApiEndpoint = path.startsWith("/api/")
        val connectProtocolRoute = path == "/mcp" || path.startsWith("/oauth2/") ||
            path.startsWith("/.well-known/oauth-") || path == "/.well-known/openid-configuration"
        if (!properties.enabled && connectProtocolRoute) {
            response.status = HttpStatus.NOT_FOUND.value()
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store")
            return
        }
        val header = request.getHeader(HttpHeaders.AUTHORIZATION)
        val rawToken = if (header != null && header.startsWith("Bearer ", ignoreCase = true)) {
            header.substring(7).trim()
        } else {
            null
        }

        if (isApiEndpoint && rawToken != null && ConnectTokenCrypto.isConnectAccessToken(rawToken)) {
            SecurityContextHolder.clearContext()
            writeUnauthorized(
                response,
                """Bearer error="invalid_token", error_description="Connect tokens cannot access first-party APIs"""",
                "Connect access tokens are restricted to the MCP endpoint"
            )
            return
        }

        if (!isConnectEndpoint) {
            filterChain.doFilter(request, response)
            return
        }

        if (request.method == "OPTIONS" || (path == "/mcp" && (request.method == "GET" || request.method == "DELETE"))) {
            filterChain.doFilter(request, response)
            return
        }

        if (rawToken == null || !ConnectTokenCrypto.isConnectAccessToken(rawToken)) {
            SecurityContextHolder.clearContext()
            val scopes = if (properties.browserConsentEnabled()) "discovery:read travel:read visits:request"
                else "profile:read travel:read flights:read discovery:read trips:read"
            val challenge = """Bearer resource_metadata="${properties.protectedResourceMetadataUrl()}", scope="$scopes""""
            writeUnauthorized(response, challenge, "Bearer Connect access token required")
            return
        }

        val principal = oauthService.authenticateAccessToken(rawToken)
        if (principal == null) {
            SecurityContextHolder.clearContext()
            val challenge = """Bearer error="invalid_token", resource_metadata="${properties.protectedResourceMetadataUrl()}""""
            writeUnauthorized(response, challenge, "Connect access token is invalid, expired, or revoked")
            return
        }

        SecurityContextHolder.getContext().authentication = ConnectAuthenticationToken(principal)
        // The downstream Google resource server must not decode opaque Connect tokens as JWTs.
        filterChain.doFilter(StripAuthorizationHeaderRequestWrapper(request), response)
    }

    private fun writeUnauthorized(response: HttpServletResponse, wwwAuth: String, message: String) {
        response.status = HttpStatus.UNAUTHORIZED.value()
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, wwwAuth)
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store")
        response.contentType = MediaType.APPLICATION_JSON_VALUE
        response.characterEncoding = Charsets.UTF_8.name()
        response.writer.write(
            objectMapper.writeValueAsString(
                mapOf("error" to "unauthorized", "error_description" to message)
            )
        )
    }
}
