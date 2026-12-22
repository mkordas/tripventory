package io.tripventory.connect.domain

import java.time.Instant
import java.util.UUID

const val MCP_PROTOCOL_VERSION = "2025-11-25"
const val MCP_APPS_EXTENSION_ID = "io.modelcontextprotocol/ui"
const val MCP_APP_MIME_TYPE = "text/html;profile=mcp-app"

/** Verified caller context attached to authenticated `/mcp` and `/oauth2/userinfo` requests. */
data class ConnectPrincipal(
    val userId: UUID,
    val connectionId: UUID,
    val clientId: String,
    val providerId: String,
    val audience: String,
    val scopes: Set<String>
) {
    fun hasScope(scope: String): Boolean = scopes.contains(scope)
    fun hasAllScopes(required: Collection<String>): Boolean = required.all { scopes.contains(it) }
}

data class ConnectOAuthClient(
    val clientId: String,
    val clientName: String,
    val registrationType: String,
    val providerHint: String,
    val redirectUris: List<String>,
    val tokenEndpointAuthMethod: String,
    val clientSecretHash: String?,
    val jwksUri: String?,
    val createdAt: Instant
)

data class ConnectConnection(
    val id: UUID,
    val userId: UUID,
    val clientId: String,
    val providerId: String,
    val displayName: String,
    val grantedScopes: List<String>,
    val status: String,
    val createdAt: Instant,
    val lastUsedAt: Instant?,
    val revokedAt: Instant?
)

data class ConnectAuthorizationCode(
    val codeHash: String,
    val clientId: String,
    val userId: UUID,
    val redirectUri: String,
    val scopes: List<String>,
    val codeChallenge: String,
    val codeChallengeMethod: String,
    val resource: String?,
    val nonce: String?,
    val expiresAt: Instant,
    val consumedAt: Instant?
)

data class ConnectTokenRecord(
    val tokenHash: String,
    val tokenType: String,
    val tokenFamily: UUID,
    val connectionId: UUID,
    val userId: UUID,
    val clientId: String,
    val audience: String,
    val scopes: List<String>,
    val expiresAt: Instant,
    val rotatedAt: Instant?,
    val revokedAt: Instant?
)

data class ConnectConfirmationRecord(
    val tokenHash: String,
    val userId: UUID,
    val connectionId: UUID?,
    val operationType: String,
    val payloadHash: String,
    val summaryJson: String,
    val expiresAt: Instant,
    val consumedAt: Instant?
)

/** Canonical deep-link builder so every MCP tool returns navigable Tripventory links. */
object ConnectDeepLinks {
    fun overview(webBaseUrl: String): String = "${webBaseUrl.trimEnd('/')}/"
    fun country(webBaseUrl: String, code: String): String = "${webBaseUrl.trimEnd('/')}/countries/${code.lowercase()}"
    fun place(webBaseUrl: String, entityId: UUID): String = "${webBaseUrl.trimEnd('/')}/explore?entity=$entityId"
    fun airport(webBaseUrl: String, iata: String): String = "${webBaseUrl.trimEnd('/')}/airports/${iata.uppercase()}"
    fun flights(webBaseUrl: String): String = "${webBaseUrl.trimEnd('/')}/flights"
    fun flight(webBaseUrl: String, flightId: UUID): String = "${webBaseUrl.trimEnd('/')}/flights/$flightId"
    fun trips(webBaseUrl: String): String = "${webBaseUrl.trimEnd('/')}/timeline"
    fun trip(webBaseUrl: String, tripId: UUID): String = "${webBaseUrl.trimEnd('/')}/trips/$tripId"
    fun achievements(webBaseUrl: String): String = "${webBaseUrl.trimEnd('/')}/achievements"
    fun wrapped(webBaseUrl: String, year: Int? = null): String =
        if (year != null) "${webBaseUrl.trimEnd('/')}/achievements?wrapped=$year"
        else "${webBaseUrl.trimEnd('/')}/achievements?wrapped=lifetime"
}

/** Exception mapped cleanly to OAuth 2.1 JSON error responses. */
class ConnectOAuthException(
    val error: String,
    val errorDescription: String,
    val status: Int = 400
) : RuntimeException(errorDescription)
