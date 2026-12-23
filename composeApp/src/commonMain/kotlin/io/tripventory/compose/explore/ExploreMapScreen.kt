package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.absoluteOffset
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.explore.lens.AroundMeLensChip
import io.tripventory.compose.explore.lens.AroundMeResults
import io.tripventory.compose.explore.lens.AroundMeRing
import io.tripventory.compose.explore.lens.AroundMeSession
import io.tripventory.compose.explore.lens.SurpriseMe
import io.tripventory.compose.explore.lens.aroundMeRadiiMeters
import io.tripventory.compose.explore.lens.aroundMeZoom
import io.tripventory.compose.explore.lens.uncollectedPlaceIds
import io.tripventory.compose.OneShotLocationResult
import io.tripventory.compose.rememberOneShotLocation
import io.tripventory.compose.explore.lens.DreamMapLens
import io.tripventory.compose.explore.map.Basemap
import io.tripventory.compose.explore.map.ExploreMap
import io.tripventory.compose.explore.map.OsmAttribution
import io.tripventory.compose.explore.map.OsmBasemap
import io.tripventory.compose.explore.map.resolveEffectiveBasemap
import io.tripventory.compose.explore.map.rememberOsmTileController
import io.tripventory.compose.explore.map.MapCameraState
import io.tripventory.compose.explore.map.MapNodeMetadata
import io.tripventory.compose.explore.map.hitsSerialComponent
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.explore.ExploreSort
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.InkState
import io.tripventory.shared.explore.MapNode
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

private const val SERIAL_COMPONENT_MIN_ZOOM = 10.0
/** Map camera offsets are physical pixels; compose the marker at their physical centre. */
internal fun componentMarkerOffset(center: Offset, radiusPx: Float): IntOffset =
    IntOffset((center.x - radiusPx).roundToInt(), (center.y - radiusPx).roundToInt())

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
    readCache: OfflineReadCache,
    offlineOutbox: OfflineOutbox,
    accountNamespace: String,
    countryPrefsVersion: Int,
    active: Boolean,
    onOpenEntity: (String) -> Unit,
    onCheckIn: (String) -> Unit,
    searchEditorObscured: Boolean = false,
    refreshOfflineQueue: suspend () -> Unit = {},
    sharedStore: ExploreStateStore? = null,
    onOpenCandidatePreview: (() -> Unit)? = null,
) {
    val strings = LocalUiStrings.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val uiState by viewModel.uiState.collectAsState()
    val editorial by viewModel.editorial.collectAsState()
    LaunchedEffect(active, api) { if (active) viewModel.loadEditorialSights(api) }
    val hasPublishedScores = remember(uiState.catalogue) { uiState.catalogue?.places?.any { it.publishedScore != null } == true }

    val exploreStore = remember(sharedStore, accountNamespace, api, readCache, offlineOutbox) {
        sharedStore ?: ExploreStateStore(accountNamespace, api, readCache, offlineOutbox)
    }
    val exploreSnapshot by exploreStore.snapshot.collectAsState()
    var storeInitialized by remember(exploreStore) { mutableStateOf(false) }
    LaunchedEffect(exploreSnapshot, storeInitialized) {
        if (storeInitialized) {
            viewModel.updateExploreSnapshot(exploreSnapshot)
        }
    }

    var filterBarVisible by remember(viewModel) { mutableStateOf(false) }
    val filterToggleFocus = remember { FocusRequester() }

    LaunchedEffect(placeCatalogue, strings.language.code, active) {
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

    LaunchedEffect(exploreStore, active, countryPrefsVersion, uiState.catalogue?.version) {
        if (active) {
            val edition = uiState.catalogue?.version
            if (exploreStore.snapshot.value.serverRevision == null) exploreStore.loadCached(expectedCatalogueEdition = edition)
            storeInitialized = true
            exploreStore.refresh(expectedCatalogueEdition = edition)
        }
    }
    LaunchedEffect(active, uiState.timeMachineActive, exploreSnapshot.historyRevision) {
        if (active && uiState.timeMachineActive && exploreSnapshot.historyRevision != null) exploreStore.ensureFullHistory()
    }

    LaunchedEffect(api, readCache, accountNamespace, countryPrefsVersion, strings.language.code, active) {
        if (!active) return@LaunchedEffect
        val cachedCountries = readCache.load(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer())
        viewModel.updateCountryProgress(cachedCountries)
        cancellableRunCatching { api.countriesProgress() }.onSuccess { progress ->
            readCache.save(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer(), progress)
            viewModel.updateCountryProgress(progress)
        }
    }

    val openEntity: (String) -> Unit = { id ->
        focusManager.clearFocus(force = true)
        viewModel.selectPlace(id)
        onOpenEntity(id)
    }
    val actionSession = remember(exploreStore, scope) { ExploreActionSession(exploreStore, scope) }
    actionSession.onBeen = onCheckIn
    actionSession.afterChange = refreshOfflineQueue
    LaunchedEffect(uiState.timeMachineActive) {
        if (uiState.timeMachineActive) actionSession.stopSelecting()
    }

    var aroundMeSession by remember { mutableStateOf<AroundMeSession?>(null) }
    var aroundMeSessionCounter by remember { mutableIntStateOf(0) }
    val oneShotLocation = rememberOneShotLocation()
    LaunchedEffect(active, aroundMeSession?.id) {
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
    // The editor owns text and selection. Replaying a model echo can overwrite newer IME
    // input and apply an obsolete selection to the replacement text on Web.
    val queryState = remember(viewModel) {
        TextFieldState(initialText = viewModel.uiState.value.query.filter.queryText.orEmpty())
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
                        webEditorVisible = active && !searchEditorObscured && !sortMenuExpanded,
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

    val lensActions: @Composable (Boolean) -> Unit = { compact ->
        AroundMeLensChip(
            selected = aroundMeSession != null,
            compact = compact,
            onToggle = { toggleAroundMeLens() },
        )
        ExploreTimeMachineToggle(
            active = uiState.timeMachineActive,
            compact = compact,
            onToggle = {
                focusManager.clearFocus(force = true)
                viewModel.setTimeMachineActive(!uiState.timeMachineActive)
            },
        )
        SurpriseMe(
            candidateIds = surpriseCandidates,
            seed = surpriseSeed,
            compact = compact,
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
    val toolbarChips: @Composable (Boolean) -> Unit = { compact ->
        ExploreSortMenu(
            selected = uiState.query.sort,
            onSelect = viewModel::setSort,
            expanded = sortMenuExpanded,
            onExpandedChange = { sortMenuExpanded = it },
            hasPublishedScores = hasPublishedScores,
        )
        if (!compact) {
            lensActions(false)
            FilterChip(
                selected = uiState.dreamMapActive,
                onClick = toggleDreamMap,
                label = { Text(dreamMapLabel) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("explore-dream-map-toggle"),
            )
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
            !uiState.query.filter.queryText.isNullOrBlank(),
        ).count { it }
        ExploreFilterToggle(
            activeCount = activeFilterCount,
            expanded = filterBarVisible,
            onToggle = {
                filterToggleFocus.requestFocus()
                filterBarVisible = !filterBarVisible
            },
            modifier = Modifier.focusRequester(filterToggleFocus),
        )
        FilterChip(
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
        FilterChip(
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
        )
        if (compact) {
            IconToggleButton(
                checked = uiState.dreamMapActive,
                onCheckedChange = { toggleDreamMap() },
                modifier = Modifier.size(48.dp).testTag("explore-dream-map-toggle"),
            ) {
                Icon(imageVector = Icons.Filled.Star, contentDescription = dreamMapLabel)
            }
        }
        onOpenCandidatePreview?.let { openPreview ->
            TextButton(
                onClick = openPreview,
                modifier = Modifier.testTag("explore-candidate-preview-toggle"),
            ) {
                Text(strings.text(UiTextWorld.EXPLORE_PREVIEW_TITLE))
            }
        }
    }

    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    androidx.compose.runtime.CompositionLocalProvider(LocalWindow provides flightWindow) {
    Column(
        modifier = Modifier.fillMaxWidth().testTag("explore-map-screen"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val window = flightWindow
        if (window != null && active) {
            WindowPanel(window, oneShotLocation, readCache, uiState.catalogue?.index, { point ->
                viewModel.camera.frameWindow(point, window.selected?.hit?.matchedPoint)
                viewModel.onMapSettled(viewModel.camera.visibleBounds, viewModel.camera.integerZoom)
            }, openEntity, { flightWindow = null })
        } else BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            // The additional labelled Time Machine chip consumes roughly 130 dp at default scale.
            // Switch to the two-row layout before it squeezes the search editor out of the toolbar.
            val wideToolbar = if (onOpenCandidatePreview == null) 1100.dp else 1260.dp
            // A wrapped toolbar may still have enough room for the full hint.
            val shortSearchHint = maxWidth < 520.dp * fontScale
            if (maxWidth >= wideToolbar * fontScale) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    searchField(Modifier.weight(1f), false, false)
                    toolbarChips(false)
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    // Keep the map and first filtered result above navigation on narrow screens.
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        searchField(Modifier.weight(1f), true, shortSearchHint)
                        lensActions(true)
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        toolbarChips(true)
                    }
                }
            }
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
                        if (uiState.stateKnown) {
                            TextButton(
                                onClick = { viewModel.applyScoreShortcut(ExploreScoreShortcut.HIDDEN_GEMS) },
                                modifier = Modifier.testTag("explore-hidden-gems"),
                            ) { Text(strings.text(UiTextWorld.SIGHT_SCORE_HIDDEN_GEMS)) }
                        }
                        if (hasPublishedScores || uiState.query.filter.minimumScoreHundredths != null || uiState.query.filter.topScoreCount != null) {
                            CanonicalScoreTools(
                                uiState = uiState, accountNamespace = accountNamespace,
                                webEditorVisible = active && !searchEditorObscured && !sortMenuExpanded,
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
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 840.dp
            if (wide) {
                if (uiState.mapHidden) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
                        modifier = Modifier.fillMaxWidth().height(560.dp).testTag("explore-full-list-mode"),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxSize().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            ExploreCounterLine(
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
                    Row(
                        modifier = Modifier.fillMaxWidth().height(560.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Box(modifier = Modifier.weight(1.35f).fillMaxHeight()) {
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
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxSize().padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                ExploreCounterLine(
                                    nearbyScope = aroundMeSession != null,
                                    counts = if (uiState.showUnmapped) uiState.viewportResult.unmappedCounts else uiState.viewportResult.mappedCounts,
                                    unmappedCount = uiState.viewportResult.unmappedCounts.total,
                                    isGlobalScope = uiState.showUnmapped,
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
                    viewModel = viewModel,
                    uiState = uiState,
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
    }
    }
}

@Composable
private fun ExploreSynchronizedList(
    uiState: ExploreUiState,
    viewModel: ExploreViewModel,
    onOpenEntity: (String) -> Unit,
    onRetryCatalogue: () -> Unit,
    onClearFilters: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (uiState.dreamMapActive) {
        DreamMapLens(
            uiState = uiState,
            origin = viewModel.camera.center,
            onOpenPlace = onOpenEntity,
            onRetryCatalogue = onRetryCatalogue,
            modifier = modifier,
        )
    } else {
        // A new semantic query has a different result set and starts its own list.
        // Keep the existing lazy list during camera-only moves, but do not retain
        // its subcomposition or scroll anchor across filter/sort changes.
        key(uiState.query.filter, uiState.query.sort) {
            ExplorePlaceList(
                uiState = uiState,
                onSelectAndCenter = viewModel::selectPlaceAndCenter,
                onOpenPlace = onOpenEntity,
                onRetryCatalogue = onRetryCatalogue,
                onDismissOverlap = viewModel::dismissOverlap,
                onClearFilters = onClearFilters,
                onSearchEverywhere = viewModel::searchEverywhere,
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun PhoneExploreSheetLayout(
    viewModel: ExploreViewModel,
    uiState: ExploreUiState,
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
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (!uiState.mapHidden && uiState.sheetStop != ExploreSheetStop.FULL) {
            val selected = uiState.selectedPlaceId?.let { uiState.catalogue?.index?.findById(it) }
            val dockSerialPreview = selected != null && selected.componentCount > 1
            val mapHeight = when {
                // Keep a useful map viewport even when the serial card is docked directly below it.
                dockSerialPreview -> 368.dp
                uiState.sheetStop == ExploreSheetStop.PEEK -> 340.dp
                uiState.selectedPlaceId != null -> 224.dp
                uiState.unescoBarVisible || filterBarVisible -> 152.dp
                else -> 192.dp
            }
            ExploreInteractiveMapPane(
                viewModel = viewModel,
                uiState = uiState,
                api = api,
                active = active,
                onOpenEntity = onOpenEntity,
                aroundMeSession = aroundMeSession,
                onOpenFlightMode = onOpenFlightMode,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(mapHeight),
                dockPreview = selected != null,
            )
        }

        val sheetModifier = if (uiState.mapHidden) {
            Modifier.fillMaxWidth().testTag("explore-full-list-mode")
        } else {
            Modifier.fillMaxWidth()
        }
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
            modifier = sheetModifier,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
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
                            nearbyScope = aroundMeSession != null,
                            counts = when {
                                uiState.isGlobalListScope -> uiState.viewportResult.counts
                                uiState.showUnmapped -> uiState.viewportResult.unmappedCounts
                                else -> uiState.viewportResult.mappedCounts
                            },
                            unmappedCount = uiState.viewportResult.unmappedCounts.total,
                            isGlobalScope = uiState.isGlobalListScope || uiState.showUnmapped,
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
                                .height(if (isExpandedList) 500.dp else 320.dp),
                        )
                    } else {
                        ExploreSynchronizedList(
                            uiState = uiState,
                            viewModel = viewModel,
                            onOpenEntity = onOpenEntity,
                            onRetryCatalogue = onRetryCatalogue,
                            onClearFilters = onClearFilters,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(if (isExpandedList) 500.dp else 320.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ExploreInteractiveMapPane(
    viewModel: ExploreViewModel,
    uiState: ExploreUiState,
    api: TravelDataApi,
    active: Boolean,
    onOpenEntity: (String) -> Unit,
    aroundMeSession: AroundMeSession?,
    onOpenFlightMode: () -> Unit,
    modifier: Modifier = Modifier,
    dockPreview: Boolean = false,
) {
    val strings = LocalUiStrings.current
    val index = uiState.catalogue?.index
    val state = uiState.effectiveExploreState
    val metadata: (MapNode) -> MapNodeMetadata? = remember(index, state) {
        { node ->
            val id = when (node) {
                is MapNode.Place -> node.id
                is MapNode.Cluster -> node.topPlaceId
            }
            index?.findById(id)?.let { place ->
                MapNodeMetadata(
                    name = place.name,
                    prominence = place.prominence,
                    inkState = state.inkStateOf(id),
                    artKey = place.artKey,
                    categoryCode = place.categoryCode,
                )
            }
        }
    }

    val selectedPlace = uiState.selectedPlaceId?.let { placeId -> index?.findById(placeId) }
    val requestedId = uiState.selectedPlaceId
    var previewDetail by remember(api, active, requestedId, strings.language.code) { mutableStateOf<EntityDetailDto?>(null) }
    var previewFailed by remember(api, active, requestedId) { mutableStateOf(false) }

    var previewAttempt by remember(api, active, requestedId) { mutableStateOf(0) }

    LaunchedEffect(api, active, requestedId, selectedPlace?.canRecordVisit, strings.language.code, previewAttempt) {
        if (!active || requestedId == null) return@LaunchedEffect

        if (selectedPlace?.canRecordVisit != true) return@LaunchedEffect
        cancellableRunCatching { api.entityDetail(requestedId) }
            .onSuccess { detail ->
                if (viewModel.uiState.value.selectedPlaceId == requestedId) {
                    previewDetail = detail
                    previewFailed = detail == null
                }
            }
            .onFailure {
                if (viewModel.uiState.value.selectedPlaceId == requestedId) {
                    previewFailed = true
                }
            }
    }

    val componentHitRadiusPx = with(LocalDensity.current) { 14.dp.toPx() }
    val componentPoints = if (selectedPlace != null && selectedPlace.componentCount > 1 &&
        viewModel.camera.zoom >= SERIAL_COMPONENT_MIN_ZOOM
    ) {
        previewDetail?.geometry?.components.orEmpty().mapIndexedNotNull { componentIndex, component ->
            val point = GeoPoint(component.latitude, component.longitude)
            if (point.isValid) componentIndex to point else null
        }
    } else emptyList()

    @Composable
    fun PlacePreview(place: ExplorePlace, previewModifier: Modifier) {
        ExplorePlacePreview(
            place = place,
            detail = previewDetail,
            snapshot = if (uiState.timeMachineActive) {
                uiState.stateSnapshot.copy(state = uiState.effectiveExploreState)
            } else uiState.stateSnapshot,
            countryNamesByIso3 = uiState.countryNamesByIso3,
            distanceKm = if (uiState.query.sort == ExploreSort.DISTANCE) {
                previewDistanceKm(viewModel.camera.center, place, uiState.query.bounds)
            } else null,
            onOpenCollection = { code ->
                if (viewModel.applySystemSetScope(code)) viewModel.selectPlace(null)
            },
            onRetryDetail = if (previewFailed) {
                {
                    if (previewFailed && viewModel.uiState.value.selectedPlaceId == place.id) {
                        previewFailed = false
                        previewAttempt++
                    }
                }
            } else null,
            onOpen = { onOpenEntity(place.id) },
            onClose = { viewModel.selectPlace(null) },
            modifier = previewModifier,
        )
    }

    val windowMode = LocalWindow.current
    val osmTiles = if (windowMode == null) rememberOsmTileController() else null
    val requestedBasemap = if (osmTiles != null) Basemap.OSM else Basemap.ATLAS
    val showRasterAttribution = resolveEffectiveBasemap(
        requested = requestedBasemap,
        zoom = viewModel.camera.zoom,
        osmAvailable = osmTiles != null,
    ) == Basemap.OSM

    @Composable
    fun MapViewport(viewportModifier: Modifier) {
        BoxWithConstraints(modifier = viewportModifier.clip(RoundedCornerShape(20.dp))) {
            val widthDp = maxWidth.value
            var mapControlsBounds by remember { mutableStateOf<Rect?>(null) }
            LaunchedEffect(viewModel.camera.viewportSize, widthDp) {
                if (viewModel.camera.viewportSize.width > 0 && viewModel.camera.viewportSize.height > 0) {
                    viewModel.onViewportMeasured(widthDp)
                }
            }

            ExploreMap(
                camera = viewModel.camera,
                nodes = if (windowMode == null) uiState.nodes else emptyList(),
                selectedId = uiState.selectedPlaceId,
                basemap = requestedBasemap,
                osmBasemapContent = osmTiles?.let { tiles ->
                    { cam, tileModifier -> OsmBasemap(cam, tiles, tileModifier) }
                },
                visitedCountryKeys = uiState.visitedCountryKeys,
                territoryOptions = uiState.territoryOptions,
                anchorLookup = viewModel::anchorFor,
                nodeMetadata = metadata,
                // This is the dedicated map screen, not an inline map in a scrolling page.
                wheelZoomRequiresModifier = false,
                clusterBadgeObstruction = mapControlsBounds,
                contextLayer = if (uiState.cityLayerVisible || windowMode != null) {
                    { _, layerModifier -> ExploreCityLayer(viewModel.camera, uiState.cityLayerPoints, layerModifier) }
                } else {
                    null
                },
                showSinglePlaceLabel = !uiState.query.filter.queryText.isNullOrBlank() && uiState.viewportResult.mappedIds.size == 1,
                onSettled = { bounds, zoom ->
                    windowMode?.following = false
                    viewModel.onMapSettled(bounds, zoom)
                },
                onTap = { node ->
                    when (val outcome = viewModel.onMapNodeTapped(node)) {
                        is ExploreNodeTapOutcome.ShowPreview -> Unit
                        is ExploreNodeTapOutcome.ShowOverlap, ExploreNodeTapOutcome.ZoomedCluster -> Unit
                    }
                },
                onAuxiliaryTap = { tap ->
                    val hit = selectedPlace != null &&
                        hitsSerialComponent(tap, componentPoints, viewModel.camera, componentHitRadiusPx)
                    if (hit) viewModel.selectPlace(selectedPlace?.id)
                    hit
                },
                modifier = Modifier.fillMaxSize().testTag("explore-sight-map"),
            )

            if (windowMode != null) {
                WindowMarker(windowMode, viewModel.camera, Modifier.matchParentSize())
                if (windowMode.following && maxHeight >= 260.dp) {
                    WindowLocatorInset(windowMode, uiState.territoryOptions, uiState.countryNamesByIso3,
                        Modifier.align(Alignment.TopStart).padding(8.dp))
                }
            }
            aroundMeSession?.let { session ->
                AroundMeRing(
                    origin = session.origin,
                    radiusMeters = aroundMeRadiiMeters[session.radiusIndex.coerceIn(0, aroundMeRadiiMeters.lastIndex)],
                    camera = viewModel.camera,
                    modifier = Modifier.matchParentSize(),
                )
            }

            val compactControls = maxWidth < 520.dp
            if (selectedPlace != null && componentPoints.isNotEmpty()) {
                val componentColor = when (state.inkStateOf(selectedPlace.id)) {
                    InkState.WANT -> MaterialTheme.colorScheme.tertiary
                    InkState.INKED, InkState.GO_AGAIN -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Box(Modifier.fillMaxSize()) {
                    componentPoints.forEach { (componentIndex, point) ->
                        val position = viewModel.camera.project(point)
                        if (position.x < -componentHitRadiusPx ||
                            position.x > viewModel.camera.viewportSize.width + componentHitRadiusPx ||
                            position.y < -componentHitRadiusPx ||
                            position.y > viewModel.camera.viewportSize.height + componentHitRadiusPx
                        ) return@forEach
                        Box(
                            modifier = Modifier
                                .absoluteOffset { componentMarkerOffset(position, componentHitRadiusPx) }
                                .size(28.dp)
                                .testTag("explore-component-${selectedPlace.id}-$componentIndex")
                                .semantics {
                                    // Touch is arbitrated by ExploreMap; this is the accessibility action only.
                                    onClick {
                                        viewModel.selectPlace(selectedPlace.id)
                                        true
                                    }
                                    contentDescription = strings.text(
                                        UiTextWorld.EXPLORE_COMPONENT_POSITION,
                                        selectedPlace.name, componentIndex + 1, selectedPlace.componentCount,
                                    )
                                },
                        ) {
                            Canvas(Modifier.fillMaxSize()) {
                                drawCircle(componentColor.copy(alpha = 0.28f), 12.dp.toPx(), center)
                                drawCircle(componentColor, 5.dp.toPx(), center, style = Stroke(width = 2.dp.toPx()))
                            }
                        }
                    }
                }
            }

            if (!dockPreview && selectedPlace != null) {
                PlacePreview(
                    selectedPlace,
                    Modifier.align(Alignment.BottomStart)
                        .padding(6.dp)
                        .widthIn(max = if (compactControls) maxWidth - 64.dp else 340.dp),
                )
            }

            // The selected marker's caption occupies the lower half of a short phone map.
            val shortDock = dockPreview && selectedPlace != null && selectedPlace.componentCount <= 1
            val controlsAlignment = if (compactControls && !shortDock) Alignment.BottomEnd else Alignment.TopEnd
            Box(
                Modifier.align(controlsAlignment).padding(6.dp).onGloballyPositioned { coordinates ->
                    mapControlsBounds = coordinates.boundsInParent()
                }
            ) {
                val controlFace: @Composable (ImageVector, Boolean) -> Unit = { icon, enabled ->
                    Surface(
                        modifier = Modifier.size(32.dp),
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.55f),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
                val controls: @Composable () -> Unit = {
                    if (windowMode == null && (!compactControls || selectedPlace == null)) {
                        FlightModeEntry(onOpenFlightMode) { controlFace(TripventoryIcons.Flight, true) }
                    }
                    IconButton(
                        onClick = viewModel::zoomIn,
                        enabled = viewModel.camera.zoom < MapCameraState.MAX_ZOOM,
                        modifier = Modifier.size(48.dp)
                            .semantics { contentDescription = strings.text(UiTextWorld.COUNTRY_MAP_ZOOM_IN) }
                            .testTag("explore-map-zoom-in"),
                    ) { controlFace(Icons.Filled.Add, viewModel.camera.zoom < MapCameraState.MAX_ZOOM) }
                    IconButton(
                        onClick = viewModel::zoomOut,
                        enabled = viewModel.camera.zoom > viewModel.camera.minimumZoom + 0.000001,
                        modifier = Modifier.size(48.dp)
                            .semantics { contentDescription = strings.text(UiTextWorld.COUNTRY_MAP_ZOOM_OUT) }
                            .testTag("explore-map-zoom-out"),
                    ) { controlFace(TripventoryIcons.Remove, viewModel.camera.zoom > viewModel.camera.minimumZoom + 0.000001) }
                    IconButton(
                        onClick = viewModel::resetCamera,
                        modifier = Modifier.size(48.dp)
                            .semantics { contentDescription = strings.text(UiTextWorld.COUNTRY_MAP_ZOOM_RESET) }
                            .testTag("explore-map-reset"),
                    ) { controlFace(TripventoryIcons.CenterFocusStrong, true) }
                }
                // Keep the map centre clear for component pins on the taller serial map.
                if (compactControls && (selectedPlace == null || shortDock)) {
                    Row { controls() }
                } else Column { controls() }
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
        modifier = modifier,
    ) {
        Column(Modifier.fillMaxSize()) {
            // Credits belong to this map card, but not its projected viewport: a marker can
            // appear beneath any in-map corner after a pan, and must keep its hit target.
            MapViewport(Modifier.weight(1f).fillMaxWidth())
            // Loading tiles must not push the map's origin down under the mouse pointer.
            if (showRasterAttribution) OsmAttribution(Modifier.align(Alignment.Start))
            if (dockPreview && selectedPlace != null) {
                PlacePreview(
                    selectedPlace,
                    Modifier.align(Alignment.CenterHorizontally)
                        .heightIn(max = if (selectedPlace.componentCount > 1) 160.dp else 116.dp)
                        .widthIn(max = 420.dp),
                )
            }
        }
    }
}
