package io.tripventory.motion.application.authoring

import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI
import java.util.UUID

/**
 * Verified server-side caller identity for external authoring operations (OD-20).
 *
 * Intentionally carries only stable server-resolved identifiers — never a client-supplied role,
 * email address, or display name.
 */
data class MotionAuthoringActor(
    val userId: UUID,
    val oidcIssuer: String? = null,
    val oidcSubject: String? = null,
)

data class MotionOidcIdentity(
    val canonicalIssuer: String,
    val subject: String,
)

/**
 * Server-managed product-owner identity configuration (OD-20).
 *
 * Both lists default to empty, which denies every caller by default.
 * `oidcIdentities` entries use the exact `"<issuer>|<subject>"` form.
 */
@ConfigurationProperties("tripventory.motion.product-owner")
data class MotionProductOwnerProperties(
    val userIds: List<String> = emptyList(),
    val oidcIdentities: List<String> = emptyList(),
)

/**
 * Deny-by-default product-owner authorizer (OD-20, TV-520).
 *
 * Rejects malformed configuration at startup and checks exact stable identity equality on every call.
 */
class MotionProductOwnerAuthorizer(properties: MotionProductOwnerProperties) {
    private val allowedUserIds: Set<UUID> = properties.userIds.mapTo(LinkedHashSet()) { raw ->
        val trimmed = raw.trim()
        require(trimmed.isNotEmpty()) { "Configured product-owner userId must not be blank" }
        UUID.fromString(trimmed)
    }

    private val allowedOidcIdentities: Set<MotionOidcIdentity> = properties.oidcIdentities.mapTo(LinkedHashSet()) { raw ->
        parseOidcIdentity(raw)
    }

    val isConfigured: Boolean
        get() = allowedUserIds.isNotEmpty() || allowedOidcIdentities.isNotEmpty()

    fun isProductOwner(actor: MotionAuthoringActor): Boolean {
        if (!isConfigured) return false
        if (allowedUserIds.isNotEmpty() && actor.userId !in allowedUserIds) return false
        if (allowedOidcIdentities.isNotEmpty()) {
            // Verified OIDC identities are exact strings; never trim an altered credential into an allowed identity.
            val issuer = actor.oidcIssuer?.takeIf { it.isNotEmpty() } ?: return false
            val subject = actor.oidcSubject?.takeIf { it.isNotEmpty() } ?: return false
            if (issuer.any { it.isISOControl() || it.isWhitespace() } || subject.any { it.isISOControl() || it.isWhitespace() }) {
                return false
            }
            val key = MotionOidcIdentity(canonicalIssuer(issuer), subject)
            if (key !in allowedOidcIdentities) return false
        }
        return true
    }

    companion object {
        internal fun canonicalIssuer(issuer: String): String {
            return if (issuer == "accounts.google.com") "https://accounts.google.com" else issuer
        }

        private fun parseOidcIdentity(raw: String): MotionOidcIdentity {
            val trimmed = raw.trim()
            val sep = trimmed.indexOf('|')
            require(sep > 0 && sep == trimmed.lastIndexOf('|') && sep < trimmed.lastIndex) {
                "Configured product-owner OIDC identity must be '<issuer>|<subject>'"
            }
            val rawIssuer = trimmed.substring(0, sep).trim()
            val subject = trimmed.substring(sep + 1).trim()
            require(rawIssuer.isNotEmpty() && subject.isNotEmpty()) {
                "Configured product-owner OIDC issuer and subject must not be blank"
            }
            require(rawIssuer.none { it.isISOControl() || it.isWhitespace() }) {
                "Configured product-owner OIDC issuer contains invalid characters"
            }
            require(subject.none { it.isISOControl() || it.isWhitespace() }) {
                "Configured product-owner OIDC subject contains invalid characters"
            }
            val normalizedIssuer = canonicalIssuer(rawIssuer)
            val uri = runCatching { URI(normalizedIssuer) }.getOrNull()
            require(uri != null && uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null) {
                "Configured product-owner OIDC issuer must be a valid https URI"
            }
            return MotionOidcIdentity(normalizedIssuer, subject)
        }
    }
}
