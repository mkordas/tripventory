package io.tripventory.compose

import io.tripventory.compose.story.StoryApi
import io.tripventory.shared.api.ConfirmCountryHistoryRequestDto
import io.tripventory.shared.api.ConfirmProposalRequestDto
import io.tripventory.shared.api.CreateVisitRequestDto
import io.tripventory.shared.api.FlightCorrectionRequestDto
import io.tripventory.shared.api.FlightLiveStateRequestDto
import io.tripventory.shared.api.HereNowRequestDto
import io.tripventory.shared.api.HistoricalRoadTripRequestDto
import io.tripventory.shared.api.IcsCommitRequestDto
import io.tripventory.shared.api.SelectFlightRequest
import io.tripventory.shared.api.StoryCommitRequestDto
import io.tripventory.shared.api.UpdateCountryCategoryPreferencesDto
import io.tripventory.shared.api.UpdateJourneyRequestDto
import io.tripventory.shared.api.UpdateVisitRequestDto
import io.tripventory.shared.offline.OfflineReadCache

// Invalidate on acknowledgement, before any follow-up GET that might fail offline.
private fun <T> OfflineReadCache.changed(result: T): T = result.also { invalidateRegionalCollection() }

internal fun TravelDataApi.invalidateRegionalAfterWrites(cache: OfflineReadCache): TravelDataApi {
    val api = this
    return object : TravelDataApi by api {
        override fun forBoardingPassLogin(generation: GoogleLoginGeneration): TravelDataApi? =
            api.forBoardingPassLogin(generation)?.invalidateRegionalAfterWrites(cache)
        override suspend fun recordHereNow(request: HereNowRequestDto) = cache.changed(api.recordHereNow(request))
        override suspend fun createVisit(request: CreateVisitRequestDto) = cache.changed(api.createVisit(request))
        override suspend fun createVisitIdempotent(request: CreateVisitRequestDto, clientMutationId: String, expectedAccount: String?) =
            cache.changed(api.createVisitIdempotent(request, clientMutationId, expectedAccount))
        override suspend fun updateVisit(visitId: String, request: UpdateVisitRequestDto) =
            cache.changed(api.updateVisit(visitId, request))
        override suspend fun deleteVisit(visitId: String) = cache.changed(api.deleteVisit(visitId))
        override suspend fun restoreActivity(activityId: String) = cache.changed(api.restoreActivity(activityId))
        override suspend fun updateCountryCategoryPreferences(request: UpdateCountryCategoryPreferencesDto) =
            cache.changed(api.updateCountryCategoryPreferences(request))
        override suspend fun commitFlightCsv(batchId: String) = cache.changed(api.commitFlightCsv(batchId))
        override suspend fun commitFlightCsvResult(batchId: String) = cache.changed(api.commitFlightCsvResult(batchId))
        override suspend fun commitFlightIcs(batchId: String, request: IcsCommitRequestDto) =
            cache.changed(api.commitFlightIcs(batchId, request))
        override suspend fun commitFlightIcsResult(batchId: String, request: IcsCommitRequestDto) =
            cache.changed(api.commitFlightIcsResult(batchId, request))
    }
}

internal fun FlightApi.invalidateRegionalAfterWrites(cache: OfflineReadCache): FlightApi {
    val api = this
    return object : FlightApi by api {
        override suspend fun selectFlight(request: SelectFlightRequest) = cache.changed(api.selectFlight(request))
        override suspend fun correctFlight(flightId: String, request: FlightCorrectionRequestDto) =
            cache.changed(api.correctFlight(flightId, request))
        override suspend fun setFlightStayOverride(flightId: String, mode: String) =
            cache.changed(api.setFlightStayOverride(flightId, mode))
        override suspend fun removeFlight(flightId: String) = cache.changed(api.removeFlight(flightId))
        override suspend fun resolveFlightQualityIssue(issueId: String, applyProposedCorrection: Boolean) =
            cache.changed(api.resolveFlightQualityIssue(issueId, applyProposedCorrection))
        override suspend fun confirmProposal(id: String, request: ConfirmProposalRequestDto) =
            cache.changed(api.confirmProposal(id, request))
        override suspend fun confirmCountryHistory(request: ConfirmCountryHistoryRequestDto) =
            cache.changed(api.confirmCountryHistory(request))
        override suspend fun registerDiscoveryVisit(request: CreateVisitRequestDto) =
            cache.changed(api.registerDiscoveryVisit(request))
        override suspend fun recordFlightLiveState(flightId: String, request: FlightLiveStateRequestDto) =
            cache.changed(api.recordFlightLiveState(flightId, request))
    }
}

internal fun RoadTripApi.invalidateRegionalAfterWrites(cache: OfflineReadCache): RoadTripApi {
    val api = this
    return object : RoadTripApi by api {
        override suspend fun createHistorical(request: HistoricalRoadTripRequestDto) =
            cache.changed(api.createHistorical(request))
        override suspend fun updateHistorical(tripId: String, request: HistoricalRoadTripRequestDto) =
            cache.changed(api.updateHistorical(tripId, request))
        override suspend fun stopRecording(tripId: String) = cache.changed(api.stopRecording(tripId))
        override suspend fun delete(tripId: String) = cache.changed(api.delete(tripId))
    }
}

internal fun StoryApi.invalidateRegionalAfterWrites(cache: OfflineReadCache): StoryApi {
    val api = this
    return object : StoryApi by api {
        override suspend fun commit(request: StoryCommitRequestDto) = cache.changed(api.commit(request))
        override suspend fun updateJourney(journeyId: String, request: UpdateJourneyRequestDto) =
            cache.changed(api.updateJourney(journeyId, request))
        override suspend fun deleteJourney(journeyId: String, deleteCreatedActivities: Boolean) =
            cache.changed(api.deleteJourney(journeyId, deleteCreatedActivities))
        override suspend fun restoreJourney(journeyId: String, restoreCreatedActivities: Boolean) =
            cache.changed(api.restoreJourney(journeyId, restoreCreatedActivities))
    }
}
