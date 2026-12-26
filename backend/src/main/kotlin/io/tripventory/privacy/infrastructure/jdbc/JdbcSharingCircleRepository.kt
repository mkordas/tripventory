package io.tripventory.privacy.infrastructure.jdbc

import io.tripventory.common.UserTimelineLock
import io.tripventory.privacy.domain.CircleConsentRecord
import io.tripventory.privacy.domain.CircleLinkRecord
import io.tripventory.privacy.domain.SharingCircleRecord
import io.tripventory.shared.livemoments.LiveConsentKind
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

/** Every read and write is scoped to one user. Deleted circles and closed consents are never returned. */
interface SharingCircleRepository {
    /** Serializes grants, revokes and deletions of one user, so a late grant cannot survive a revoke-all. */
    fun lockSharing(userId: UUID)
    fun revokeAllLinks(userId: UUID, revokedAt: Instant)
    fun insertCircle(circle: SharingCircleRecord)
    fun listCircles(userId: UUID): List<SharingCircleRecord>
    fun circleExists(userId: UUID, circleId: UUID): Boolean
    fun softDeleteCircle(userId: UUID, circleId: UUID, deletedAt: Instant): Boolean

    /** Consents that are not revoked, including expired ones that no later grant has closed yet. */
    fun openConsents(userId: UUID): List<CircleConsentRecord>
    fun insertConsent(consent: CircleConsentRecord)

    /** Live links of the user's circles that are neither revoked nor expired at [now]; never exposes the token. */
    fun openLinks(userId: UUID, now: Instant): List<CircleLinkRecord>
    fun updateConsentExpiry(userId: UUID, consentId: UUID, expiresAt: Instant): Boolean

    /** Closes open consents of the user, limited to one circle and one kind when these are given. */
    fun revokeConsents(userId: UUID, revokedAt: Instant, circleId: UUID? = null, kind: LiveConsentKind? = null): Int
}

@Repository
class JdbcSharingCircleRepository(
    private val jdbc: JdbcTemplate,
    private val timelineLock: UserTimelineLock,
) : SharingCircleRepository {
    override fun lockSharing(userId: UUID) = timelineLock.lock(userId)

    override fun insertCircle(circle: SharingCircleRecord) {
        jdbc.update(
            "INSERT INTO sharing_circle (id, user_id, name, created_at) VALUES (?, ?, ?, ?)",
            circle.id, circle.userId, circle.name, Timestamp.from(circle.createdAt),
        )
    }

    override fun listCircles(userId: UUID): List<SharingCircleRecord> = jdbc.query(
        """SELECT id, user_id, name, created_at
             FROM sharing_circle
            WHERE user_id = ? AND deleted_at IS NULL
            ORDER BY created_at, id""",
        { rs, _ ->
            SharingCircleRecord(
                id = rs.getObject("id", UUID::class.java),
                userId = rs.getObject("user_id", UUID::class.java),
                name = rs.getString("name"),
                createdAt = rs.getTimestamp("created_at").toInstant(),
            )
        },
        userId,
    )

    override fun circleExists(userId: UUID, circleId: UUID): Boolean = jdbc.queryForObject(
        "SELECT EXISTS (SELECT 1 FROM sharing_circle WHERE id = ? AND user_id = ? AND deleted_at IS NULL)",
        Boolean::class.java, circleId, userId,
    ) == true

    override fun softDeleteCircle(userId: UUID, circleId: UUID, deletedAt: Instant): Boolean = jdbc.update(
        "UPDATE sharing_circle SET deleted_at = ? WHERE id = ? AND user_id = ? AND deleted_at IS NULL",
        Timestamp.from(deletedAt), circleId, userId,
    ) > 0

    override fun openConsents(userId: UUID): List<CircleConsentRecord> = jdbc.query(
        """SELECT k.id, k.circle_id, k.consent_kind, k.granted_at, k.expires_at
             FROM circle_consent k
             JOIN sharing_circle c ON c.id = k.circle_id
            WHERE c.user_id = ? AND c.deleted_at IS NULL AND k.revoked_at IS NULL""",
        { rs, _ -> mapConsent(rs) },
        userId,
    )

    override fun openLinks(userId: UUID, now: Instant): List<CircleLinkRecord> = jdbc.query(
        """SELECT l.id, l.circle_id, l.created_at, l.expires_at
             FROM live_link l
             JOIN sharing_circle c ON c.id = l.circle_id
            WHERE c.user_id = ? AND c.deleted_at IS NULL AND l.revoked_at IS NULL AND l.expires_at > ?
            ORDER BY l.created_at, l.id""",
        { rs, _ ->
            CircleLinkRecord(
                id = rs.getObject("id", UUID::class.java),
                circleId = rs.getObject("circle_id", UUID::class.java),
                createdAt = rs.getTimestamp("created_at").toInstant(),
                expiresAt = rs.getTimestamp("expires_at").toInstant(),
            )
        },
        userId, Timestamp.from(now),
    )

    override fun insertConsent(consent: CircleConsentRecord) {
        jdbc.update(
            """INSERT INTO circle_consent (id, circle_id, consent_kind, granted_at, expires_at)
               VALUES (?, ?, ?, ?, ?)""",
            consent.id, consent.circleId, consent.kind.name,
            Timestamp.from(consent.grantedAt), Timestamp.from(consent.expiresAt),
        )
    }

    override fun updateConsentExpiry(userId: UUID, consentId: UUID, expiresAt: Instant): Boolean = jdbc.update(
        """UPDATE circle_consent k
              SET expires_at = ?
             FROM sharing_circle c
            WHERE k.id = ? AND k.revoked_at IS NULL AND c.id = k.circle_id AND c.user_id = ?""",
        Timestamp.from(expiresAt), consentId, userId,
    ) == 1

    override fun revokeAllLinks(userId: UUID, revokedAt: Instant) {
        jdbc.update(
            """UPDATE live_link l SET revoked_at = ? FROM sharing_circle c
               WHERE l.circle_id = c.id AND c.user_id = ? AND l.revoked_at IS NULL""",
            Timestamp.from(revokedAt), userId,
        )
    }

    override fun revokeConsents(userId: UUID, revokedAt: Instant, circleId: UUID?, kind: LiveConsentKind?): Int {
        val filters = StringBuilder()
        val args = mutableListOf<Any>(Timestamp.from(revokedAt), userId)
        circleId?.let { filters.append(" AND c.id = ?"); args += it }
        kind?.let { filters.append(" AND k.consent_kind = ?"); args += it.name }
        return jdbc.update(
            """UPDATE circle_consent k
                  SET revoked_at = ?
                 FROM sharing_circle c
                WHERE c.id = k.circle_id AND c.user_id = ? AND k.revoked_at IS NULL$filters""",
            *args.toTypedArray(),
        )
    }

    private fun mapConsent(rs: ResultSet) = CircleConsentRecord(
        id = rs.getObject("id", UUID::class.java),
        circleId = rs.getObject("circle_id", UUID::class.java),
        kind = LiveConsentKind.valueOf(rs.getString("consent_kind")),
        grantedAt = rs.getTimestamp("granted_at").toInstant(),
        expiresAt = rs.getTimestamp("expires_at").toInstant(),
    )
}
