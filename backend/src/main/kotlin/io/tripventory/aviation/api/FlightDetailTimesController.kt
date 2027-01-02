package io.tripventory.aviation.api

import io.tripventory.aviation.application.FlightDetailTimes
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.FlightDetailTimesDto
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.bind.annotation.RequestParam
import java.util.UUID

@RestController
class FlightDetailTimesController(
    private val times: FlightDetailTimes,
    private val currentUser: CurrentUserProvider,
    private val pulse: io.tripventory.aviation.pulse.PulseWorker,
) {
    @PostMapping("/api/v1/flights/{flightId}/detail-times")
    fun refresh(@PathVariable flightId: UUID, @RequestParam(defaultValue = "false") delays: Boolean = false): FlightDetailTimesDto =
        if (delays) times.refresh(currentUser.requireUserId(), flightId, true)
        else pulse.manual(currentUser.requireUserId(), flightId)
}
