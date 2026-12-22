package io.tripventory.connect.infrastructure.jdbc

import io.tripventory.connect.domain.ConnectAuthorizationCode
import io.tripventory.connect.domain.ConnectConfirmationRecord
import io.tripventory.connect.domain.ConnectConnection
import io.tripventory.connect.domain.ConnectOAuthClient
import io.tripventory.connect.domain.ConnectTokenRecord
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import tools.jackson.databind.ObjectMapper
import tools.jackson.module.kotlin.readValue
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

@Repository
class JdbcConnectOAuthRepository(
    private val jdbc: JdbcTemplate,
    private val objectMapper: ObjectMapper
) {
    fun upsertClient(client: ConnectOAuthClient) {
        val redirectsJson = objectMapper.writeValueAsString(client.redirectUris)
        jdbc.update(
            """INSERT INTO connect_oauth_client(
                   client_id, client_name, registration_type, provider_hint,
                   redirect_uris, token_endpoint_auth_method, client_secret_hash, jwks_uri, created_at, updated_at
               ) VALUES (?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?)
               ON CONFLICT (client_id) DO UPDATE SET
                   client_name = EXCLUDED.client_name,
                   provider_hint = EXCLUDED.provider_hint,
                   redirect_uris = EXCLUDED.redirect_uris,
                   token_endpoint_auth_method = EXCLUDED.token_endpoint_auth_method,
                   jwks_uri = EXCLUDED.jwks_uri,
                   updated_at = EXCLUDED.updated_at""".trimIndent(),
            client.clientId,
            client.clientName,
            client.registrationType,
            client.providerHint,
            redirectsJson,
            client.tokenEndpointAuthMethod,
            client.clientSecretHash,
            client.jwksUri,
            Timestamp.from(client.createdAt),
            Timestamp.from(client.createdAt)
        )
    }

    fun findClient(clientId: String): ConnectOAuthClient? =
        jdbc.query(
            """SELECT client_id, client_name, registration_type, provider_hint, redirect_uris,
                      token_endpoint_auth_method, client_secret_hash, jwks_uri, created_at
               FROM connect_oauth_client WHERE client_id = ?""".trimIndent(),
            { rs, _ -> mapClient(rs) },
            clientId
        ).firstOrNull()

    fun saveAuthorizationCode(code: ConnectAuthorizationCode) {
        val scopesArray = code.scopes.toTypedArray()
        jdbc.update(
            """INSERT INTO connect_oauth_authorization_code(
                   code_hash, client_id, user_id, redirect_uri, scopes,
                   code_challenge, code_challenge_method, resource, nonce, expires_at
               ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""".trimIndent(),
            code.codeHash,
            code.clientId,
            code.userId,
            code.redirectUri,
            scopesArray,
            code.codeChallenge,
            code.codeChallengeMethod,
            code.resource,
            code.nonce,
            Timestamp.from(code.expiresAt)
        )
    }

    fun consumeAuthorizationCode(codeHash: String, now: Instant): ConnectAuthorizationCode? =
        jdbc.query(
            """UPDATE connect_oauth_authorization_code
               SET consumed_at = ?
               WHERE code_hash = ? AND consumed_at IS NULL AND expires_at > ?
               RETURNING code_hash, client_id, user_id, redirect_uri, scopes,
                         code_challenge, code_challenge_method, resource, nonce, expires_at, consumed_at""".trimIndent(),
            { rs, _ -> mapAuthCode(rs) },
            Timestamp.from(now),
            codeHash,
            Timestamp.from(now)
        ).firstOrNull()

    fun createConnection(connection: ConnectConnection) {
        jdbc.update(
            """INSERT INTO connect_oauth_connection(
                   id, user_id, client_id, provider_id, display_name, granted_scopes, status, created_at
               ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)""".trimIndent(),
            connection.id,
            connection.userId,
            connection.clientId,
            connection.providerId,
            connection.displayName,
            connection.grantedScopes.toTypedArray(),
            connection.status,
            Timestamp.from(connection.createdAt)
        )
    }

    fun listConnectionsForUser(userId: UUID): List<ConnectConnection> =
        jdbc.query(
            """SELECT id, user_id, client_id, provider_id, display_name, granted_scopes,
                      status, created_at, last_used_at, revoked_at
               FROM connect_oauth_connection
               WHERE user_id = ?
               ORDER BY status ASC, COALESCE(last_used_at, created_at) DESC""".trimIndent(),
            { rs, _ -> mapConnection(rs) },
            userId
        )

    fun countActiveConnections(userId: UUID): Int =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM connect_oauth_connection WHERE user_id = ? AND status = 'ACTIVE'",
            Int::class.java,
            userId
        ) ?: 0

    fun findConnection(connectionId: UUID, userId: UUID): ConnectConnection? =
        jdbc.query(
            """SELECT id, user_id, client_id, provider_id, display_name, granted_scopes,
                      status, created_at, last_used_at, revoked_at
               FROM connect_oauth_connection WHERE id = ? AND user_id = ?""".trimIndent(),
            { rs, _ -> mapConnection(rs) },
            connectionId,
            userId
        ).firstOrNull()

    fun findConnectionById(connectionId: UUID): ConnectConnection? =
        jdbc.query(
            """SELECT id, user_id, client_id, provider_id, display_name, granted_scopes,
                      status, created_at, last_used_at, revoked_at
               FROM connect_oauth_connection WHERE id = ?""".trimIndent(),
            { rs, _ -> mapConnection(rs) },
            connectionId
        ).firstOrNull()

    fun revokeConnection(connectionId: UUID, userId: UUID, now: Instant): Boolean =
        jdbc.update(
            """UPDATE connect_oauth_connection
               SET status = 'REVOKED', revoked_at = ?
               WHERE id = ? AND user_id = ? AND status = 'ACTIVE'""".trimIndent(),
            Timestamp.from(now),
            connectionId,
            userId
        ) > 0

    fun touchConnectionLastUsed(connectionId: UUID, now: Instant) {
        jdbc.update(
            "UPDATE connect_oauth_connection SET last_used_at = ? WHERE id = ? AND (last_used_at IS NULL OR last_used_at < ?)",
            Timestamp.from(now),
            connectionId,
            Timestamp.from(now.minusSeconds(30))
        )
    }

    fun saveToken(token: ConnectTokenRecord) {
        jdbc.update(
            """INSERT INTO connect_oauth_token(
                   token_hash, token_type, token_family, connection_id, user_id,
                   client_id, audience, scopes, expires_at
               ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""".trimIndent(),
            token.tokenHash,
            token.tokenType,
            token.tokenFamily,
            token.connectionId,
            token.userId,
            token.clientId,
            token.audience,
            token.scopes.toTypedArray(),
            Timestamp.from(token.expiresAt)
        )
    }

    fun findToken(tokenHash: String): ConnectTokenRecord? =
        jdbc.query(
            """SELECT token_hash, token_type, token_family, connection_id, user_id,
                      client_id, audience, scopes, expires_at, rotated_at, revoked_at
               FROM connect_oauth_token WHERE token_hash = ?""".trimIndent(),
            { rs, _ -> mapToken(rs) },
            tokenHash
        ).firstOrNull()

    fun markTokenRotated(tokenHash: String, now: Instant): Boolean =
        jdbc.update(
            """UPDATE connect_oauth_token
               SET rotated_at = ?
               WHERE token_hash = ? AND rotated_at IS NULL AND revoked_at IS NULL AND expires_at > ?""".trimIndent(),
            Timestamp.from(now),
            tokenHash,
            Timestamp.from(now)
        ) > 0

    fun revokeTokenFamily(tokenFamily: UUID, now: Instant): Int =
        jdbc.update(
            "UPDATE connect_oauth_token SET revoked_at = ? WHERE token_family = ? AND revoked_at IS NULL",
            Timestamp.from(now),
            tokenFamily
        )

    fun revokeTokensForConnection(connectionId: UUID, now: Instant): Int =
        jdbc.update(
            "UPDATE connect_oauth_token SET revoked_at = ? WHERE connection_id = ? AND revoked_at IS NULL",
            Timestamp.from(now),
            connectionId
        )

    fun saveConfirmation(record: ConnectConfirmationRecord) {
        jdbc.update(
            """INSERT INTO connect_mutation_confirmation(
                   token_hash, user_id, connection_id, operation_type, payload_hash, summary_json, expires_at
               ) VALUES (?, ?, ?, ?, ?, ?::jsonb, ?)""".trimIndent(),
            record.tokenHash,
            record.userId,
            record.connectionId,
            record.operationType,
            record.payloadHash,
            record.summaryJson,
            Timestamp.from(record.expiresAt)
        )
    }

    fun consumeConfirmation(
        tokenHash: String,
        userId: UUID,
        connectionId: UUID,
        operationType: String,
        now: Instant
    ): ConnectConfirmationRecord? =
        jdbc.query(
            """UPDATE connect_mutation_confirmation
               SET consumed_at = ?
               WHERE token_hash = ? AND user_id = ? AND connection_id = ? AND operation_type = ?
                 AND consumed_at IS NULL AND expires_at > ?
               RETURNING token_hash, user_id, connection_id, operation_type, payload_hash, summary_json::text, expires_at, consumed_at""".trimIndent(),
            { rs, _ ->
                ConnectConfirmationRecord(
                    tokenHash = rs.getString("token_hash"),
                    userId = rs.getObject("user_id", UUID::class.java),
                    connectionId = rs.getObject("connection_id", UUID::class.java),
                    operationType = rs.getString("operation_type"),
                    payloadHash = rs.getString("payload_hash"),
                    summaryJson = rs.getString("summary_json"),
                    expiresAt = rs.getTimestamp("expires_at").toInstant(),
                    consumedAt = rs.getTimestamp("consumed_at")?.toInstant()
                )
            },
            Timestamp.from(now),
            tokenHash,
            userId,
            connectionId,
            operationType,
            Timestamp.from(now)
        ).firstOrNull()

    fun findIdempotencyResponse(userId: UUID, operationType: String, idempotencyKey: String): String? =
        jdbc.query(
            """SELECT response_json::text FROM connect_idempotency_key
               WHERE user_id = ? AND operation_type = ? AND idempotency_key = ?""".trimIndent(),
            { rs, _ -> rs.getString(1) },
            userId,
            operationType,
            idempotencyKey
        ).firstOrNull()

    fun saveIdempotencyResponse(userId: UUID, operationType: String, idempotencyKey: String, responseJson: String) {
        jdbc.update(
            """INSERT INTO connect_idempotency_key(user_id, operation_type, idempotency_key, response_json)
               VALUES (?, ?, ?, ?::jsonb)
               ON CONFLICT (user_id, operation_type, idempotency_key) DO NOTHING""".trimIndent(),
            userId,
            operationType,
            idempotencyKey,
            responseJson
        )
    }

    private fun mapClient(rs: ResultSet): ConnectOAuthClient {
        val redirectsJson = rs.getString("redirect_uris")
        val redirects: List<String> = objectMapper.readValue(redirectsJson)
        return ConnectOAuthClient(
            clientId = rs.getString("client_id"),
            clientName = rs.getString("client_name"),
            registrationType = rs.getString("registration_type"),
            providerHint = rs.getString("provider_hint"),
            redirectUris = redirects,
            tokenEndpointAuthMethod = rs.getString("token_endpoint_auth_method"),
            clientSecretHash = rs.getString("client_secret_hash"),
            jwksUri = rs.getString("jwks_uri"),
            createdAt = rs.getTimestamp("created_at").toInstant()
        )
    }

    private fun mapAuthCode(rs: ResultSet): ConnectAuthorizationCode =
        ConnectAuthorizationCode(
            codeHash = rs.getString("code_hash"),
            clientId = rs.getString("client_id"),
            userId = rs.getObject("user_id", UUID::class.java),
            redirectUri = rs.getString("redirect_uri"),
            scopes = readTextArray(rs, "scopes"),
            codeChallenge = rs.getString("code_challenge"),
            codeChallengeMethod = rs.getString("code_challenge_method"),
            resource = rs.getString("resource"),
            nonce = rs.getString("nonce"),
            expiresAt = rs.getTimestamp("expires_at").toInstant(),
            consumedAt = rs.getTimestamp("consumed_at")?.toInstant()
        )

    private fun mapConnection(rs: ResultSet): ConnectConnection =
        ConnectConnection(
            id = rs.getObject("id", UUID::class.java),
            userId = rs.getObject("user_id", UUID::class.java),
            clientId = rs.getString("client_id"),
            providerId = rs.getString("provider_id"),
            displayName = rs.getString("display_name"),
            grantedScopes = readTextArray(rs, "granted_scopes"),
            status = rs.getString("status"),
            createdAt = rs.getTimestamp("created_at").toInstant(),
            lastUsedAt = rs.getTimestamp("last_used_at")?.toInstant(),
            revokedAt = rs.getTimestamp("revoked_at")?.toInstant()
        )

    private fun mapToken(rs: ResultSet): ConnectTokenRecord =
        ConnectTokenRecord(
            tokenHash = rs.getString("token_hash"),
            tokenType = rs.getString("token_type"),
            tokenFamily = rs.getObject("token_family", UUID::class.java),
            connectionId = rs.getObject("connection_id", UUID::class.java),
            userId = rs.getObject("user_id", UUID::class.java),
            clientId = rs.getString("client_id"),
            audience = rs.getString("audience"),
            scopes = readTextArray(rs, "scopes"),
            expiresAt = rs.getTimestamp("expires_at").toInstant(),
            rotatedAt = rs.getTimestamp("rotated_at")?.toInstant(),
            revokedAt = rs.getTimestamp("revoked_at")?.toInstant()
        )

    private fun readTextArray(rs: ResultSet, column: String): List<String> {
        val sqlArray = rs.getArray(column) ?: return emptyList()
        val raw = sqlArray.array as? Array<*> ?: return emptyList()
        return raw.filterIsInstance<String>()
    }
}
