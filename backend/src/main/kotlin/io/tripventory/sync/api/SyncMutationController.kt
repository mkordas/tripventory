package io.tripventory.sync.api

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.sync.application.SyncCountryPreferencesPayload
import io.tripventory.sync.application.SyncMutationCommand
import io.tripventory.sync.application.SyncMutationService
import io.tripventory.sync.application.SyncVisitPayload
import io.tripventory.sync.application.SyncRoadTripTrackPayload
import jakarta.validation.Valid
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/api/v1/sync/mutations")
class SyncMutationController(private val sync: SyncMutationService, private val currentUser: CurrentUserProvider) {
    @PostMapping
    fun apply(@Valid @RequestBody request: SyncMutationRequest) = sync.apply(
        currentUser.requireUserId(), SyncMutationCommand(
            request.clientMutationId,
            request.mutationType,
            request.flightId,
            request.providerCode,
            request.candidateId,
            request.flightCorrection,
            request.manualFlight,
            request.visit,
            request.roadTripTrackAppend,
            request.countryPreferences
        )
    )
}

data class SyncMutationRequest(
    val clientMutationId: UUID,
    val mutationType: String,
    val flightId: UUID? = null,
    val providerCode: String? = null,
    val candidateId: String? = null,
    val flightCorrection: io.tripventory.aviation.api.FlightCorrectionRequest? = null,
    @field:Valid val manualFlight: io.tripventory.aviation.api.ManualFlightBody? = null,
    val visit: SyncVisitPayload? = null,
    val roadTripTrackAppend: SyncRoadTripTrackPayload? = null,
    val countryPreferences: SyncCountryPreferencesPayload? = null
)
