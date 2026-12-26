package io.tripventory.privacy.infrastructure.jdbc

import io.tripventory.common.UserTimelineLock
import io.tripventory.privacy.domain.LiveMomentOutboxRecord
import io.tripventory.privacy.domain.LiveMomentPayload
import io.tripventory.privacy.domain.StoredLiveMoment
import io.tripventory.shared.livemoments.LiveMomentKind
import io.tripventory.shared.livemoments.LiveOrigin
import io.tripventory.shared.livemoments.SuppressionReason
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import tools.jackson.databind.ObjectMapper
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Persistence contract for live moments, daily suppression counts and the delivery outbox (TV-1061).
 *
 * Every operation is strictly scoped to one user except the scheduled retention purge on suppression day.
 */
interface LiveMomentRepository {
    /** Serialize eligible writers and consent edits for this account until the source transaction ends. */
    fun lockVisibilityWriter(userId: UUID)

    /** Under the writer lock, allocate a strictly increasing visibility key, including undone moments. */
    fun nextVisibleAt(userId: UUID, earliest: Instant): Instant

    /** True when `(userId, dedupKey)` already exists in `live_moment`, including soft-deleted rows. */
    fun existsByDedupKey(userId: UUID, dedupKey: String): Boolean

    /**
     * Inserts [moment] using `ON CONFLICT (user_id, dedup_key) DO NOTHING`.
     * Returns `true` if inserted, or `false` if a concurrent writer already stored that dedup key.
     */
    fun insertMomentIfAbsent(moment: StoredLiveMoment): Boolean

    /** Inserts one outbox row for a newly stored moment. */
    fun insertOutbox(outbox: LiveMomentOutboxRecord)

    /** Atomically increments the daily suppression count for `(userId, day, kind, reason)`. */
    fun incrementSuppression(userId: UUID, day: LocalDate, kind: LiveMomentKind, reason: SuppressionReason)

    /**
     * Soft-deletes active moments matching `(userId, sourceRefs)` and deletes their undrained outbox rows.
     * Never touches already-drained outbox rows or other accounts.
     */
    fun softDeleteBySourceRefs(userId: UUID, sourceRefs: Collection<String>, deletedAt: Instant): Int

    /**
     * Soft-deletes one active moment owned by [userId] and deletes its undrained outbox row.
     * Returns `false` when the moment is unknown, already deleted, or belongs to another account.
     */
    fun softDeleteById(userId: UUID, momentId: UUID, deletedAt: Instant): Boolean

    /**
     * Reads visible, non-deleted moments for [userId] ordered and paged by `(visible_at, id)`.
     * When [afterVisibleAt] and [afterId] are null, returns the [limit] newest visible moments in ascending `(visible_at, id)` order.
     * When provided, returns up to [limit] visible moments strictly after `(afterVisibleAt, afterId)` in ascending order.
     */
    fun findVisiblePage(
        userId: UUID,
        now: Instant,
        afterVisibleAt: Instant? = null,
        afterId: UUID? = null,
        limit: Int = 50,
    ): List<StoredLiveMoment>

    /** Deletes suppression rows whose `day` is strictly before [cutoffDay]. */
    fun purgeSuppressionsOlderThan(cutoffDay: LocalDate): Int
}

@Repository
class JdbcLiveMomentRepository(
    private val jdbc: JdbcTemplate,
    private val objectMapper: ObjectMapper,
    private val timelineLock: UserTimelineLock,
) : LiveMomentRepository {
    override fun lockVisibilityWriter(userId: UUID) = timelineLock.lock(userId)

    override fun nextVisibleAt(userId: UUID, earliest: Instant): Instant {
        // The existing (user_id, visible_at, id) index also includes deleted rows.
        val previous = jdbc.query(
            """SELECT visible_at FROM live_moment WHERE user_id = ?
               ORDER BY visible_at DESC, id DESC LIMIT 1""",
            { rs, _ -> rs.getTimestamp(1).toInstant() }, userId,
        ).firstOrNull()
        return if (previous == null || earliest.isAfter(previous)) earliest else previous.plusNanos(1_000)
    }


    override fun existsByDedupKey(userId: UUID, dedupKey: String): Boolean = jdbc.queryForObject(
        "SELECT EXISTS (SELECT 1 FROM live_moment WHERE user_id = ? AND dedup_key = ?)",
        Boolean::class.java,
        userId,
        dedupKey,
    ) == true

    override fun insertMomentIfAbsent(moment: StoredLiveMoment): Boolean {
        // Storage-boundary defense-in-depth alongside LiveMomentPolicy and the database CHECK constraint.
        require(moment.origin.isLive) { "Only live origins may be persisted in live_moment" }
        val payloadJson = objectMapper.writeValueAsString(moment.payload.toJsonMap())
        val inserted = jdbc.update(
            """INSERT INTO live_moment (
                   id, user_id, kind, origin, place_entity_id, source_ref,
                   occurred_at, observed_at, processed_at, visible_at,
                   local_date, zone_id, dedup_key, payload, revision
               ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)
               ON CONFLICT (user_id, dedup_key) DO NOTHING""".trimIndent(),
            moment.id,
            moment.userId,
            moment.kind.name,
            moment.origin.name,
            moment.placeEntityId,
            moment.sourceRef,
            Timestamp.from(moment.occurredAt),
            Timestamp.from(moment.observedAt),
            Timestamp.from(moment.processedAt),
            Timestamp.from(moment.visibleAt),
            moment.localDate,
            moment.zoneId,
            moment.dedupKey,
            payloadJson,
            moment.revision,
        )
        return inserted == 1
    }

    override fun insertOutbox(outbox: LiveMomentOutboxRecord) {
        jdbc.update(
            """INSERT INTO live_moment_outbox (id, moment_id, created_at, due_at, drained_at)
               VALUES (?, ?, ?, ?, ?)""".trimIndent(),
            outbox.id,
            outbox.momentId,
            Timestamp.from(outbox.createdAt),
            Timestamp.from(outbox.dueAt),
            outbox.drainedAt?.let(Timestamp::from),
        )
    }

    override fun incrementSuppression(userId: UUID, day: LocalDate, kind: LiveMomentKind, reason: SuppressionReason) {
        jdbc.update(
            """INSERT INTO live_moment_suppression (user_id, day, kind, reason, count)
               VALUES (?, ?, ?, ?, 1)
               ON CONFLICT (user_id, day, kind, reason)
               DO UPDATE SET count = live_moment_suppression.count + 1""".trimIndent(),
            userId,
            day,
            kind.name,
            reason.name,
        )
    }

    override fun softDeleteBySourceRefs(userId: UUID, sourceRefs: Collection<String>, deletedAt: Instant): Int {
        val refs = sourceRefs.asSequence().map(String::trim).filter(String::isNotEmpty).distinct().toList()
        if (refs.isEmpty()) return 0

        val retractedIds = jdbc.query(
            """UPDATE live_moment
                  SET deleted_at = ?, revision = revision + 1
                WHERE user_id = ? AND source_ref = ANY(?::text[]) AND deleted_at IS NULL
               RETURNING id""".trimIndent(),
            { rs, _ -> rs.getObject("id", UUID::class.java) },
            Timestamp.from(deletedAt),
            userId,
            refs.toTypedArray(),
        )
        if (retractedIds.isNotEmpty()) {
            val ids = retractedIds.toTypedArray()
            jdbc.update(
                "DELETE FROM live_moment_outbox WHERE moment_id = ANY(?::uuid[]) AND drained_at IS NULL",
                ids,
            )
        }
        return retractedIds.size
    }

    override fun softDeleteById(userId: UUID, momentId: UUID, deletedAt: Instant): Boolean {
        val updated = jdbc.update(
            """UPDATE live_moment
                  SET deleted_at = ?, revision = revision + 1
                WHERE id = ? AND user_id = ? AND deleted_at IS NULL""".trimIndent(),
            Timestamp.from(deletedAt),
            momentId,
            userId,
        )
        if (updated == 0) return false
        jdbc.update(
            "DELETE FROM live_moment_outbox WHERE moment_id = ? AND drained_at IS NULL",
            momentId,
        )
        return true
    }

    override fun findVisiblePage(
        userId: UUID,
        now: Instant,
        afterVisibleAt: Instant?,
        afterId: UUID?,
        limit: Int,
    ): List<StoredLiveMoment> {
        require(limit in 1..MAX_PAGE_SIZE) { "limit must be between 1 and $MAX_PAGE_SIZE" }
        require((afterVisibleAt == null) == (afterId == null)) { "afterVisibleAt and afterId must be provided together" }

        return if (afterVisibleAt == null) {
            jdbc.query(
                """SELECT id, user_id, kind, origin, place_entity_id, source_ref,
                          occurred_at, observed_at, processed_at, visible_at,
                          local_date, zone_id, dedup_key, payload::text AS payload, revision, deleted_at
                     FROM (
                         SELECT id, user_id, kind, origin, place_entity_id, source_ref,
                                occurred_at, observed_at, processed_at, visible_at,
                                local_date, zone_id, dedup_key, payload, revision, deleted_at
                           FROM live_moment
                          WHERE user_id = ? AND deleted_at IS NULL AND visible_at <= ?
                          ORDER BY visible_at DESC, id DESC
                          LIMIT ?
                     ) latest
                    ORDER BY visible_at ASC, id ASC""".trimIndent(),
                { rs, _ -> mapMoment(rs) },
                userId,
                Timestamp.from(now),
                limit,
            )
        } else {
            jdbc.query(
                """SELECT id, user_id, kind, origin, place_entity_id, source_ref,
                          occurred_at, observed_at, processed_at, visible_at,
                          local_date, zone_id, dedup_key, payload::text AS payload, revision, deleted_at
                     FROM live_moment
                    WHERE user_id = ? AND deleted_at IS NULL AND visible_at <= ?
                      AND (visible_at, id) > (?, ?)
                    ORDER BY visible_at ASC, id ASC
                    LIMIT ?""".trimIndent(),
                { rs, _ -> mapMoment(rs) },
                userId,
                Timestamp.from(now),
                Timestamp.from(afterVisibleAt),
                afterId,
                limit,
            )
        }
    }

    override fun purgeSuppressionsOlderThan(cutoffDay: LocalDate): Int =
        jdbc.update("DELETE FROM live_moment_suppression WHERE day < ?", cutoffDay)

    private fun mapMoment(rs: ResultSet): StoredLiveMoment = StoredLiveMoment(
        id = rs.getObject("id", UUID::class.java),
        userId = rs.getObject("user_id", UUID::class.java),
        kind = LiveMomentKind.valueOf(rs.getString("kind")),
        origin = LiveOrigin.valueOf(rs.getString("origin")),
        placeEntityId = rs.getObject("place_entity_id", UUID::class.java),
        sourceRef = rs.getString("source_ref"),
        occurredAt = rs.getTimestamp("occurred_at").toInstant(),
        observedAt = rs.getTimestamp("observed_at").toInstant(),
        processedAt = rs.getTimestamp("processed_at").toInstant(),
        visibleAt = rs.getTimestamp("visible_at").toInstant(),
        localDate = rs.getObject("local_date", LocalDate::class.java),
        zoneId = rs.getString("zone_id"),
        dedupKey = rs.getString("dedup_key"),
        payload = LiveMomentPayload.fromJsonNode(objectMapper.readTree(rs.getString("payload"))),
        revision = rs.getInt("revision"),
        deletedAt = rs.getTimestamp("deleted_at")?.toInstant(),
    )

    private companion object {
        const val MAX_PAGE_SIZE = 50
    }
}
