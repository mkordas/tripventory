package io.tripventory.identity.application

import io.tripventory.common.UnauthorizedException
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Profile
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtException
import org.springframework.stereotype.Component

data class VerifiedGoogleIdentity(
    val canonicalIssuer: String,
    val subject: String,
    val email: String?,
    val displayName: String?,
    /** TV-378: trimmed `given_name`, else first word of `name`; never logged. */
    val firstName: String? = null
)

/**
 * Single authoritative Google ID-token verification rule shared by direct Bearer JWT requests
 * and first-party session exchanges. Email and display name remain display-only metadata.
 */
@Component
@Profile("!local & !geonames-import")
class GoogleIdTokenVerifier(
    private val jwtDecoder: JwtDecoder,
    @Value("\${tripventory.security.google.allowed-issuers}") configuredIssuers: String,
    @Value("\${tripventory.security.google.allowed-audiences}") configuredAudiences: String
) {
    private val allowedIssuers = configuredIssuers.split(',').map(String::trim).filter(String::isNotBlank).toSet()
    private val allowedAudiences = configuredAudiences.split(',').map(String::trim).filter(String::isNotBlank).toSet()

    init {
        require(allowedIssuers.isNotEmpty()) {
            "GOOGLE_OAUTH_ISSUERS must list the accepted Google issuer values."
        }
        require(allowedAudiences.isNotEmpty()) {
            "GOOGLE_OAUTH_CLIENT_IDS must list at least one OAuth client ID accepted by the Tripventory API."
        }
    }

    fun verify(rawIdToken: String): VerifiedGoogleIdentity {
        val trimmed = rawIdToken.trim()
        if (trimmed.isEmpty()) {
            throw UnauthorizedException("A Google ID token is required")
        }
        val jwt = try {
            jwtDecoder.decode(trimmed)
        } catch (_: JwtException) {
            throw UnauthorizedException("Invalid or expired Google ID token")
        }
        return verifyJwt(jwt)
    }

    fun verifyJwt(jwt: Jwt): VerifiedGoogleIdentity {
        // Read the raw claim: Jwt.issuer enforces URL conversion and rejects Google's documented
        // non-URL issuer spelling `accounts.google.com`.
        val issuer = jwt.claims["iss"]?.toString()?.takeIf(String::isNotBlank)
            ?: throw UnauthorizedException("The access token has no issuer claim")
        val subject = jwt.subject?.takeIf(String::isNotBlank)
            ?: throw UnauthorizedException("The access token has no subject claim")
        if (issuer !in allowedIssuers) {
            throw UnauthorizedException("The token issuer is not an allowed Google issuer")
        }
        if (jwt.audience.orEmpty().none(allowedAudiences::contains)) {
            throw UnauthorizedException("The Google ID token audience is not an allowed Tripventory OAuth client")
        }
        // Google documents both issuer spellings for valid ID tokens. Canonicalize them so
        // the same Google `sub` never becomes two Tripventory accounts because of claim format.
        val canonicalIssuer = io.tripventory.identity.canonicalGoogleIssuer(issuer)
        return VerifiedGoogleIdentity(
            canonicalIssuer = canonicalIssuer,
            subject = subject,
            email = jwt.getClaimAsString("email")?.trim()?.takeIf(String::isNotBlank)?.take(320),
            displayName = jwt.getClaimAsString("name")?.trim()?.takeIf(String::isNotBlank)?.take(255),
            firstName = io.tripventory.shared.domain.ProfileFirstName.fromGoogleClaims(
                jwt.getClaimAsString("given_name"),
                jwt.getClaimAsString("name")
            )
        )
    }
}
