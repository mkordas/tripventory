package io.tripventory.aviation.api

import io.tripventory.aviation.application.LiveFlightJourneyService
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.FlightJourneyDto
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/api/v1/flights")
class LiveFlightJourneyController(
    private val journeys: LiveFlightJourneyService,
    private val currentUser: CurrentUserProvider
) {
    @PostMapping("/{flightId}/journey/identify")
    fun identify(@PathVariable flightId: UUID): FlightJourneyDto =
        journeys.getJourney(currentUser.requireUserId(), flightId, identify = true)

    @PostMapping("/{flightId}/journey/archive")
    fun archive(@PathVariable flightId: UUID): FlightJourneyDto =
        journeys.getJourney(currentUser.requireUserId(), flightId, download = true)

    @GetMapping("/{flightId}/journey")
    fun journey(@PathVariable flightId: UUID): FlightJourneyDto =
        journeys.getJourney(currentUser.requireUserId(), flightId)
}
