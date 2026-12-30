package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import kotlin.math.roundToInt
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.explore.lens.AroundMeLensChip
import io.tripventory.compose.explore.lens.AroundMeResults
import io.tripventory.compose.explore.lens.AroundMeSession
import io.tripventory.compose.explore.lens.HuntLensBackLink
import io.tripventory.compose.explore.lens.huntLensCounts
import io.tripventory.compose.explore.lens.SurpriseMe
import io.tripventory.compose.explore.lens.aroundMeZoom
import io.tripventory.compose.explore.lens.uncollectedPlaceIds
import io.tripventory.compose.OneShotLocationResult
import io.tripventory.compose.rememberOneShotLocation
import io.tripventory.compose.explore.lens.DreamMapLens
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.explore.ExploreAreaLink
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** A small minimum leaves a usable map with expanded filters; the outer list may then scroll. */
internal fun exploreWidePaneHeight(routeContentHeight: Dp?, windowHeight: Dp, precedingContent: Dp, boundedHeight: Dp?): Dp {
    if (routeContentHeight == null && boundedHeight != null) return boundedHeight.coerceAtMost(1140.dp)
    val desired = ((routeContentHeight ?: windowHeight) - precedingContent).coerceIn(320.dp, 1140.dp)
    return if (boundedHeight != null) minOf(desired, boundedHeight) else desired
}

/**
 * Primary map-first Explore experience (`TV-808`):
 * - Wide screens: interactive ATLAS map beside the synchronized counter + place list pane.
 * - Phone screens: interactive map with a three-stop draggable/expandable sheet (`PEEK` / `HALF` / `FULL`).
 * - Full-list mode works with the map hidden and exposes unmapped places cleanly.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExploreMapScreen(
    viewModel: ExploreViewModel,
    api: TravelDataApi,
    placeCatalogue: PlaceOfflineCatalogue?,
    airportCatalogue: AirportOfflineCatalogue? = null,
    readCache: OfflineReadCache,
    offlineOutbox: OfflineOutbox,
    accountNamespace: String,
    countryPrefsVersion: Int,
    active: Boolean,
    onOpenEntity: (String) -> Unit,
    onCheckIn: (String) -> Unit,
    initialAreaLink: ExploreAreaLink? = null,
    searchEditorObscured: Boolean = false,
    refreshOfflineQueue: suspend () -> Unit = {},
    sharedStore: ExploreStateStore? = null,
    onOpenCandidatePreview: (() -> Unit)? = null,
    visitSaveScope: kotlinx.coroutines.CoroutineScope,
    onVisitsChanged: () -> Unit = {},
    wideRouteContentHeight: Dp? = null,
    ledgerFlights: LedgerFlights? = null,
) {
    val strings = LocalUiStrings.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val rawUiState by viewModel.uiState.collectAsState()
    val exploreStore = remember(sharedStore, accountNamespace, api, readCache, offlineOutbox) {
        sharedStore ?: ExploreStateStore(accountNamespace, api, readCache, offlineOutbox)
    }
    val observedExploreSnapshot by exploreStore.snapshot.collectAsState()
    val exploreSnapshot = exploreStore.snapshot.value.let { if (it == observedExploreSnapshot) observedExploreSnapshot else it }
    val disconnected by OfflineMode.disconnected.collectAsState()
    val countryFrame = io.tripventory.compose.privateHistoryFrame(readCache, exploreCountryProjectionKeys)
    var countryProjection by remember(viewModel, readCache, accountNamespace) {
        mutableStateOf<io.tripventory.compose.PrivateHistoryProjection<CountryProgressDto>?>(null)
    }
    val visibleCountryProgress = if (countryFrame.denied) null
        else countryProjection?.visible(readCache, exploreCountryProjectionKeys)
    val uiState = remember(rawUiState, visibleCountryProgress, exploreSnapshot) {
        rawUiState.withVisibleExploreSnapshot(exploreSnapshot).withCountryProjection(visibleCountryProgress)
    }
    val editorial by viewModel.editorial.collectAsState()
    // The basic catalogue is useful immediately, but the count is final only after the
    // validated edition, editorial additions and personal progress have all arrived.
    val countSourcesReady = uiState.catalogueFresh && editorial.loaded && !editorial.loading &&
        !editorial.failed && uiState.stateKnown && !uiState.statusFilterPending && !uiState.stateSnapshot.editionMismatch
    LaunchedEffect(active, api, disconnected) {
        if (active && !disconnected) viewModel.loadEditorialSights(api)
    }
    val hasPublishedScores = remember(uiState.catalogue) { uiState.catalogue?.places?.any { it.publishedScore != null } == true }

    var storeInitialized by remember(exploreStore) { mutableStateOf(false) }
    LaunchedEffect(exploreSnapshot, storeInitialized) {
        if (storeInitialized || exploreSnapshot.freshness == ExploreFreshness.AUTHORIZATION_DENIED) {
            viewModel.updateExploreSnapshot(exploreSnapshot)
        }
    }

    var filterBarVisible by remember(viewModel) { mutableStateOf(false) }
    val filterToggleFocus = remember { FocusRequester() }

    LaunchedEffect(placeCatalogue, strings.language.code, active, disconnected) {
        if (active) {
            viewModel.loadCatalogue(placeCatalogue, strings.language.code)
        }
    }

    var flightWindow by remember(accountNamespace) { mutableStateOf<WindowSession?>(null) }
    val inFlightWindow = flightWindow != null
    LaunchedEffect(placeCatalogue, active, uiState.cityLayerVisible, inFlightWindow, uiState.catalogue?.version) {
        if (active && (uiState.cityLayerVisible || inFlightWindow)) {
            viewModel.loadCityLayer(placeCatalogue, forWindow = inFlightWindow)
        }
    }
    val airportRevision = airportCatalogue?.revision?.collectAsState()?.value ?: 0L
    LaunchedEffect(airportCatalogue, active, uiState.airportLayerVisible, airportRevision) {
        if (active && uiState.airportLayerVisible) {
            viewModel.loadAirportLayer(airportCatalogue)
        }
    }

    LaunchedEffect(exploreStore, active, countryPrefsVersion, uiState.catalogue?.version, disconnected) {
        if (active) {
            val edition = uiState.catalogue?.version
            if (exploreStore.snapshot.value.serverRevision == null) exploreStore.loadCached(expectedCatalogueEdition = edition)
            storeInitialized = true
            if (!disconnected) exploreStore.refresh(expectedCatalogueEdition = edition)
        }
    }
    LaunchedEffect(active, uiState.timeMachineActive, exploreSnapshot.historyRevision, disconnected) {
        if (active && !disconnected && uiState.timeMachineActive && exploreSnapshot.historyRevision != null) exploreStore.ensureFullHistory()
    }

    var visitRevision by remember(accountNamespace) { mutableIntStateOf(0) }
    // Other account surfaces can revalidate this scope. Rehydrate only the stamped local copy
    // on a revocation/grant transition; do not start a new network read or retry a denial here.
    LaunchedEffect(readCache, viewModel, accountNamespace, active, countryPrefsVersion, strings.language.code,
        countryFrame.key, countryFrame.denied) {
        if (!active) return@LaunchedEffect
        if (countryFrame.denied || readCache.privateReadDenied(OfflineReadCache.KEY_COUNTRIES_PROGRESS)) {
            countryProjection = null
        } else if (countryProjection?.visible(readCache, exploreCountryProjectionKeys) == null) {
            cachedExploreCountryProjection(readCache)?.let { countryProjection = it }
        }
    }

    LaunchedEffect(api, readCache, accountNamespace, countryPrefsVersion, strings.language.code, active, disconnected, visitRevision) {
        if (!active) return@LaunchedEffect
        if (disconnected || OfflineMode.disconnected.value) return@LaunchedEffect
        val fresh = refreshExploreCountryProjection(readCache) { api.countriesProgress() }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (fresh?.visible(readCache, exploreCountryProjectionKeys) != null) countryProjection = fresh
        else if (countryProjection?.visible(readCache, exploreCountryProjectionKeys) == null) countryProjection = null
    }

    val openEntity: (String) -> Unit = { id ->
        focusManager.clearFocus(force = true)
        viewModel.selectPlace(id)
        onOpenEntity(id)
    }
    val actionSession = remember(exploreStore, scope, visitSaveScope, exploreSnapshot.accessEpoch()) {
        ExploreActionSession(exploreStore, scope, visitSaveScope)
    }
    actionSession.onBeen = visit@{ id ->
        if (OfflineMode.disconnected.value) { actionSession.quickVisitUnavailableOffline(); return@visit }
        // Bind before the coroutine starts; a later login cannot inherit this click or its retry.
        val stamp = readCache.privateReadRevocations.value
        val keys = listOf(OfflineReadCache.KEY_VISIT_TIMELINE, OfflineReadCache.KEY_EXPLORE_STATE)
        val scopedApi = api.forExploreQuickVisit(accountNamespace) {
            val current = readCache.privateReadRevocations.value
            keys.all { stamp.currentFor(current, it) && !readCache.privateReadDenied(it) }
        }
        actionSession.launchVisit {
            actionSession.quickVisit(id, scopedApi, onReconciled = { visitRevision++ }) {
                if (viewModel.uiState.value.timeMachineActive) QuickVisitResult.CHOICE_REQUIRED
                else markFirstExploreVisit(requireNotNull(scopedApi), id, { target ->
                    if (scope.coroutineContext[kotlinx.coroutines.Job]?.isActive == true) onCheckIn(target)
                }) { onVisitsChanged() }
            }
        }
    }
    actionSession.afterChange = refreshOfflineQueue
    LaunchedEffect(uiState.timeMachineActive) {
        if (uiState.timeMachineActive) actionSession.stopSelecting()
    }

    var aroundMeSession by remember(accountNamespace) { mutableStateOf<AroundMeSession?>(null) }
    var aroundMeSessionCounter by remember(accountNamespace) { mutableIntStateOf(0) }
    val oneShotLocation = rememberOneShotLocation()
    LaunchedEffect(accountNamespace, active, aroundMeSession?.id) {
        val session = aroundMeSession ?: return@LaunchedEffect
        if (!active || session.origin != null) return@LaunchedEffect
        val pending = CompletableDeferred<OneShotLocationResult>()
        val cancel = oneShotLocation { pending.complete(it) }
        val result = try {
            withTimeoutOrNull(12_000L) { pending.await() }
        } finally {
            cancel()
        }
        if (aroundMeSession?.id != session.id) return@LaunchedEffect
        val sample = result?.sample
        val origin = sample?.let { GeoPoint(it.latitude, it.longitude) }
        val currentRadiusIndex = aroundMeSession?.radiusIndex ?: session.radiusIndex
        aroundMeSession = session.copy(
            origin = origin ?: viewModel.camera.center,
            locationResolved = origin != null,
            radiusIndex = currentRadiusIndex,
        )
        if (origin != null) {
            viewModel.markLocationDerivedCenter()
            viewModel.camera.moveTo(origin, aroundMeZoom(currentRadiusIndex))
            viewModel.onMapSettled(viewModel.camera.visibleBounds, viewModel.camera.integerZoom)
        }
    }

    fun toggleAroundMeLens() {
        focusManager.clearFocus(force = true)
        val current = aroundMeSession
        if (current == null) {
            if (uiState.dreamMapActive) viewModel.toggleDreamMapLens()
            aroundMeSessionCounter += 1
            aroundMeSession = AroundMeSession(id = aroundMeSessionCounter)
        } else {
            aroundMeSession = null
        }
    }

    fun setAroundMeRadius(radiusIndex: Int) {
        val current = aroundMeSession ?: return
        val updated = current.withRadius(radiusIndex, viewModel.camera.center.takeUnless { uiState.mapHidden })
        aroundMeSession = updated
        val origin = updated.origin
        if (origin != null && !uiState.mapHidden) {
            if (updated.locationResolved) viewModel.markLocationDerivedCenter()
            viewModel.camera.moveTo(origin, aroundMeZoom(radiusIndex))
            viewModel.onMapSettled(viewModel.camera.visibleBounds, viewModel.camera.integerZoom)
        }
    }

    val knownPlaceState = uiState.effectiveExploreState.takeIf { uiState.stateKnown }
    val surpriseCandidates = remember(uiState.catalogue?.index, uiState.query.filter, knownPlaceState) {
        uncollectedPlaceIds(uiState.catalogue?.index, uiState.query.filter, knownPlaceState)
    }
    val surpriseSeed = remember(accountNamespace, uiState.catalogue?.version) {
        accountNamespace.hashCode() * 31 + uiState.catalogue?.version.orEmpty().hashCode()
    }

    val mapSearchLabel = strings.text(UiTextWorld.EXPLORE_MAP_SEARCH_LABEL)
    var sortMenuExpanded by remember(viewModel) { mutableStateOf(false) }
    var shareDialogOpen by remember(accountNamespace) { mutableStateOf(false) }
    var nextTripDialogOpen by remember(accountNamespace) { mutableStateOf(false) }
    var lastAppliedAreaLink by remember(accountNamespace) { mutableStateOf<ExploreAreaLink?>(null) }
    // The editor owns text and selection. Replaying a model echo can overwrite newer IME
    // input and apply an obsolete selection to the replacement text on Web.
    val queryState = remember(viewModel) {
        TextFieldState(initialText = viewModel.uiState.value.query.filter.queryText.orEmpty())
    }
    LaunchedEffect(initialAreaLink, viewModel, accountNamespace) {
        if (initialAreaLink != null && initialAreaLink != lastAppliedAreaLink) {
            lastAppliedAreaLink = initialAreaLink
            aroundMeSession = null
            viewModel.applyAreaLink(initialAreaLink)
            val targetText = initialAreaLink.filter.queryText.orEmpty()
            if (queryState.text.toString() != targetText) {
                queryState.edit { replace(0, length, targetText) }
            }
        }
    }
    LaunchedEffect(queryState, viewModel) {
        snapshotFlow { queryState.text.toString() }.collect { emitted ->
            // Ignore an observation queued before a newer editor input or an explicit Clear/Undo.
            if (emitted == queryState.text.toString()) viewModel.setQueryText(emitted)
        }
    }
    fun clearSearchEditor() {
        focusManager.clearFocus(force = true)
        if (queryState.text.isNotEmpty()) queryState.edit { replace(0, length, "") }
    }
    val clearFilters = {
        viewModel.setQueryText(queryState.text.toString())
        clearSearchEditor()
        viewModel.clearFilters()
    }

    val dreamMapLabel = strings.text(UiTextWorld.EXPLORE_DREAM_MAP_LENS)
    val toggleDreamMap = {
        focusManager.clearFocus(force = true)
        if (!uiState.dreamMapActive) aroundMeSession = null
        viewModel.toggleDreamMapLens()
    }
    val searchField: @Composable (Modifier, Boolean, Boolean) -> Unit = { fieldModifier, compact, shortHint ->
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            modifier = fieldModifier.heightIn(min = 48.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 10.dp),
            ) {
                if (!compact || queryState.text.isEmpty()) Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(19.dp),
                )
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (queryState.text.isEmpty()) {
                        Text(
                            text = if (shortHint) strings.text(UiTextWorld.EXPLORE_MAP_SEARCH_COMPACT) else mapSearchLabel,
                            modifier = Modifier.testTag("explore-search-placeholder"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    ExploreSingleLineSearchField(
                        state = queryState,
                        label = mapSearchLabel,
                        testTag = "explore-omni-search",
                        webEditorVisible = active && !searchEditorObscured && !sortMenuExpanded && !shareDialogOpen && !nextTripDialogOpen,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (queryState.text.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            clearSearchEditor()
                            viewModel.setQueryText("")
                        },
                        modifier = Modifier.size(48.dp).testTag("explore-search-clear"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Clear,
                            contentDescription = strings.text(UiTextWorld.UNESCO_CLEAR),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }

    // The native editor and its logical text/selection state move between the
    // three responsive toolbar layouts instead of recreating an HTML input.
    val currentSearchField by rememberUpdatedState(searchField)
    val movableSearchField = remember {
        movableContentOf<Modifier, Boolean, Boolean> { modifier, compact, shortHint ->
            currentSearchField(modifier, compact, shortHint)
        }
    }

    val activeFilterCount = listOf(
        uiState.query.filter.status != io.tripventory.shared.explore.ExploreStatusFilter.ALL,
        uiState.query.filter.unescoKinds.isNotEmpty(),
        uiState.query.filter.categories.isNotEmpty(),
        uiState.query.filter.rarities.isNotEmpty(),
        uiState.query.filter.setCodes.isNotEmpty(),
        uiState.query.filter.countryIso3.isNotEmpty(),
        uiState.query.filter.continentCodes.isNotEmpty(),
        uiState.query.filter.minimumScoreHundredths != null,
        uiState.query.filter.topScoreCount != null,
        uiState.query.filter.ids.isNotEmpty(),
        !uiState.query.filter.queryText.isNullOrBlank(),
        uiState.query.filter.bestInMonth != null,
        uiState.query.filter.detourLevels.isNotEmpty(),
        uiState.query.filter.stepFreeOnly,
        uiState.query.filter.excludeHighCrowdRisk,
    ).count { it }
    val phoneBadgeCount = explorePhoneControlBadgeCount(
        activeFilterCount = activeFilterCount,
        sort = uiState.query.sort,
        mapHidden = uiState.mapHidden,
        cityLayerVisible = uiState.cityLayerVisible,
        densityVisible = uiState.densityVisible,
        airportLayerVisible = uiState.airportLayerVisible,
        dreamMapActive = uiState.dreamMapActive,
        timeMachineActive = uiState.timeMachineActive,
    )

    val lensActions: @Composable () -> Unit = {
        AroundMeLensChip(
            selected = aroundMeSession != null,
            compact = true,
            onToggle = { toggleAroundMeLens() },
        )
        ExploreTimeMachineToggle(
            active = uiState.timeMachineActive,
            compact = true,
            onToggle = {
                focusManager.clearFocus(force = true)
                viewModel.setTimeMachineActive(!uiState.timeMachineActive)
            },
        )
        SurpriseMe(
            candidateIds = surpriseCandidates,
            seed = surpriseSeed,
            compact = true,
            onSelectPlace = { id -> viewModel.selectPlaceAndCenter(id) },
        )
    }

    val openFlightMode: () -> Unit = {
        aroundMeSession = null
        focusManager.clearFocus(force = true)
        viewModel.setMapHidden(false)
        viewModel.setSheetStop(ExploreSheetStop.PEEK)
        if (uiState.timeMachineActive) viewModel.setTimeMachineActive(false)
        if (uiState.dreamMapActive) viewModel.toggleDreamMapLens()
        filterBarVisible = false
        flightWindow = WindowSession()
    }
    val foldedControls: @Composable (Boolean) -> Unit = { includeTimeMachine ->
        ExploreSortMenu(
            selected = uiState.query.sort,
            onSelect = viewModel::setSort,
            expanded = sortMenuExpanded,
            onExpandedChange = { sortMenuExpanded = it },
            hasPublishedScores = hasPublishedScores,
        )
        ExploreChip(
            selected = uiState.mapHidden,
            onClick = {
                focusManager.clearFocus(force = true)
                viewModel.setMapHidden(!uiState.mapHidden)
            },
            label = {
                Text(
                    strings.text(if (uiState.mapHidden) UiTextWorld.EXPLORE_SHOW_MAP else UiTextWorld.EXPLORE_FULL_LIST)
                )
            },
            modifier = Modifier.heightIn(min = 48.dp).testTag("explore-toggle-map"),
        )
        ExploreChip(
            selected = uiState.query.filter.unescoKinds.isNotEmpty(),
            onClick = { viewModel.toggleUnescoBarVisible() },
            label = {
                val activeCount = uiState.query.filter.unescoKinds.size
                val base = strings.text(UiTextWorld.EXPLORE_UNESCO_FILTER)
                Text(if (activeCount > 0) "$base · $activeCount" else base)
            },
            modifier = Modifier.heightIn(min = 48.dp).testTag("explore-unesco-filter-toggle"),
        )
        ExploreLayers(
            cityCount = uiState.cityLayerPoints.size.takeIf { uiState.cityLayerVersion == uiState.catalogue?.version && uiState.cityLayerVersion != null },
            cityLayerVisible = uiState.cityLayerVisible,
            onToggleCities = viewModel::setCityLayerVisible,
            densityVisible = uiState.densityVisible,
            zoom = viewModel.camera.integerZoom,
            onToggleDensity = viewModel::setDensityVisible,
            airportCount = uiState.airportLayerPoints.size.takeIf { uiState.airportLayerVersion == airportRevision },
            airportLoading = uiState.airportLayerLoading,
            airportUnavailable = uiState.airportLayerUnavailable,
            airportLayerVisible = uiState.airportLayerVisible,
            onToggleAirports = viewModel::setAirportLayerVisible,
        )
        io.tripventory.compose.explore.lens.NextTripChip(onDialogVisibilityChanged = { nextTripDialogOpen = it })
        ExploreChip(
            selected = uiState.dreamMapActive,
            onClick = toggleDreamMap,
            label = { Text(dreamMapLabel) },
            modifier = Modifier.heightIn(min = 48.dp).testTag("explore-dream-map-toggle"),
        )
        if (includeTimeMachine) {
            ExploreTimeMachineToggle(
                active = uiState.timeMachineActive,
                compact = false,
                onToggle = {
                    focusManager.clearFocus(force = true)
                    viewModel.setTimeMachineActive(!uiState.timeMachineActive)
                },
            )
        }
        ExploreShareButton(
            onClick = { shareDialogOpen = true },
        )
        onOpenCandidatePreview?.let { openPreview ->
            TextButton(
                onClick = openPreview,
                modifier = Modifier.testTag("explore-candidate-preview-toggle"),
            ) {
                androidx.compose.foundation.text.selection.DisableSelection {
                    Text(strings.text(UiTextWorld.EXPLORE_PREVIEW_TITLE))
                }
            }
        }
    }

    val toolbarChips: @Composable () -> Unit = {
        ExploreFilterToggle(
            activeCount = activeFilterCount,
            expanded = filterBarVisible,
            onToggle = {
                filterToggleFocus.requestFocus()
                filterBarVisible = !filterBarVisible
            },
            modifier = Modifier.focusRequester(filterToggleFocus),
        )
        foldedControls(false)
    }

    val handoffFrame = io.tripventory.compose.privateHistoryFrame(readCache, handoffPrivateScopes)
    val handoffStamp = readCache.privateReadRevocations.value
    val handoffCandidates = remember(ledgerFlights) { ledgerFlights?.handoffCandidates() }
    val handoffPack = readCache.flightPackAccess.collectAsState().value
    val handoffJourneyScopes = handoffCandidates.orEmpty().map { OfflineReadCache.flightJourneyReadScope(it.id) }
    val handoffJourneyFrame = io.tripventory.compose.privateHistoryFrame(readCache, handoffJourneyScopes)
    val handoffSource: (suspend () -> List<io.tripventory.shared.flight.preview.HandoffRoute>)? =
        remember(accountNamespace, readCache, airportCatalogue, airportRevision, placeCatalogue, uiState.catalogue?.version,
            strings.language.code, handoffCandidates, handoffFrame.key, handoffFrame.denied, handoffJourneyFrame.key, handoffPack) {
            handoffCandidates?.takeIf { handoffReadCurrent(readCache, handoffStamp) && !handoffFrame.denied }?.let { candidates ->
                suspend {
                    if (!handoffReadCurrent(readCache, handoffStamp)) emptyList()
                    else loadHandoffRoutes(readCache, airportCatalogue, placeCatalogue, strings.language.code, candidates)
                        .takeIf { handoffReadCurrent(readCache, handoffStamp) }.orEmpty()
                }
            }
        }
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    var mapScreenTopPx by remember { mutableIntStateOf(0) }
    var chromeTopPx by remember { mutableIntStateOf(0) }
    androidx.compose.runtime.CompositionLocalProvider(LocalWindow provides flightWindow) {
    Column(
        // Parent-relative offsets represent tabs and toolbar, never the outer list's scroll offset.
        modifier = Modifier.fillMaxWidth().testTag("explore-map-screen").onGloballyPositioned {
            mapScreenTopPx = it.positionInParent().y.roundToInt()
        },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (uiState.stateSnapshot.freshness == ExploreFreshness.AUTHORIZATION_DENIED) {
            Row(Modifier.fillMaxWidth().testTag("explore-access-retry"), verticalAlignment = Alignment.CenterVertically) {
                Text(strings.text(UiTextWorld.EXPLORE_STATE_ACCESS_UNAVAILABLE), modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { scope.launch { exploreStore.refresh() } }, enabled = !disconnected) {
                    Text(strings.text(UiText.STATE_RETRY))
                }
            }
        }
        val window = flightWindow
        if (window != null && active) {
            WindowPanel(window, oneShotLocation, readCache, uiState.catalogue?.index, { point ->
                viewModel.markLocationDerivedCenter()
                viewModel.camera.frameWindow(point, window.selected?.hit?.matchedPoint)
                viewModel.onMapSettled(viewModel.camera.visibleBounds, viewModel.camera.integerZoom)
            }, openEntity, { flightWindow = null }, handoffSource = handoffSource)
        } else BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            // Switch to the two-row desktop layout before it squeezes the search editor out of the toolbar.
            val wideToolbar = (if (onOpenCandidatePreview == null) 1560.dp else 1800.dp) +
                if (io.tripventory.compose.explore.lens.LocalTripSources.current?.planned?.isNotEmpty() == true) 180.dp else 0.dp
            val phoneChrome = maxWidth < 840.dp
            // A narrow toolbar may still have enough room for the full hint.
            val shortSearchHint = maxWidth < 520.dp * fontScale
            if (phoneChrome) {
                // Single phone chrome row above the map: search, locate, shuffle and folded controls (TV-1022 D3).
                Row(
                    modifier = Modifier.fillMaxWidth().testTag("explore-phone-toolbar"),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    movableSearchField(Modifier.weight(1f), true, shortSearchHint)
                    AroundMeLensChip(
                        selected = aroundMeSession != null,
                        compact = true,
                        onToggle = { toggleAroundMeLens() },
                    )
                    SurpriseMe(
                        candidateIds = surpriseCandidates,
                        seed = surpriseSeed,
                        compact = true,
                        onSelectPlace = { id -> viewModel.selectPlaceAndCenter(id) },
                    )
                    ExploreFilterToggle(
                        activeCount = phoneBadgeCount,
                        expanded = filterBarVisible,
                        compact = true,
                        onToggle = {
                            filterToggleFocus.requestFocus()
                            filterBarVisible = !filterBarVisible
                        },
                        modifier = Modifier.focusRequester(filterToggleFocus),
                    )
                }
            } else if (maxWidth >= wideToolbar * fontScale) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    movableSearchField(Modifier.weight(1f), false, false)
                    lensActions()
                    toolbarChips()
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        movableSearchField(Modifier.weight(1f), true, shortSearchHint)
                        lensActions()
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        toolbarChips()
                    }
                }
            }
        }

        if (uiState.query.filter.ids.isNotEmpty()) {
            HuntLensBackLink(
                count = huntLensCounts(uiState.viewportResult).total,
                onBack = {
                    focusManager.clearFocus(force = true)
                    viewModel.closeHuntLens()?.let { restored ->
                        queryState.edit { replace(0, length, restored) }
                    }
                },
            )
        }

        aroundMeSession?.takeIf { it.locationResolved }?.origin?.let { SolarStrip(it) }
        if (uiState.timeMachineActive) {
            ExploreTimeMachineBar(
                uiState = uiState,
                onYearChange = viewModel::setTimeMachineYear,
                onClose = { viewModel.setTimeMachineActive(false) },
                onRetryHistory = { scope.launch { exploreStore.ensureFullHistory(forceRetry = true) } },
            )
        }

        if (uiState.unescoBarVisible) {
            val unescoCounts = remember(
                uiState.catalogue,
                uiState.query,
                uiState.isGlobalListScope,
                uiState.effectiveExploreState,
            ) {
                viewModel.unescoKindCounts()
            }
            UnescoKindFilterBar(
                counts = unescoCounts,
                selected = uiState.query.filter.unescoKinds,
                onSelection = { kinds ->
                    if (kinds.isEmpty()) focusManager.clearFocus(force = true)
                    viewModel.setUnescoKinds(kinds)
                },
                compact = true,
            )
        }

        if (filterBarVisible || uiState.hasActiveFilters) {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val compactFilters = maxWidth < 840.dp
                if (filterBarVisible) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (compactFilters) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth().testTag("explore-phone-filter-sheet-controls"),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                foldedControls(true)
                            }
                        }
                        if (editorial.loading && !editorial.loaded) {
                            Text(strings.text(UiTextWorld.SIGHT_SCORE_LOADING), modifier = Modifier.testTag("editorial-sights-loading"))
                        }
                        if (editorial.failed) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(strings.text(UiTextWorld.SIGHT_SCORE_LOAD_FAILED), modifier = Modifier.weight(1f))
                                TextButton(
                                    onClick = { scope.launch { viewModel.loadEditorialSights(api, forceRefresh = true) } },
                                    modifier = Modifier.testTag("editorial-sights-retry"),
                                ) { Text(strings.text(UiText.STATE_RETRY)) }
                            }
                        }
                        ExploreFilterBar(
                            catalogue = uiState.catalogue,
                            filter = uiState.query.filter,
                            onStatusChange = viewModel::setStatus,
                            onToggleCategory = viewModel::toggleCategory,
                            onToggleRarity = viewModel::toggleRarity,
                            onToggleSet = viewModel::toggleSet,
                            onToggleCountry = viewModel::toggleCountry,
                            onToggleContinent = viewModel::toggleContinent,
                            onClear = clearFilters,
                            onCompactFacetDone = if (compactFilters) {
                                {
                                    filterToggleFocus.requestFocus()
                                    filterBarVisible = false
                                }
                            } else null,
                        )
                        ExploreExperienceFilterStrip(
                            filter = uiState.query.filter,
                            onBestInMonth = viewModel::setBestInMonth,
                            onToggleDetour = viewModel::toggleTopDetourWorthiness,
                            onToggleStepFree = viewModel::toggleStepFreeOnly,
                            onToggleExcludeHighCrowdRisk = viewModel::toggleExcludeHighCrowdRisk,
                        )
                        if (uiState.stateKnown) {
                            TextButton(
                                onClick = { viewModel.applyScoreShortcut(ExploreScoreShortcut.HIDDEN_GEMS) },
                                modifier = Modifier.testTag("explore-hidden-gems"),
                            ) { Text(strings.text(UiTextWorld.SIGHT_SCORE_HIDDEN_GEMS)) }
                        }
                        if (hasPublishedScores || uiState.query.filter.minimumScoreHundredths != null || uiState.query.filter.topScoreCount != null) {
                            CanonicalScoreTools(
                                uiState = uiState, accountNamespace = accountNamespace,
                                webEditorVisible = active && !searchEditorObscured && !sortMenuExpanded && !shareDialogOpen && !nextTripDialogOpen,
                                onMinimum = viewModel::setMinimumScore,
                                onTop = viewModel::setTopScoreCount,
                                onShortcut = viewModel::applyScoreShortcut,
                                onOpen = openEntity,
                            )
                        }
                        // On wide screens the toolbar stays open after applying a facet. Keep
                        // selected names visible alongside the counts without repeating Clear.
                        if (!compactFilters) ExploreCompactFilterSummary(uiState.query.filter)
                    }
                } else {
                    ExploreCompactFilterSummary(uiState.query.filter, onClear = clearFilters)
                }
            }
        }

        if (uiState.canUndoFilterClear) {
            TextButton(
                onClick = {
                    val currentText = queryState.text.toString()
                    // New actual typing wins even if its snapshotFlow emission has not arrived.
                    if (currentText.isNotBlank()) viewModel.setQueryText(currentText)
                    viewModel.undoFilterClear()?.let { restored ->
                        queryState.edit { replace(0, length, restored) }
                    }
                },
                modifier = Modifier.heightIn(min = 48.dp).testTag("explore-undo-filter-clear"),
            ) { Text(strings.text(UiTextWorld.EXPLORE_FILTER_RESTORE)) }
        }

        val retryLoad: () -> Unit = {
            scope.launch {
                viewModel.loadCatalogue(placeCatalogue, strings.language.code, forceRefresh = true)
                viewModel.loadCityLayer(placeCatalogue)
            }
        }

        // Don't expose live Want/Been actions on a historical map snapshot.
        CompositionLocalProvider(LocalExploreActions provides actionSession.takeUnless { uiState.timeMachineActive }) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth().onGloballyPositioned {
            chromeTopPx = it.positionInParent().y.roundToInt()
        }) {
            val wide = maxWidth >= 840.dp
            val density = LocalDensity.current
            val windowHeight = with(density) {
                androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height.toDp()
            }
            val precedingContent = with(density) { (mapScreenTopPx + chromeTopPx).toDp() }
            val paneHeight = exploreWidePaneHeight(
                wideRouteContentHeight, windowHeight, precedingContent,
                maxHeight.takeIf { constraints.hasBoundedHeight },
            )
            if (wide) {
                if (uiState.mapHidden) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
                        modifier = Modifier.fillMaxWidth().height(paneHeight).testTag("explore-full-list-mode"),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxSize().padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            ExploreCounterLine(
                                countSourcesReady = countSourcesReady,
                                nearbyScope = aroundMeSession != null,
                                counts = uiState.viewportResult.counts,
                                unmappedCount = uiState.viewportResult.unmappedCounts.total,
                                isGlobalScope = true,
                                stateKnown = uiState.stateKnown,
                                statusFilterPending = uiState.statusFilterPending,
                                showingUnmapped = false,
                                onToggleUnmapped = {},
                                showBulkSelect = !uiState.stateSnapshot.editionMismatch,
                            )
                            val aroundSession = aroundMeSession
                            if (aroundSession != null) {
                                AroundMeResults(
                                    session = aroundSession,
                                    index = uiState.catalogue?.index,
                                    filter = uiState.query.filter,
                                    state = uiState.effectiveExploreState,
                                    stateKnown = uiState.stateKnown,
                                    onRadiusChange = { setAroundMeRadius(it) },
                                    onSelectPlace = viewModel::selectPlaceAndCenter,
                                    onOpenPlace = openEntity,
                                    modifier = Modifier.weight(1f),
                                )
                            } else {
                                ExploreSynchronizedList(
                                    uiState = uiState,
                                    viewModel = viewModel,
                                    onOpenEntity = openEntity,
                                    onRetryCatalogue = retryLoad,
                                    onClearFilters = clearFilters,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                } else {
                    val paired = maxWidth >= 1040.dp && fontScale <= 1.15f &&
                        uiState.query.filter.queryText.isNullOrBlank() && !uiState.showUnmapped &&
                        !uiState.huntLensActive && !uiState.dreamMapActive && aroundMeSession == null
                    val listWidth = if (paired) (maxWidth * .51f).coerceIn(560.dp, 740.dp)
                        else (maxWidth * .38f).coerceIn(320.dp, 460.dp)
                    val mapWidth = maxWidth - listWidth - 12.dp
                    Row(
                        modifier = Modifier.fillMaxWidth().height(paneHeight),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            ExploreInteractiveMapPane(
                                viewModel = viewModel,
                                uiState = uiState,
                                api = api,
                                active = active,
                                onOpenEntity = openEntity,
                                aroundMeSession = aroundMeSession,
                                onOpenFlightMode = openFlightMode,
                                dockPreview = (uiState.selectedPlaceId?.let { id ->
                                    uiState.catalogue?.index?.findById(id)?.componentCount
                                } ?: 0) > 1,
                                modifier = Modifier.fillMaxWidth().weight(1f),
                            )
                            if (paired && paneHeight >= 610.dp && paneHeight > mapWidth * .85f &&
                                !uiState.timeMachineActive && window == null
                            ) {
                                ExploreCategoryShortcuts(uiState, viewModel::toggleCategory)
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
                            modifier = Modifier.width(listWidth).fillMaxHeight(),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                ExploreCounterLine(
                                    compactBulkSelect = true,
                                    countSourcesReady = countSourcesReady,
                                    nearbyScope = aroundMeSession != null,
                                    counts = when {
                                        uiState.huntLensActive -> huntLensCounts(uiState.viewportResult)
                                        uiState.showUnmapped -> uiState.viewportResult.unmappedCounts
                                        else -> uiState.viewportResult.mappedCounts
                                    },
                                    unmappedCount = uiState.viewportResult.unmappedCounts.total,
                                    isGlobalScope = uiState.huntLensActive || uiState.showUnmapped,
                                    stateKnown = uiState.stateKnown,
                                    statusFilterPending = uiState.statusFilterPending,
                                    showingUnmapped = uiState.showUnmapped,
                                    onToggleUnmapped = { viewModel.setShowUnmapped(!uiState.showUnmapped) },
                                    showBulkSelect = !uiState.stateSnapshot.editionMismatch,
                                )
                                val aroundSession = aroundMeSession
                                if (aroundSession != null) {
                                    AroundMeResults(
                                        session = aroundSession,
                                        index = uiState.catalogue?.index,
                                        filter = uiState.query.filter,
                                        state = uiState.effectiveExploreState,
                                        stateKnown = uiState.stateKnown,
                                        onRadiusChange = { setAroundMeRadius(it) },
                                        onSelectPlace = viewModel::selectPlaceAndCenter,
                                        onOpenPlace = openEntity,
                                        modifier = Modifier.weight(1f),
                                    )
                                } else {
                                    ExploreSynchronizedList(
                                        paired = paired,
                                        uiState = uiState,
                                        viewModel = viewModel,
                                        onOpenEntity = openEntity,
                                        onRetryCatalogue = retryLoad,
                                        onClearFilters = clearFilters,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                PhoneExploreSheetLayout(
                    phoneRows = maxWidth >= 312.dp && fontScale <= 1.15f &&
                        uiState.query.filter.queryText.isNullOrBlank() && !uiState.mapHidden &&
                        !uiState.showUnmapped && !uiState.huntLensActive && !uiState.dreamMapActive &&
                        aroundMeSession == null,
                    windowHeightDp = windowHeight.value,
                    viewModel = viewModel,
                    uiState = uiState,
                    countSourcesReady = countSourcesReady,
                    api = api,
                    active = active,
                    onOpenEntity = openEntity,
                    onRetryCatalogue = retryLoad,
                    onClearFilters = clearFilters,
                    filterBarVisible = filterBarVisible,
                    aroundMeSession = aroundMeSession,
                    onAroundMeRadiusChange = { setAroundMeRadius(it) },
                    onOpenFlightMode = openFlightMode,
                )
            }
        }
        }
        if (shareDialogOpen && viewModel.accountNamespace == accountNamespace) {
            val exportState = uiState.stateSnapshot.exportStateFor(accountNamespace, uiState.stateKnown)
            ExploreShareDialog(
                accountNamespace = accountNamespace,
                center = viewModel.camera.center,
                zoom = viewModel.camera.zoom,
                filter = uiState.query.filter,
                sort = uiState.query.sort,
                isLocationDerivedCenter = uiState.locationDerivedCenter || aroundMeSession?.locationResolved == true,
                places = uiState.catalogue?.places.orEmpty(),
                exploreState = exportState ?: io.tripventory.shared.explore.ExploreState.EMPTY,
                stateKnown = exportState != null,
                defaultTab = if (uiState.dreamMapActive) ExploreShareTab.EXPORT else ExploreShareTab.AREA,
                onDismiss = { shareDialogOpen = false },
            )
        }
    }
    }
}

@Composable
private fun PhoneExploreSheetLayout(
    phoneRows: Boolean,
    windowHeightDp: Float,
    viewModel: ExploreViewModel,
    uiState: ExploreUiState,
    countSourcesReady: Boolean,
    api: TravelDataApi,
    active: Boolean,
    onOpenEntity: (String) -> Unit,
    onRetryCatalogue: () -> Unit,
    onClearFilters: () -> Unit,
    filterBarVisible: Boolean,
    aroundMeSession: AroundMeSession?,
    onAroundMeRadiusChange: (Int) -> Unit,
    onOpenFlightMode: () -> Unit,
) {
    val strings = LocalUiStrings.current
    val focusManager = LocalFocusManager.current
    val dragThresholdPx = with(LocalDensity.current) { 24.dp.toPx() }
    var dragAccumulatedPx by remember { mutableFloatStateOf(0f) }

    val showList = uiState.mapHidden || uiState.sheetStop != ExploreSheetStop.PEEK
    val isExpandedList = uiState.mapHidden || uiState.sheetStop == ExploreSheetStop.FULL

    Column(
        modifier = Modifier.fillMaxWidth().testTag("explore-phone-sheet-host"),
        verticalArrangement = Arrangement.spacedBy(if (phoneRows) 4.dp else 6.dp),
    ) {
        if (!uiState.mapHidden && uiState.sheetStop != ExploreSheetStop.FULL) {
            val selected = uiState.selectedPlaceId?.let { uiState.catalogue?.index?.findById(it) }
            val dockSerialPreview = selected != null && selected.componentCount > 1
            val mapHeight = when {
                // Keep a useful map viewport even when the serial card is docked directly below it.
                dockSerialPreview -> 368.dp
                uiState.selectedPlaceId != null -> 272.dp
                uiState.unescoBarVisible || filterBarVisible -> 152.dp
                // Keep the first pair of actions visible below the enlarged counter and title.
                showList && LocalDensity.current.fontScale >= 1.5f -> 336.dp
                // Reserve ten complete rows below the map, including the actual app tabs and navigation.
                // Preserve the usable map height and reclaim space in the surrounding gutters.
                phoneRows && showList -> (windowHeightDp - 694f).coerceIn(150f, 308f).dp
                !showList -> 466.dp
                else -> 248.dp
            }
            ExploreInteractiveMapPane(
                viewModel = viewModel,
                uiState = uiState,
                api = api,
                active = active,
                onOpenEntity = onOpenEntity,
                aroundMeSession = aroundMeSession,
                onOpenFlightMode = onOpenFlightMode,
                modifier = Modifier.fillMaxWidth().then(if (selected != null) Modifier.height(mapHeight) else Modifier),
                dockPreview = selected != null,
                fixedViewportHeight = mapHeight.takeIf { selected == null },
            )
        }

        val sheetModifier = if (uiState.mapHidden) {
            Modifier.fillMaxWidth().testTag("explore-full-list-mode")
        } else {
            Modifier.fillMaxWidth()
        }
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
            modifier = sheetModifier,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .draggable(
                            orientation = Orientation.Vertical,
                            state = rememberDraggableState { delta -> dragAccumulatedPx += delta },
                            onDragStarted = { dragAccumulatedPx = 0f },
                            onDragStopped = {
                                val nextStop = when {
                                    dragAccumulatedPx <= -dragThresholdPx -> when (uiState.sheetStop) {
                                        ExploreSheetStop.PEEK -> ExploreSheetStop.HALF
                                        ExploreSheetStop.HALF, ExploreSheetStop.FULL -> ExploreSheetStop.FULL
                                    }
                                    dragAccumulatedPx >= dragThresholdPx -> when (uiState.sheetStop) {
                                        ExploreSheetStop.FULL -> ExploreSheetStop.HALF
                                        ExploreSheetStop.HALF, ExploreSheetStop.PEEK -> ExploreSheetStop.PEEK
                                    }
                                    else -> uiState.sheetStop
                                }
                                if (nextStop != uiState.sheetStop) {
                                    focusManager.clearFocus(force = true)
                                    viewModel.setSheetStop(nextStop)
                                }
                                dragAccumulatedPx = 0f
                            },
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (!uiState.mapHidden) {
                        Box(
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(width = 36.dp, height = 4.dp)
                                .background(
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                                    RoundedCornerShape(2.dp),
                                )
                                .testTag("explore-sheet-handle")
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        ExploreCounterLine(
                            narrow = phoneRows,
                            countSourcesReady = countSourcesReady,
                            nearbyScope = aroundMeSession != null,
                            counts = when {
                                uiState.isGlobalListScope -> uiState.viewportResult.counts
                                uiState.huntLensActive -> huntLensCounts(uiState.viewportResult)
                                uiState.showUnmapped -> uiState.viewportResult.unmappedCounts
                                else -> uiState.viewportResult.mappedCounts
                            },
                            unmappedCount = uiState.viewportResult.unmappedCounts.total,
                            isGlobalScope = uiState.isGlobalListScope || uiState.showUnmapped || uiState.huntLensActive,
                            stateKnown = uiState.stateKnown,
                            statusFilterPending = uiState.statusFilterPending,
                            showingUnmapped = uiState.showUnmapped,
                            onToggleUnmapped = { viewModel.setShowUnmapped(!uiState.showUnmapped) },
                            modifier = Modifier.weight(1f),
                            showBulkSelect = showList && !uiState.stateSnapshot.editionMismatch,
                            compactBulkSelect = true,
                        )
                        if (!uiState.mapHidden && uiState.sheetStop != ExploreSheetStop.PEEK) {
                            IconButton(
                                onClick = {
                                    focusManager.clearFocus(force = true)
                                    val target = if (uiState.sheetStop == ExploreSheetStop.FULL) {
                                        ExploreSheetStop.HALF
                                    } else {
                                        ExploreSheetStop.PEEK
                                    }
                                    viewModel.setSheetStop(target)
                                },
                                modifier = Modifier.size(48.dp).testTag("explore-sheet-collapse"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.KeyboardArrowDown,
                                    contentDescription = strings.text(UiTextWorld.EXPLORE_SHEET_COLLAPSE),
                                )
                            }
                        }
                        if (!uiState.mapHidden && uiState.sheetStop != ExploreSheetStop.FULL) {
                            IconButton(
                                onClick = {
                                    focusManager.clearFocus(force = true)
                                    val target = if (uiState.sheetStop == ExploreSheetStop.PEEK) {
                                        ExploreSheetStop.HALF
                                    } else {
                                        ExploreSheetStop.FULL
                                    }
                                    viewModel.setSheetStop(target)
                                },
                                modifier = Modifier.size(48.dp).testTag("explore-sheet-expand"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.KeyboardArrowUp,
                                    contentDescription = strings.text(UiTextWorld.EXPLORE_SHEET_EXPAND),
                                )
                            }
                        }
                    }
                }

                if (showList) {
                    val aroundSession = aroundMeSession
                    if (aroundSession != null) {
                        AroundMeResults(
                            session = aroundSession,
                            index = uiState.catalogue?.index,
                            filter = uiState.query.filter,
                            state = uiState.effectiveExploreState,
                            stateKnown = uiState.stateKnown,
                            onRadiusChange = onAroundMeRadiusChange,
                            onSelectPlace = viewModel::selectPlaceAndCenter,
                            onOpenPlace = onOpenEntity,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(if (isExpandedList) (windowHeightDp - 225f).coerceAtLeast(500f).dp else 510.dp),
                        )
                    } else {
                        ExploreSynchronizedList(
                            phoneRows = phoneRows,
                            uiState = uiState,
                            viewModel = viewModel,
                            onOpenEntity = onOpenEntity,
                            onRetryCatalogue = onRetryCatalogue,
                            onClearFilters = onClearFilters,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(if (isExpandedList) (windowHeightDp - 225f).coerceAtLeast(500f).dp else 510.dp),
                        )
                    }
                }
            }
        }
    }
}
