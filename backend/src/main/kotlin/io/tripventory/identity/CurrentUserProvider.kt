package io.tripventory.identity

import io.tripventory.common.UnauthorizedException
import io.tripventory.identity.demo.DemoAuthentication
import io.tripventory.identity.application.GoogleIdTokenVerifier
import io.tripventory.identity.infrastructure.jdbc.OidcIdentityRepository
import io.tripventory.identity.security.FirstPartySessionAuthenticationToken
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Profile
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.stereotype.Component
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes
import java.util.UUID

interface CurrentUserProvider {
    fun requireUserId(): UUID
}

@Component
@Profile("local")
class LocalCurrentUserProvider(
    @Value("\${tripventory.local.user-id}") private val userId: UUID,
    @Value("\${tripventory.local.e2e-parallel:false}") private val e2eParallel: Boolean = false,
    @Value("\${server.address:}") private val serverAddress: String = ""
) : CurrentUserProvider {
    init {
        require(!e2eParallel || serverAddress == "127.0.0.1") {
            "Parallel E2E requires a loopback-bound local backend"
        }
    }

    override fun requireUserId(): UUID {
        (SecurityContextHolder.getContext().authentication as? DemoAuthentication)?.let { return it.userId }
        if (!e2eParallel) return userId
        val request = (RequestContextHolder.getRequestAttributes() as? ServletRequestAttributes)?.request
            ?: throw UnauthorizedException("Local E2E fixture requires an HTTP request")
        return LocalE2eFixtureAccounts.requireUser(request.remoteAddr, request.getHeaders("Origin").toList())
    }
}

internal fun canonicalGoogleIssuer(issuer: String): String =
    if (issuer == "accounts.google.com") "https://accounts.google.com" else issuer

/** A headless, one-shot profile used only by the GeoNames catalogue import runner. */
@Component
@Profile("geonames-import")
class ImportJobCurrentUserProvider : CurrentUserProvider {
    override fun requireUserId(): UUID = throw IllegalStateException("User identity is unavailable during reference-data import")
}

/** Resolves either a first-party session token or a verified Google OIDC JWT to a stable internal account ID. */
@Component
@Profile("!local & !geonames-import")
class OidcCurrentUserProvider(
    private val identities: OidcIdentityRepository,
    private val googleVerifier: GoogleIdTokenVerifier
) : CurrentUserProvider {
    override fun requireUserId(): UUID {
        return when (val authentication = SecurityContextHolder.getContext().authentication) {
            is DemoAuthentication -> authentication.userId
            is FirstPartySessionAuthenticationToken -> authentication.sessionPrincipal.userId
            is JwtAuthenticationToken -> {
                val verified = googleVerifier.verifyJwt(authentication.token)
                identities.resolveOrCreate(verified.canonicalIssuer, verified.subject)
            }
            else -> throw UnauthorizedException("An authenticated Tripventory session or Google ID token is required")
        }
    }
}
