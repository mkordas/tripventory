package io.tripventory.compose.explore

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.countryprofile.CountryProfileScreen
import io.tripventory.compose.timeline.LogbookMemoryNavigation
import io.tripventory.shared.api.EvidenceTargetDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.AppRoutes
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import kotlinx.coroutines.launch

/**
 * Route content for a canonical place (`AppRoute.EntityCard`) and a country (`AppRoute.CountryProfile`).
 * Both addresses of a country draw the same Country Profile. Kept out of `AppRouteHost.kt` for its size budget.
 */
@Composable
internal fun EntityCardRouteContent(
    route: AppRoute,
    countryBack: (AppRoute.CountryProfile) -> AppRoute,
    compactDetail: Boolean,
    expandedLayout: Boolean,
    activeTravelDataApi: TravelDataApi,
    entityDetailApi: TravelDataApi,
    offlineOutbox: io.tripventory.shared.offline.OfflineOutbox,
    readCache: io.tripventory.shared.offline.OfflineReadCache,
    airportCatalogue: io.tripventory.shared.offline.airports.AirportOfflineCatalogue,
    airportCollector: io.tripventory.compose.AirportCollectorSources,
    accountNamespace: String,
    strings: UiStrings,
    exploreStore: ExploreStateStore,
    placeCatalogue: PlaceOfflineCatalogue,
    setBrowseMemory: SetBrowseMemory,
    logbookMemory: LogbookMemoryNavigation,
    evidenceReturnMemory: EvidenceReturnMemory,
    onOpenEvidenceTarget: (EvidenceTargetDto, EvidenceReturnContext) -> Unit,
    openCheckIn: Boolean,
    onCheckInOpened: () -> Unit,
    refreshOfflineQueue: suspend () -> Unit,
    navigate: (AppRoute) -> Unit,
    onChanged: () -> Unit,
    onConsumeReturnRoute: () -> AppRoute? = { null },
) {
    if (route is AppRoute.CountryProfile) {
        CountryRouteContent(route, countryBack, compactDetail, activeTravelDataApi, entityDetailApi, offlineOutbox, readCache, airportCatalogue, airportCollector,
            accountNamespace, exploreStore, placeCatalogue, setBrowseMemory, evidenceReturnMemory, onOpenEvidenceTarget,
            refreshOfflineQueue, navigate, onChanged)
        return
    }
    val card = route as? AppRoute.EntityCard ?: return
    val scope = rememberCoroutineScope()
    val mapModel = remember(accountNamespace) {
        ExploreViewModelStore.getOrCreate(accountNamespace)
    }
    val editorial by mapModel.editorial.collectAsState()
    val disconnected by io.tripventory.compose.OfflineMode.disconnected.collectAsState()
    LaunchedEffect(mapModel, activeTravelDataApi, disconnected) {
        if (!disconnected) mapModel.loadEditorialSights(activeTravelDataApi)
    }
    if (AppRoutes.isEditorialSubject(card.entityId)) {
        EditorialSightDetail(
            subjectId = card.entityId,
            state = editorial,
            onRetry = { scope.launch { mapModel.loadEditorialSights(activeTravelDataApi, forceRefresh = true) } },
            onBack = { navigate(card.album ?: onConsumeReturnRoute() ?: AppRoute.Explore()) },
        )
    } else {
        androidx.compose.runtime.key(accountNamespace, card.entityId) {
            var entityId by remember { mutableStateOf(card.entityId) }
            var countryUnavailable by remember { mutableStateOf(false) }
            var visitRevision by remember { mutableStateOf(0) }
            val backLabel = when {
                card.album != null -> strings.text(io.tripventory.compose.UiTextWorld.EXPLORE_TAB_ALBUM)
                card.overviewRoot != null -> strings.text(UiText.NAV_OVERVIEW)
                card.fromFlightRecords -> strings.text(UiText.NAV_FLIGHTS)
                else -> logbookMemory.backLabel(card, strings)
            }
            val onBack: () -> Unit = {
                val evidenceReturn = evidenceReturnMemory.consumeBackFrom(card)
                if (evidenceReturn != null) {
                    navigate(evidenceReturn)
                } else {
                    val parent = setBrowseMemory.backFrom(card.entityId)
                    val root = card.overviewRoot
                    navigate(
                        parent?.let { card.copy(entityId = it) }
                            ?: card.album
                            ?: onConsumeReturnRoute()
                            ?: root?.takeIf { it != card.entityId }?.let { AppRoute.EntityCard(it, root) }
                            ?: when {
                                root != null -> AppRoute.Overview
                                card.fromFlightRecords -> AppRoute.Flights
                                else -> logbookMemory.backFrom(card, AppRoute.Explore())
                            }
                    )
                }
            }
            EntityDetailPage(
                compactDetail = compactDetail,
                api = entityDetailApi,
                airportCollector = airportCollector,
                offlineOutbox = offlineOutbox,
                accountNamespace = accountNamespace,
                entityId = entityId,
                onReplaced = { entityId = it },
                focusBackOnArrival = card.fromFlightRecords && expandedLayout,
                focusChecklist = card.focusChecklist,
                focusVisitId = card.focusVisitId,
                evidenceReturnMemory = evidenceReturnMemory,
                onOpenEvidenceTarget = onOpenEvidenceTarget,
                exploreStore = exploreStore,
                refreshOfflineQueue = refreshOfflineQueue,
                placeCatalogue = placeCatalogue,
                setBrowseMemory = setBrowseMemory,
                openCheckIn = openCheckIn,
                onCheckInOpened = onCheckInOpened,
                backLabel = backLabel,
                onBack = onBack,
                onOpenEntity = { id ->
                    if (id != entityId) {
                        setBrowseMemory.openMember(card.entityId, id)
                        navigate(card.copy(entityId = id))
                    }
                },
                onShowHuntOnMap = { ids ->
                    ExploreViewModelStore.getOrCreate(accountNamespace).openHuntLens(ids)
                    navigate(AppRoute.Explore())
                },
                onChanged = { visitRevision++; onChanged() },
                onOpenLiveSharingSettings = { navigate(AppRoute.Settings("privacy")) },
                countryPage = if (countryUnavailable) null else { slots ->
                    CountryProfileScreen(
                        api = activeTravelDataApi,
                        countryKey = card.entityId,
                        legacyCurrency = exploreStore.experienceFitConstraints().admissionCurrency,
                        initialSection = if (card.focusVisitId != null) "my-story" else setBrowseMemory.countrySection(card.entityId),
                        onBack = onBack,
                        onSectionChanged = { setBrowseMemory.putCountrySection(card.entityId, it) },
                        backLabel = backLabel ?: strings.text(UiTextEntity.BACK),
                        focusBackOnArrival = card.fromFlightRecords && expandedLayout,
                        visitRevision = visitRevision,
                        collector = slots,
                        readCache = readCache,
                        offlineOutbox = offlineOutbox,
                        airportCatalogue = airportCatalogue,
                        accountNamespace = accountNamespace,
                        onUnavailable = { countryUnavailable = true },
                    )
                },
            )
        }
    }
}

@Composable
private fun CountryRouteContent(
    route: AppRoute.CountryProfile,
    countryBack: (AppRoute.CountryProfile) -> AppRoute,
    compactDetail: Boolean,
    api: TravelDataApi,
    entityDetailApi: TravelDataApi,
    offlineOutbox: io.tripventory.shared.offline.OfflineOutbox,
    readCache: io.tripventory.shared.offline.OfflineReadCache,
    airportCatalogue: io.tripventory.shared.offline.airports.AirportOfflineCatalogue,
    airportCollector: io.tripventory.compose.AirportCollectorSources,
    accountNamespace: String,
    exploreStore: ExploreStateStore,
    placeCatalogue: PlaceOfflineCatalogue,
    setBrowseMemory: SetBrowseMemory,
    evidenceReturnMemory: EvidenceReturnMemory,
    onOpenEvidenceTarget: (EvidenceTargetDto, EvidenceReturnContext) -> Unit,
    refreshOfflineQueue: suspend () -> Unit,
    navigate: (AppRoute) -> Unit,
    onChanged: () -> Unit,
) = androidx.compose.runtime.key(accountNamespace, route.countryKey) {
    // The address holds a country key; visits and TP need the canonical entity ID from the loaded profile.
    var entityId by remember { mutableStateOf("") }
    var visitRevision by remember { mutableStateOf(0) }
    EntityDetailPage(
        api = entityDetailApi,
        offlineOutbox = offlineOutbox,
        accountNamespace = accountNamespace,
        entityId = entityId,
        onBack = { navigate(countryBack(route)) },
        onOpenEntity = { id ->
            if (id != entityId) {
                setBrowseMemory.openMember(entityId, id)
                setBrowseMemory.putCountrySection(entityId, route.section)
                navigate(AppRoute.EntityCard(id))
            }
        },
        onShowHuntOnMap = { ids ->
            ExploreViewModelStore.getOrCreate(accountNamespace).openHuntLens(ids)
            navigate(AppRoute.Explore())
        },
        onChanged = { visitRevision++; onChanged() },
        setBrowseMemory = setBrowseMemory,
        exploreStore = exploreStore,
        refreshOfflineQueue = refreshOfflineQueue,
        placeCatalogue = placeCatalogue,
        airportCollector = airportCollector,
        compactDetail = compactDetail,
        evidenceReturnMemory = evidenceReturnMemory,
        onOpenEvidenceTarget = onOpenEvidenceTarget,
        onOpenLiveSharingSettings = { navigate(AppRoute.Settings("privacy")) },
        countryRoute = true,
        countryPage = { slots ->
            CountryProfileScreen(
                api = api,
                countryKey = route.countryKey,
                legacyCurrency = exploreStore.experienceFitConstraints().admissionCurrency,
                initialSection = route.section,
                onBack = { navigate(countryBack(route)) },
                onSectionChanged = { navigate(AppRoute.CountryProfile(route.countryKey, it)) },
                visitRevision = visitRevision,
                collector = slots,
                readCache = readCache,
                offlineOutbox = offlineOutbox,
                airportCatalogue = airportCatalogue,
                accountNamespace = accountNamespace,
                // Offline profiles carry a map key here, which is not an entity ID.
                onProfileLoaded = { profile -> entityId = profile.geoEntityId.takeIf { AppRoutes.flightRecordSource(it) != null }.orEmpty() },
            )
        },
    )
}
