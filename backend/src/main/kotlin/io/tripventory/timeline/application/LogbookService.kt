package io.tripventory.timeline.application

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.Date
import java.util.UUID

/**
 * One chronological stream of flights, trips and visits (newest first), keyset-paginated so page cost does not grow with history.
 * Items stay independent: explicit ActivityRelation rows are attached to each entry, never a parent Trip.
 */
@Service
class LogbookService(private val jdbc: JdbcTemplate) {
    @Transactional(readOnly = true)
    fun page(userId: UUID, limit: Int, cursor: String?, year: Int?): LogbookPage {
        require(limit in 1..MAX_LIMIT) { "limit must be between 1 and $MAX_LIMIT" }
        require(year == null || year in 1900..2200) { "Year must be between 1900 and 2200" }
        val after = cursor?.let(LogbookCursor::decode)
        val where = StringBuilder("WHERE 1=1")
        val args = mutableListOf<Any>(userId, userId, userId)
        if (year != null) { where.append(" AND EXTRACT(YEAR FROM sort_date) = ?"); args += year }
        if (after != null) {
            if (after.date != null) {
                where.append(" AND (sort_date < ? OR (sort_date = ? AND id < ?) OR sort_date IS NULL)")
                args += Date.valueOf(after.date); args += Date.valueOf(after.date); args += after.id
            } else {
                where.append(" AND sort_date IS NULL AND id < ?"); args += after.id
            }
        }
        args += limit + 1
        val rows = jdbc.query(
            "$ITEMS_CTE SELECT * FROM items $where ORDER BY sort_date DESC NULLS LAST, id DESC LIMIT ?",
            { rs, _ ->
                LogbookEntry(
                    rs.getObject("id", UUID::class.java), LogbookKind.valueOf(rs.getString("kind")),
                    rs.getDate("sort_date")?.toLocalDate(), rs.getDate("end_date")?.toLocalDate(),
                    rs.getString("title") ?: "", rs.getString("subtitle"), rs.getObject("geo_entity_id", UUID::class.java), emptyList(), rs.getObject("target_id", UUID::class.java),
                    rs.getString("date_precision")
                )
            }, *args.toTypedArray()
        )
        val pageRows = rows.take(limit)
        val relations = relationsFor(userId, pageRows.map { it.activityId })
        val entries = pageRows.map { it.copy(relations = relations[it.activityId].orEmpty()) }
        val next = if (rows.size > limit) pageRows.last().let { LogbookCursor(it.occurredOn, it.activityId).encode() } else null
        return LogbookPage(entries, next, if (cursor == null) eras(userId) else emptyList())
    }

    /** Reuse the logbook dates and exclusion rules. Include only whole intervals. */
    fun countInRange(userId: UUID, start: java.time.LocalDate, end: java.time.LocalDate): Long =
        jdbc.queryForObject(
            """$ITEMS_CTE SELECT COUNT(*) FROM items
               WHERE sort_date >= ? AND COALESCE(end_date, sort_date) <= ?""",
            Long::class.java, userId, userId, userId, start, end,
        ) ?: 0L

    private fun relationsFor(userId: UUID, ids: List<UUID>): Map<UUID, List<LogbookRelation>> {
        if (ids.isEmpty()) return emptyMap()
        val out = HashMap<UUID, MutableList<LogbookRelation>>()
        val array = ids.toTypedArray()
        jdbc.query(
            """$ITEMS_CTE
               SELECT r.relation_type, me.id AS me_id, other.id AS other_id, other.kind AS other_kind, other.title AS other_title
                 FROM activity_relation r
                 JOIN items me ON me.id IN (r.activity_id, r.related_activity_id)
                 JOIN items other ON other.id = CASE WHEN r.activity_id = me.id THEN r.related_activity_id ELSE r.activity_id END
                WHERE r.user_id = ? AND me.id = ANY(?)
                ORDER BY other.sort_date NULLS LAST, other.id""".trimIndent(),
            { rs, _ ->
                out.getOrPut(rs.getObject("me_id", UUID::class.java)) { mutableListOf() }.add(
                    LogbookRelation(rs.getString("relation_type"), rs.getObject("other_id", UUID::class.java), rs.getString("other_kind"), rs.getString("other_title"))
                )
            }, userId, userId, userId, userId, array
        )
        return out
    }

    private fun eras(userId: UUID): List<LogbookEra> {
        val perYear = jdbc.query(
            "$ITEMS_CTE SELECT EXTRACT(YEAR FROM sort_date)::int AS y, count(*) AS n FROM items WHERE sort_date IS NOT NULL GROUP BY 1 ORDER BY 1",
            { rs, _ -> rs.getInt("y") to rs.getInt("n") }, userId, userId, userId
        )
        var running = 0
        return perYear.map { (y, n) -> running += n; LogbookEra(y, n, running) }
    }

    companion object {
        const val DEFAULT_LIMIT = 30
        const val MAX_LIMIT = 100

        // Parameters: user id once per branch (3). Soft-deleted, cancelled and still-PLANNED activities never show: the logbook is history, not a plan.
        private const val ITEMS_CTE = """WITH items AS (
            SELECT a.id, 'FLIGHT' AS kind,
                   CASE WHEN f.time_precision = 'DATE_ONLY' THEN f.scheduled_departure_date
                        WHEN f.time_precision IN ('MONTH', 'YEAR') THEN f.departure_span_start
                        ELSE COALESCE(f.actual_departure_local, f.scheduled_departure_local)::date END AS sort_date,
                   CASE WHEN f.time_precision = 'DATE_ONLY' THEN f.scheduled_arrival_date
                        WHEN f.time_precision IN ('MONTH', 'YEAR') THEN f.departure_span_end
                        ELSE COALESCE(f.actual_arrival_local, f.scheduled_arrival_local)::date END AS end_date,
                   COALESCE(o.current_iata_code, 'N/A') || ' → ' || COALESCE(d.current_iata_code, 'N/A') AS title,
                   f.flight_number AS subtitle, NULL::uuid AS geo_entity_id, NULL::uuid AS target_id,
                   f.time_precision AS date_precision
              FROM activity a
              JOIN flight_activity f ON f.activity_id = a.id AND f.user_id = a.user_id
              JOIN airport_detail o ON o.geo_entity_id = f.origin_airport_id
              JOIN airport_detail d ON d.geo_entity_id = CASE WHEN f.flight_status = 'DIVERTED' THEN COALESCE(f.actual_destination_airport_id, f.destination_airport_id) ELSE f.destination_airport_id END
             WHERE a.user_id = ? AND a.deleted_at IS NULL AND a.status NOT IN ('SOFT_DELETED', 'CANCELLED', 'PLANNED')
            UNION ALL
            SELECT a.id, 'TRIP', COALESCE(t.starts_on, (t.started_at AT TIME ZONE 'UTC')::date),
                   COALESCE(t.ends_on, (t.ended_at AT TIME ZONE 'UTC')::date), t.title, t.travel_mode, NULL::uuid, t.id, NULL::varchar
              FROM activity a
              JOIN road_trip_entry t ON t.activity_id = a.id AND t.user_id = a.user_id
             WHERE a.user_id = ? AND a.deleted_at IS NULL AND a.status NOT IN ('SOFT_DELETED', 'CANCELLED', 'PLANNED')
            UNION ALL
            SELECT a.id, 'VISIT', v.starts_on, v.ends_on, g.canonical_name, v.date_precision, v.geo_entity_id, NULL::uuid, v.date_precision
              FROM activity a
              JOIN visit_episode v ON v.activity_id = a.id AND v.user_id = a.user_id AND v.source <> 'DERIVED_PROPAGATION'
              JOIN geo_entity g ON g.id = v.geo_entity_id
             WHERE a.user_id = ? AND a.deleted_at IS NULL AND a.status NOT IN ('SOFT_DELETED', 'CANCELLED', 'PLANNED')
        )"""
    }
}
