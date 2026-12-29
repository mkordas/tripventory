package io.tripventory.compose.explore

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiText
import io.tripventory.compose.timeline.LogbookMemoryNavigation
import io.tripventory.shared.api.EvidenceTargetDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.AppRoutes
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import kotlinx.coroutines.launch

/** Extracted route content for `AppRoute.EntityCard` to keep `AppRouteHost.kt` below the Kotlin size budget. */
@Composable
internal fun EntityCardRouteContent(
    card: AppRoute.EntityCard,
    compactDetail: Boolean,
    expandedLayout: Boolean,
    activeTravelDataApi: TravelDataApi,
    entityDetailApi: TravelDataApi,
    offlineOutbox: io.tripventory.shared.offline.OfflineOutbox,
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
            EntityDetailPage(
                compactDetail = compactDetail,
                api = entityDetailApi,
                airportCollector = airportCollector,
                offlineOutbox = offlineOutbox,
                accountNamespace = accountNamespace,
                entityId = card.entityId,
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
                backLabel = when {
                    card.album != null -> strings.text(io.tripventory.compose.UiTextWorld.EXPLORE_TAB_ALBUM)
                    card.overviewRoot != null -> strings.text(UiText.NAV_OVERVIEW)
                    card.fromFlightRecords -> strings.text(UiText.NAV_FLIGHTS)
                    else -> logbookMemory.backLabel(card, strings)
                },
                onBack = {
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
                },
                onOpenEntity = { id ->
                    if (id != card.entityId) {
                        setBrowseMemory.openMember(card.entityId, id)
                        navigate(card.copy(entityId = id))
                    }
                },
                onShowHuntOnMap = { ids ->
                    ExploreViewModelStore.getOrCreate(accountNamespace).openHuntLens(ids)
                    navigate(AppRoute.Explore())
                },
                onChanged = onChanged,
                onOpenLiveSharingSettings = { navigate(AppRoute.Settings("privacy")) },
            )
        }
    }
}
