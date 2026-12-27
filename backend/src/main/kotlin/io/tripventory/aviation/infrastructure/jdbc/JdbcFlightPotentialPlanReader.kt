package io.tripventory.aviation.infrastructure.jdbc

import io.tripventory.aviation.application.FlightPotentialPlanReader
import io.tripventory.aviation.application.PotentialPlan
import io.tripventory.aviation.domain.FlightStatus
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class JdbcFlightPotentialPlanReader(private val jdbc: NamedParameterJdbcTemplate) : FlightPotentialPlanReader {
    override fun loadPlans(userId: UUID, ids: Set<UUID>): List<PotentialPlan> = jdbc.query(
        """SELECT a.id, a.row_version, f.flight_status, f.aircraft_type_code
             FROM activity a JOIN flight_activity f ON f.activity_id = a.id AND f.user_id = a.user_id
            WHERE a.user_id = :owner AND a.id IN (:ids) AND a.deleted_at IS NULL""",
        mapOf("owner" to userId, "ids" to ids),
    ) { rs, _ ->
        PotentialPlan(
            rs.getObject("id", UUID::class.java), FlightStatus.valueOf(rs.getString("flight_status")),
            rs.getLong("row_version"), rs.getString("aircraft_type_code"),
        )
    }
}
