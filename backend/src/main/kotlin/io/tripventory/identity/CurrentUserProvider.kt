package io.tripventory.identity

import io.tripventory.common.UnauthorizedException
import io.tripventory.identity.infrastructure.jdbc.OidcIdentityRepository
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Profile
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.stereotype.Component
import java.util.UUID

interface CurrentUserProvider {
    fun requireUserId(): UUID
}

@Component
@Profile("local")
class LocalCurrentUserProvider(
    @Value("\${tripventory.local.user-id}") private val userId: UUID
) : CurrentUserProvider {
    override fun requireUserId(): UUID = userId
}



internal fun canonicalGoogleIssuer(issuer: String): String =
    if (issuer == "accounts.google.com") "https://accounts.google.com" else issuer
/** A headless, one-shot profile used only by the GeoNames catalogue import runner. */
@Component
@Profile("geonames-import")
class ImportJobCurrentUserProvider : CurrentUserProvider {
    override fun requireUserId(): UUID = throw IllegalStateException("User identity is unavailable during reference-data import")
}

/** Resolves the external OIDC (issuer, subject) tuple to an opaque, stable internal account ID. */
@Component
@Profile("!local & !geonames-import")
class OidcCurrentUserProvider(
    private val identities: OidcIdentityRepository,
    @Value("\${tripventory.security.google.allowed-issuers}") configuredIssuers: String,
    @Value("\${tripventory.security.google.allowed-audiences}") configuredAudiences: String
) : CurrentUserProvider {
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

    override fun requireUserId(): UUID {
        val authentication = SecurityContextHolder.getContext().authentication
        val jwtAuthentication = authentication as? JwtAuthenticationToken
            ?: throw UnauthorizedException("An authenticated Google ID token is required")
        // Use the raw claim: Jwt.issuer converts to URL and may reject String-valued issuer claims
        // from otherwise valid decoders before the configured allowlist can be applied.
        val issuer = jwtAuthentication.token.claims["iss"]?.toString()?.takeIf(String::isNotBlank)
            ?: throw UnauthorizedException("The access token has no issuer claim")
        val subject = jwtAuthentication.token.subject?.takeIf(String::isNotBlank)
            ?: throw UnauthorizedException("The access token has no subject claim")
        if (issuer !in allowedIssuers) {
            throw UnauthorizedException("The token issuer is not an allowed Google issuer")
        }
        if (jwtAuthentication.token.audience.orEmpty().none(allowedAudiences::contains)) {
            throw UnauthorizedException("The Google ID token audience is not an allowed Tripventory OAuth client")
        }
        // Google documents both issuer spellings for valid ID tokens. Canonicalize them so
        // the same Google `sub` never becomes two Tripventory accounts because of claim format.
        val canonicalIssuer = canonicalGoogleIssuer(issuer)
        return identities.resolveOrCreate(canonicalIssuer, subject)
    }
}
