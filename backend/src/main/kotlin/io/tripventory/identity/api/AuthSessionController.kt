package io.tripventory.identity.api

import io.tripventory.common.UnauthorizedException
import io.tripventory.identity.application.FirstPartySessionProperties
import io.tripventory.identity.application.FirstPartySessionService
import io.tripventory.identity.application.GoogleIdTokenVerifier
import io.tripventory.identity.application.IssuedSession
import io.tripventory.identity.infrastructure.jdbc.OidcIdentityRepository
import io.tripventory.identity.security.FirstPartySessionAuthenticationToken
import io.tripventory.shared.api.AuthSessionResponseDto
import io.tripventory.shared.api.GoogleSessionExchangeRequestDto
import io.tripventory.shared.api.LogoutSessionRequestDto
import io.tripventory.shared.api.RefreshSessionRequestDto
import io.tripventory.shared.api.SessionAccountDto
import io.tripventory.shared.api.SessionDeliveryMode
import io.tripventory.shared.auth.SessionTokenRules
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.context.annotation.Profile
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseCookie
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.Duration
import java.time.Instant
import java.util.UUID

@RestController
@Profile("!local & !geonames-import")
@RequestMapping("/api/v1/auth/sessions")
class AuthSessionController(
    private val sessions: FirstPartySessionService,
    private val properties: FirstPartySessionProperties,
    private val googleVerifier: GoogleIdTokenVerifier,
    private val identities: OidcIdentityRepository
) {
    @PostMapping("/google")
    @ResponseStatus(HttpStatus.CREATED)
    fun exchangeGoogle(
        @RequestBody request: GoogleSessionExchangeRequestDto,
        httpRequest: HttpServletRequest,
        response: HttpServletResponse
    ): AuthSessionResponseDto {
        applyNoStoreHeaders(response)
        if (request.deliveryMode == SessionDeliveryMode.COOKIE) {
            requireSessionCsrfHeader(httpRequest)
        }
        val issued = sessions.exchangeGoogleIdToken(request.idToken, request.clientPlatform)
        if (request.deliveryMode == SessionDeliveryMode.COOKIE) {
            writeRefreshCookie(response, issued.refreshToken, issued.refreshTokenExpiresAt)
        }
        return issued.toResponse(includeRefreshToken = request.deliveryMode == SessionDeliveryMode.BODY)
    }

    @PostMapping("/refresh")
    fun refresh(
        @RequestBody(required = false) request: RefreshSessionRequestDto?,
        httpRequest: HttpServletRequest,
        response: HttpServletResponse
    ): AuthSessionResponseDto {
        applyNoStoreHeaders(response)
        val cookieToken = readRefreshCookie(httpRequest)
        val bodyToken = request?.refreshToken?.trim()?.takeIf(String::isNotBlank)
        val deliveryMode = request?.deliveryMode
            ?: if (bodyToken == null && cookieToken != null) SessionDeliveryMode.COOKIE else SessionDeliveryMode.BODY
        val usesCookie = deliveryMode == SessionDeliveryMode.COOKIE

        if (usesCookie) {
            requireSessionCsrfHeader(httpRequest)
        }
        val rawRefreshToken = when (deliveryMode) {
            SessionDeliveryMode.BODY -> bodyToken
            SessionDeliveryMode.COOKIE -> cookieToken
        }
        if (rawRefreshToken == null) {
            if (usesCookie) clearRefreshCookie(response)
            throw UnauthorizedException("Refresh token is required")
        }

        val issued = try {
            sessions.refresh(rawRefreshToken)
        } catch (error: UnauthorizedException) {
            if (usesCookie) clearRefreshCookie(response)
            throw error
        }

        if (deliveryMode == SessionDeliveryMode.COOKIE) {
            writeRefreshCookie(response, issued.refreshToken, issued.refreshTokenExpiresAt)
        }
        return issued.toResponse(includeRefreshToken = deliveryMode == SessionDeliveryMode.BODY)
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun logout(
        @RequestBody(required = false) request: LogoutSessionRequestDto?,
        httpRequest: HttpServletRequest,
        response: HttpServletResponse
    ) {
        applyNoStoreHeaders(response)
        val cookieToken = readRefreshCookie(httpRequest)
        val explicitBodyTokenField = request?.refreshToken != null
        val bodyToken = request?.refreshToken?.trim()?.takeIf(String::isNotBlank)
        if (explicitBodyTokenField && bodyToken == null) {
            throw UnauthorizedException("Refresh token is required")
        }
        val usesCookie = !explicitBodyTokenField && cookieToken != null
        if (usesCookie) {
            requireSessionCsrfHeader(httpRequest)
        }

        val (authenticatedUserId, authenticatedSessionId) = resolveAuthenticatedPrincipal()
        sessions.logout(
            rawRefreshToken = if (explicitBodyTokenField) bodyToken else cookieToken,
            authenticatedUserId = authenticatedUserId,
            authenticatedSessionId = authenticatedSessionId,
            allSessions = request?.allSessions ?: false
        )
        if (usesCookie || (!explicitBodyTokenField && hasValidSessionCsrfHeader(httpRequest))) {
            clearRefreshCookie(response)
        }
    }

    private fun resolveAuthenticatedPrincipal(): Pair<UUID?, UUID?> {
        return when (val auth = SecurityContextHolder.getContext().authentication) {
            is FirstPartySessionAuthenticationToken -> auth.sessionPrincipal.userId to auth.sessionPrincipal.sessionId
            is JwtAuthenticationToken -> {
                val verified = runCatching { googleVerifier.verifyJwt(auth.token) }.getOrNull() ?: return null to null
                identities.resolveOrCreate(verified.canonicalIssuer, verified.subject) to null
            }
            else -> null to null
        }
    }

    private fun hasValidSessionCsrfHeader(request: HttpServletRequest): Boolean =
        request.getHeader(SessionTokenRules.SESSION_CSRF_HEADER) == SessionTokenRules.SESSION_CSRF_HEADER_VALUE

    private fun requireSessionCsrfHeader(request: HttpServletRequest) {
        if (!hasValidSessionCsrfHeader(request)) {
            throw UnauthorizedException("Missing required session CSRF header")
        }
    }

    private fun readRefreshCookie(request: HttpServletRequest): String? =
        request.cookies?.firstOrNull { it.name == properties.cookieName }?.value?.trim()?.takeIf(String::isNotBlank)

    private fun writeRefreshCookie(response: HttpServletResponse, token: String, expiresAt: Instant) {
        val maxAgeSeconds = Duration.between(Instant.now(), expiresAt).seconds.coerceAtLeast(0L)
        val cookie = ResponseCookie.from(properties.cookieName, token)
            .httpOnly(true)
            .secure(properties.cookieSecure)
            .path(properties.cookiePath)
            .sameSite(properties.cookieSameSite)
            .maxAge(maxAgeSeconds)
            .build()
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString())
    }

    private fun clearRefreshCookie(response: HttpServletResponse) {
        val cookie = ResponseCookie.from(properties.cookieName, "")
            .httpOnly(true)
            .secure(properties.cookieSecure)
            .path(properties.cookiePath)
            .sameSite(properties.cookieSameSite)
            .maxAge(0)
            .build()
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString())
    }

    private fun applyNoStoreHeaders(response: HttpServletResponse) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store")
        response.setHeader(HttpHeaders.PRAGMA, "no-cache")
    }

    private fun IssuedSession.toResponse(includeRefreshToken: Boolean) = AuthSessionResponseDto(
        sessionId = sessionId.toString(),
        accessToken = accessToken,
        accessTokenExpiresAt = accessTokenExpiresAt.toString(),
        refreshToken = if (includeRefreshToken) refreshToken else null,
        refreshTokenExpiresAt = refreshTokenExpiresAt.toString(),
        account = SessionAccountDto(subject = subject, email = email, displayName = displayName)
    )
}
