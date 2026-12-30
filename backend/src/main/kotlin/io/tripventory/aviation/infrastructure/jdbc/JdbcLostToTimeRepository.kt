package io.tripventory.aviation.infrastructure.jdbc

import io.tripventory.aviation.application.LostToTimeRepository
import io.tripventory.shared.api.LostToTimeContactDto
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

/**
 * TV-347. One bounded read over the user's own COMPLETED/DIVERTED flights (a DIVERTED flight lands at its recorded actual
 * airport; without one there is no landing contact). Endpoints join by stored airport id to a CLOSED airport that carries a
 * vault source and closure date. A contact counts only when its own recorded local day is known and strictly before `closed_on`;
 * a missing day, the closure day itself or any later day never counts. Each (flight, side) appears once.
 */
@Repository
class JdbcLostToTimeRepository(private val jdbc: JdbcTemplate) : LostToTimeRepository {

    override fun contacts(userId: UUID, limit: Int): Pair<List<LostToTimeContactDto>, Int> {
        var total = 0
        val items = jdbc.query(
            """
            WITH ends AS (
                SELECT a.id AS flight_id, f.flight_number, 'DEPARTURE' AS contact, f.origin_airport_id AS airport_id,
                       COALESCE(f.actual_departure_local::date, f.scheduled_departure_local::date, f.scheduled_departure_date) AS on_date
                  FROM activity a JOIN flight_activity f ON f.activity_id = a.id
                 WHERE a.user_id = ? AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'
                   AND f.flight_status IN ('COMPLETED', 'DIVERTED')
                UNION ALL
                SELECT a.id, f.flight_number, 'ARRIVAL',
                       CASE WHEN f.flight_status = 'DIVERTED' THEN f.actual_destination_airport_id ELSE f.destination_airport_id END,
                       CASE WHEN f.flight_status = 'DIVERTED' THEN f.actual_arrival_local::date
                            ELSE COALESCE(f.actual_arrival_local::date, f.scheduled_arrival_local::date, f.scheduled_arrival_date)
                       END
                  FROM activity a JOIN flight_activity f ON f.activity_id = a.id
                 WHERE a.user_id = ? AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'
                   AND f.flight_status IN ('COMPLETED', 'DIVERTED')
            ),
            hits AS (
                SELECT e.flight_id, e.flight_number, e.contact, e.airport_id, e.on_date,
                       g.canonical_name, d.operational_to AS closed_on, d.vaulted_source
                  FROM ends e
                  JOIN airport_detail d ON d.geo_entity_id = e.airport_id
                  JOIN geo_entity g ON g.id = e.airport_id AND g.lifecycle_status = 'CLOSED'
                 WHERE e.on_date IS NOT NULL AND d.vaulted_source IS NOT NULL
                   AND d.operational_to IS NOT NULL AND e.on_date < d.operational_to
            )
            SELECT h.*, airport_iata_on(h.airport_id, h.on_date) AS iata, COUNT(*) OVER ()::int AS total
              FROM hits h
             ORDER BY h.on_date DESC, h.flight_id, h.contact
             LIMIT ?
            """.trimIndent(),
            { rs, _ ->
                total = rs.getInt("total")
                LostToTimeContactDto(
                    flightId = rs.getObject("flight_id", UUID::class.java).toString(),
                    flightNumber = rs.getString("flight_number").orEmpty(),
                    airportId = rs.getObject("airport_id", UUID::class.java).toString(),
                    airportName = rs.getString("canonical_name"),
                    iataCode = rs.getString("iata")?.trim()?.ifEmpty { null },
                    contact = rs.getString("contact"),
                    localDate = rs.getDate("on_date").toString(),
                    closedOn = rs.getDate("closed_on").toString(),
                    closureSource = rs.getString("vaulted_source")
                )
            },
            userId, userId, limit
        )
        return items to total
    }
}
