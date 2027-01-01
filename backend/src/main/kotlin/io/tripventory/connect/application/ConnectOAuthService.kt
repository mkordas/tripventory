package io.tripventory.connect.application

import io.tripventory.connect.domain.ConnectAuthorizationCode
import io.tripventory.connect.domain.ConnectConnection
import io.tripventory.connect.domain.ConnectOAuthClient
import io.tripventory.connect.domain.ConnectOAuthException
import io.tripventory.connect.domain.ConnectPrincipal
import io.tripventory.connect.domain.ConnectProperties
import io.tripventory.connect.domain.ConnectScope
import io.tripventory.connect.domain.ConnectTokenCrypto
import io.tripventory.connect.domain.ConnectTokenRecord
import io.tripventory.connect.infrastructure.jdbc.JdbcConnectAuditRepository
import io.tripventory.connect.infrastructure.jdbc.JdbcConnectOAuthRepository
import io.tripventory.identity.application.UserProfileService
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Clock
import java.util.UUID

data class IssuedConnectTokens(
    val accessToken: String,
    val refreshToken: String,
    val expiresInSeconds: Long,
    val scope: String,
    val tokenType: String = "Bearer",
    val connectionId: UUID
)

data class DcrRequest(
    val clientName: String?,
    val redirectUris: List<String>,
    val tokenEndpointAuthMethod: String? = null
)

data class DcrResponse(
    val clientId: String,
    val clientSecret: String?,
    val clientName: String,
    val redirectUris: List<String>,
    val tokenEndpointAuthMethod: String,
    val grantTypes: List<String>,
    val responseTypes: List<String>,
    val clientIdIssuedAt: Long
)

@Service
class ConnectOAuthService(
    private val properties: ConnectProperties,
    private val repo: JdbcConnectOAuthRepository,
    private val audit: JdbcConnectAuditRepository,
    private val profiles: UserProfileService,
    private val clock: Clock = Clock.systemUTC()
) {
    private fun supportedScopes() = ConnectScope.allSupportedValues() +
        if (properties.browserConsentEnabled()) listOf(ConnectScope.VISIT_REQUEST.value) else emptyList()

    /** RFC 9728 Protected Resource Metadata document. */
    fun protectedResourceMetadata(): Map<String, Any> = mapOf(
        "resource" to properties.normalizedResource(),
        "authorization_servers" to listOf(properties.normalizedIssuer()),
        "scopes_supported" to supportedScopes(),
        "bearer_methods_supported" to listOf("header"),
        "resource_name" to "Tripventory Connect",
        "resource_documentation" to "${properties.normalizedWebBase()}/docs/connect"
    )

    /** RFC 8414 Authorization Server Metadata. */
    fun authorizationServerMetadata(localAuthorizationHarness: Boolean): Map<String, Any> {
        val issuer = properties.normalizedIssuer()
        return buildMap {
            put("issuer", issuer)
            if (localAuthorizationHarness) put("authorization_endpoint", "$issuer/oauth2/authorize")
            put("token_endpoint", "$issuer/oauth2/token")
            put("revocation_endpoint", "$issuer/oauth2/revoke")
            put("userinfo_endpoint", "$issuer/oauth2/userinfo")
            if (localAuthorizationHarness && properties.dcrEnabled) put("registration_endpoint", "$issuer/oauth2/register")
            put("scopes_supported", supportedScopes())
            put("response_types_supported", if (localAuthorizationHarness) listOf("code") else emptyList<String>())
            put("grant_types_supported", if (localAuthorizationHarness) listOf("authorization_code", "refresh_token") else listOf("refresh_token"))
            if (localAuthorizationHarness) put("code_challenge_methods_supported", listOf("S256"))
            put("token_endpoint_auth_methods_supported", listOf("none", "client_secret_post", "client_secret_basic"))
            put("client_id_metadata_document_supported", false)
            if (localAuthorizationHarness) put("authorization_response_iss_parameter_supported", true)
        }
    }

    /** RFC 7591 Dynamic Client Registration (used by Claude, Gemini Custom Apps, and ChatGPT fallback). */
    @Transactional
    fun registerClient(request: DcrRequest): DcrResponse {
        if (!properties.dcrEnabled) {
            throw ConnectOAuthException("invalid_request", "Dynamic client registration is disabled", 403)
        }
        if (request.redirectUris.isEmpty() || request.redirectUris.size > 10) {
            throw ConnectOAuthException("invalid_redirect_uri", "Provide between 1 and 10 redirect_uris")
        }
        request.redirectUris.forEach { validateRedirectUri(it) }
        val authMethod = when (request.tokenEndpointAuthMethod) {
            null, "none" -> "none"
            "client_secret_post", "client_secret_basic" -> request.tokenEndpointAuthMethod
            else -> throw ConnectOAuthException("invalid_client_metadata", "Unsupported token_endpoint_auth_method")
        }
        val clientId = "tvc_cl_" + UUID.randomUUID().toString().replace("-", "")
        val rawSecret = if (authMethod == "none") null else ConnectTokenCrypto.generateToken(ConnectTokenCrypto.CLIENT_SECRET_PREFIX)
        val clientName = request.clientName?.trim()?.take(120)?.ifBlank { null } ?: "MCP Client"
        val providerHint = CimdClientMetadataResolver.inferProviderHint(null, request.redirectUris)
        val now = clock.instant()
        val client = ConnectOAuthClient(
            clientId = clientId,
            clientName = clientName,
            registrationType = "DCR",
            providerHint = providerHint,
            redirectUris = request.redirectUris.distinct(),
            tokenEndpointAuthMethod = authMethod,
            clientSecretHash = rawSecret?.let(ConnectTokenCrypto::sha256Hex),
            jwksUri = null,
            createdAt = now
        )
        repo.upsertClient(client)
        audit.record(null, null, providerHint, "DCR_REGISTER", outcome = "SUCCESS")
        return DcrResponse(
            clientId = clientId,
            clientSecret = rawSecret,
            clientName = clientName,
            redirectUris = client.redirectUris,
            tokenEndpointAuthMethod = authMethod,
            grantTypes = listOf("authorization_code", "refresh_token"),
            responseTypes = listOf("code"),
            clientIdIssuedAt = now.epochSecond
        )
    }

    /** Remote client metadata stays disabled until HTTPS egress is connection-bound and byte-capped. */
    @Transactional(readOnly = true)
    fun resolveOrLoadClient(clientId: String): ConnectOAuthClient =
        repo.findClient(clientId)?.takeUnless { it.registrationType == "CIMD" }
            ?: throw ConnectOAuthException("invalid_client", "Unknown or unsupported OAuth client_id", 401)

    fun requireRegisteredRedirect(clientId: String, redirectUri: String): ConnectOAuthClient =
        resolveOrLoadClient(clientId).also { client ->
            validateRedirectUri(redirectUri)
            if (redirectUri !in client.redirectUris) {
                throw ConnectOAuthException("invalid_redirect_uri", "redirect_uri is not registered for this client")
            }
        }

    /** Issues a single-use authorization code bound to PKCE S256, redirect URI, resource, and authenticated user. */
    @Transactional
    fun issueAuthorizationCode(
        userId: UUID,
        clientId: String,
        redirectUri: String,
        rawScope: String?,
        codeChallenge: String?,
        codeChallengeMethod: String?,
        resource: String?,
        nonce: String?
    ): String {
        val client = requireRegisteredRedirect(clientId, redirectUri)
        val (challenge, expectedAudience) = validateAuthorizationParameters(codeChallenge, codeChallengeMethod, resource)
        val grantedScopes = if (properties.browserConsentEnabled() && redirectUri == properties.chatgptRedirectUri) {
            ConnectScope.parseBrowserRequest(rawScope)
        } else ConnectScope.parseReadOnlyRequest(rawScope)
        val rawCode = ConnectTokenCrypto.generateToken(ConnectTokenCrypto.AUTH_CODE_PREFIX)
        val now = clock.instant()
        repo.saveAuthorizationCode(
            ConnectAuthorizationCode(
                codeHash = ConnectTokenCrypto.sha256Hex(rawCode),
                clientId = client.clientId,
                userId = userId,
                redirectUri = redirectUri,
                scopes = grantedScopes,
                codeChallenge = challenge,
                codeChallengeMethod = "S256",
                resource = expectedAudience,
                nonce = nonce?.take(128),
                expiresAt = now.plus(properties.authCodeTtl),
                consumedAt = null
            )
        )
        audit.record(userId, null, client.providerHint, "OAUTH_CODE_ISSUED", outcome = "SUCCESS")
        return rawCode
    }

    fun validateAuthorizationParameters(
        codeChallenge: String?,
        codeChallengeMethod: String?,
        resource: String?
    ): Pair<String, String> {
        if (codeChallengeMethod != "S256" || codeChallenge == null ||
            !Regex("[A-Za-z0-9_-]{43}").matches(codeChallenge)
        ) {
            throw ConnectOAuthException("invalid_request", "PKCE S256 code_challenge is required")
        }
        return codeChallenge to resolveAndValidateAudience(resource)
    }

    /** Builds an OAuth redirect URL always carrying RFC 9207 `iss` parameter. */
    fun buildRedirectUrl(redirectUri: String, params: Map<String, String?>): String {
        val query = buildMap<String, String> {
            params.forEach { (k, v) -> if (!v.isNullOrBlank()) put(k, v) }
            put("iss", properties.normalizedIssuer())
        }.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, StandardCharsets.UTF_8)}=${URLEncoder.encode(v, StandardCharsets.UTF_8)}"
        }
        val sep = if ('?' in redirectUri) "&" else "?"
        return "$redirectUri$sep$query"
    }

    /** Exchanges an authorization code with PKCE S256 verification and creates an active connection. */
    @Transactional(noRollbackFor = [ConnectOAuthException::class])
    fun exchangeAuthorizationCode(
        code: String,
        clientId: String,
        clientSecret: String?,
        redirectUri: String,
        codeVerifier: String,
        resource: String?
    ): IssuedConnectTokens {
        val client = resolveOrLoadClient(clientId)
        verifyClientSecretIfRequired(client, clientSecret)
        val now = clock.instant()
        val authCode = repo.consumeAuthorizationCode(ConnectTokenCrypto.sha256Hex(code), now)
            ?: throw ConnectOAuthException("invalid_grant", "Authorization code is invalid, expired, or already used")
        if (authCode.clientId != client.clientId || authCode.redirectUri != redirectUri) {
            throw ConnectOAuthException("invalid_grant", "Authorization code binding mismatch")
        }
        if (!ConnectTokenCrypto.verifyPkceS256(codeVerifier, authCode.codeChallenge)) {
            audit.record(authCode.userId, null, client.providerHint, "OAUTH_PKCE_FAILED", outcome = "DENIED", errorCode = "invalid_grant")
            throw ConnectOAuthException("invalid_grant", "PKCE verification failed")
        }
        val audience = if (!resource.isNullOrBlank()) {
            resolveAndValidateAudience(resource).also {
                if (authCode.resource != null && it != authCode.resource) {
                    throw ConnectOAuthException("invalid_target", "Resource parameter does not match authorization request")
                }
            }
        } else {
            authCode.resource ?: properties.normalizedResource()
        }
        if (repo.countActiveConnections(authCode.userId) >= properties.maxActiveConnectionsPerUser) {
            throw ConnectOAuthException("access_denied", "Maximum active AI assistant connections reached", 403)
        }
        val connectionId = UUID.randomUUID()
        val connection = ConnectConnection(
            id = connectionId,
            userId = authCode.userId,
            clientId = client.clientId,
            providerId = client.providerHint,
            displayName = client.clientName,
            grantedScopes = authCode.scopes,
            status = "ACTIVE",
            createdAt = now,
            lastUsedAt = now,
            revokedAt = null
        )
        repo.createConnection(connection)
        val issued = mintTokenPair(connection, UUID.randomUUID(), audience, authCode.scopes, now)
        audit.record(authCode.userId, connectionId, client.providerHint, "OAUTH_CONNECTED", outcome = "SUCCESS")
        return issued
    }

    /** Rotates a refresh token. Presenting an already-rotated token revokes the entire token family. */
    @Transactional(noRollbackFor = [ConnectOAuthException::class])
    fun refreshTokens(
        refreshToken: String,
        clientId: String?,
        clientSecret: String?,
        resource: String?
    ): IssuedConnectTokens {
        val now = clock.instant()
        val tokenHash = ConnectTokenCrypto.sha256Hex(refreshToken)
        val record = repo.findToken(tokenHash)
            ?: throw ConnectOAuthException("invalid_grant", "Refresh token is invalid")
        if (record.tokenType != "REFRESH") {
            throw ConnectOAuthException("invalid_grant", "Token is not a refresh token")
        }
        if (clientId != null && clientId != record.clientId) {
            throw ConnectOAuthException("invalid_grant", "Client mismatch on refresh")
        }
        val client = resolveOrLoadClient(record.clientId)
        verifyClientSecretIfRequired(client, clientSecret)

        if (record.rotatedAt != null) {
            repo.revokeTokenFamily(record.tokenFamily, now)
            audit.record(record.userId, record.connectionId, client.providerHint, "OAUTH_REFRESH_REPLAY", outcome = "REVOKED", errorCode = "invalid_grant")
            throw ConnectOAuthException("invalid_grant", "Refresh token reuse detected; session family revoked")
        }
        if (record.revokedAt != null || !record.expiresAt.isAfter(now)) {
            throw ConnectOAuthException("invalid_grant", "Refresh token is expired or revoked")
        }
        val connection = repo.findConnectionById(record.connectionId)
        if (connection == null || connection.status != "ACTIVE") {
            throw ConnectOAuthException("invalid_grant", "Connection has been revoked")
        }
        val audience = if (!resource.isNullOrBlank()) resolveAndValidateAudience(resource) else record.audience
        if (!repo.markTokenRotated(tokenHash, now)) {
            repo.revokeTokenFamily(record.tokenFamily, now)
            throw ConnectOAuthException("invalid_grant", "Refresh token already rotated")
        }
        val issued = mintTokenPair(connection, record.tokenFamily, audience, record.scopes, now)
        audit.record(record.userId, connection.id, connection.providerId, "OAUTH_REFRESHED", outcome = "SUCCESS")
        return issued
    }

    /** Verifies an opaque Connect access token (`tvc_at_*`) strictly for the MCP resource server. */
    @Transactional
    fun authenticateAccessToken(rawToken: String): ConnectPrincipal? {
        if (!ConnectTokenCrypto.isConnectAccessToken(rawToken)) return null
        val now = clock.instant()
        val record = repo.findToken(ConnectTokenCrypto.sha256Hex(rawToken)) ?: return null
        if (record.tokenType != "ACCESS" || record.revokedAt != null || !record.expiresAt.isAfter(now)) return null
        if (record.audience != properties.normalizedResource()) return null
        val connection = repo.findConnectionById(record.connectionId) ?: return null
        if (connection.status != "ACTIVE") return null
        repo.touchConnectionLastUsed(connection.id, now)
        return ConnectPrincipal(
            userId = record.userId,
            connectionId = connection.id,
            clientId = record.clientId,
            providerId = connection.providerId,
            audience = record.audience,
            scopes = record.scopes.toSet()
        )
    }

    /** RFC 7009 token revocation. */
    @Transactional
    fun revokeToken(rawToken: String) {
        val record = repo.findToken(ConnectTokenCrypto.sha256Hex(rawToken)) ?: return
        val now = clock.instant()
        repo.revokeTokenFamily(record.tokenFamily, now)
        audit.record(record.userId, record.connectionId, "oauth", "OAUTH_TOKEN_REVOKED", outcome = "SUCCESS")
    }

    /** Disconnects a user's assistant connection and immediately revokes all associated tokens. */
    @Transactional
    fun revokeConnection(userId: UUID, connectionId: UUID): Int {
        val existing = repo.findConnection(connectionId, userId) ?: return 0
        val now = clock.instant()
        repo.revokeConnection(connectionId, userId, now)
        val revokedTokens = repo.revokeTokensForConnection(connectionId, now)
        audit.record(userId, connectionId, existing.providerId, "CONNECTION_REVOKED", outcome = "SUCCESS")
        return revokedTokens
    }

    @Transactional(readOnly = true)
    fun listConnections(userId: UUID): List<ConnectConnection> = repo.listConnectionsForUser(userId)

    @Transactional(readOnly = true)
    fun userInfo(principal: ConnectPrincipal): Map<String, Any> {
        if (!principal.hasScope(ConnectScope.PROFILE_READ.value)) {
            throw ConnectOAuthException("insufficient_scope", "Profile scope required", 403)
        }
        val profile = profiles.get(principal.userId)
        return buildMap {
            put("sub", "prf_${principal.userId}")
            profile.firstName?.takeIf { it.isNotBlank() }?.let { put("name", it) }
        }
    }

    private fun mintTokenPair(
        connection: ConnectConnection,
        familyId: UUID,
        audience: String,
        scopes: List<String>,
        now: java.time.Instant
    ): IssuedConnectTokens {
        val accessRaw = ConnectTokenCrypto.generateToken(ConnectTokenCrypto.ACCESS_TOKEN_PREFIX)
        val refreshRaw = ConnectTokenCrypto.generateToken(ConnectTokenCrypto.REFRESH_TOKEN_PREFIX)
        repo.saveToken(
            ConnectTokenRecord(
                tokenHash = ConnectTokenCrypto.sha256Hex(accessRaw),
                tokenType = "ACCESS",
                tokenFamily = familyId,
                connectionId = connection.id,
                userId = connection.userId,
                clientId = connection.clientId,
                audience = audience,
                scopes = scopes,
                expiresAt = now.plus(properties.accessTokenTtl),
                rotatedAt = null,
                revokedAt = null
            )
        )
        repo.saveToken(
            ConnectTokenRecord(
                tokenHash = ConnectTokenCrypto.sha256Hex(refreshRaw),
                tokenType = "REFRESH",
                tokenFamily = familyId,
                connectionId = connection.id,
                userId = connection.userId,
                clientId = connection.clientId,
                audience = audience,
                scopes = scopes,
                expiresAt = now.plus(properties.refreshTokenTtl),
                rotatedAt = null,
                revokedAt = null
            )
        )
        return IssuedConnectTokens(
            accessToken = accessRaw,
            refreshToken = refreshRaw,
            expiresInSeconds = properties.accessTokenTtl.seconds,
            scope = scopes.joinToString(" "),
            connectionId = connection.id
        )
    }

    private fun verifyClientSecretIfRequired(client: ConnectOAuthClient, rawSecret: String?) {
        if (client.tokenEndpointAuthMethod == "none") return
        val expectedHash = client.clientSecretHash
            ?: throw ConnectOAuthException("invalid_client", "Client secret is not configured", 401)
        if (rawSecret.isNullOrBlank() ||
            !ConnectTokenCrypto.constantTimeEquals(ConnectTokenCrypto.sha256Hex(rawSecret), expectedHash)
        ) {
            throw ConnectOAuthException("invalid_client", "Invalid client credentials", 401)
        }
    }

    private fun resolveAndValidateAudience(resource: String?): String {
        val canonical = properties.normalizedResource()
        if (resource.isNullOrBlank()) return canonical
        val normalized = resource.trim().trimEnd('/')
        if (normalized != canonical) {
            throw ConnectOAuthException("invalid_target", "Requested resource does not match this MCP server")
        }
        return canonical
    }

    private fun validateRedirectUri(raw: String) {
        val uri = try {
            URI(raw)
        } catch (_: Exception) {
            throw ConnectOAuthException("invalid_redirect_uri", "Malformed redirect URI")
        }
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()
        val isLoopback = host == "localhost" || host == "127.0.0.1" || host == "::1"
        val valid = when (scheme) {
            "https" -> !host.isNullOrBlank() && (!isLoopback || properties.allowLoopbackRedirects)
            "http" -> properties.allowLoopbackRedirects && isLoopback
            else -> false
        }
        if (!valid || uri.fragment != null || uri.userInfo != null) {
            throw ConnectOAuthException("invalid_redirect_uri", "Redirect URI must use HTTPS without fragments")
        }
    }
}
