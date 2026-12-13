package io.tripventory.timeline.application

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

/**
 * "On This Day": prior-year events that fall on the device's local month/day, from exact-day sources only
 * (flight local departure day, EXACT_DAY visits, trips with a start date). MONTH/YEAR visits and undated trips never match.
 * One user-scoped query reads the matching month/day rows; echoes and paging are derived from that small set (no pairwise scan).
 */
@Service
class OnThisDayService(private val jdbc: JdbcTemplate) {
    @Transactional(readOnly = true)
    fun page(userId: UUID, today: LocalDate, limit: Int, cursor: String?): OnThisDayPage {
        require(limit in 1..LogbookService.MAX_LIMIT) { "limit must be between 1 and ${LogbookService.MAX_LIMIT}" }
        val after = cursor?.let(OnThisDayCursor::decode)
        val items = distinct(load(userId, today))
        val ordered = items.sortedWith(compareByDescending<Row> { it.on.year }.thenByDescending { it.id })
        val rest = if (after == null) ordered else ordered.filter { it.on.year < after.year || (it.on.year == after.year && it.id < after.id) }
        val pageRows = rest.take(limit).map { toEntry(it, today, echoesOf(it, items, today)) }
        val next = if (rest.size > limit) pageRows.last().let { OnThisDayCursor(it.occurredOn.year, it.activityId).encode() } else null
        val highlights = if (after == null) pageRows.take(HIGHLIGHTS) + ordered.drop(pageRows.size).take(HIGHLIGHTS - pageRows.size).map { toEntry(it, today, echoesOf(it, items, today)) } else emptyList()
        return OnThisDayPage(today, highlights, pageRows, next)
    }

    private class Row(
        val id: UUID, val kind: LogbookKind, val on: LocalDate, val title: String, val subtitle: String?,
        val geoEntityId: UUID?, val airports: List<UUID>
    )

    /** Same place/route on the same day recorded twice is one event; the lowest id wins so the choice is stable. */
    private fun distinct(rows: List<Row>): List<Row> = rows.sortedBy { it.id }
        .distinctBy { if (it.kind == LogbookKind.TRIP) it.id else Triple(it.kind, it.on, it.geoEntityId ?: it.airports) }

    private fun echoesOf(row: Row, all: List<Row>, today: LocalDate): List<OnThisDayEcho> = all.asSequence()
        .filter { it.id != row.id && it.kind == row.kind && it.on.year < row.on.year }
        .filter { (row.kind == LogbookKind.VISIT && it.geoEntityId == row.geoEntityId) || (row.kind == LogbookKind.FLIGHT && it.airports.any(row.airports::contains)) }
        .sortedWith(compareByDescending<Row> { it.on.year }.thenByDescending { it.id })
        .map { OnThisDayEcho(it.id, it.kind, it.on, today.year - it.on.year, it.title) }
        .toList()

    private fun toEntry(row: Row, today: LocalDate, echoes: List<OnThisDayEcho>) =
        OnThisDayEntry(row.id, row.kind, row.on, today.year - row.on.year, row.title, row.subtitle, row.geoEntityId, echoes)

    private fun load(userId: UUID, today: LocalDate): List<Row> = jdbc.query(
        """WITH items AS (
            SELECT a.id, 'FLIGHT' AS kind,
                   CASE WHEN f.time_precision = 'DATE_ONLY' THEN f.scheduled_departure_date
                        ELSE COALESCE(f.actual_departure_local, f.scheduled_departure_local)::date END AS day,
                   COALESCE(o.current_iata_code, 'N/A') || ' → ' || COALESCE(d.current_iata_code, 'N/A') AS title,
                   f.flight_number AS subtitle, NULL::uuid AS geo_entity_id,
                   f.origin_airport_id AS airport_a, f.destination_airport_id AS airport_b
              FROM activity a
              JOIN flight_activity f ON f.activity_id = a.id AND f.user_id = a.user_id
              JOIN airport_detail o ON o.geo_entity_id = f.origin_airport_id
              JOIN airport_detail d ON d.geo_entity_id = f.destination_airport_id
             WHERE a.user_id = ? AND a.deleted_at IS NULL AND a.status NOT IN ('SOFT_DELETED', 'CANCELLED', 'PLANNED')
            UNION ALL
            SELECT a.id, 'TRIP', t.starts_on, t.title, t.travel_mode, NULL::uuid, NULL::uuid, NULL::uuid
              FROM activity a
              JOIN road_trip_entry t ON t.activity_id = a.id AND t.user_id = a.user_id
             WHERE a.user_id = ? AND a.deleted_at IS NULL AND a.status NOT IN ('SOFT_DELETED', 'CANCELLED', 'PLANNED')
               AND t.starts_on IS NOT NULL
            UNION ALL
            SELECT a.id, 'VISIT', v.starts_on, g.canonical_name, v.date_precision, v.geo_entity_id, NULL::uuid, NULL::uuid
              FROM activity a
              JOIN visit_episode v ON v.activity_id = a.id AND v.user_id = a.user_id AND v.source <> 'DERIVED_PROPAGATION'
              JOIN geo_entity g ON g.id = v.geo_entity_id
             WHERE a.user_id = ? AND a.deleted_at IS NULL AND a.status NOT IN ('SOFT_DELETED', 'CANCELLED', 'PLANNED')
               AND v.date_precision = 'EXACT_DAY' AND v.starts_on IS NOT NULL
        )
        SELECT * FROM items
         WHERE day IS NOT NULL AND EXTRACT(MONTH FROM day) = ? AND EXTRACT(DAY FROM day) = ? AND EXTRACT(YEAR FROM day) < ?""".trimIndent(),
        { rs, _ ->
            val kind = LogbookKind.valueOf(rs.getString("kind"))
            Row(
                rs.getObject("id", UUID::class.java), kind, rs.getDate("day").toLocalDate(), rs.getString("title") ?: "",
                rs.getString("subtitle")?.takeIf { kind == LogbookKind.FLIGHT }, rs.getObject("geo_entity_id", UUID::class.java),
                listOfNotNull(rs.getObject("airport_a", UUID::class.java), rs.getObject("airport_b", UUID::class.java)).toList()
            )
        },
        userId, userId, userId, today.monthValue, today.dayOfMonth, today.year
    )

    companion object { const val HIGHLIGHTS = 3 }
}
