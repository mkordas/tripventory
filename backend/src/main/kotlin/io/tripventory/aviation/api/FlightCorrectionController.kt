package io.tripventory.aviation.api

import io.tripventory.aviation.application.FlightCorrectionCommand
import io.tripventory.aviation.application.FlightCorrectionService
import io.tripventory.aviation.application.FlightMomentInput
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.identity.CurrentUserProvider
import jakarta.validation.Valid
import jakarta.validation.constraints.Min
import org.springframework.jdbc.core.JdbcTemplate
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/api/v1/flights")
class FlightCorrectionController(
    private val corrections: FlightCorrectionService,
    private val currentUser: CurrentUserProvider,
    private val jdbc: JdbcTemplate,
    private val objectMapper: ObjectMapper
) {
    @GetMapping("/{flightId}/history")
    fun history(@PathVariable flightId: UUID): List<FlightCorrectionHistoryEntry> {
        val userId = currentUser.requireUserId()
        val ownedFlight = jdbc.queryForObject(
            "SELECT count(*) FROM flight_activity f JOIN activity a ON a.id = f.activity_id WHERE f.activity_id = ? AND f.user_id = ? AND a.deleted_at IS NULL",
            Int::class.java,
            flightId,
            userId
        ) ?: 0
        if (ownedFlight == 0) throw io.tripventory.common.NotFoundException("Flight was not found")
        return jdbc.query(
            """SELECT id, change_source, changed_fields::text, previous_values::text, new_values::text, created_at
                 FROM flight_change_audit
                WHERE activity_id = ? AND user_id = ?
                ORDER BY created_at DESC, id DESC""".trimIndent(),
            { rs, _ ->
                FlightCorrectionHistoryEntry(
                    id = rs.getObject("id", UUID::class.java).toString(),
                    source = rs.getString("change_source"),
                    changedFields = objectMapper.readTree(rs.getString("changed_fields")),
                    previousValues = objectMapper.readTree(rs.getString("previous_values")),
                    newValues = objectMapper.readTree(rs.getString("new_values")),
                    createdAt = rs.getTimestamp("created_at").toInstant().toString()
                )
            },
            flightId,
            userId
        )
    }

    @PatchMapping("/{flightId}")
    fun correct(@PathVariable flightId: UUID, @Valid @RequestBody request: FlightCorrectionRequest) =
        corrections.correct(currentUser.requireUserId(), flightId, FlightCorrectionCommand(
            request.expectedVersion, request.status, request.actualDeparture, request.actualArrival,
            request.actualAircraftRegistration, request.actualDestinationIata
        ))
}

data class FlightCorrectionHistoryEntry(
    val id: String,
    val source: String,
    val changedFields: JsonNode,
    val previousValues: JsonNode,
    val newValues: JsonNode,
    val createdAt: String
)

data class FlightCorrectionRequest(
    @field:Min(0) val expectedVersion: Long,
    val status: FlightStatus? = null,
    val actualDeparture: FlightMomentInput? = null,
    val actualArrival: FlightMomentInput? = null,
    val actualAircraftRegistration: String? = null,
    val actualDestinationIata: String? = null
)
