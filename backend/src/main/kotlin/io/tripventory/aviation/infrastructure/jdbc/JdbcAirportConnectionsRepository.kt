package io.tripventory.aviation.infrastructure.jdbc

import io.tripventory.aviation.application.AirportConnectionRow
import io.tripventory.aviation.application.AirportConnectionSummary
import io.tripventory.aviation.application.AirportConnectionsRepository
import io.tripventory.shared.api.AirportConnectionFlightDto
import io.tripventory.shared.api.AirportConnectionFlightsPageDto
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

/**
 * TV-358. Eligible legs are the user's own COMPLETED flights and DIVERTED flights at the airport they actually landed at;
 * deleted rows, planned, cancelled and unconfirmed flights never count. Re-imports of the same leg (same endpoints and
 * departure) collapse to one. A diverted flight without a recorded landing has no known endpoint and is only counted as unknown.
 */
@Repository
class JdbcAirportConnectionsRepository(private val jdbc: JdbcTemplate) : AirportConnectionsRepository {

    override fun summarize(userId: UUID, airportId: UUID, limit: Int): AirportConnectionSummary {
        // One grouped read: the ranked neighbours, the distinct total and the unknown count come from the same CTE.
        val sql = """
            WITH $LEGS,
            ends AS (
                SELECT CASE WHEN origin_id = ?::uuid THEN dest_id ELSE origin_id END AS other_id,
                       (origin_id = ?::uuid) AS outbound, dep_date
                  FROM legs
            ),
            grouped AS (
                SELECT other_id,
                       COUNT(*) FILTER (WHERE outbound)::int AS outbound_count,
                       COUNT(*) FILTER (WHERE NOT outbound)::int AS inbound_count,
                       MAX(dep_date) AS last_date
                  FROM ends WHERE other_id IS NOT NULL AND other_id <> ?::uuid GROUP BY other_id
            )
            SELECT g.other_id, airport_iata_on(g.other_id, g.last_date) AS iata, g.outbound_count, g.inbound_count,
                   COUNT(*) OVER ()::int AS distinct_count,
                   (SELECT COUNT(*) FROM ends WHERE other_id IS NULL)::int AS unknown_count
              FROM grouped g
             ORDER BY (g.outbound_count + g.inbound_count) DESC, g.other_id ASC
             LIMIT ?
        """.trimIndent()
        var distinct = 0
        var unknown = 0
        val rows = jdbc.query(sql, { rs, _ ->
            distinct = rs.getInt("distinct_count")
            unknown = rs.getInt("unknown_count")
            AirportConnectionRow(
                rs.getObject("other_id", UUID::class.java), rs.getString("iata")?.trim(),
                rs.getInt("outbound_count"), rs.getInt("inbound_count")
            )
        }, userId, airportId, airportId, airportId, airportId, airportId, limit)
        if (rows.isEmpty()) unknown = countUnknown(userId, airportId)
        return AirportConnectionSummary(rows, distinct, unknown)
    }

    private fun countUnknown(userId: UUID, airportId: UUID): Int = jdbc.queryForObject(
        "WITH $LEGS SELECT COUNT(*)::int FROM legs WHERE dest_id IS NULL OR origin_id IS NULL",
        Int::class.java, userId, airportId, airportId
    ) ?: 0

    override fun flights(userId: UUID, airportId: UUID, otherAirportId: UUID, page: Int, size: Int): AirportConnectionFlightsPageDto {
        val total = jdbc.queryForObject(
            "WITH $LEGS SELECT COUNT(*) FROM legs WHERE (origin_id = ?::uuid AND dest_id = ?::uuid) OR (origin_id = ?::uuid AND dest_id = ?::uuid)",
            Long::class.java, userId, airportId, airportId, airportId, otherAirportId, otherAirportId, airportId
        ) ?: 0L
        val items = jdbc.query(
            """
            WITH $LEGS
            SELECT l.id, l.flight_number, l.flight_status, l.dep_date,
                   (l.origin_id = ?::uuid) AS outbound,
                   airport_iata_on(l.origin_id, l.dep_date) AS origin_iata, airport_iata_on(l.dest_id, l.dep_date) AS dest_iata
              FROM legs l
             WHERE (l.origin_id = ?::uuid AND l.dest_id = ?::uuid) OR (l.origin_id = ?::uuid AND l.dest_id = ?::uuid)
             ORDER BY l.dep_instant DESC NULLS LAST, l.dep_date DESC, l.id DESC
             LIMIT ? OFFSET ?
            """.trimIndent(),
            { rs, _ ->
                AirportConnectionFlightDto(
                    flightId = rs.getObject("id", UUID::class.java).toString(),
                    flightNumber = rs.getString("flight_number").orEmpty(),
                    direction = if (rs.getBoolean("outbound")) "OUTBOUND" else "INBOUND",
                    status = rs.getString("flight_status"),
                    originIata = rs.getString("origin_iata")?.trim().orEmpty(),
                    destinationIata = rs.getString("dest_iata")?.trim().orEmpty(),
                    effectiveDepartureDateLocal = rs.getDate("dep_date").toString()
                )
            },
            userId, airportId, airportId, airportId, airportId, otherAirportId, otherAirportId, airportId, size, page.toLong() * size
        )
        return AirportConnectionFlightsPageDto(items, page, size, total, (page.toLong() + 1L) * size < total)
    }

    private companion object {
        // Params: user id, airport id (twice). `legs` holds one row per distinct eligible leg touching the airport.
        const val LEGS = """legs AS (
            SELECT DISTINCT ON (f.origin_airport_id, dest_id,
                   CASE WHEN f.time_precision IN ('MONTH', 'YEAR') THEN a.id::text
                        ELSE COALESCE(f.actual_departure_at, f.scheduled_departure_at, f.scheduled_departure_date::timestamp::timestamptz)::text END)
                   a.id, f.flight_number, f.flight_status, f.origin_airport_id AS origin_id, dest_id,
                   COALESCE(f.actual_departure_at, f.scheduled_departure_at) AS dep_instant,
                   COALESCE(f.actual_departure_local::date, f.scheduled_departure_local::date, f.scheduled_departure_date, f.departure_span_start) AS dep_date
              FROM activity a
              JOIN flight_activity f ON f.activity_id = a.id
              CROSS JOIN LATERAL (SELECT CASE WHEN f.flight_status = 'DIVERTED' THEN f.actual_destination_airport_id ELSE f.destination_airport_id END AS dest_id) d
             WHERE a.user_id = ? AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'
               AND f.flight_status IN ('COMPLETED', 'DIVERTED')
               AND (f.origin_airport_id = ?::uuid OR dest_id = ?::uuid)
             ORDER BY f.origin_airport_id, dest_id,
                      CASE WHEN f.time_precision IN ('MONTH', 'YEAR') THEN a.id::text
                           ELSE COALESCE(f.actual_departure_at, f.scheduled_departure_at, f.scheduled_departure_date::timestamp::timestamptz)::text END,
                      a.created_at, a.id
        )"""
    }
}
