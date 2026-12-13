package io.tripventory.timeline.application

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

/** Exact-day memories. SQL pages stable activity identities and joins only matching place/airport keys. */
@Service
class OnThisDayService(private val jdbc: JdbcTemplate) {
    @Transactional(readOnly = true)
    fun page(userId: UUID, today: LocalDate, limit: Int, cursor: String?): OnThisDayPage {
        require(limit in 1..LogbookService.MAX_LIMIT) { "limit must be between 1 and ${LogbookService.MAX_LIMIT}" }
        require(today.year in 1900..2200) { "Year must be between 1900 and 2200" }
        val after = cursor?.let(OnThisDayCursor::decode)
        require(after == null || after.year in 1 until today.year) { "Invalid on-this-day cursor year" }
        val wanted = if (after == null) maxOf(limit, HIGHLIGHTS) else limit
        val args = mutableListOf<Any>(userId, userId, userId, today.monthValue, today.dayOfMonth, today.year)
        val boundary = if (after == null) "" else {
            args += after.year
            args += after.year
            args += after.id
            "WHERE (EXTRACT(YEAR FROM day) < ? OR (EXTRACT(YEAR FROM day) = ? AND id < ?))"
        }
        args += wanted + 1
        val entries = linkedMapOf<UUID, OnThisDayEntry>()
        val echoes = mutableMapOf<UUID, MutableList<OnThisDayEcho>>()
        jdbc.query(
            "$ITEMS_CTE $boundary ORDER BY day DESC, id DESC LIMIT ?) $ECHO_SQL",
            { rs, _ ->
                val id = rs.getObject("id", UUID::class.java)
                val day = rs.getObject("day", LocalDate::class.java)
                val kind = LogbookKind.valueOf(rs.getString("kind"))
                entries.getOrPut(id) {
                    OnThisDayEntry(id, kind, day, today.year - day.year, rs.getString("title"),
                        rs.getString("subtitle")?.takeIf { kind == LogbookKind.FLIGHT },
                        rs.getObject("geo_entity_id", UUID::class.java), emptyList(),
                        rs.getObject("target_id", UUID::class.java), rs.getInt("echo_count"))
                }
                rs.getObject("echo_id", UUID::class.java)?.let { echoId ->
                    val echoDay = rs.getObject("echo_day", LocalDate::class.java)
                    echoes.getOrPut(id) { mutableListOf() }.add(
                        OnThisDayEcho(echoId, kind, echoDay, today.year - echoDay.year, rs.getString("echo_title"), rs.getString("shared_airports"))
                    )
                }
            }, *args.toTypedArray()
        )
        val ordered = entries.values.map { it.copy(echoes = echoes[it.activityId].orEmpty()) }
        val page = ordered.take(limit)
        val next = if (ordered.size > limit) page.last().let { OnThisDayCursor(it.occurredOn.year, it.activityId).encode() } else null
        return OnThisDayPage(today, if (after == null) ordered.take(HIGHLIGHTS) else emptyList(), page, next)
    }

    companion object {
        const val HIGHLIGHTS = 3
        const val MAX_ECHOES = 12

        // Visits with identical exact place/date collapse; independent recorded flights and trips retain their IDs.
        private const val ITEMS_CTE = """WITH items AS (
            SELECT a.id, 'FLIGHT' AS kind,
                   CASE WHEN f.time_precision = 'DATE_ONLY' THEN f.scheduled_departure_date
                        ELSE COALESCE(f.actual_departure_local, f.scheduled_departure_local)::date END AS day,
                   COALESCE(o.current_iata_code, 'N/A') || ' → ' || COALESCE(d.current_iata_code, 'N/A') AS title,
                   f.flight_number AS subtitle, NULL::uuid AS geo_entity_id,
                   f.origin_airport_id AS airport_a, d.geo_entity_id AS airport_b, a.id AS target_id
              FROM activity a
              JOIN flight_activity f ON f.activity_id = a.id AND f.user_id = a.user_id
              JOIN airport_detail o ON o.geo_entity_id = f.origin_airport_id
              JOIN airport_detail d ON d.geo_entity_id = CASE WHEN f.flight_status = 'DIVERTED' THEN COALESCE(f.actual_destination_airport_id, f.destination_airport_id) ELSE f.destination_airport_id END
             WHERE a.user_id = ? AND a.deleted_at IS NULL AND a.status NOT IN ('SOFT_DELETED', 'CANCELLED', 'PLANNED')
            UNION ALL
            SELECT a.id, 'TRIP', t.starts_on, t.title, t.travel_mode, NULL::uuid, NULL::uuid, NULL::uuid, t.id
              FROM activity a
              JOIN road_trip_entry t ON t.activity_id = a.id AND t.user_id = a.user_id
             WHERE a.user_id = ? AND a.deleted_at IS NULL AND a.status NOT IN ('SOFT_DELETED', 'CANCELLED', 'PLANNED')
               AND t.starts_on IS NOT NULL
            UNION ALL
            SELECT a.id, 'VISIT', v.starts_on, g.canonical_name, v.date_precision, v.geo_entity_id, NULL::uuid, NULL::uuid, v.geo_entity_id
              FROM activity a
              JOIN visit_episode v ON v.activity_id = a.id AND v.user_id = a.user_id AND v.source <> 'DERIVED_PROPAGATION'
              JOIN geo_entity g ON g.id = v.geo_entity_id
             WHERE a.user_id = ? AND a.deleted_at IS NULL AND a.status NOT IN ('SOFT_DELETED', 'CANCELLED', 'PLANNED')
               AND v.date_precision = 'EXACT_DAY' AND v.starts_on IS NOT NULL
        )
        , matched AS (
            SELECT DISTINCT ON (kind, day, COALESCE(geo_entity_id, id)) *
              FROM items
             WHERE day IS NOT NULL AND EXTRACT(MONTH FROM day) = ? AND EXTRACT(DAY FROM day) = ? AND EXTRACT(YEAR FROM day) < ?
             ORDER BY kind, day, COALESCE(geo_entity_id, id), id
        ), selected AS (
            SELECT * FROM matched"""

        private const val ECHO_SQL = """
        , match_keys AS (
            SELECT id, day, title, kind, geo_entity_id AS match_id, NULL::text AS airport_code FROM matched WHERE kind = 'VISIT'
            UNION ALL
            SELECT m.id, m.day, m.title, m.kind, m.airport_a, a.current_iata_code::text
              FROM matched m JOIN airport_detail a ON a.geo_entity_id = m.airport_a
            UNION ALL
            SELECT m.id, m.day, m.title, m.kind, m.airport_b, a.current_iata_code::text
              FROM matched m JOIN airport_detail a ON a.geo_entity_id = m.airport_b
        ), echo_pairs AS (
            SELECT s.id, older.id AS echo_id, older.day AS echo_day, older.title AS echo_title,
                   string_agg(DISTINCT older.airport_code, ', ' ORDER BY older.airport_code) AS shared_airports
              FROM selected s
              JOIN match_keys newer ON newer.id = s.id
              JOIN match_keys older ON older.kind = newer.kind AND older.match_id = newer.match_id AND older.day < newer.day
             GROUP BY s.id, older.id, older.day, older.title
        ), ranked_echoes AS (
            SELECT *, count(*) OVER (PARTITION BY id)::int AS echo_count,
                   row_number() OVER (PARTITION BY id ORDER BY echo_day DESC, echo_id DESC) AS echo_rank
              FROM echo_pairs
        )
        SELECT s.*, e.echo_id, e.echo_day, e.echo_title, e.shared_airports, COALESCE(e.echo_count, 0) AS echo_count
          FROM selected s LEFT JOIN ranked_echoes e ON e.id = s.id AND e.echo_rank <= $MAX_ECHOES
         ORDER BY s.day DESC, s.id DESC, e.echo_day DESC, e.echo_id DESC"""
    }
}
