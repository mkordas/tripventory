package io.tripventory.achievements.infrastructure

import io.tripventory.achievements.application.CompletedFlightFact
import io.tripventory.achievements.application.FlightAchievementFacts
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class JdbcFlightAchievementFacts(private val jdbc: JdbcTemplate) : FlightAchievementFacts {
    override fun completedFlights(userId: UUID): List<CompletedFlightFact> = jdbc.query(
        """
            SELECT f.origin_airport_id,
                   CASE WHEN f.flight_status = 'DIVERTED'
                        THEN COALESCE(f.actual_destination_airport_id, f.destination_airport_id)
                        ELSE f.destination_airport_id END AS destination_airport_id,
                   f.aircraft_type_code
              FROM activity a
              JOIN flight_activity f ON f.activity_id = a.id
             WHERE a.user_id = ?
               AND a.deleted_at IS NULL
               AND a.status <> 'SOFT_DELETED'
               AND f.flight_status IN ('COMPLETED', 'DIVERTED')
        """.trimIndent(),
        { rs, _ ->
            CompletedFlightFact(
                originAirportId = rs.getObject("origin_airport_id", UUID::class.java),
                destinationAirportId = rs.getObject("destination_airport_id", UUID::class.java),
                aircraftTypeCode = rs.getString("aircraft_type_code"),
            )
        },
        userId,
    )
}
