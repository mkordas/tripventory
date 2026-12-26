package io.tripventory.imports.application.mailbox

import io.tripventory.connect.domain.ConnectTokenCrypto
import io.tripventory.identity.canonicalGoogleIssuer
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder
import java.security.interfaces.RSAPublicKey
import java.time.Instant
import java.util.UUID

/** Authenticated first-party principal, never taken from callback parameters. */
internal class MailboxSession(val owner: UUID, val session: UUID)

// Isolated from sign-in. There is no live transport, client registration or HTTP route.
internal class MailboxAuthorization(val state: String, val nonce: String, val challenge: String) {
    val clientId = CLIENT
    val redirectUri = REDIRECT
    val responseType = "code"
    val challengeMethod = "S256"
    val scope = "$READ openid"
    val accessType = "offline"
    val includeGrantedScopes = false

    companion object {
        const val CLIENT = "SYNTH-mailbox-client"
        const val REDIRECT = "https://example.invalid/mailbox/callback"
        const val READ = "https://www.googleapis.com/auth/gmail.readonly"

        fun exact(scope: String?): Boolean =
            scope == "$READ openid" || scope == "openid $READ"
    }
}

internal class MailboxExchange(val code: String, val verifier: String) {
    val clientId = MailboxAuthorization.CLIENT
    val redirectUri = MailboxAuthorization.REDIRECT
}

/** Ordinary classes deliberately avoid generated toString/copy for secret-bearing values. */
internal class MailboxTokens(
    val scope: String?,
    val accessToken: String,
    val accessExpires: Instant,
    val refreshToken: String? = null,
    val grantExpires: Instant? = null,
    val idToken: String? = null,
) {
    fun usable(now: Instant) = accessToken.isNotBlank() && accessExpires > now &&
        (refreshToken == null || refreshToken.isNotBlank()) && (grantExpires == null || grantExpires > now)
}

internal interface MockMailboxProvider {
    val signingKey: RSAPublicKey
    fun exchange(request: MailboxExchange): MailboxTokens?
    /** Null denotes terminal rejection (including invalid_grant). Exceptions leave credential rotation uncertain. */
    fun refresh(refreshToken: String): MailboxTokens?
    fun revoke(refreshToken: String): Boolean
}

/** Only an offline, pinned RS256 public key. No issuer discovery or network JWKS fallback. */
internal class MailboxIdentity(key: RSAPublicKey) {
    private val decoder = NimbusJwtDecoder.withPublicKey(key).build()

    fun subject(raw: String, nonce: String, now: Instant): String {
        val jwt = decoder.decode(raw)
        val claims = jwt.claims
        require(canonicalGoogleIssuer(claims["iss"].toString()) == "https://accounts.google.com")
        require(jwt.audience == listOf(MailboxAuthorization.CLIENT))
        require("azp" !in claims || claims["azp"] == MailboxAuthorization.CLIENT)
        require(requireNotNull(jwt.expiresAt) > now && requireNotNull(jwt.issuedAt) <= now)
        require(ConnectTokenCrypto.constantTimeEquals(claims["nonce"] as String, nonce))
        return requireNotNull(jwt.subject).also { require(it.length in 1..255 && it.all { c -> c in '!'..'~' }) }
    }
}

internal enum class MailboxResult {
    DISABLED, REJECTED, PAUSED, ACTIVE, BUSY, RECONNECT_REQUIRED,
    DISCONNECTED, CHECK_GOOGLE_SETTINGS,
}
