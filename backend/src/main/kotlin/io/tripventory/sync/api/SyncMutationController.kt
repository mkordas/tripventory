package io.tripventory.sync.api

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.identity.demo.isDemoAuthentication
import org.springframework.http.HttpStatus
import org.springframework.web.server.ResponseStatusException
import io.tripventory.sync.application.SyncCountryPreferencesPayload
import io.tripventory.sync.application.SyncMutationCommand
import io.tripventory.sync.application.SyncMutationService
import io.tripventory.sync.application.SyncVisitPayload
import io.tripventory.sync.application.SyncRoadTripTrackPayload
import jakarta.validation.Valid
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/api/v1/sync/mutations")
class SyncMutationController(private val sync: SyncMutationService, private val currentUser: CurrentUserProvider) {
    @PostMapping
    fun apply(@Valid @RequestBody request: SyncMutationRequest): ResponseEntity<tools.jackson.databind.JsonNode> {
        if (isDemoAuthentication()) {
            val allowed = request.mutationType in setOf(
                "FLIGHT_MANUAL_CREATE", "FLIGHT_MANUAL_CORRECTION", "VISIT_CREATE", "VISIT_UPDATE",
                "COUNTRY_MEMORY", "COUNTRY_MANUAL_MARKING", "COUNTRY_PREFERENCES_UPDATE",
                "TRIP_HISTORICAL_UPSERT", "ACTIVITY_SOFT_DELETE", "ACTIVITY_RESTORE",
                "COLLECTION_MEMBER_TOGGLE", "WANT_MUTATE",
            )
            val manualVisit = request.mutationType != "VISIT_CREATE" ||
                (request.visit?.let { it.source == io.tripventory.visits.domain.VisitSource.MANUAL_USER && it.autoVisitReceipt == null } == true)
            if (!allowed || !manualVisit) throw ResponseStatusException(HttpStatus.FORBIDDEN)
        }
        var newActualManualFlight = false
        val result = sync.apply(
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
                request.countryPreferences,
                request.tripHistoricalUpsert,
                request.visitUpdate,
                request.activitySoftDelete,
                request.activityRestore,
                request.collectionMember,
                request.wantMutation,
                request.autoVisitConsent,
                request.countryMemory,
                request.manualMarking,
            )
        ) { newActualManualFlight = true }
        val response = ResponseEntity.ok()
        if (newActualManualFlight) response.header("X-Tripventory-New-Actual-Flight", "true")
        return response.body(result)
    }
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
    val countryPreferences: SyncCountryPreferencesPayload? = null,
    val tripHistoricalUpsert: io.tripventory.sync.application.SyncTripUpsertPayload? = null,
    val visitUpdate: io.tripventory.sync.application.SyncVisitUpdatePayload? = null,
    val activitySoftDelete: io.tripventory.sync.application.SyncActivitySoftDeletePayload? = null,
    val activityRestore: io.tripventory.sync.application.SyncActivityRestorePayload? = null,
    val collectionMember: io.tripventory.sync.application.SyncCollectionMemberPayload? = null,
    val wantMutation: io.tripventory.sync.application.SyncWantMutationPayload? = null,
    val autoVisitConsent: io.tripventory.visits.api.AutoVisitConsentEpochRequest? = null,
    val countryMemory: io.tripventory.intelligence.application.CountryMemoryCommand? = null,
    val manualMarking: Boolean? = null,
)
