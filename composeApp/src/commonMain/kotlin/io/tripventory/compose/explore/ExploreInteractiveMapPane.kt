package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.explore.lens.AroundMeRing
import io.tripventory.compose.explore.lens.AroundMeSession
import io.tripventory.compose.explore.lens.aroundMeRadiiMeters
import io.tripventory.compose.explore.map.AtlasBasemap
import io.tripventory.compose.explore.map.Basemap
import io.tripventory.compose.explore.map.EarthCredit
import io.tripventory.compose.explore.map.EarthCreditEntry
import io.tripventory.compose.explore.map.EarthImageryBasemap
import io.tripventory.compose.explore.map.EarthLayerText
import io.tripventory.compose.explore.map.ExploreLayer
import io.tripventory.compose.explore.map.ExploreLayerChooser
import io.tripventory.compose.explore.map.ImageryCoverage
import io.tripventory.compose.explore.map.availableLayers
import io.tripventory.compose.explore.map.earthLayerRequestAllowed
import io.tripventory.compose.explore.map.rememberDisplaySources
import io.tripventory.compose.explore.map.LocalSyntheticEarthFixture
import io.tripventory.compose.explore.map.rememberSyntheticEarthEligible
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.explore.map.rememberEarthImageryLoader
import io.tripventory.compose.explore.map.resolveLayerChoice
import io.tripventory.compose.explore.map.ExploreMap
import io.tripventory.compose.explore.map.MapCameraState
import io.tripventory.compose.explore.map.MapNodeMetadata
import io.tripventory.compose.explore.map.OsmAttribution
import io.tripventory.compose.explore.map.OsmBasemap
import io.tripventory.compose.explore.map.hitsSerialComponent
import io.tripventory.compose.explore.map.rememberOsmTileController
import io.tripventory.compose.explore.map.resolveEffectiveBasemap
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.api.PlaceImpactDto
import io.tripventory.shared.explore.ExploreFilter
import io.tripventory.shared.explore.ExploreIndex
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.ExploreSort
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.InkState
import io.tripventory.shared.explore.MapNode
import io.tripventory.shared.explore.WonderDensity
import io.tripventory.shared.explore.WonderDensityCell
import kotlin.math.roundToInt
import kotlin.time.Clock

private const val SERIAL_COMPONENT_MIN_ZOOM = 10.0

/** Density never substitutes an unvalidated personal state for an honest pending status. */
internal fun wonderDensityCells(
    index: ExploreIndex?,
    filter: ExploreFilter,
    state: ExploreState,
    zoom: Int,
    statusFilterPending: Boolean,
): List<WonderDensityCell> =
    if (statusFilterPending) {
        emptyList()
    } else {
        WonderDensity.aggregate(
            points = WonderDensity.filteredPoints(index, filter, state),
            zoom = zoom,
        )
    }

/** Map camera offsets are physical pixels; compose the marker at their physical centre. */
internal fun componentMarkerOffset(center: Offset, radiusPx: Float): IntOffset =
    IntOffset((center.x - radiusPx).roundToInt(), (center.y - radiusPx).roundToInt())

@Composable
internal fun ExploreInteractiveMapPane(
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

    val windowMode = LocalWindow.current
    val requestedId = uiState.selectedPlaceId.takeIf { windowMode == null }
    val selectedPlace = requestedId?.let { placeId -> index?.findById(placeId) }
    var previewDetail by remember(api, active, requestedId, strings.language.code) { mutableStateOf<EntityDetailDto?>(null) }
    var previewFailed by remember(api, active, requestedId) { mutableStateOf(false) }

    var previewAttempt by remember(api, active, requestedId) { mutableStateOf(0) }
    var previewImpact by remember(api, active, requestedId, uiState.timeMachineActive) { mutableStateOf<PlaceImpactDto?>(null) }
    var previewImpactFailed by remember(api, active, requestedId, uiState.timeMachineActive) { mutableStateOf(false) }
    var previewImpactAttempt by remember(api, active, requestedId) { mutableStateOf(0) }
    var previewSideIds by remember(api, active, requestedId, uiState.timeMachineActive) { mutableStateOf(setOf<String>()) }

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

    LaunchedEffect(api, active, requestedId, selectedPlace?.canRecordVisit, uiState.timeMachineActive, previewSideIds, previewImpactAttempt) {
        if (!active || requestedId == null || selectedPlace?.canRecordVisit != true || uiState.timeMachineActive) return@LaunchedEffect
        val requestedSides = previewSideIds
        cancellableRunCatching { api.placeImpact(requestedId, requestedSides) }
            .onSuccess { impact ->
                if (viewModel.uiState.value.selectedPlaceId == requestedId && previewSideIds == requestedSides && !viewModel.uiState.value.timeMachineActive) {
                    previewImpact = impact
                    previewImpactFailed = impact == null
                }
            }
            .onFailure {
                if (viewModel.uiState.value.selectedPlaceId == requestedId && previewSideIds == requestedSides && !viewModel.uiState.value.timeMachineActive) {
                    previewImpact = null
                    previewImpactFailed = true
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
            impact = previewImpact.takeUnless { uiState.timeMachineActive },
            impactEligible = active && place.canRecordVisit && !uiState.timeMachineActive,
            selectedCountrySideIds = previewSideIds,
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
            onToggleCountrySide = { sideId ->
                if (viewModel.uiState.value.selectedPlaceId == place.id) {
                    previewSideIds = if (sideId in previewSideIds) previewSideIds - sideId else previewSideIds + sideId
                }
            },
            onRetryImpact = if (previewImpactFailed && !uiState.timeMachineActive) {
                {
                    if (previewImpactFailed && viewModel.uiState.value.selectedPlaceId == place.id) {
                        previewImpactFailed = false
                        previewImpactAttempt++
                    }
                }
            } else null,
            onOpen = { onOpenEntity(place.id) },
            onClose = { viewModel.selectPlace(null) },
            modifier = previewModifier,
        )
    }

    val osmTiles = if (windowMode == null) rememberOsmTileController() else null
    // The chooser exists only when a reviewed source is permitted for display; in-flight window mode stays offline.
    val fixture = LocalSyntheticEarthFixture.current.takeIf { windowMode == null }
    // A fixture is a separate local evidence source, never permission to use a real registry endpoint.
    val displaySources = if (windowMode == null && fixture == null) rememberDisplaySources() else emptyList()
    val syntheticEligible = rememberSyntheticEarthEligible(fixture)
    val sourceDescriptors = displaySources.map { it.descriptor }.toSet() +
        listOfNotNull(fixture?.descriptor.takeIf { syntheticEligible })
    val imageryAvailable = sourceDescriptors.isNotEmpty()
    val layers = availableLayers(osmAvailable = osmTiles != null, imageryAvailable = imageryAvailable)
    val disconnected by OfflineMode.disconnected.collectAsState()
    var layerChoice by remember { mutableStateOf<ExploreLayer?>(null) }
    // Consent names the exact reviewed editions/hosts displayed in the disclosure.
    var acceptedSources by remember { mutableStateOf(emptySet<io.tripventory.shared.earth.EarthImageryDescriptor>()) }
    val consentCurrent = sourceDescriptors.isNotEmpty() && acceptedSources.containsAll(sourceDescriptors)
    val choice = layerChoice?.takeIf { !it.imagery || consentCurrent }
    val layer = resolveLayerChoice(choice, layers, osmAvailable = osmTiles != null)
    LaunchedEffect(sourceDescriptors,windowMode) {
        if (layerChoice?.imagery == true && !consentCurrent) {
            layerChoice = null
            acceptedSources = emptySet()
        }
    }
    val routeCanShowImagery by rememberUpdatedState(active && windowMode == null)
    val currentDescriptors by rememberUpdatedState(sourceDescriptors)
    // Read the mutable choice/consent at admission time, not the snapshot in the
    // effect that queued the fetch. Revocation precedes recomposition/disposal.
    val canRequestImagery = { descriptor: io.tripventory.shared.earth.EarthImageryDescriptor ->
        earthLayerRequestAllowed(descriptor, layerChoice, acceptedSources, currentDescriptors,
            routeCanShowImagery, OfflineMode.disconnected.value, Clock.System.now())
    }
    val imageryLoader = if (imageryAvailable) rememberEarthImageryLoader() else null
    val imageryOn = layer.imagery && imageryLoader != null
    var earthCredits by remember { mutableStateOf(emptyList<EarthCreditEntry>()) }
    var imageryCoverage by remember { mutableStateOf(ImageryCoverage.NOT_VISIBLE) }
    val requestedBasemap = when {
        layer == ExploreLayer.ATLAS -> Basemap.ATLAS
        imageryOn || osmTiles != null -> Basemap.OSM
        else -> Basemap.ATLAS
    }
    val basemapSlot: (@Composable (MapCameraState, Modifier) -> Unit)? = when {
        imageryOn -> { cam, slotModifier ->
            EarthImageryBasemap(
                camera = cam,
                loader = imageryLoader!!,
                displaySources = displaySources,
                fixture = fixture,
                networkEnabled = active && !disconnected && windowMode == null,
                canRequest = canRequestImagery,
                onCredits = { earthCredits = it },
                onCoverage = { imageryCoverage = it },
                modifier = slotModifier,
            )
            if (layer == ExploreLayer.HYBRID) {
                AtlasBasemap(
                    camera = cam,
                    territoryOptions = uiState.territoryOptions,
                    modifier = slotModifier,
                    showCountryLabels = true,
                    labelsOnly = true,
                )
            }
        }
        osmTiles != null && layer == ExploreLayer.MAP -> { cam, slotModifier -> OsmBasemap(cam, osmTiles, slotModifier) }
        else -> null
    }
    val showRasterAttribution = layer == ExploreLayer.MAP && resolveEffectiveBasemap(
        requested = requestedBasemap,
        zoom = viewModel.camera.zoom,
        osmAvailable = basemapSlot != null,
    ) == Basemap.OSM
    val densityMode = uiState.densityVisible && windowMode == null
    val densityCells = remember(
        densityMode,
        index,
        uiState.query.filter,
        state,
        viewModel.camera.integerZoom,
        uiState.statusFilterPending,
    ) {
        if (!densityMode) {
            emptyList()
        } else {
            wonderDensityCells(
                index = index,
                filter = uiState.query.filter,
                state = state,
                zoom = viewModel.camera.integerZoom,
                statusFilterPending = uiState.statusFilterPending,
            )
        }
    }

    @Composable
    fun MapViewport(viewportModifier: Modifier) {
        BoxWithConstraints(modifier = viewportModifier.clip(RoundedCornerShape(12.dp))) {
            val widthDp = maxWidth.value
            val showPinSwitch = windowMode == null && !densityMode && !uiState.hasActiveFilters && selectedPlace == null
            var pinSwitchBounds by remember { mutableStateOf<Rect?>(null) }
            var mapControlsBounds by remember { mutableStateOf<Rect?>(null) }
            var densityExitBounds by remember { mutableStateOf<Rect?>(null) }
            LaunchedEffect(viewModel.camera.viewportSize, widthDp) {
                if (viewModel.camera.viewportSize.width > 0 && viewModel.camera.viewportSize.height > 0) {
                    viewModel.onViewportMeasured(widthDp)
                }
            }

            // A list selection previews just that destination on top of the visited layer.
            val pins = when {
                windowMode != null || densityMode -> emptyList()
                uiState.visitedPinsOnly && selectedPlace != null &&
                    selectedPlace.id in uiState.viewportResult.mappedIds &&
                    (!uiState.stateKnown || state.inkStateOf(selectedPlace.id) in setOf(InkState.GHOST, InkState.WANT)) ->
                    uiState.nodes + MapNode.Place(selectedPlace.id, viewModel.anchorFor(selectedPlace.id))
                else -> uiState.nodes
            }
            ExploreMap(
                camera = viewModel.camera,
                // A density view is a thematic map of cells, not competing clusters on
                // top of the labels. The query, list, selected place and counts stay intact.
                nodes = pins,
                selectedId = requestedId.takeUnless { densityMode },
                basemap = requestedBasemap,
                osmBasemapContent = basemapSlot,
                visitedCountryKeys = uiState.visitedCountryKeys,
                territoryOptions = uiState.territoryOptions,
                anchorLookup = viewModel::anchorFor,
                nodeMetadata = metadata,
                // This is the dedicated map screen, not an inline map in a scrolling page.
                wheelZoomRequiresModifier = false,
                clusterBadgeObstruction = mapControlsBounds,
                pinSwitchBounds = pinSwitchBounds.takeIf { showPinSwitch },
                contextLayer = if (uiState.cityLayerVisible || uiState.airportLayerVisible || densityMode || windowMode != null) {
                    { _, layerModifier ->
                        if (uiState.cityLayerVisible || windowMode != null) {
                            ExploreCityLayer(viewModel.camera, uiState.cityLayerPoints, layerModifier)
                        }
                        if (uiState.airportLayerVisible && uiState.airportLayerVersion != null &&
                            !uiState.airportLayerLoading && !uiState.airportLayerUnavailable) {
                            ExploreAirportLayer(viewModel.camera, uiState.airportLayerPoints, layerModifier)
                        }
                        if (densityMode) {
                            ExploreDensityLayer(viewModel.camera, densityCells, layerModifier, listOfNotNull(mapControlsBounds, densityExitBounds))
                        }
                    }
                } else {
                    null
                },
                showSinglePlaceLabel = !densityMode && !uiState.query.filter.queryText.isNullOrBlank() && uiState.viewportResult.mappedIds.size == 1,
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
                    val hit = !densityMode && selectedPlace != null &&
                        hitsSerialComponent(tap, componentPoints, viewModel.camera, componentHitRadiusPx)
                    if (hit) viewModel.selectPlace(selectedPlace.id)
                    hit
                },
                modifier = Modifier.fillMaxSize().testTag("explore-sight-map"),
            )

            if (showPinSwitch) {
                Row(
                    Modifier.align(Alignment.TopStart).padding(horizontal = 10.dp, vertical = 4.dp)
                        .onGloballyPositioned { pinSwitchBounds = it.boundsInParent() },
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    listOf(false, true).forEach { all ->
                        ExploreChip(
                            selected = uiState.showAllPins == all,
                            onClick = { viewModel.setShowAllPins(all) },
                            label = { Text(strings.text(if (all) UiTextWorld.EXPLORE_CAT_ALL else UiTextWorld.HOME_SIGHTS_FILTER_VISITED)) },
                            modifier = Modifier.testTag(if (all) "explore-pins-all" else "explore-pins-visited"),
                        )
                    }
                }
            }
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
            if (!densityMode && selectedPlace != null && componentPoints.isNotEmpty()) {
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

            if (!densityMode && !dockPreview && selectedPlace != null) {
                PlacePreview(
                    selectedPlace,
                    Modifier.align(Alignment.BottomStart)
                        .padding(6.dp)
                        .widthIn(max = if (compactControls) maxWidth - 64.dp else 340.dp),
                )
            }

            if (densityMode) {
                Surface(
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp)
                        .onGloballyPositioned { densityExitBounds = it.boundsInParent() },
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    TextButton(
                        onClick = { viewModel.setDensityVisible(false) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("explore-density-show-pins"),
                    ) { Text(strings.text(UiTextWorld.EXPLORE_LAYER_DENSITY_SHOW_PINS)) }
                }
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
            ExploreLayerChooser(layers, layer, onSelect = {
                acceptedSources = if (it.imagery) sourceDescriptors else emptySet()
                layerChoice = it
            },displayDescriptors = sourceDescriptors,modifier = Modifier.align(Alignment.Start))
            if (fixture != null && imageryOn && syntheticEligible) {
                Text("SYNTHETIC TEST IMAGE · NOT SATELLITE DATA", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp).testTag("earth-synthetic-label"))
            }
            val currentCredits = earthCredits.filter { entry -> imageryOn && active && !disconnected && sourceDescriptors.any {
                it.sourceId == entry.sourceId && it.edition == entry.edition
            } }
            val noImagery = layer.imagery && imageryOn && (imageryCoverage == ImageryCoverage.NONE ||
                resolveEffectiveBasemap(requestedBasemap,viewModel.camera.zoom,basemapSlot != null) != Basemap.OSM)
            val partialImagery = imageryOn && active && !disconnected && imageryCoverage == ImageryCoverage.PARTIAL
            if (showRasterAttribution || imageryOn || currentCredits.isNotEmpty() || noImagery || partialImagery) {
                Row(Modifier.align(Alignment.Start).fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (showRasterAttribution) OsmAttribution(Modifier)
                    if (noImagery || partialImagery) {
                        Text(
                            strings.text(if (noImagery) EarthLayerText.UNAVAILABLE else EarthLayerText.PARTIAL),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f, fill = false).padding(horizontal = 12.dp)
                                .semantics { liveRegion = LiveRegionMode.Polite }
                                .testTag(if (noImagery) {
                                    if (imageryCoverage == ImageryCoverage.NONE) "explore-layer-unavailable"
                                    else "explore-layer-zoom-unavailable"
                                } else "explore-layer-partial"),
                        )
                    }
                    EarthCredit(currentCredits)
                }
            }
            if (dockPreview && selectedPlace != null) {
                PlacePreview(
                    selectedPlace,
                    Modifier.align(Alignment.CenterHorizontally)
                        .heightIn(max = 160.dp)
                        .widthIn(max = 420.dp),
                )
            }
        }
    }
}
