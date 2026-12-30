package io.tripventory.flightshare.infrastructure.jdbc

import io.tripventory.shared.api.ShareParticipantRole
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

data class PairingCodeRow(
    val userId: UUID,
    val codeHash: String,
    val codeDisplay: String,
    val active: Boolean,
    val updatedAt: Instant,
)

data class ConnectionRow(
    val userId: UUID,
    val peerUserId: UUID,
    val status: String, // ACTIVE, BLOCKED, REMOVED
    val source: String,
    val muted: Boolean,
    val lastSharedAt: Instant?,
    val sharedCount: Int,
)

data class InvitationRow(
    val id: UUID,
    val sessionId: UUID,
    val senderUserId: UUID,
    val recipientUserId: UUID,
    val suggestedRole: ShareParticipantRole,
    val source: String,
    val status: String,
    val idempotencyKey: String,
    val matchLabel: String?,
    val undoUntilAt: Instant?,
    val createdAt: Instant,
    val respondedAt: Instant?,
    val expiresAt: Instant?,
)

data class RecurringShareRow(
    val id: UUID,
    val senderUserId: UUID,
    val recipientUserId: UUID,
    val status: String,
    val pausedByUserId: UUID? = null,
    val activatedAt: Instant? = null,
    val createdAt: Instant,
)

/** JDBC repository for Fly Together audience, pairing codes, invitations, blocks, and recurring sharing. */
@Repository
class JdbcFlightShareAudienceRepository(private val jdbc: JdbcTemplate) {

    fun userDisplayName(userId: UUID): String =
        jdbc.query(
            "SELECT first_name FROM app_user WHERE id = ?",
            { rs, _ -> rs.getString("first_name")?.takeIf { it.isNotBlank() } },
            userId,
        ).firstOrNull() ?: "Traveller"

    fun userDisplayNames(userIds: Set<UUID>): Map<UUID, String> {
        if (userIds.isEmpty()) return emptyMap()
        val placeholders = userIds.joinToString(",") { "?" }
        val result = mutableMapOf<UUID, String>()
        jdbc.query(
            "SELECT id, first_name FROM app_user WHERE id IN ($placeholders)",
            { rs, _ ->
                val id = rs.getObject("id", UUID::class.java)
                val name = rs.getString("first_name")?.takeIf { it.isNotBlank() } ?: "Traveller"
                result[id] = name
            },
            *userIds.toTypedArray(),
        )
        return result
    }

    fun userExists(userId: UUID): Boolean =
        (jdbc.queryForObject("SELECT count(*) FROM app_user WHERE id = ?", Int::class.java, userId) ?: 0) > 0

    fun findPairingCodeForUser(userId: UUID): PairingCodeRow? = jdbc.query(
        "SELECT * FROM user_pairing_code WHERE user_id = ?",
        { rs, _ ->
            PairingCodeRow(
                userId = rs.getObject("user_id", UUID::class.java),
                codeHash = rs.getString("code_hash"),
                codeDisplay = rs.getString("code_display"),
                active = rs.getBoolean("active"),
                updatedAt = rs.getTimestamp("updated_at").toInstant(),
            )
        },
        userId,
    ).firstOrNull()

    fun findPairingCodeByHash(codeHash: String): PairingCodeRow? = jdbc.query(
        "SELECT * FROM user_pairing_code WHERE code_hash = ? AND active = TRUE",
        { rs, _ ->
            PairingCodeRow(
                userId = rs.getObject("user_id", UUID::class.java),
                codeHash = rs.getString("code_hash"),
                codeDisplay = rs.getString("code_display"),
                active = rs.getBoolean("active"),
                updatedAt = rs.getTimestamp("updated_at").toInstant(),
            )
        },
        codeHash,
    ).firstOrNull()

    fun upsertPairingCode(userId: UUID, codeHash: String, codeDisplay: String, active: Boolean, now: Instant) {
        jdbc.update(
            """INSERT INTO user_pairing_code(user_id, code_hash, code_display, active, created_at, updated_at)
               VALUES (?,?,?,?,?,?)
               ON CONFLICT (user_id) DO UPDATE
               SET code_hash = EXCLUDED.code_hash, code_display = EXCLUDED.code_display,
                   active = EXCLUDED.active, updated_at = EXCLUDED.updated_at""",
            userId, codeHash, codeDisplay, active, Timestamp.from(now), Timestamp.from(now),
        )
    }

    fun deactivatePairingCode(userId: UUID, now: Instant) {
        jdbc.update("UPDATE user_pairing_code SET active = FALSE, updated_at = ? WHERE user_id = ?", Timestamp.from(now), userId)
    }

    fun listActiveConnections(userId: UUID): List<ConnectionRow> = jdbc.query(
        """SELECT * FROM flight_share_connection
            WHERE user_id = ? AND status = 'ACTIVE'
            ORDER BY last_shared_at DESC NULLS LAST, shared_count DESC""",
        { rs, _ -> mapConnection(rs) },
        userId,
    )

    fun listBlockedOrRemovedPeerIds(userId: UUID): Set<UUID> {
        val ids = mutableSetOf<UUID>()
        jdbc.query(
            """SELECT peer_user_id AS pid FROM flight_share_connection WHERE user_id = ? AND status IN ('BLOCKED', 'REMOVED')
               UNION
               SELECT user_id AS pid FROM flight_share_connection WHERE peer_user_id = ? AND status = 'BLOCKED'""",
            { rs, _ -> ids += rs.getObject("pid", UUID::class.java) },
            userId, userId,
        )
        return ids
    }

    fun isBlockedEitherWay(userA: UUID, userB: UUID): Boolean =
        (jdbc.queryForObject(
            """SELECT count(*) FROM flight_share_connection
                WHERE status = 'BLOCKED'
                  AND ((user_id = ? AND peer_user_id = ?) OR (user_id = ? AND peer_user_id = ?))""",
            Int::class.java,
            userA, userB, userB, userA,
        ) ?: 0) > 0

    fun recordConfirmedCoTravel(userA: UUID, userB: UUID, source: String, now: Instant) {
        if (userA == userB) return
        listOf(userA to userB, userB to userA).forEach { (owner, peer) ->
            jdbc.update(
                """INSERT INTO flight_share_connection(id, user_id, peer_user_id, status, source, last_shared_at, shared_count, created_at, updated_at)
                   VALUES (?,?,?,'ACTIVE',?,?,1,?,?)
                   ON CONFLICT (user_id, peer_user_id) DO UPDATE
                   SET last_shared_at = CASE WHEN flight_share_connection.status = 'ACTIVE' THEN EXCLUDED.last_shared_at ELSE flight_share_connection.last_shared_at END,
                       shared_count = CASE WHEN flight_share_connection.status = 'ACTIVE' THEN flight_share_connection.shared_count + 1 ELSE flight_share_connection.shared_count END,
                       updated_at = EXCLUDED.updated_at""",
                UUID.randomUUID(), owner, peer, source, Timestamp.from(now), Timestamp.from(now), Timestamp.from(now),
            )
        }
    }

    fun setConnectionStatus(userId: UUID, peerUserId: UUID, status: String, now: Instant) {
        jdbc.update(
            """INSERT INTO flight_share_connection(id, user_id, peer_user_id, status, source, created_at, updated_at)
               VALUES (?,?,?,?,'INVITATION',?,?)
               ON CONFLICT (user_id, peer_user_id) DO UPDATE
               SET status = EXCLUDED.status, updated_at = EXCLUDED.updated_at""",
            UUID.randomUUID(), userId, peerUserId, status, Timestamp.from(now), Timestamp.from(now),
        )
    }

    fun setConnectionMuted(userId: UUID, peerUserId: UUID, muted: Boolean, now: Instant) {
        jdbc.update(
            """INSERT INTO flight_share_connection(id, user_id, peer_user_id, status, source, muted, created_at, updated_at)
               VALUES (?,?,?,'ACTIVE','INVITATION',?,?,?)
               ON CONFLICT (user_id, peer_user_id) DO UPDATE
               SET muted = EXCLUDED.muted, updated_at = EXCLUDED.updated_at""",
            UUID.randomUUID(), userId, peerUserId, muted, Timestamp.from(now), Timestamp.from(now),
        )
    }

    /** Latest prior session where at least 1 eligible confirmed co-traveller joined (excludes followers/guests). */
    data class PriorCoTravelAudience(val sourceFlightId: UUID?, val destinationCity: String, val destinationIata: String, val peerIds: List<UUID>)

    fun findMostRecentCoTravelAudience(hostUserId: UUID, excludeFlightId: UUID): PriorCoTravelAudience? {
        val candidates = jdbc.query(
            """SELECT s.id AS session_id, l.host_flight_id, l.destination_city, l.destination_iata, s.created_at
                 FROM flight_share_session s
                 JOIN flight_share_session_leg l ON l.session_id = s.id AND l.leg_order = 0
                WHERE s.host_user_id = ?
                  AND (l.host_flight_id IS NULL OR l.host_flight_id <> ?)
                  AND EXISTS (
                      SELECT 1 FROM flight_share_participant p
                       WHERE p.session_id = s.id AND p.role = 'CO_TRAVELLER' AND p.status = 'ACTIVE' AND p.user_id IS NOT NULL
                  )
                ORDER BY s.created_at DESC
                LIMIT 5""",
            { rs, _ ->
                Triple(
                    rs.getObject("session_id", UUID::class.java),
                    rs.getObject("host_flight_id", UUID::class.java),
                    (rs.getString("destination_city") ?: rs.getString("destination_iata")) to rs.getString("destination_iata"),
                )
            },
            hostUserId, excludeFlightId,
        )
        for ((sessionId, sourceFlightId, dest) in candidates) {
            val peers = jdbc.query(
                """SELECT user_id FROM flight_share_participant
                    WHERE session_id = ? AND role = 'CO_TRAVELLER' AND status = 'ACTIVE' AND user_id IS NOT NULL AND user_id <> ?
                    ORDER BY joined_at ASC""",
                { rs, _ -> rs.getObject("user_id", UUID::class.java) },
                sessionId, hostUserId,
            )
            if (peers.isNotEmpty()) {
                return PriorCoTravelAudience(sourceFlightId, dest.first, dest.second, peers)
            }
        }
        return null
    }

    fun insertInvitation(row: InvitationRow): InvitationRow {
        jdbc.update(
            """INSERT INTO flight_share_invitation(
                   id, session_id, sender_user_id, recipient_user_id, suggested_role, source,
                   status, idempotency_key, match_label, undo_until_at, created_at, responded_at, expires_at
               ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)
               ON CONFLICT (sender_user_id, recipient_user_id, session_id) DO NOTHING""",
            row.id, row.sessionId, row.senderUserId, row.recipientUserId, row.suggestedRole.name,
            row.source, row.status, row.idempotencyKey, row.matchLabel,
            row.undoUntilAt?.let(Timestamp::from), Timestamp.from(row.createdAt),
            row.respondedAt?.let(Timestamp::from), row.expiresAt?.let(Timestamp::from),
        )
        return findInvitationBySessionAndRecipient(row.sessionId, row.recipientUserId) ?: row
    }

    /** A fresh QR/code scan may replace an expired admission request, not a declined or accepted one.
     * Replace the invitation ID as well: the old approval action must not approve the new request.
     * The caller holds the session lock and has revalidated the current admission credential.
     */
    fun insertCodeInvitation(row: InvitationRow): InvitationRow {
        require(row.source in setOf("SHORT_CODE", "NEARBY"))
        jdbc.update(
            """INSERT INTO flight_share_invitation(
                   id, session_id, sender_user_id, recipient_user_id, suggested_role, source,
                   status, idempotency_key, match_label, undo_until_at, created_at, responded_at, expires_at
               ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)
               ON CONFLICT (sender_user_id, recipient_user_id, session_id) DO UPDATE
               SET id = EXCLUDED.id, suggested_role = EXCLUDED.suggested_role, source = EXCLUDED.source,
                   status = EXCLUDED.status, idempotency_key = EXCLUDED.idempotency_key,
                   match_label = EXCLUDED.match_label, undo_until_at = EXCLUDED.undo_until_at,
                   created_at = EXCLUDED.created_at, responded_at = NULL, expires_at = EXCLUDED.expires_at
               WHERE flight_share_invitation.status = 'EXPIRED'
                 AND flight_share_invitation.source IN ('SHORT_CODE', 'NEARBY')""",
            row.id, row.sessionId, row.senderUserId, row.recipientUserId, row.suggestedRole.name,
            row.source, row.status, row.idempotencyKey, row.matchLabel,
            row.undoUntilAt?.let(Timestamp::from), Timestamp.from(row.createdAt),
            row.respondedAt?.let(Timestamp::from), row.expiresAt?.let(Timestamp::from),
        )
        return findInvitationBySessionAndRecipient(row.sessionId, row.recipientUserId) ?: row
    }

    fun findInvitationById(id: UUID): InvitationRow? =
        jdbc.query("SELECT * FROM flight_share_invitation WHERE id = ?", { rs, _ -> mapInvitation(rs) }, id).firstOrNull()

    fun lockInvitationForUpdate(id: UUID): InvitationRow? =
        jdbc.query("SELECT * FROM flight_share_invitation WHERE id = ? FOR UPDATE", { rs, _ -> mapInvitation(rs) }, id).firstOrNull()

    fun findInvitationBySessionAndRecipient(sessionId: UUID, recipientUserId: UUID): InvitationRow? =
        jdbc.query(
            "SELECT * FROM flight_share_invitation WHERE session_id = ? AND recipient_user_id = ? ORDER BY created_at DESC LIMIT 1",
            { rs, _ -> mapInvitation(rs) },
            sessionId, recipientUserId,
        ).firstOrNull()

    fun listPendingInvitationsForRecipient(recipientUserId: UUID): List<InvitationRow> = jdbc.query(
        """SELECT * FROM flight_share_invitation
            WHERE recipient_user_id = ? AND status = 'PENDING'
            ORDER BY created_at DESC""",
        { rs, _ -> mapInvitation(rs) },
        recipientUserId,
    )

    fun listHostPendingApprovals(hostUserId: UUID): List<InvitationRow> = jdbc.query(
        """SELECT i.* FROM flight_share_invitation i
             JOIN flight_share_session s ON s.id = i.session_id
            WHERE s.host_user_id = ? AND i.status = 'PENDING_APPROVAL' AND s.status = 'ACTIVE'
            ORDER BY i.created_at ASC""",
        { rs, _ -> mapInvitation(rs) },
        hostUserId,
    )

    fun listPendingApprovalsForSession(sessionId: UUID): List<InvitationRow> = jdbc.query(
        "SELECT * FROM flight_share_invitation WHERE session_id = ? AND status = 'PENDING_APPROVAL' ORDER BY created_at ASC",
        { rs, _ -> mapInvitation(rs) },
        sessionId,
    )

    fun listInvitationsForSession(sessionId: UUID): List<InvitationRow> = jdbc.query(
        "SELECT * FROM flight_share_invitation WHERE session_id = ? ORDER BY created_at DESC",
        { rs, _ -> mapInvitation(rs) },
        sessionId,
    )

    fun alreadyInvitedOrJoinedPeerIdsForFlight(hostUserId: UUID, flightId: UUID): Set<UUID> {
        val ids = mutableSetOf<UUID>()
        jdbc.query(
            """SELECT i.recipient_user_id AS uid
                 FROM flight_share_invitation i
                 JOIN flight_share_session s ON s.id = i.session_id
                 JOIN flight_share_session_leg l ON l.session_id = s.id
                WHERE s.host_user_id = ? AND l.host_flight_id = ?
                  AND i.status IN ('PENDING', 'PENDING_APPROVAL', 'ACCEPTED_JOINED', 'ACCEPTED_LINKED', 'ACCEPTED_FOLLOWING')
               UNION
               SELECT p.user_id AS uid
                 FROM flight_share_participant p
                 JOIN flight_share_session s ON s.id = p.session_id
                 JOIN flight_share_session_leg l ON l.session_id = s.id
                WHERE s.host_user_id = ? AND l.host_flight_id = ?
                  AND p.status = 'ACTIVE' AND p.user_id IS NOT NULL""",
            { rs, _ -> ids += rs.getObject("uid", UUID::class.java) },
            hostUserId, flightId, hostUserId, flightId,
        )
        return ids
    }

    fun updateInvitationStatus(id: UUID, newStatus: String, expectedStatuses: Set<String>, respondedAt: Instant): Boolean {
        val placeholders = expectedStatuses.joinToString(",") { "?" }
        val params = mutableListOf<Any>(newStatus, Timestamp.from(respondedAt), id)
        params.addAll(expectedStatuses)
        return jdbc.update(
            "UPDATE flight_share_invitation SET status = ?, responded_at = ? WHERE id = ? AND status IN ($placeholders)",
            *params.toTypedArray(),
        ) > 0
    }

    fun expirePendingApprovalsForSession(sessionId: UUID, now: Instant): Int = jdbc.update(
        "UPDATE flight_share_invitation SET status = 'EXPIRED', responded_at = ? WHERE session_id = ? AND status = 'PENDING_APPROVAL'",
        Timestamp.from(now), sessionId,
    )

    fun expireInvitationsBetweenUsers(userA: UUID, userB: UUID, now: Instant): Int = jdbc.update(
        """UPDATE flight_share_invitation
              SET status = 'EXPIRED', responded_at = ?
            WHERE status IN ('PENDING', 'PENDING_APPROVAL')
              AND ((sender_user_id = ? AND recipient_user_id = ?) OR (sender_user_id = ? AND recipient_user_id = ?))""",
        Timestamp.from(now), userA, userB, userB, userA,
    )

    fun revokeRecurringSharesBetweenUsers(userA: UUID, userB: UUID, now: Instant): Int = jdbc.update(
        """UPDATE flight_recurring_share
              SET status = 'REVOKED', paused_by_user_id = NULL, updated_at = ?
            WHERE status <> 'REVOKED'
              AND ((sender_user_id = ? AND recipient_user_id = ?) OR (sender_user_id = ? AND recipient_user_id = ?))""",
        Timestamp.from(now), userA, userB, userB, userA,
    )

    fun insertRecurringShare(id: UUID, senderUserId: UUID, recipientUserId: UUID, now: Instant): RecurringShareRow {
        jdbc.update(
            """INSERT INTO flight_recurring_share(id, sender_user_id, recipient_user_id, status, paused_by_user_id, activated_at, created_at, updated_at)
               VALUES (?,?,?,'PENDING',NULL,NULL,?,?)
               ON CONFLICT (sender_user_id, recipient_user_id) DO NOTHING""",
            id, senderUserId, recipientUserId, Timestamp.from(now), Timestamp.from(now),
        )
        return jdbc.query(
            "SELECT * FROM flight_recurring_share WHERE sender_user_id = ? AND recipient_user_id = ? FOR UPDATE",
            { rs, _ -> mapRecurringShare(rs) },
            senderUserId, recipientUserId,
        ).first()
    }

    fun listRecurringSharesForUser(userId: UUID): List<RecurringShareRow> = jdbc.query(
        """SELECT * FROM flight_recurring_share
            WHERE (sender_user_id = ? OR recipient_user_id = ?) AND status <> 'REVOKED'
            ORDER BY created_at DESC""",
        { rs, _ -> mapRecurringShare(rs) },
        userId, userId,
    )

    fun listActiveRecurringSharesForSender(senderUserId: UUID): List<RecurringShareRow> = jdbc.query(
        """SELECT * FROM flight_recurring_share
            WHERE sender_user_id = ? AND status = 'ACTIVE' AND activated_at IS NOT NULL
            ORDER BY created_at ASC""",
        { rs, _ -> mapRecurringShare(rs) },
        senderUserId,
    )

    fun findRecurringShare(id: UUID): RecurringShareRow? = jdbc.query(
        "SELECT * FROM flight_recurring_share WHERE id = ?",
        { rs, _ -> mapRecurringShare(rs) },
        id,
    ).firstOrNull()

    fun lockRecurringShareForUpdate(id: UUID): RecurringShareRow? = jdbc.query(
        "SELECT * FROM flight_recurring_share WHERE id = ? FOR UPDATE",
        { rs, _ -> mapRecurringShare(rs) },
        id,
    ).firstOrNull()

    fun updateRecurringState(id: UUID, status: String, pausedByUserId: UUID?, activatedAt: Instant?, now: Instant) {
        jdbc.update(
            """UPDATE flight_recurring_share
                  SET status = ?, paused_by_user_id = ?, activated_at = ?, updated_at = ?
                WHERE id = ?""",
            status, pausedByUserId, activatedAt?.let(Timestamp::from), Timestamp.from(now), id,
        )
    }

    fun clearRecurringExclusions(shareId: UUID) {
        jdbc.update("DELETE FROM flight_recurring_exclusion WHERE share_id = ?", shareId)
    }

    fun listRecurringExclusions(shareId: UUID): List<UUID> = jdbc.query(
        "SELECT flight_id FROM flight_recurring_exclusion WHERE share_id = ?",
        { rs, _ -> rs.getObject("flight_id", UUID::class.java) },
        shareId,
    )

    fun setRecurringExclusion(shareId: UUID, flightId: UUID, excluded: Boolean) {
        if (excluded) {
            jdbc.update(
                "INSERT INTO flight_recurring_exclusion(share_id, flight_id) VALUES (?,?) ON CONFLICT DO NOTHING",
                shareId, flightId,
            )
        } else {
            jdbc.update("DELETE FROM flight_recurring_exclusion WHERE share_id = ? AND flight_id = ?", shareId, flightId)
        }
    }

    private fun mapRecurringShare(rs: ResultSet) = RecurringShareRow(
        id = rs.getObject("id", UUID::class.java),
        senderUserId = rs.getObject("sender_user_id", UUID::class.java),
        recipientUserId = rs.getObject("recipient_user_id", UUID::class.java),
        status = rs.getString("status"),
        pausedByUserId = rs.getObject("paused_by_user_id", UUID::class.java),
        activatedAt = rs.getTimestamp("activated_at")?.toInstant(),
        createdAt = rs.getTimestamp("created_at").toInstant(),
    )

    private fun mapConnection(rs: ResultSet) = ConnectionRow(
        userId = rs.getObject("user_id", UUID::class.java),
        peerUserId = rs.getObject("peer_user_id", UUID::class.java),
        status = rs.getString("status"),
        source = rs.getString("source"),
        muted = rs.getBoolean("muted"),
        lastSharedAt = rs.getTimestamp("last_shared_at")?.toInstant(),
        sharedCount = rs.getInt("shared_count"),
    )

    private fun mapInvitation(rs: ResultSet) = InvitationRow(
        id = rs.getObject("id", UUID::class.java),
        sessionId = rs.getObject("session_id", UUID::class.java),
        senderUserId = rs.getObject("sender_user_id", UUID::class.java),
        recipientUserId = rs.getObject("recipient_user_id", UUID::class.java),
        suggestedRole = ShareParticipantRole.valueOf(rs.getString("suggested_role")),
        source = rs.getString("source"),
        status = rs.getString("status"),
        idempotencyKey = rs.getString("idempotency_key"),
        matchLabel = rs.getString("match_label"),
        undoUntilAt = rs.getTimestamp("undo_until_at")?.toInstant(),
        createdAt = rs.getTimestamp("created_at").toInstant(),
        respondedAt = rs.getTimestamp("responded_at")?.toInstant(),
        expiresAt = rs.getTimestamp("expires_at")?.toInstant(),
    )
}
