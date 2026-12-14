package io.tripventory.aviation.api

import io.tripventory.aviation.application.AirportConnectionsService
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.AirportConnectionFlightsPageDto
import io.tripventory.shared.api.AirportConnectionsDto
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** TV-358: the signed-in user's own frequent direct connections at one airport; never another user's flights. */
@RestController
@RequestMapping("/api/v1/airports/{airportId}/connections")
class AirportConnectionsController(
    private val service: AirportConnectionsService,
    private val currentUser: CurrentUserProvider
) {
    @GetMapping
    fun connections(@PathVariable airportId: UUID): AirportConnectionsDto =
        service.connections(currentUser.requireUserId(), airportId)

    @GetMapping("/{otherAirportId}/flights")
    fun flights(
        @PathVariable airportId: UUID,
        @PathVariable otherAirportId: UUID,
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "20") size: Int
    ): AirportConnectionFlightsPageDto = service.flights(currentUser.requireUserId(), airportId, otherAirportId, page, size)
}
