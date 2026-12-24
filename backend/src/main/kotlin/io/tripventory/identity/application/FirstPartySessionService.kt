package io.tripventory.identity.application

import io.micrometer.core.instrument.MeterRegistry
import io.tripventory.common.UnauthorizedException
import io.tripventory.identity.infrastructure.jdbc.OidcIdentityRepository
import io.tripventory.shared.api.SessionClientPlatform
import io.tripventory.shared.auth.SessionTokenRules
import org.springframework.context.annotation.Profile
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.util.Base64
import java.util.UUID

data class IssuedSession(
    val sessionId: UUID,
    val userId: UUID,
    val accessToken: String,
    val accessTokenExpiresAt: Instant,
    val refreshToken: String,
    val refreshTokenExpiresAt: Instant,
    val subject: String,
    val email: String?,
    val displayName: String?
)

data class AuthenticatedSessionPrincipal(
    val userId: UUID,
    val sessionId: UUID,
    val oidcIssuer: String,
    val oidcSubject: String
)

/**
 * Manages first-party rotating refresh-token sessions minted from verified Google ID tokens.
 * Tokens are 256-bit cryptographically random secrets stored strictly as SHA-256 hashes.
 * Reusing an already-rotated refresh token revokes the entire session family durably.
 */
@Service
@Profile("!local & !geonames-import")
class FirstPartySessionService(
    private val jdbc: JdbcTemplate,
    private val googleVerifier: GoogleIdTokenVerifier,
    private val identities: OidcIdentityRepository,
    private val properties: FirstPartySessionProperties,
    private val metrics: MeterRegistry,
    private val timelineLock: io.tripventory.common.UserTimelineLock,
    private val profiles: UserProfileService
) {
    private val secureRandom = SecureRandom()
    private val clock: Clock = Clock.systemUTC()

    init {
        properties.validate()
    }

    @Transactional
    fun exchangeGoogleIdToken(
        rawIdToken: String,
        clientPlatform: SessionClientPlatform
    ): IssuedSession {
        val verified = googleVerifier.verify(rawIdToken)
        val userId = identities.resolveOrCreate(verified.canonicalIssuer, verified.subject)
        profiles.syncFromGoogle(userId, verified.firstName)
        val now = clock.instant()
        val sessionId = UUID.randomUUID()
        val sessionExpiresAt = now.plus(properties.maxSessionLifetime)

        // Serialize per-user session creation so active-session limits cannot be bypassed by races.
        timelineLock.lockIfExists(userId)
        enforceActiveSessionLimit(userId, now)

        jdbc.update(
            """INSERT INTO auth_session(
                 id, user_id, oidc_issuer, oidc_subject, client_platform,
                 display_name, email, created_at, last_refreshed_at, expires_at
               ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""".trimIndent(),
            sessionId,
            userId,
            verified.canonicalIssuer,
            verified.subject,
            clientPlatform.name,
            verified.displayName,
            verified.email,
            Timestamp.from(now),
            Timestamp.from(now),
            Timestamp.from(sessionExpiresAt)
        )

        val refreshExpiresAt = minOf(now.plus(properties.refreshTokenTtl), sessionExpiresAt)
        val accessExpiresAt = minOf(now.plus(properties.accessTokenTtl), sessionExpiresAt)
        val refreshToken = generateToken(SessionTokenRules.REFRESH_TOKEN_PREFIX)
        val accessToken = generateToken(SessionTokenRules.ACCESS_TOKEN_PREFIX)

        jdbc.update(
            """INSERT INTO auth_refresh_token(id, session_id, token_hash, created_at, expires_at)
               VALUES (?, ?, ?, ?, ?)""".trimIndent(),
            UUID.randomUUID(), sessionId, sha256Hex(refreshToken), Timestamp.from(now), Timestamp.from(refreshExpiresAt)
        )
        jdbc.update(
            """INSERT INTO auth_access_token(id, session_id, user_id, token_hash, created_at, expires_at)
               VALUES (?, ?, ?, ?, ?, ?)""".trimIndent(),
            UUID.randomUUID(), sessionId, userId, sha256Hex(accessToken), Timestamp.from(now), Timestamp.from(accessExpiresAt)
        )

        recordEvent("exchange", clientPlatform.name.lowercase())
        return IssuedSession(
            sessionId = sessionId,
            userId = userId,
            accessToken = accessToken,
            accessTokenExpiresAt = accessExpiresAt,
            refreshToken = refreshToken,
            refreshTokenExpiresAt = refreshExpiresAt,
            subject = verified.subject,
            email = verified.email,
            displayName = verified.displayName
        )
    }

    /**
     * `noRollbackFor = [UnauthorizedException::class]` guarantees that when refresh-token reuse
     * is detected, the session-family revocation written under the `FOR UPDATE` row lock commits
     * atomically even though the request returns HTTP 401.
     */
    @Transactional(noRollbackFor = [UnauthorizedException::class])
    fun refresh(rawRefreshToken: String): IssuedSession {
        val candidate = rawRefreshToken.trim()
        if (!SessionTokenRules.isFirstPartyRefreshToken(candidate)) {
            recordEvent("refresh_invalid")
            throw UnauthorizedException("Refresh token is missing or invalid")
        }
        val tokenHash = sha256Hex(candidate)
        val initialLookup = jdbc.query(
            "SELECT id, session_id FROM auth_refresh_token WHERE token_hash = ?",
            { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getObject("session_id", UUID::class.java) },
            tokenHash
        ).firstOrNull()
        if (initialLookup == null) {
            recordEvent("refresh_unknown")
            throw UnauthorizedException("Refresh token is invalid or expired")
        }
        val (tokenId, sessionId) = initialLookup

        // Lock the session family first so concurrent refreshes serialize deterministically.
        val session = jdbc.query(
            """SELECT id, user_id, oidc_subject, client_platform, display_name, email, expires_at, revoked_at
                 FROM auth_session WHERE id = ? FOR UPDATE""".trimIndent(),
            { rs, _ ->
                SessionRow(
                    id = rs.getObject("id", UUID::class.java),
                    userId = rs.getObject("user_id", UUID::class.java),
                    subject = rs.getString("oidc_subject"),
                    clientPlatform = rs.getString("client_platform"),
                    displayName = rs.getString("display_name"),
                    email = rs.getString("email"),
                    expiresAt = rs.getTimestamp("expires_at").toInstant(),
                    revokedAt = rs.getTimestamp("revoked_at")?.toInstant()
                )
            },
            sessionId
        ).firstOrNull() ?: throw UnauthorizedException("Session was not found")

        val tokenRow = jdbc.query(
            "SELECT expires_at, rotated_at, revoked_at FROM auth_refresh_token WHERE id = ? FOR UPDATE",
            { rs, _ ->
                RefreshTokenRow(
                    expiresAt = rs.getTimestamp("expires_at").toInstant(),
                    rotatedAt = rs.getTimestamp("rotated_at")?.toInstant(),
                    revokedAt = rs.getTimestamp("revoked_at")?.toInstant()
                )
            },
            tokenId
        ).firstOrNull() ?: throw UnauthorizedException("Refresh token was not found")

        val now = clock.instant()
        if (tokenRow.rotatedAt != null) {
            // Re-presenting an already-rotated token signals possible token theft/replay.
            // Revoke the entire session family inside the locked transaction; noRollbackFor commits it.
            revokeSessionFamilyInCurrentTx(sessionId, "REFRESH_TOKEN_REUSE", now)
            recordEvent("reuse_revoked", session.clientPlatform.lowercase())
            throw UnauthorizedException("Refresh token reuse detected; the session has been revoked")
        }
        if (session.revokedAt != null || tokenRow.revokedAt != null) {
            recordEvent("refresh_revoked", session.clientPlatform.lowercase())
            throw UnauthorizedException("Session has been revoked")
        }
        if (!now.isBefore(session.expiresAt) || !now.isBefore(tokenRow.expiresAt)) {
            recordEvent("refresh_expired", session.clientPlatform.lowercase())
            throw UnauthorizedException("Refresh token has expired")
        }

        val newRefreshTokenId = UUID.randomUUID()
        val newRefreshToken = generateToken(SessionTokenRules.REFRESH_TOKEN_PREFIX)
        val newAccessToken = generateToken(SessionTokenRules.ACCESS_TOKEN_PREFIX)
        val refreshExpiresAt = minOf(now.plus(properties.refreshTokenTtl), session.expiresAt)
        val accessExpiresAt = minOf(now.plus(properties.accessTokenTtl), session.expiresAt)

        jdbc.update(
            """INSERT INTO auth_refresh_token(id, session_id, token_hash, created_at, expires_at)
               VALUES (?, ?, ?, ?, ?)""".trimIndent(),
            newRefreshTokenId, sessionId, sha256Hex(newRefreshToken), Timestamp.from(now), Timestamp.from(refreshExpiresAt)
        )
        jdbc.update(
            """UPDATE auth_refresh_token
                  SET rotated_at = ?, replaced_by_token_id = ?
                WHERE id = ? AND rotated_at IS NULL""".trimIndent(),
            Timestamp.from(now), newRefreshTokenId, tokenId
        )
        jdbc.update(
            """INSERT INTO auth_access_token(id, session_id, user_id, token_hash, created_at, expires_at)
               VALUES (?, ?, ?, ?, ?, ?)""".trimIndent(),
            UUID.randomUUID(), sessionId, session.userId, sha256Hex(newAccessToken), Timestamp.from(now), Timestamp.from(accessExpiresAt)
        )
        jdbc.update(
            "UPDATE auth_session SET last_refreshed_at = ? WHERE id = ?",
            Timestamp.from(now), sessionId
        )

        recordEvent("refresh", session.clientPlatform.lowercase())
        return IssuedSession(
            sessionId = session.id,
            userId = session.userId,
            accessToken = newAccessToken,
            accessTokenExpiresAt = accessExpiresAt,
            refreshToken = newRefreshToken,
            refreshTokenExpiresAt = refreshExpiresAt,
            subject = session.subject,
            email = session.email,
            displayName = session.displayName
        )
    }

    @Transactional(readOnly = true)
    fun authenticateAccessToken(rawAccessToken: String): AuthenticatedSessionPrincipal? {
        if (!SessionTokenRules.isFirstPartyAccessToken(rawAccessToken)) return null
        val now = Timestamp.from(clock.instant())
        return jdbc.query(
            """SELECT s.id AS session_id, s.user_id, s.oidc_issuer, s.oidc_subject
                 FROM auth_access_token t
                 JOIN auth_session s ON s.id = t.session_id
                WHERE t.token_hash = ?
                  AND t.revoked_at IS NULL
                  AND t.expires_at > ?
                  AND s.revoked_at IS NULL
                  AND s.expires_at > ?""".trimIndent(),
            { rs, _ ->
                AuthenticatedSessionPrincipal(
                    userId = rs.getObject("user_id", UUID::class.java),
                    sessionId = rs.getObject("session_id", UUID::class.java),
                    oidcIssuer = rs.getString("oidc_issuer"),
                    oidcSubject = rs.getString("oidc_subject")
                )
            },
            sha256Hex(rawAccessToken), now, now
        ).firstOrNull()
    }

    @Transactional
    fun logout(
        rawRefreshToken: String?,
        authenticatedUserId: UUID?,
        authenticatedSessionId: UUID?,
        allSessions: Boolean
    ) {
        val now = clock.instant()
        val refreshSession = rawRefreshToken?.trim()
            ?.takeIf(SessionTokenRules::isFirstPartyRefreshToken)
            ?.let { token ->
                jdbc.query(
                    """SELECT s.id, s.user_id
                         FROM auth_refresh_token t
                         JOIN auth_session s ON s.id = t.session_id
                        WHERE t.token_hash = ?""".trimIndent(),
                    { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getObject("user_id", UUID::class.java) },
                    sha256Hex(token)
                ).firstOrNull()
            }

        if (authenticatedUserId != null && refreshSession != null && refreshSession.second != authenticatedUserId) {
            recordEvent("logout_account_mismatch")
            throw UnauthorizedException("Refresh token does not belong to the authenticated account")
        }

        if (allSessions) {
            val targetUserId = authenticatedUserId ?: refreshSession?.second
                ?: throw UnauthorizedException("Authentication is required to revoke all sessions")
            revokeAllUserSessions(targetUserId, "USER_LOGOUT_ALL", now)
            jdbc.update("DELETE FROM story_draft WHERE user_id = ?", targetUserId)
            recordEvent("logout_all")
            return
        }

        val sessionIds = linkedSetOf<UUID>()
        authenticatedSessionId?.let(sessionIds::add)
        refreshSession?.first?.let(sessionIds::add)
        sessionIds.forEach { sessionId ->
            revokeSessionFamilyInCurrentTx(sessionId, "USER_LOGOUT", now)
        }
        (authenticatedUserId ?: refreshSession?.second)?.let { uid ->
            jdbc.update("DELETE FROM story_draft WHERE user_id = ?", uid)
        }
        recordEvent("logout")
    }

    private fun enforceActiveSessionLimit(userId: UUID, now: Instant) {
        val activeSessions = jdbc.query(
            """SELECT id FROM auth_session
                WHERE user_id = ? AND revoked_at IS NULL AND expires_at > ?
                ORDER BY created_at ASC""".trimIndent(),
            { rs, _ -> rs.getObject("id", UUID::class.java) },
            userId, Timestamp.from(now)
        )
        val overflow = activeSessions.size - (properties.maxActiveSessionsPerUser - 1)
        if (overflow > 0) {
            activeSessions.take(overflow).forEach { oldSessionId ->
                revokeSessionFamilyInCurrentTx(oldSessionId, "SESSION_LIMIT_EVICTED", now)
            }
        }
    }

    private fun revokeSessionFamilyInCurrentTx(sessionId: UUID, reason: String, now: Instant) {
        val ts = Timestamp.from(now)
        jdbc.update(
            """UPDATE auth_session
                  SET revoked_at = COALESCE(revoked_at, ?),
                      revocation_reason = COALESCE(revocation_reason, ?)
                WHERE id = ?""".trimIndent(),
            ts, reason, sessionId
        )
        jdbc.update(
            "UPDATE auth_refresh_token SET revoked_at = COALESCE(revoked_at, ?) WHERE session_id = ? AND revoked_at IS NULL",
            ts, sessionId
        )
        jdbc.update(
            "UPDATE auth_access_token SET revoked_at = COALESCE(revoked_at, ?) WHERE session_id = ? AND revoked_at IS NULL",
            ts, sessionId
        )
    }

    private fun revokeAllUserSessions(userId: UUID, reason: String, now: Instant) {
        val ts = Timestamp.from(now)
        jdbc.update(
            """UPDATE auth_session
                  SET revoked_at = COALESCE(revoked_at, ?),
                      revocation_reason = COALESCE(revocation_reason, ?)
                WHERE user_id = ? AND revoked_at IS NULL""".trimIndent(),
            ts, reason, userId
        )
        jdbc.update(
            """UPDATE auth_refresh_token t
                  SET revoked_at = COALESCE(t.revoked_at, ?)
                 FROM auth_session s
                WHERE t.session_id = s.id AND s.user_id = ? AND t.revoked_at IS NULL""".trimIndent(),
            ts, userId
        )
        jdbc.update(
            "UPDATE auth_access_token SET revoked_at = COALESCE(revoked_at, ?) WHERE user_id = ? AND revoked_at IS NULL",
            ts, userId
        )
    }

    private fun generateToken(prefix: String): String {
        val bytes = ByteArray(32)
        secureRandom.nextBytes(bytes)
        return prefix + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun sha256Hex(raw: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun recordEvent(action: String, platform: String = "unknown") {
        metrics.counter("tripventory.auth.session.events", "action", action, "platform", platform).increment()
    }

    private data class SessionRow(
        val id: UUID,
        val userId: UUID,
        val subject: String,
        val clientPlatform: String,
        val displayName: String?,
        val email: String?,
        val expiresAt: Instant,
        val revokedAt: Instant?
    )

    private data class RefreshTokenRow(
        val expiresAt: Instant,
        val rotatedAt: Instant?,
        val revokedAt: Instant?
    )
}
