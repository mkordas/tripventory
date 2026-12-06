package io.tripventory.aviation.api

import io.tripventory.aviation.application.FlightCorrectionCommand
import io.tripventory.aviation.application.FlightCorrectionService
import io.tripventory.aviation.application.FlightMomentInput
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.identity.CurrentUserProvider
import jakarta.validation.Valid
import jakarta.validation.constraints.Min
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
    private val history: io.tripventory.aviation.application.FlightHistoryService,
    private val objectMapper: ObjectMapper
) {
    @GetMapping("/{flightId}/history")
    fun history(@PathVariable flightId: UUID): List<FlightCorrectionHistoryEntry> =
        history.history(currentUser.requireUserId(), flightId).map {
            FlightCorrectionHistoryEntry(
                id = it.id.toString(), source = it.source,
                changedFields = objectMapper.readTree(it.changedFieldsJson),
                previousValues = objectMapper.readTree(it.previousValuesJson),
                newValues = objectMapper.readTree(it.newValuesJson),
                createdAt = it.createdAt.toString()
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
