package io.tripventory.aviation.infrastructure.jdbc

import io.tripventory.aviation.application.FlightHistoryReader
import io.tripventory.aviation.application.FlightHistoryRecord
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class JdbcFlightHistoryReader(private val jdbc: JdbcTemplate) : FlightHistoryReader {
    override fun isOwnedAndNotDeleted(userId: UUID, flightId: UUID): Boolean =
        (jdbc.queryForObject(
            "SELECT count(*) FROM flight_activity f JOIN activity a ON a.id = f.activity_id WHERE f.activity_id = ? AND f.user_id = ? AND a.deleted_at IS NULL",
            Int::class.java, flightId, userId
        ) ?: 0) > 0

    override fun history(userId: UUID, flightId: UUID): List<FlightHistoryRecord> = jdbc.query(
        """SELECT id, change_source, changed_fields::text, previous_values::text, new_values::text, created_at
             FROM flight_change_audit
            WHERE activity_id = ? AND user_id = ?
            ORDER BY created_at DESC, id DESC""".trimIndent(),
        { rs, _ ->
            FlightHistoryRecord(
                rs.getObject("id", UUID::class.java), rs.getString("change_source"), rs.getString("changed_fields"),
                rs.getString("previous_values"), rs.getString("new_values"), rs.getTimestamp("created_at").toInstant()
            )
        },
        flightId, userId
    )
}
