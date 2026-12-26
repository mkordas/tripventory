package io.tripventory.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import io.tripventory.compose.explore.EvidenceReturnContext
import io.tripventory.compose.explore.EvidenceReturnMemory
import io.tripventory.compose.explore.ExploreSection
import io.tripventory.compose.explore.ExploreStateStore
import io.tripventory.compose.explore.LedgerFlights
import io.tripventory.compose.explore.PlaceContent
import io.tripventory.compose.explore.album.AlbumNavigationMemory
import io.tripventory.shared.api.EvidenceTargetDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.PendingMutation
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import kotlinx.coroutines.CoroutineScope

/** Extracted `PlaceContent` route factory to keep `AppRouteHost.kt` well below the Kotlin file-size cap. */
@Composable
internal fun rememberPlaceContentRenderer(
    api: TravelDataApi,
    route: AppRoute,
    selectedDestination: AppDestination,
    briefingAccessAllowed: Boolean,
    savedFlights: List<io.tripventory.shared.domain.SavedFlightOption>,
    pendingMutations: List<PendingMutation>,
    flightHistoryAvailability: FlightHistoryAvailability,
    airportCatalogue: AirportOfflineCatalogue,
    airportCatalogueRefreshPending: Boolean,
    readCache: OfflineReadCache,
    offlineOutbox: OfflineOutbox,
    accountNamespace: String,
    countryPrefsVersion: Int,
    visitDraft: VisitDraft,
    visitSaveScope: CoroutineScope,
    albumNavigationMemory: AlbumNavigationMemory,
    exploreStore: ExploreStateStore,
    placeCatalogue: PlaceOfflineCatalogue,
    captureFocus: QuickCaptureTarget?,
    onQuickCaptureHandled: () -> Unit,
    captureCheckInSearch: Boolean,
    onCheckInEntity: (String) -> Unit,
    searchEditorObscured: Boolean,
    isExploreMapPhone: Boolean,
    onQuickCapture: () -> Unit,
    navigate: (AppRoute) -> Unit,
    navigateTo: (AppDestination) -> Unit,
    navigateFeature: (AppRoute) -> Unit,
    evidenceReturnMemory: EvidenceReturnMemory,
    onOpenEvidenceTarget: (EvidenceTargetDto, EvidenceReturnContext) -> Unit,
    refreshOfflineQueue: suspend () -> Unit,
): @Composable (ExploreSection) -> Unit {
    val albumRoute = route as? AppRoute.StampAlbum
    val openPlace: (String) -> Unit = { id ->
        navigate(AppRoute.EntityCard(id, overviewRoot = id.takeIf { selectedDestination == AppDestination.OVERVIEW }, album = albumRoute))
    }
    return { section ->
        key(accountNamespace, section) {
            val ledgerFlights = if (section == ExploreSection.LEDGER && briefingAccessAllowed) {
                remember(accountNamespace, savedFlights, pendingMutations, flightHistoryAvailability) {
                    LedgerFlights(savedFlights, pendingMutations, flightHistoryAvailability)
                }
            } else null
            PlaceContent(
                api = api,
                ledgerFlights = ledgerFlights,
                airportCatalogue = airportCatalogue,
                airportCatalogueRefreshPending = airportCatalogueRefreshPending,
                readCache = readCache,
                offlineOutbox = offlineOutbox,
                accountNamespace = accountNamespace,
                countryPrefsVersion = countryPrefsVersion,
                onOpenRoadTrips = { navigateTo(AppDestination.ROAD_TRIPS) },
                onOpenFlights = { navigateTo(AppDestination.FLIGHTS) },
                onOpenFlight = { id -> navigate(AppRoute.FlightDetail(id)) },
                section = section,
                visitDraft = visitDraft,
                visitSaveScope = visitSaveScope,
                albumNavigationMemory = albumNavigationMemory,
                focusSegment = (route as? AppRoute.Explore)?.section,
                areaLink = (route as? AppRoute.Explore)?.areaLink,
                onNavigate = { navigateFeature(AppRoute.Explore(it.routeSegment)) },
                onCountryMemories = { navigateFeature(AppRoute.Explore("country-memories")) },
                onOpenEntity = openPlace,
                exploreStore = exploreStore,
                onCheckInPlace = { id ->
                    openPlace(id)
                    onCheckInEntity(id)
                },
                onSearchEntity = { id ->
                    val checkIn = captureCheckInSearch
                    openPlace(id)
                    if (checkIn) onCheckInEntity(id)
                },
                quickCapture = captureFocus == QuickCaptureTarget.CHECK_IN,
                onQuickCaptureHandled = onQuickCaptureHandled,
                searchEditorObscured = searchEditorObscured,
                placeCatalogue = placeCatalogue,
                onQuickCapture = if (isExploreMapPhone) onQuickCapture else null,
                onOpenSettings = if (isExploreMapPhone) ({ navigate(AppRoute.Settings()) }) else null,
                albumKind = albumRoute?.kind,
                albumCode = albumRoute?.code,
                onAlbumRouteChanged = { kind, code -> navigate(AppRoute.StampAlbum(kind, code)) },
                onOpenPrivacySettings = { navigate(AppRoute.Settings("privacy")) },
                evidenceReturnMemory = evidenceReturnMemory,
                onOpenEvidenceTarget = onOpenEvidenceTarget,
                refreshOfflineQueue = refreshOfflineQueue,
            )
        }
    }
}
