package io.tripventory.privacy.infrastructure.jdbc

import io.tripventory.common.UserTimelineLock
import io.tripventory.privacy.domain.PrivacyScopeRecord
import io.tripventory.privacy.domain.RedactedSnapshotRecord
import io.tripventory.shared.api.PrivacyScopeDto
import io.tripventory.shared.api.PrivacyVisibilityDto
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

interface PrivacyRepository {
    fun lockSnapshotConsent(userId: UUID)
    fun findScopes(userId: UUID): List<PrivacyScopeRecord>
    fun findScope(userId: UUID, scope: PrivacyScopeDto): PrivacyScopeRecord?
    fun upsertScope(userId: UUID, scope: PrivacyScopeDto, visibility: PrivacyVisibilityDto, updatedAt: Instant)
    fun insertSnapshot(record: RedactedSnapshotRecord)
    fun listActiveSnapshots(userId: UUID, now: Instant): List<RedactedSnapshotRecord>
    fun findSnapshotByTokenHash(tokenHash: String): RedactedSnapshotRecord?
    fun revokeSnapshot(userId: UUID, snapshotId: UUID, revokedAt: Instant): Boolean
    fun revokeActiveSnapshotsForScope(userId: UUID, scope: PrivacyScopeDto, revokedAt: Instant): Int
}

@Repository
class JdbcPrivacyRepository(
    private val jdbc: JdbcTemplate,
    private val timelineLock: UserTimelineLock
) : PrivacyRepository {
    override fun lockSnapshotConsent(userId: UUID) = timelineLock.lock(userId)

    override fun findScopes(userId: UUID): List<PrivacyScopeRecord> =
        jdbc.query(
            """SELECT user_id, scope, visibility, updated_at
                 FROM user_privacy_scope
                WHERE user_id = ?
                ORDER BY scope""".trimIndent(),
            { rs, _ -> mapScope(rs) },
            userId
        )

    override fun findScope(userId: UUID, scope: PrivacyScopeDto): PrivacyScopeRecord? =
        jdbc.query(
            """SELECT user_id, scope, visibility, updated_at
                 FROM user_privacy_scope
                WHERE user_id = ? AND scope = ?""".trimIndent(),
            { rs, _ -> mapScope(rs) },
            userId,
            scope.name
        ).firstOrNull()

    override fun upsertScope(
        userId: UUID,
        scope: PrivacyScopeDto,
        visibility: PrivacyVisibilityDto,
        updatedAt: Instant
    ) {
        jdbc.update(
            """INSERT INTO user_privacy_scope (user_id, scope, visibility, updated_at)
               VALUES (?, ?, ?, ?)
               ON CONFLICT (user_id, scope)
               DO UPDATE SET visibility = EXCLUDED.visibility,
                             updated_at = EXCLUDED.updated_at""".trimIndent(),
            userId,
            scope.name,
            visibility.name,
            Timestamp.from(updatedAt)
        )
    }

    override fun insertSnapshot(record: RedactedSnapshotRecord) {
        jdbc.update(
            """INSERT INTO redacted_share_snapshot (
                   id, user_id, scope, token_hash, token_prefix, title, period_year,
                   payload_json, created_at, expires_at, revoked_at
               ) VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?)""".trimIndent(),
            record.id,
            record.userId,
            record.scope.name,
            record.tokenHash,
            record.tokenPrefix,
            record.title,
            record.periodYear,
            record.payloadJson,
            Timestamp.from(record.createdAt),
            record.expiresAt?.let(Timestamp::from),
            record.revokedAt?.let(Timestamp::from)
        )
    }

    override fun listActiveSnapshots(userId: UUID, now: Instant): List<RedactedSnapshotRecord> =
        jdbc.query(
            """SELECT id, user_id, scope, token_hash, token_prefix, title, period_year,
                      payload_json::text AS payload_json, created_at, expires_at, revoked_at
                 FROM redacted_share_snapshot
                WHERE user_id = ?
                  AND revoked_at IS NULL
                  AND (expires_at IS NULL OR expires_at > ?)
                ORDER BY created_at DESC""".trimIndent(),
            { rs, _ -> mapSnapshot(rs) },
            userId,
            Timestamp.from(now)
        )

    override fun findSnapshotByTokenHash(tokenHash: String): RedactedSnapshotRecord? =
        jdbc.query(
            """SELECT id, user_id, scope, token_hash, token_prefix, title, period_year,
                      payload_json::text AS payload_json, created_at, expires_at, revoked_at
                 FROM redacted_share_snapshot
                WHERE token_hash = ?""".trimIndent(),
            { rs, _ -> mapSnapshot(rs) },
            tokenHash
        ).firstOrNull()

    override fun revokeSnapshot(userId: UUID, snapshotId: UUID, revokedAt: Instant): Boolean =
        jdbc.update(
            """UPDATE redacted_share_snapshot
                  SET revoked_at = ?
                WHERE id = ? AND user_id = ? AND revoked_at IS NULL""".trimIndent(),
            Timestamp.from(revokedAt),
            snapshotId,
            userId
        ) > 0

    override fun revokeActiveSnapshotsForScope(userId: UUID, scope: PrivacyScopeDto, revokedAt: Instant): Int =
        jdbc.update(
            """UPDATE redacted_share_snapshot
                  SET revoked_at = ?
                WHERE user_id = ? AND scope = ? AND revoked_at IS NULL""".trimIndent(),
            Timestamp.from(revokedAt),
            userId,
            scope.name
        )

    private fun mapScope(rs: ResultSet): PrivacyScopeRecord =
        PrivacyScopeRecord(
            userId = rs.getObject("user_id", UUID::class.java),
            scope = PrivacyScopeDto.valueOf(rs.getString("scope")),
            visibility = PrivacyVisibilityDto.valueOf(rs.getString("visibility")),
            updatedAt = rs.getTimestamp("updated_at").toInstant()
        )

    private fun mapSnapshot(rs: ResultSet): RedactedSnapshotRecord =
        RedactedSnapshotRecord(
            id = rs.getObject("id", UUID::class.java),
            userId = rs.getObject("user_id", UUID::class.java),
            scope = PrivacyScopeDto.valueOf(rs.getString("scope")),
            tokenHash = rs.getString("token_hash"),
            tokenPrefix = rs.getString("token_prefix"),
            title = rs.getString("title"),
            periodYear = rs.getObject("period_year")?.let { (it as Number).toInt() },
            payloadJson = rs.getString("payload_json"),
            createdAt = rs.getTimestamp("created_at").toInstant(),
            expiresAt = rs.getTimestamp("expires_at")?.toInstant(),
            revokedAt = rs.getTimestamp("revoked_at")?.toInstant()
        )
}
