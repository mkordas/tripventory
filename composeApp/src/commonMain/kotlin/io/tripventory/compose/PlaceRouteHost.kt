package io.tripventory.compose

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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
    briefingMutations: Set<String>,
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
    onCheckInEntity: (String) -> Unit,
    searchEditorObscured: Boolean,
    isExploreMap: Boolean,
    expandedLayout: Boolean,
    onQuickCapture: () -> Unit,
    navigate: (AppRoute) -> Unit,
    navigateTo: (AppDestination) -> Unit,
    navigateFeature: (AppRoute) -> Unit,
    evidenceReturnMemory: EvidenceReturnMemory,
    overviewDisclosures: io.tripventory.compose.explore.OverviewDiscoveryDisclosures? = null,
    onOpenEvidenceTarget: (EvidenceTargetDto, EvidenceReturnContext) -> Unit,
    onVisitsChanged: () -> Unit,
    wideRouteContentHeight: Dp?,
    refreshOfflineQueue: suspend () -> Unit,
): @Composable (ExploreSection) -> Unit {
    val albumRoute = route as? AppRoute.StampAlbum
    val openPlace: (String) -> Unit = { id ->
        navigate(AppRoute.EntityCard(id, overviewRoot = id.takeIf { selectedDestination == AppDestination.OVERVIEW }, album = albumRoute))
    }
    return { section ->
        key(accountNamespace, section) {
            val ledgerFlights = if ((section == ExploreSection.LEDGER || section == ExploreSection.MAP) && briefingAccessAllowed) {
                remember(accountNamespace, savedFlights, pendingMutations, flightHistoryAvailability, briefingMutations) {
                    LedgerFlights(savedFlights, pendingMutations, flightHistoryAvailability, briefingMutations)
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
                onSearchEntity = openPlace,
                pendingVisits = pendingMutations.count { it.isPendingManualVisit() },
                quickCapture = captureFocus == QuickCaptureTarget.CHECK_IN,
                onQuickCaptureHandled = onQuickCaptureHandled,
                searchEditorObscured = searchEditorObscured,
                placeCatalogue = placeCatalogue,
                onQuickCapture = if (isExploreMap) onQuickCapture else null,
                onOpenSettings = if (isExploreMap && !expandedLayout) ({ navigate(AppRoute.Settings()) }) else null,
                albumKind = albumRoute?.kind,
                albumCode = albumRoute?.code,
                onAlbumRouteChanged = { kind, code -> navigate(AppRoute.StampAlbum(kind, code)) },
                onOpenPrivacySettings = { navigate(AppRoute.Settings("privacy")) },
                evidenceReturnMemory = evidenceReturnMemory,
                overviewDisclosures = overviewDisclosures,
                onOpenEvidenceTarget = onOpenEvidenceTarget,
                onVisitsChanged = onVisitsChanged,
                wideRouteContentHeight = wideRouteContentHeight,
                refreshOfflineQueue = refreshOfflineQueue,
            )
        }
    }
}

/** Geographic attribution follows the same route/content visibility policy as the place host. */
internal fun LazyListScope.geoNamesAttributionItem(
    route: AppRoute,
    selectedDestination: AppDestination,
    isCountryMemories: Boolean,
    isOverviewPage: Boolean,
    overviewWidgetsVisible: Boolean,
    uriHandler: UriHandler,
    strings: UiStrings,
) {
    val showsGeoNamesData = isCountryMemories || (selectedDestination == AppDestination.EXPLORE && route !is AppRoute.EntityCard && route !is AppRoute.CountryProfile) ||
        selectedDestination == AppDestination.ALBUM ||
        (isOverviewPage && route != AppRoute.Trash && route !is AppRoute.TravelStory && overviewWidgetsVisible)
    // The map keeps the same credit behind its own (i); other Explore sections have no map to carry it.
    val creditInMap = (route as? AppRoute.Explore)?.let { it.section == null || it.section.equals("map", ignoreCase = true) } == true
    if (showsGeoNamesData && !creditInMap) {
        item {
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { uriHandler.openUri("https://www.geonames.org/") }) {
                Text(strings.text(UiText.GEO_CREDIT), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
