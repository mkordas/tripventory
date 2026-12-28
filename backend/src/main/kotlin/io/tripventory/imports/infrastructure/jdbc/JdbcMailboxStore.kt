package io.tripventory.imports.infrastructure.jdbc

import io.tripventory.imports.application.mailbox.*
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant
import java.util.UUID

/** No Spring registration. Only explicitly wired fake providers can populate these tables. */
internal class JdbcMailboxStore(
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
    private val keys: MailboxKeys,
    private val clock: Clock
) : MailboxStore {
    private fun lockUser(user: UUID) = jdbc.query(
        "SELECT id FROM app_user WHERE id = ? FOR UPDATE", { _, _ -> true }, user
    ).isNotEmpty()

    override fun register(user: UUID, credentialVersion: Long): MailboxOwner? = tx.execute {
        if (!lockUser(user)) return@execute null
        val owner = MailboxOwner(user, UUID.randomUUID())
        val state = MailboxState(credentialVersion, expires = clock.instant().epochSecond + 30 * DAY)
        val inserted = jdbc.update(
            """INSERT INTO mailbox_sync(user_id, connection_id, state, expires_at) VALUES (?, ?, ?, ?)
               ON CONFLICT (user_id) DO NOTHING""",
            user, owner.connection, keys.seal(owner, null, state), state.expires
        )
        owner.takeIf { inserted == 1 }
    }

    override fun <T> locked(owner: MailboxOwner, action: MailboxTransaction.() -> T): T? = tx.execute {
        if (!lockUser(owner.user)) return@execute null
        val bytes = jdbc.query(
            "SELECT state FROM mailbox_sync WHERE user_id = ? AND connection_id = ? FOR UPDATE",
            { rs, _ -> rs.getBytes(1) }, owner.user, owner.connection
        ).singleOrNull() ?: return@execute null
        val original = keys.open(owner, null, bytes, MailboxState::class.java)
        val session = Session(owner, original, clock.instant().epochSecond)
        if (!session.clean()) return@execute null
        val result = session.action()
        if (!session.purged && session.state != original) {
            jdbc.update(
                "UPDATE mailbox_sync SET state = ?, expires_at = ? WHERE user_id = ? AND connection_id = ?",
                keys.seal(owner, null, session.state), session.state.expires, owner.user, owner.connection
            )
        }
        result
    }

    // Scheduler maintenance also covers paused and abandoned connections.
    override fun expire() {
        var cursor: UUID? = null
        do {
            val page = jdbc.query(
                """SELECT user_id, connection_id FROM mailbox_sync
                   WHERE (?::uuid IS NULL OR user_id > ?) ORDER BY user_id LIMIT 100""",
                { rs, _ -> MailboxOwner(rs.getObject(1, UUID::class.java), rs.getObject(2, UUID::class.java)) },
                cursor, cursor ?: UUID(0, 0)
            )
            page.forEach { locked(it) { Unit } }
            cursor = page.lastOrNull()?.user
        } while (page.size == 100)
    }

    private inner class Session(
        val owner: MailboxOwner, override var state: MailboxState, override val now: Long
    ) : MailboxTransaction {
        private val connection = owner.connection
        var purged = false

        fun clean(): Boolean {
            if (state.expires <= now) {
                purge()
                return false
            }
            jdbc.update("DELETE FROM mailbox_receipt WHERE connection_id = ? AND recorded_at <= ?", connection, now - 90 * DAY)
            jdbc.update(
                """UPDATE mailbox_receipt SET suggestion = NULL
                   WHERE connection_id = ? AND suggestion IS NOT NULL AND recorded_at <= ?""",
                connection, now - 30 * DAY
            )
            if (state.scan?.let { it.started + 7 * DAY <= now } == true) {
                state = state.copy(scan = null, checkpoint = null, gap = true)
                // Fence a daily run only. A historical run never uses this continuation.
                if (state.leaseLane == MailLane.DAILY) {
                    state = state.copy(lease = null, generation = state.generation + 1)
                }
            }
            state.history?.let { history ->
                if (history.lapsed(now)) cancelHistory()
                else if (history.cursor?.let { it.issued + 7 * DAY <= now } == true) {
                    val stopped = state.result == SyncResult.PAUSED || state.result == SyncResult.RECONNECT_REQUIRED
                    // Only the open slice restarts. It was never reported as covered.
                    state = state.copy(history = history.expireCursor(now, connectionStopped = stopped))
                }
            }
            if (state.lease != null && state.deadline <= now) state = state.copy(lease = null)
            val versions = jdbc.query(
                "SELECT DISTINCT key_version FROM mailbox_receipt WHERE connection_id = ?", { rs, _ -> rs.getInt(1) }, connection
            )
            if (versions.any { version -> keys.readable.none { it.version == version } }) {
                state = state.copy(
                    result = SyncResult.RECONNECT_REQUIRED, lease = null, scan = null, checkpoint = null,
                    history = state.history?.copy(cursor = null)
                )
            }
            return true
        }

        override fun purge() {
            jdbc.update("DELETE FROM mailbox_sync WHERE user_id = ? AND connection_id = ?", owner.user, connection)
            purged = true
        }

        override fun witness(parts: List<String>) = keys.current.witness(connection, parts)

        override fun seen(ids: Set<String>): Set<String> {
            val found = stored(ids, "TRUE")
            val missing = (ids - found).filterNot { '\u0000' in it }
            if (missing.isEmpty()) return found
            // A cancelled historical search may have discarded the root but
            // retained a dismissed derived leg. Do not reopen that message: its
            // other legs were intentionally deleted and their order may change.
            val children = missing.associateWith { id ->
                (1 until BookingDocuments.MAX_LEGS).map { "$id\u0000$it" }
            }
            val barriers = stored(children.values.flatten().toSet(),
                "outcome IN ('$DISMISSED', '$DOCUMENT_LEG_DISMISSED')")
            return found + children.filterValues { legs -> legs.any { it in barriers } }.keys
        }
        override fun historical(ids: Set<String>) = stored(ids, "history_id IS NOT NULL")

        private fun stored(ids: Set<String>, condition: String): Set<String> {
            if (ids.isEmpty()) return emptySet()
            val found = mutableSetOf<String>()
            for (key in keys.readable) {
                val digests = ids.associateWith { key.message(connection, it) }
                val placeholders = ids.joinToString { "?" }
                val hits = jdbc.query(
                    """SELECT message_digest FROM mailbox_receipt WHERE connection_id = ? AND key_version = ?
                       AND $condition AND message_digest IN ($placeholders)""",
                    { rs, _ -> rs.getBytes(1) }, connection, key.version, *digests.values.toTypedArray()
                )
                for ((id, digest) in digests) if (hits.any { it.contentEquals(digest) }) found.add(id)
            }
            return found
        }

        override fun adopt(ids: Set<String>): Boolean = ids.count { id ->
            val adopted = keys.readable.sumOf { key ->
                jdbc.update(
                    """UPDATE mailbox_receipt SET history_id = NULL
                       WHERE connection_id = ? AND key_version = ? AND message_digest = ?""",
                    connection, key.version, key.message(connection, id)
                )
            } > 0
            // The daily scan adopts the entire already-checked message, including
            // additional attachment legs, but never reopens the body or files.
            if (adopted) for (key in keys.readable) {
                val digests = (1 until BookingDocuments.MAX_LEGS).map { key.message(connection, "$id\u0000$it") }
                if (digests.isNotEmpty()) {
                    val placeholders = digests.joinToString { "?" }
                    jdbc.update(
                        """UPDATE mailbox_receipt SET history_id = NULL
                           WHERE connection_id = ? AND key_version = ? AND message_digest IN ($placeholders)""",
                        connection, key.version, *digests.toTypedArray()
                    )
                }
            }
            adopted
        } == ids.size

        override fun cancelHistory() {
            val history = state.history ?: return
            val removed = jdbc.query(
                """DELETE FROM mailbox_receipt WHERE connection_id = ? AND history_id = ? AND outcome NOT IN ('$DISMISSED', '$DOCUMENT_DISMISSED', '$DOCUMENT_LEG_DISMISSED')
                   RETURNING id""",
                { rs, _ -> rs.getObject(1, UUID::class.java) }, connection, history.id
            ).toSet()
            // A surviving suggestion may have pointed at a deleted one. It now needs its own review.
            if (removed.isNotEmpty()) for (item in review()) {
                val related = item.suggestion.related.filterNot { it in removed }
                if (related.size == item.suggestion.related.size) continue
                val suggestion = item.suggestion.copy(link = ReviewLink.POSSIBLE_MATCH, related = emptyList())
                jdbc.update(
                    "UPDATE mailbox_receipt SET suggestion = ? WHERE connection_id = ? AND id = ?",
                    keys.seal(owner, item.id, suggestion), connection, item.id
                )
            }
            val running = state.lease != null && state.leaseLane == MailLane.HISTORICAL
            state = state.copy(history = null, lease = state.lease.takeUnless { running })
        }

        override fun record(record: MailRecord, history: UUID?) {
            insert(record.id, record.extraction.outcome, record.extraction.notice, history)
            // A dismissed child may outlive the cancelled historical root. It is
            // still an opaque replay barrier, including across key rotation.
            record.more.forEachIndexed { index, notice ->
                val derived = "${record.id}\u0000${index + 1}"
                if (seen(setOf(derived)).isEmpty()) insert(derived, MailOutcome.DOCUMENT_LEG, notice, history)
            }
        }

        private fun insert(message: String, outcome: MailOutcome, notice: MailNotice?, history: UUID?) {
            val key = keys.current
            val id = UUID.randomUUID()
            val booking = notice?.reference
            val suggestion = notice?.let { relate(it) }
            jdbc.update(
                """INSERT INTO mailbox_receipt
                   (id, connection_id, key_version, message_digest, booking_digest, segment_digest,
                    event_order, ambiguous, kind, outcome, suggestion, recorded_at, history_id)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                id, connection, key.version, key.message(connection, message),
                booking?.let { key.booking(connection, it) },
                booking?.let { ref -> notice.segment?.let { key.segment(connection, ref, it) } },
                notice?.order, notice?.let { it.group || !it.suggestion.authenticated } ?: false,
                suggestion?.kind?.name, outcome.name,
                suggestion?.let { keys.seal(owner, id, it) }, now, history
            )
        }

        private fun relate(notice: MailNotice): MailSuggestion {
            val proposal = notice.suggestion
            val possible = proposal.copy(link = ReviewLink.POSSIBLE_MATCH)
            val ref = notice.reference ?: return possible
            val target = when (proposal.kind) {
                NoticeKind.BOOKED -> notice.segment
                NoticeKind.REBOOKED -> notice.replaces?.takeIf { notice.segment != null && it != notice.segment }
                NoticeKind.CANCELLED -> notice.segment
            }
            if (target == null && !proposal.wholeBooking) return possible
            val matches = keys.readable.flatMap { key ->
                val segment = target?.let { key.segment(connection, ref, it) }
                val replacement = notice.segment?.takeIf { proposal.kind == NoticeKind.REBOOKED }
                    ?.let { key.segment(connection, ref, it) }
                jdbc.query(
                    """SELECT id, segment_digest, event_order, ambiguous, kind, suggestion IS NOT NULL
                       FROM mailbox_receipt WHERE connection_id = ? AND key_version = ? AND booking_digest = ?
                       LIMIT 51""",
                    { rs, _ ->
                        val digest = rs.getBytes(2)
                        Match(
                            rs.getObject(1, UUID::class.java), digest?.toList(), rs.getObject(3, Long::class.javaObjectType),
                            rs.getBoolean(4), rs.getString(5), rs.getBoolean(6),
                            segment == null || segment.contentEquals(digest),
                            replacement != null && replacement.contentEquals(digest)
                        )
                    }, connection, key.version, key.booking(connection, ref)
                )
            }
            if (matches.size > 50 || notice.group || !proposal.authenticated || matches.any { it.collision }) return possible
            // A whole-booking notice cannot disambiguate segment identities across key versions.
            if (proposal.wholeBooking && keys.readable.size > 1) return possible
            val affected = matches.filter { it.matches }
            if (proposal.kind == NoticeKind.BOOKED) {
                // Newest-first scans meet a change before the booking it changed.
                val changed = matches.any { it.kind != NoticeKind.BOOKED.name }
                return if (affected.isEmpty() && !changed) proposal else possible
            }
            if (affected.isEmpty() || notice.order == null ||
                matches.any { it.ambiguous || it.segment == null || it.order == null || it.order >= notice.order } ||
                affected.any { !it.pending || it.kind != NoticeKind.BOOKED.name } ||
                affected.distinctBy { it.segment }.size != affected.size ||
                (!proposal.wholeBooking && affected.size != 1)
            ) return possible
            return proposal.copy(link = ReviewLink.RELATED, related = affected.map { it.id })
        }

        override fun review() = jdbc.query(
            """SELECT id, recorded_at, suggestion, history_id IS NOT NULL FROM mailbox_receipt
               WHERE connection_id = ? AND suggestion IS NOT NULL ORDER BY history_id IS NOT NULL, sequence""",
            { rs, _ ->
                val id = rs.getObject(1, UUID::class.java)
                MailReview(
                    id, Instant.ofEpochSecond(rs.getLong(2)),
                    keys.open(owner, id, rs.getBytes(3), MailSuggestion::class.java),
                    rs.getBoolean(4)
                )
            }, connection
        )

        override fun unreadDocuments(): Int = jdbc.queryForObject(
            """SELECT count(*) FROM mailbox_receipt
               WHERE connection_id = ? AND outcome LIKE 'DOCUMENT%' AND outcome NOT IN ('DOCUMENT_PROPOSED', 'DOCUMENT_LEG', '$DOCUMENT_DISMISSED', '$DOCUMENT_LEG_DISMISSED')""",
            Int::class.java, connection
        ) ?: 0

        override fun eraseDocuments() {
            val gone = jdbc.queryForList(
                "SELECT id FROM mailbox_receipt WHERE connection_id = ? AND outcome LIKE 'DOCUMENT%'",
                UUID::class.java, connection
            ).filterNotNull().toSet()
            // An ordinary notice may point at an erased item, even a dismissed one. It can no longer claim a certain relation.
            for (item in review()) if (item.id !in gone && item.suggestion.related.any { it in gone }) {
                val unlinked = item.suggestion.copy(link = ReviewLink.POSSIBLE_MATCH, related = emptyList())
                jdbc.update("UPDATE mailbox_receipt SET suggestion = ? WHERE connection_id = ? AND id = ?", keys.seal(owner, item.id, unlinked), connection, item.id)
            }
            jdbc.update("DELETE FROM mailbox_receipt WHERE connection_id = ? AND outcome = 'DOCUMENT_LEG'", connection)
            jdbc.update(
                """UPDATE mailbox_receipt SET outcome = CASE WHEN outcome IN ('$DOCUMENT_DISMISSED', '$DOCUMENT_LEG_DISMISSED')
                       THEN '$DISMISSED' ELSE 'UNSUPPORTED' END, suggestion = NULL, booking_digest = NULL,
                   segment_digest = NULL, event_order = NULL, kind = NULL, ambiguous = FALSE, history_id = NULL
                   WHERE connection_id = ? AND outcome LIKE 'DOCUMENT%'""",
                connection
            )
        }

        override fun dismiss(id: UUID): Boolean = jdbc.update(
            """UPDATE mailbox_receipt SET suggestion = NULL, outcome = CASE
                   WHEN outcome = 'DOCUMENT_PROPOSED' THEN '$DOCUMENT_DISMISSED'
                   WHEN outcome = 'DOCUMENT_LEG' THEN '$DOCUMENT_LEG_DISMISSED'
                   ELSE '$DISMISSED' END
               WHERE connection_id = ? AND id = ? AND suggestion IS NOT NULL""",
            connection, id
        ) == 1
    }

    private class Match(
        val id: UUID, val segment: List<Byte>?, val order: Long?, val ambiguous: Boolean,
        val kind: String, val pending: Boolean, val matches: Boolean, val collision: Boolean
    )

    private companion object {
        const val DISMISSED = "DISMISSED"
        const val DOCUMENT_DISMISSED = "DOCUMENT_DISMISSED"
        const val DOCUMENT_LEG_DISMISSED = "DOCUMENT_LEG_DISMISSED"
    }
}
