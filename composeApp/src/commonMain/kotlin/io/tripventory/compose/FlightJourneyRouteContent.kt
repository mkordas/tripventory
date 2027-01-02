package io.tripventory.compose

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.PendingMutation
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue

/** Route-owned briefing authorization and pending correction gate for the live journey. */
@Composable
internal fun FlightJourneyRouteContent(
    journeyRoute: AppRoute.FlightJourney,
    activeFlightApi: FlightApi,
    accountNamespace: String,
    controller: AppSessionController,
    readCache: OfflineReadCache,
    placeCatalogue: PlaceOfflineCatalogue,
    briefingMutations: Set<String>,
    pendingMutations: List<PendingMutation>,
    briefingAccessAllowed: Boolean,
    strings: UiStrings,
    airportsByIata: Map<String, AirportSnapshotEntryDto>,
    navigate: (AppRoute) -> Unit,
) {
    val journeyApi = remember(activeFlightApi, accountNamespace, controller, journeyRoute.flightId) {
        activeFlightApi.forJourneyAccount(accountNamespace) {
            controller.canReadFlightBriefing(journeyRoute.flightId)
        }
    }
    val pendingJourneyCorrection = journeyRoute.flightId in briefingMutations ||
        hasPendingBriefingCorrection(pendingMutations, journeyRoute.flightId)
    val history by controller.state.collectAsState()
    val savedFlight = history.savedFlights.singleOrNull { it.id == journeyRoute.flightId }
    io.tripventory.compose.flight.journey.LiveFlightJourneyScreen(
        flightId = journeyRoute.flightId,
        savedFlight = savedFlight,
        readCache = readCache,
        placeCatalogue = placeCatalogue,
        api = journeyApi,
        briefingBlockedByPendingCorrection = !briefingAccessAllowed || pendingJourneyCorrection,
        briefingPendingCorrection = pendingJourneyCorrection,
        canReadBriefing = { controller.canReadFlightBriefing(journeyRoute.flightId) },
        strings = strings,
        airportsByIata = airportsByIata,
        onBack = { navigate(AppRoute.FlightDetail(journeyRoute.flightId)) },
        modifier = Modifier.fillMaxSize()
    )
}
