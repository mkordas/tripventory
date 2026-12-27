package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextQuickCapture
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.VisitHistoryCard
import io.tripventory.compose.platformIsDevEnvironment
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue

internal enum class ExploreSection(val routeSegment: String?) {
    MAP(null),
    LEDGER("ledger"),
    COLLECTIONS("collections"),
    VISITS("visits"),
    ALBUM("album");

    companion object {
        /** `countries` and `collections` open Collections; `ledger` opens Ledger; `visits` opens Visits; `album` opens Stamp Album; null or `map` opens the Map. */
        fun fromSegment(segment: String?): ExploreSection = when (segment?.lowercase()) {
            "ledger" -> LEDGER
            "collections", "countries" -> COLLECTIONS
            "visits" -> VISITS
            "album" -> ALBUM
            else -> MAP
        }
    }
}

/** Research preview is only shown in dev builds with explicit owner pilot access (TV-1022 D4). */
internal fun shouldExposeCandidatePreview(devEnvironment: Boolean, pilotAccess: Boolean): Boolean =
    devEnvironment && pilotAccess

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
    areaLink: io.tripventory.shared.explore.ExploreAreaLink? = null,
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
    allowCandidatePreview: Boolean = platformIsDevEnvironment(),
    onQuickCapture: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
    albumKind: String? = null,
    albumCode: String? = null,
    onAlbumRouteChanged: ((String?, String?) -> Unit)? = null,
    onOpenPrivacySettings: (() -> Unit)? = null,
    evidenceReturnMemory: EvidenceReturnMemory? = null,
    onOpenEvidenceTarget: ((io.tripventory.shared.api.EvidenceTargetDto, EvidenceReturnContext) -> Unit)? = null,
    ledgerFlights: LedgerFlights? = null,
    airportCatalogueRefreshPending: Boolean = false,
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
    // A normal tab tap opens the hub at its top, not its legacy deep-link anchor.
    // External links to collections/countries keep their original anchor behavior.
    var collectionsEnteredByTab by remember(accountNamespace) { mutableStateOf(false) }
    LaunchedEffect(section) {
        if (section != ExploreSection.COLLECTIONS.routeSegment) collectionsEnteredByTab = false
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
    val disconnected by io.tripventory.compose.OfflineMode.disconnected.collectAsState()
    var pilotAccess by remember(accountNamespace, api, allowCandidatePreview) { mutableStateOf(false) }
    LaunchedEffect(accountNamespace, api, allowCandidatePreview, disconnected) {
        pilotAccess = if (allowCandidatePreview && !disconnected) {
            io.tripventory.compose.cancellableRunCatching { api.candidatePilotAccess() }.getOrNull() == true
        } else {
            false
        }
    }
    val canOpenCandidatePreview = shouldExposeCandidatePreview(allowCandidatePreview, pilotAccess)
    LaunchedEffect(quickCapture) {
        if (quickCapture) {
            quickCheckInOpen = true
        }
    }
    val showQuickCheckIn = selectedSection == ExploreSection.MAP && (quickCheckInOpen || quickCapture)

    fun selectSection(target: ExploreSection) {
        collectionsEnteredByTab = target == ExploreSection.COLLECTIONS
        focusManager.clearFocus(force = true)
        quickCheckInOpen = false
        candidatePreviewOpen = false
        if (target != ExploreSection.MAP) {
            openedSections = openedSections + target
        }
        selectedSection = target
        onSectionChanged?.invoke(target.routeSegment)
    }

    val compactHeader = onQuickCapture != null || onOpenSettings != null
    Column(verticalArrangement = Arrangement.spacedBy(if (compactHeader) 6.dp else 10.dp)) {
        val tabsRow: @Composable (Modifier) -> Unit = { tabModifier ->
            BoxWithConstraints(modifier = tabModifier) {
                val compactTabs = compactHeader || maxWidth < 400.dp
                PrimaryScrollableTabRow(
                    selectedTabIndex = selectedSection.ordinal,
                    containerColor = MaterialTheme.colorScheme.background,
                    edgePadding = 0.dp,
                    minTabWidth = if (compactTabs) 48.dp else 90.dp,
                    divider = {
                        if (!compactHeader) {
                            androidx.compose.material3.HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    ExploreSection.entries.forEach { tab ->
                        val label = when (tab) {
                            ExploreSection.MAP -> strings.text(UiTextWorld.EXPLORE_TAB_MAP)
                            ExploreSection.LEDGER -> strings.text(UiTextWorld.EXPLORE_TAB_LEDGER)
                            ExploreSection.COLLECTIONS -> strings.text(UiText.COLLECTIONS)
                            ExploreSection.VISITS -> strings.text(UiTextWorld.VISIT_HISTORY)
                            ExploreSection.ALBUM -> strings.text(UiTextWorld.EXPLORE_TAB_ALBUM)
                        }
                        val tag = Modifier.testTag("explore-tab-${tab.name.lowercase()}")
                        if (compactTabs) {
                            // Let the label set its intrinsic width instead of reserving 90 dp
                            // for every tab. Keep the Material tab semantics and 48 dp target.
                            // Larger text and translations can still scroll horizontally.
                            Tab(
                                selected = selectedSection == tab,
                                onClick = { selectSection(tab) },
                                modifier = tag.heightIn(min = 48.dp),
                            ) {
                                Text(
                                    label,
                                    // Preserve the full final 48 dp target on 360 dp phones.
                                    modifier = Modifier.padding(horizontal = 3.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        } else {
                            Tab(
                                selected = selectedSection == tab,
                                onClick = { selectSection(tab) },
                                modifier = tag,
                                text = { Text(label, maxLines = 1) },
                            )
                        }
                    }
                }
            }
        }
        if (compactHeader) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().testTag("explore-phone-header"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    tabsRow(Modifier.weight(1f))
                    onQuickCapture?.let { capture ->
                        IconButton(
                            onClick = capture,
                            modifier = Modifier.size(48.dp).testTag("global-quick-capture"),
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = strings.text(UiTextQuickCapture.TITLE))
                        }
                    }
                    onOpenSettings?.let { openSettings ->
                        IconButton(
                            onClick = openSettings,
                            modifier = Modifier.size(48.dp).testTag("navigation-options"),
                        ) {
                            Icon(Icons.Filled.Settings, contentDescription = strings.text(UiText.SETTINGS_TITLE))
                        }
                    }
                }
                androidx.compose.material3.HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                )
            }
        } else {
            tabsRow(Modifier.fillMaxWidth())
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
                airportCatalogue = airportCatalogue,
                readCache = readCache,
                offlineOutbox = offlineOutbox,
                accountNamespace = accountNamespace,
                countryPrefsVersion = countryPrefsVersion,
                active = true,
                initialAreaLink = areaLink,
                searchEditorObscured = searchEditorObscured,
                onOpenEntity = { id -> onOpenEntity?.invoke(id) },
                onCheckIn = { id -> (onCheckInPlace ?: onOpenEntity)?.invoke(id) },
                onOpenCandidatePreview = if (canOpenCandidatePreview) ({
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
                                    flights = ledgerFlights,
                                    airports = airportCatalogue,
                                    airportCatalogueRefreshPending = airportCatalogueRefreshPending,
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
                                    focusSegment = section.takeUnless {
                                        it == ExploreSection.COLLECTIONS.routeSegment && collectionsEnteredByTab
                                    },
                                    onOpenVisits = { selectSection(ExploreSection.VISITS) },
                                    onCountryMemories = { onSectionChanged?.invoke("country-memories") },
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
                                    evidenceReturnMemory = evidenceReturnMemory,
                                    onOpenEvidenceTarget = onOpenEvidenceTarget,
                                )
                                ExploreSection.VISITS -> VisitHistoryCard(
                                    api = api,
                                    offlineOutbox = offlineOutbox,
                                    accountNamespace = accountNamespace,
                                    active = tab == selectedSection,
                                    placeCatalogue = placeCatalogue,
                                    refreshOfflineQueue = refreshOfflineQueue,
                                )
                                ExploreSection.ALBUM -> io.tripventory.compose.explore.album.StampAlbumScreen(
                                    viewModel = exploreViewModel,
                                    api = api,
                                    placeCatalogue = placeCatalogue,
                                    readCache = readCache,
                                    offlineOutbox = offlineOutbox,
                                    accountNamespace = accountNamespace,
                                    countryPrefsVersion = countryPrefsVersion,
                                    active = tab == selectedSection,
                                    albumKind = albumKind,
                                    albumCode = albumCode,
                                    sharedStore = exploreStore,
                                    onAlbumRouteChanged = { kind, code ->
                                        onAlbumRouteChanged?.invoke(kind, code)
                                    },
                                    onOpenEntity = { id -> onOpenEntity?.invoke(id) },
                                    onOpenMapWithFilter = { scope, memberFilter ->
                                        when (scope.kind) {
                                            io.tripventory.compose.explore.album.AlbumScopeKind.SET ->
                                                exploreViewModel.applySystemSetScope(scope.normalizedCode, memberFilter)
                                            io.tripventory.compose.explore.album.AlbumScopeKind.COUNTRY ->
                                                exploreViewModel.applyAlbumCountryScope(scope.normalizedCode, memberFilter)
                                            io.tripventory.compose.explore.album.AlbumScopeKind.CONTINENT ->
                                                exploreViewModel.applyAlbumContinentScope(scope.normalizedCode, memberFilter)
                                        }
                                        selectSection(ExploreSection.MAP)
                                    },
                                    onOpenPrivacySettings = onOpenPrivacySettings,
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
