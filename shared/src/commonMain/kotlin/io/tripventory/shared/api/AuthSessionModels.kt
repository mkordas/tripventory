package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/** Controls whether the refresh token is returned in JSON (native mobile) or set as an HttpOnly cookie (browser). */
@Serializable
enum class SessionDeliveryMode {
    BODY,
    COOKIE
}

@Serializable
enum class SessionClientPlatform {
    WEB,
    ANDROID,
    IOS,
    OTHER
}

@Serializable
data class SessionAccountDto(
    val subject: String,
    val email: String? = null,
    val displayName: String? = null
)

@Serializable
data class GoogleSessionExchangeRequestDto(
    val idToken: String,
    val clientPlatform: SessionClientPlatform,
    val deliveryMode: SessionDeliveryMode = SessionDeliveryMode.BODY
)

@Serializable
data class RefreshSessionRequestDto(
    val refreshToken: String? = null,
    val deliveryMode: SessionDeliveryMode = SessionDeliveryMode.BODY
)

@Serializable
data class LogoutSessionRequestDto(
    val refreshToken: String? = null,
    val allSessions: Boolean = false
)

@Serializable
data class AuthSessionResponseDto(
    val sessionId: String,
    val accessToken: String,
    val accessTokenExpiresAt: String,
    val refreshToken: String? = null,
    val refreshTokenExpiresAt: String,
    val account: SessionAccountDto
)
