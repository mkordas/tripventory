package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
        /** Existing links still identify the widget or destination they originally addressed. */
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

@Composable
internal fun PlaceContent(
    api: TravelDataApi,
    airportCatalogue: AirportOfflineCatalogue,
    readCache: OfflineReadCache,
    offlineOutbox: OfflineOutbox,
    accountNamespace: String = "local",
    countryPrefsVersion: Int = 0,
    onOpenRoadTrips: (() -> Unit)? = null,
    onOpenFlights: (() -> Unit)? = null,
    onOpenFlight: ((String) -> Unit)? = null,
    section: ExploreSection,
    visitDraft: io.tripventory.compose.VisitDraft,
    visitSaveScope: kotlinx.coroutines.CoroutineScope,
    albumNavigationMemory: io.tripventory.compose.explore.album.AlbumNavigationMemory,
    focusSegment: String?,
    areaLink: io.tripventory.shared.explore.ExploreAreaLink? = null,
    onNavigate: (ExploreSection) -> Unit,
    onCountryMemories: () -> Unit,
    /** Opens the Collectible Entity Card (`#/explore/<id>`) for a place. */
    onOpenEntity: ((String) -> Unit)? = null,
    onCheckInPlace: ((String) -> Unit)? = null,
    exploreStore: ExploreStateStore? = null,
    onSearchEntity: ((String) -> Unit)? = onOpenEntity,
    pendingVisits: Int = 0,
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
    overviewDisclosures: OverviewDiscoveryDisclosures? = null,
    onOpenEvidenceTarget: ((io.tripventory.shared.api.EvidenceTargetDto, EvidenceReturnContext) -> Unit)? = null,
    ledgerFlights: LedgerFlights? = null,
    airportCatalogueRefreshPending: Boolean = false,
    refreshOfflineQueue: suspend () -> Unit,
) {
    val strings = LocalUiStrings.current
    val focusManager = LocalFocusManager.current
    val exploreViewModel = remember(accountNamespace) { ExploreViewModelStore.getOrCreate(accountNamespace) }
    fun selectSection(target: ExploreSection) {
        focusManager.clearFocus(force = true)
        onNavigate(target)
    }
    when (section) {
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
            active = true,
            sharedStore = exploreStore,
            onOpenEntity = { id -> onOpenEntity?.invoke(id) },
            onOpenVisits = { selectSection(ExploreSection.VISITS) },
            onOpenMapAtYear = { year ->
                exploreViewModel.openTimeMachineAt(year)
                selectSection(ExploreSection.MAP)
            },
        )
        ExploreSection.COLLECTIONS -> OverviewDiscovery(
            api = api,
            airportCatalogue = airportCatalogue,
            placeCatalogue = placeCatalogue,
            readCache = readCache,
            offlineOutbox = offlineOutbox,
            accountNamespace = accountNamespace,
            countryPrefsVersion = countryPrefsVersion,
            active = true,
            focusSegment = focusSegment,
            onOpenVisits = { selectSection(ExploreSection.VISITS) },
            onCountryMemories = onCountryMemories,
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
            overviewDisclosures = overviewDisclosures,
            onOpenEvidenceTarget = onOpenEvidenceTarget,
        )
        ExploreSection.VISITS -> VisitHistoryCard(
            draft = visitDraft,
            saveScope = visitSaveScope,
            api = api,
            offlineOutbox = offlineOutbox,
            accountNamespace = accountNamespace,
            active = true,
            readCache = readCache,
            pendingVisits = pendingVisits,
            exploreStore = exploreStore,
            requestFocus = quickCapture,
            onFocusHandled = onQuickCaptureHandled,
            placeCatalogue = placeCatalogue,
            refreshOfflineQueue = refreshOfflineQueue,
        )
        ExploreSection.ALBUM -> io.tripventory.compose.explore.album.StampAlbumScreen(
            navigationMemory = albumNavigationMemory,
            viewModel = exploreViewModel,
            api = api,
            placeCatalogue = placeCatalogue,
            readCache = readCache,
            offlineOutbox = offlineOutbox,
            accountNamespace = accountNamespace,
            countryPrefsVersion = countryPrefsVersion,
            active = true,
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
    if (section != ExploreSection.MAP) return

    var dealsOpen by remember(accountNamespace) { mutableStateOf(false) }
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
    val compactHeader = onQuickCapture != null || onOpenSettings != null
    Column(modifier = if (dealsOpen) LocalDealsViewport.current else Modifier,
        verticalArrangement = Arrangement.spacedBy(if (compactHeader) 6.dp else 10.dp)) {
        if (compactHeader) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().testTag("explore-phone-header"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(strings.text(UiText.NAV_EXPLORE), modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    if (!dealsOpen && !candidatePreviewOpen) IconButton(
                        onClick = { focusManager.clearFocus(force = true); dealsOpen = true },
                        modifier = Modifier.size(48.dp).testTag("explore-deals"),
                    ) { Icon(io.tripventory.compose.StatIcons.FlightTakeoff, strings.text("deals.title")) }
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
        }

        if (dealsOpen) {
            io.tripventory.compose.PlatformBackHandler(enabled = true) { dealsOpen = false }
            androidx.compose.runtime.key(accountNamespace) {
                DealsScreen(api, airportCatalogue, readCache, offlineOutbox, ledgerFlights, onOpenEntity,
                    placeCatalogue, exploreStore, onCheckInPlace, onOpenFlights, refreshOfflineQueue) { dealsOpen = false }
            }
            return@Column
        }
        if (!compactHeader && !candidatePreviewOpen) TextButton(
            onClick = { focusManager.clearFocus(force = true); dealsOpen = true },
            modifier = Modifier.testTag("explore-deals"),
        ) { Text(strings.text("deals.title")) }

        // Quick capture navigates directly to the Visits form. The Map never mounts a second editor.
        if (candidatePreviewOpen) {
            io.tripventory.compose.PlatformBackHandler(enabled = true) {
                focusManager.clearFocus(force = true)
                candidatePreviewOpen = false
            }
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
            ledgerFlights = ledgerFlights,
            refreshOfflineQueue = refreshOfflineQueue,
        )
    }
}
