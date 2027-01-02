package io.tripventory.compose.achievements

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import io.tripventory.compose.AircraftTypeApi
import io.tripventory.compose.GoogleAccount
import io.tripventory.compose.GoogleAuthProvider
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.explore.ExploreStateStore
import io.tripventory.compose.motion.export.WrappedMotionExportController
import io.tripventory.compose.rememberFilmOwner
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.AppRoutes
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import io.tripventory.shared.telemetry.FunnelEvent
import io.tripventory.shared.telemetry.FunnelTelemetryController

@Composable
internal fun AchievementsRouteContent(
    api: TravelDataApi,
    readCache: OfflineReadCache,
    accountNamespace: String,
    airportCatalogue: AirportOfflineCatalogue,
    aircraftTypeApi: AircraftTypeApi,
    route: AppRoute,
    placeCatalogue: PlaceOfflineCatalogue,
    exploreStore: ExploreStateStore,
    exportController: WrappedMotionExportController?,
    googleAuthProvider: GoogleAuthProvider?,
    googleAccountState: MutableState<GoogleAccount?>,
    routeState: MutableState<AppRoute>,
    funnelTelemetry: FunnelTelemetryController,
    onWrappedStudioOpen: (Boolean) -> Unit,
    navigate: (AppRoute) -> Unit,
) {
    AchievementsScreen(
        api = api,
        readCache = readCache,
        accountNamespace = accountNamespace,
        airportCatalogue = airportCatalogue,
        aircraftTypeApi = aircraftTypeApi,
        journey = (route as? AppRoute.WrappedJourney)?.let {
            io.tripventory.shared.domain.wrapped.WrappedRange.parse(it.from, it.to)
        },
        worldmark = route == AppRoute.WrappedWorldmark,
        story = (route as? AppRoute.WrappedStory)?.launch,
        onStoryClosed = {
            val origin = (route as? AppRoute.WrappedStory)?.launch?.origin
            navigate(origin?.let(AppRoutes::parse) ?: AppRoute.Achievements)
        },
        placeCatalogue = placeCatalogue,
        exploreStore = exploreStore,
        exportController = exportController,
        filmOwnerCurrent = rememberFilmOwner(accountNamespace, googleAuthProvider, googleAccountState, routeState),
        onWrappedVisibilityChanged = { visible ->
            onWrappedStudioOpen(visible)
            if (!visible) funnelTelemetry.onFeatureSurfaceLeft(FunnelEvent.FEATURE_OPENED_WRAPPED)
        },
        onWrappedOpenedByUser = { funnelTelemetry.onFeatureEntered(FunnelEvent.FEATURE_OPENED_WRAPPED) },
        onOpenCollections = { navigate(AppRoute.Explore("collections")) },
        onOpenEntity = { id -> navigate(AppRoute.EntityCard(id)) },
    )
}
