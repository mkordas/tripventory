package io.tripventory.imports.infrastructure.jdbc

import io.tripventory.imports.application.mailbox.MailboxKeys
import io.tripventory.imports.application.mailbox.MailboxSession
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.security.MessageDigest
import java.sql.Timestamp
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** Short transactions only. Owner first, then session, then connector state. No provider I/O. */
internal class JdbcMailboxVault(
    private val jdbc: JdbcTemplate,
    transactions: PlatformTransactionManager,
    private val keys: MailboxKeys,
    private val clock: Clock,
) {
    private val transaction = TransactionTemplate(transactions).apply {
        propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }

    fun <T> locked(owner: UUID, action: Owner.() -> T): T? = transaction.execute {
        val exists = jdbc.query("SELECT id FROM app_user WHERE id = ? FOR UPDATE", { _, _ -> true }, owner)
        if (exists.isEmpty()) null else Owner(owner).action()
    }

    /** Maintenance entry point for the fake harness, including abandoned callbacks. */
    fun expired(): List<UUID> {
        val now = Timestamp.from(clock.instant())
        jdbc.update(
            """DELETE FROM gmail_oauth_attempt a WHERE expires_at <= ?
                OR EXISTS (SELECT 1 FROM auth_session s WHERE s.id = a.session_id
                    AND (s.revoked_at IS NOT NULL OR s.expires_at <= ?))""", now, now,
        )
        return jdbc.query(
            """SELECT owner_id FROM gmail_oauth_grant WHERE expires_at <= ?
                ORDER BY expires_at LIMIT 100""",
            { rs, _ -> rs.getObject(1, UUID::class.java) }, now,
        )
    }

    inner class Owner(val id: UUID) {
        val now: Instant get() = clock.instant()

        fun authenticated(actor: MailboxSession): Boolean = actor.owner == id && jdbc.query(
            """SELECT expires_at FROM auth_session WHERE id = ? AND user_id = ?
                AND revoked_at IS NULL FOR UPDATE""",
            { rs, _ -> rs.getTimestamp(1).toInstant() }, actor.session, id,
        ).singleOrNull()?.let { it > now } == true

        fun begin(session: UUID, hash: String, challenge: String) {
            cancel()
            jdbc.update(
                """INSERT INTO gmail_oauth_attempt(owner_id,session_id,state_hash,expires_at,challenge_secret)
                    VALUES (?,?,?,?,?)""",
                id, session, hash, Timestamp.from(now.plusSeconds(600)), keys.seal(challenge, "$id:$session:$hash"),
            )
        }

        fun consume(session: UUID, hash: String): String? {
            val secret = jdbc.query(
                """SELECT challenge_secret FROM gmail_oauth_attempt WHERE owner_id = ? AND session_id = ?
                    AND state_hash = ? AND challenge_secret IS NOT NULL AND expires_at > ? FOR UPDATE""",
                { rs, _ -> rs.getBytes(1) }, id, session, hash, Timestamp.from(now),
            ).singleOrNull() ?: return null
            jdbc.update("UPDATE gmail_oauth_attempt SET challenge_secret = NULL WHERE owner_id = ?", id)
            return try {
                keys.open(secret, "$id:$session:$hash")
            } catch (_: Exception) {
                cancel()
                null
            }
        }

        fun finish(session: UUID, hash: String): Boolean = jdbc.update(
            """DELETE FROM gmail_oauth_attempt WHERE owner_id = ? AND session_id = ? AND state_hash = ?
                AND challenge_secret IS NULL AND expires_at > ?""",
            id, session, hash, Timestamp.from(now),
        ) == 1

        fun cancel() {
            jdbc.update("DELETE FROM gmail_oauth_attempt WHERE owner_id = ?", id)
        }

        fun grant(): Grant? = jdbc.query(
            """SELECT generation, credential_version, phase, expires_at, refresh_started_at, refresh_secret
                FROM gmail_oauth_grant WHERE owner_id = ? FOR UPDATE""",
            { rs, _ ->
                Grant(
                    rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getTimestamp(4).toInstant(),
                    rs.getTimestamp(5)?.toInstant(), rs.getBytes(6),
                )
            }, id,
        ).singleOrNull()

        fun token(grant: Grant): String =
            keys.open(requireNotNull(grant.secret), "$id:refresh:${grant.version}")

        fun hasAnchor(): Boolean = jdbc.query(
            "SELECT key_version, probe FROM gmail_lookup_anchor FOR SHARE",
            { rs, _ -> keys.probes[rs.getInt(1)]?.let { MessageDigest.isEqual(it, rs.getBytes(2)) } == true },
        ).singleOrNull() == true

        fun authorize(subject: String, token: String, providerExpiry: Instant?) {
            val anchor = keys.probes.entries.first()
            jdbc.update(
                "INSERT INTO gmail_lookup_anchor(key_version,probe) VALUES (?,?) ON CONFLICT DO NOTHING",
                anchor.key, anchor.value,
            )
            require(hasAnchor())
            val bindings = keys.bindings(subject)
            val previous = grant()
            if (previous != null) {
                require(previous.phase != "REVOKING" && previous.expires > now && previous.refreshing == null)
                val matches = jdbc.query(
                    "SELECT key_version, digest FROM gmail_mailbox_binding WHERE owner_id = ?",
                    { rs, _ -> bindings[rs.getInt(1)]?.let { MessageDigest.isEqual(it, rs.getBytes(2)) } == true }, id,
                )
                require(matches.any { it })
                purge()
            }
            val version = nextVersion()
            val authorizedAt = now
            val expiry = minOf(authorizedAt.plus(Duration.ofDays(30)), providerExpiry ?: Instant.MAX)
            require(expiry > now)
            jdbc.update(
                """INSERT INTO gmail_oauth_grant(owner_id, credential_version, consent_version,
                    authorized_at, expires_at, phase, refresh_secret) VALUES (?,?,1,?,?,'PAUSED',?)""",
                id, version, Timestamp.from(authorizedAt), Timestamp.from(expiry), keys.seal(token, "$id:refresh:$version"),
            )
            // A collision rolls back the entire publication, including replacement of an old grant.
            bindings.forEach { (key, digest) ->
                check(jdbc.update(
                    """INSERT INTO gmail_mailbox_binding(key_version,digest,owner_id)
                        VALUES (?,?,?) ON CONFLICT DO NOTHING""", key, digest, id,
                ) == 1)
            }
        }

        fun setActive(active: Boolean) {
            jdbc.update(
                """UPDATE gmail_oauth_grant SET phase = ?, generation = nextval('gmail_grant_generation'),
                    refresh_started_at = NULL WHERE owner_id = ?""",
                if (active) "ACTIVE" else "PAUSED", id,
            )
        }

        fun refreshing(started: Instant?) {
            jdbc.update("UPDATE gmail_oauth_grant SET refresh_started_at = ? WHERE owner_id = ?",
                started?.let(Timestamp::from), id)
        }

        fun rotate(token: String, expiry: Instant) {
            val version = nextVersion()
            jdbc.update(
                """UPDATE gmail_oauth_grant SET refresh_secret = ?, credential_version = ?,
                    expires_at = ?, refresh_started_at = NULL WHERE owner_id = ?""",
                keys.seal(token, "$id:refresh:$version"), version, Timestamp.from(expiry), id,
            )
        }

        fun fenceRevocation() {
            cancel()
            jdbc.update(
                """UPDATE gmail_oauth_grant SET phase = 'REVOKING', refresh_started_at = NULL,
                    refresh_secret = NULL, generation = nextval('gmail_grant_generation'),
                    expires_at = ? WHERE owner_id = ?""",
                Timestamp.from(now.plusSeconds(10)), id,
            )
        }

        fun purge() {
            jdbc.update("DELETE FROM gmail_oauth_grant WHERE owner_id = ?", id)
        }

        private fun nextVersion() = requireNotNull(
            jdbc.queryForObject("SELECT nextval('gmail_grant_generation')", Long::class.java),
        )
    }

    class Grant(
        val generation: Long,
        val version: Long,
        val phase: String,
        val expires: Instant,
        val refreshing: Instant?,
        val secret: ByteArray?,
    )
}
