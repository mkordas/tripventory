package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.VisitHistoryCard
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue

internal enum class ExploreSection(val routeSegment: String?) {
    MAP(null),
    LEDGER("ledger"),
    COLLECTIONS("collections"),
    VISITS("visits");

    companion object {
        /** `countries` and `collections` open Collections; `ledger` opens Ledger; `visits` opens Visits; null or `map` opens the Map. */
        fun fromSegment(segment: String?): ExploreSection = when (segment?.lowercase()) {
            "ledger" -> LEDGER
            "collections", "countries" -> COLLECTIONS
            "visits" -> VISITS
            else -> MAP
        }
    }
}

/**
 * Thin Explore destination switch (`TV-808`):
 * - Opens on the map + synchronized list (`#/explore`, `#/explore/map`).
 * - Exposes the existing Collections + Countries hub at `#/explore/collections` / `#/explore/countries`.
 * - Exposes Visit History at `#/explore/visits`.
 */
@Composable
internal fun ExploreScreen(
    api: TravelDataApi,
    airportCatalogue: AirportOfflineCatalogue,
    readCache: OfflineReadCache,
    offlineOutbox: OfflineOutbox,
    accountNamespace: String = "local",
    countryPrefsVersion: Int = 0,
    onOpenRoadTrips: (() -> Unit)? = null,
    onOpenFlights: (() -> Unit)? = null,
    onOpenFlight: ((String) -> Unit)? = null,
    /** Route segment: `collections`/`countries` open Collections, `visits` opens Visits, null opens Map. */
    section: String? = null,
    onSectionChanged: ((String?) -> Unit)? = null,
    /** Opens the Collectible Entity Card (`#/explore/<id>`) for a place. */
    onOpenEntity: ((String) -> Unit)? = null,
    onCheckInPlace: ((String) -> Unit)? = null,
    exploreStore: ExploreStateStore? = null,
    onSearchEntity: ((String) -> Unit)? = onOpenEntity,
    quickCapture: Boolean = false,
    onQuickCaptureHandled: () -> Unit = {},
    placeCatalogue: PlaceOfflineCatalogue? = null,
    searchEditorObscured: Boolean = false,
    refreshOfflineQueue: suspend () -> Unit,
) {
    val strings = LocalUiStrings.current
    val focusManager = LocalFocusManager.current
    val routedSection = ExploreSection.fromSegment(section)
    var selectedSection by remember(accountNamespace) { mutableStateOf(routedSection) }
    var openedSections by remember(accountNamespace) {
        mutableStateOf(
            if (routedSection == ExploreSection.MAP) emptySet() else setOf(routedSection)
        )
    }
    LaunchedEffect(routedSection) {
        if (selectedSection != routedSection) {
            focusManager.clearFocus(force = true)
            if (routedSection != ExploreSection.MAP) {
                openedSections = openedSections + routedSection
            }
            selectedSection = routedSection
        }
    }

    val exploreViewModel = remember(accountNamespace) { ExploreViewModelStore.getOrCreate(accountNamespace) }
    var quickCheckInOpen by remember(accountNamespace) { mutableStateOf(false) }
    var candidatePreviewOpen by remember(accountNamespace) { mutableStateOf(false) }
    var pilotAccess by remember(accountNamespace, api) { mutableStateOf(false) }
    LaunchedEffect(accountNamespace, api) {
        pilotAccess = io.tripventory.compose.cancellableRunCatching { api.candidatePilotAccess() }.getOrNull() == true
    }
    LaunchedEffect(quickCapture) {
        if (quickCapture) {
            quickCheckInOpen = true
        }
    }
    val showQuickCheckIn = selectedSection == ExploreSection.MAP && (quickCheckInOpen || quickCapture)

    fun selectSection(target: ExploreSection) {
        focusManager.clearFocus(force = true)
        quickCheckInOpen = false
        candidatePreviewOpen = false
        if (target != ExploreSection.MAP) {
            openedSections = openedSections + target
        }
        selectedSection = target
        onSectionChanged?.invoke(target.routeSegment)
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        PrimaryScrollableTabRow(
            selectedTabIndex = selectedSection.ordinal,
            containerColor = MaterialTheme.colorScheme.background,
            edgePadding = 0.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            ExploreSection.entries.forEach { tab ->
                Tab(
                    selected = selectedSection == tab,
                    onClick = { selectSection(tab) },
                    modifier = Modifier.testTag("explore-tab-${tab.name.lowercase()}"),
                    text = {
                        Text(
                            when (tab) {
                                ExploreSection.MAP -> strings.text(UiTextWorld.EXPLORE_TAB_MAP)
                                ExploreSection.LEDGER -> strings.text(UiTextWorld.EXPLORE_TAB_LEDGER)
                                ExploreSection.COLLECTIONS -> strings.text(UiText.COLLECTIONS)
                                ExploreSection.VISITS -> strings.text(UiTextWorld.VISIT_HISTORY)
                            },
                            maxLines = 1,
                        )
                    },
                )
            }
        }

        if (showQuickCheckIn) {
            ExploreQuickCheckInSearch(
                api = api,
                airportCatalogue = airportCatalogue,
                placeCatalogue = placeCatalogue,
                readCache = readCache,
                offlineOutbox = offlineOutbox,
                accountNamespace = accountNamespace,
                countryPrefsVersion = countryPrefsVersion,
                requestFocus = quickCapture,
                onFocusHandled = onQuickCaptureHandled,
                onSelectEntity = { id ->
                    quickCheckInOpen = false
                    (onSearchEntity ?: onOpenEntity)?.invoke(id)
                },
                onClose = { quickCheckInOpen = false },
            )
        } else if (selectedSection == ExploreSection.MAP) {
            if (candidatePreviewOpen) {
                TextButton(
                    onClick = {
                        focusManager.clearFocus(force = true)
                        candidatePreviewOpen = false
                    },
                    modifier = Modifier.testTag("explore-candidate-preview-toggle"),
                ) {
                    Text(strings.text(UiTextWorld.EXPLORE_PREVIEW_BACK))
                }
                CandidatePreviewScreen(api, readCache, accountNamespace)
            } else ExploreMapScreen(
                viewModel = exploreViewModel,
                api = api,
                placeCatalogue = placeCatalogue,
                readCache = readCache,
                offlineOutbox = offlineOutbox,
                accountNamespace = accountNamespace,
                countryPrefsVersion = countryPrefsVersion,
                active = true,
                searchEditorObscured = searchEditorObscured,
                onOpenEntity = { id -> onOpenEntity?.invoke(id) },
                onCheckIn = { id -> (onCheckInPlace ?: onOpenEntity)?.invoke(id) },
                onOpenCandidatePreview = if (pilotAccess) ({
                    focusManager.clearFocus(force = true)
                    candidatePreviewOpen = true
                }) else null,
                sharedStore = exploreStore,
                refreshOfflineQueue = refreshOfflineQueue,
            )
        }

        val secondarySections = ExploreSection.entries.filter { it != ExploreSection.MAP && it in openedSections }
        if (secondarySections.isNotEmpty()) {
            // Keep opened secondary tabs (Collections / Visits) composed so drafts and in-flight work survive switching.
            Layout(content = {
                secondarySections.forEach { tab ->
                    key(accountNamespace, tab) {
                        Box {
                            when (tab) {
                                ExploreSection.LEDGER -> AtlasLedger(
                                    viewModel = exploreViewModel,
                                    api = api,
                                    placeCatalogue = placeCatalogue,
                                    readCache = readCache,
                                    offlineOutbox = offlineOutbox,
                                    accountNamespace = accountNamespace,
                                    countryPrefsVersion = countryPrefsVersion,
                                    active = tab == selectedSection,
                                    sharedStore = exploreStore,
                                    onOpenEntity = { id -> onOpenEntity?.invoke(id) },
                                    onOpenMapAtYear = { year ->
                                        exploreViewModel.openTimeMachineAt(year)
                                        selectSection(ExploreSection.MAP)
                                    },
                                )
                                ExploreSection.COLLECTIONS -> ExploreCollectionsHub(
                                    api = api,
                                    airportCatalogue = airportCatalogue,
                                    placeCatalogue = placeCatalogue,
                                    readCache = readCache,
                                    offlineOutbox = offlineOutbox,
                                    accountNamespace = accountNamespace,
                                    countryPrefsVersion = countryPrefsVersion,
                                    active = tab == selectedSection,
                                    focusSegment = section,
                                    onOpenVisits = { selectSection(ExploreSection.VISITS) },
                                    onOpenRoadTrips = onOpenRoadTrips,
                                    onOpenFlights = onOpenFlights,
                                    onOpenFlight = onOpenFlight,
                                    onOpenEntity = onOpenEntity,
                                    onSearchEntity = onSearchEntity,
                                    onBrowseUnesco = { kind ->
                                        exploreViewModel.applyUnescoBrowse(kind)
                                        selectSection(ExploreSection.MAP)
                                    },
                                    canBrowseSystemSet = exploreViewModel::supportsSystemSetScope,
                                    onBrowseSystemSet = { code, members ->
                                        if (exploreViewModel.applySystemSetScope(code, members)) selectSection(ExploreSection.MAP)
                                    },
                                    onShowHuntOnMap = { ids ->
                                        exploreViewModel.openHuntLens(ids)
                                        selectSection(ExploreSection.MAP)
                                    },
                                    refreshOfflineQueue = refreshOfflineQueue,
                                )
                                ExploreSection.VISITS -> VisitHistoryCard(
                                    api = api,
                                    offlineOutbox = offlineOutbox,
                                    accountNamespace = accountNamespace,
                                    active = tab == selectedSection,
                                    placeCatalogue = placeCatalogue,
                                    refreshOfflineQueue = refreshOfflineQueue,
                                )
                                ExploreSection.MAP -> Unit
                            }
                        }
                    }
                }
            }) { measurables, constraints ->
                val activeIndex = secondarySections.indexOf(selectedSection)
                if (activeIndex < 0) {
                    layout(0, 0) { }
                } else {
                    val placeable = measurables[activeIndex].measure(constraints)
                    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                }
            }
        }
    }
}
