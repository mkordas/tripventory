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
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.explore.lens.AroundMeRing
import io.tripventory.compose.explore.lens.AroundMeSession
import io.tripventory.compose.explore.lens.aroundMeRadiiMeters
import io.tripventory.compose.explore.map.ExploreMap
import io.tripventory.compose.explore.map.MapCameraState
import io.tripventory.compose.explore.map.MapNodeMetadata
import io.tripventory.compose.explore.map.OfflineRegionsEntry
import io.tripventory.compose.explore.map.hitsSerialComponent
import io.tripventory.compose.explore.map.rememberEarthLayerSession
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
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt

private const val SERIAL_COMPONENT_MIN_ZOOM = 10.0
private val PHONE_PREVIEW_MAX_HEIGHT = 204.dp

/** Vertical pan that lifts a covered marker into the free band between the controls and the card. */
internal fun previewCameraShift(
    marker: Offset,
    viewport: IntSize,
    controlsBottom: Float,
    previewTop: Float,
    clearance: Float,
): Float {
    val onScreen = marker.x >= 0f && marker.x <= viewport.width && marker.y >= 0f && marker.y <= viewport.height
    if (!onScreen || marker.y + clearance <= previewTop) return 0f
    return (controlsBottom + previewTop) / 2f - marker.y
}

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
    /** Short phone maps open the place card over the list below, so the whole map stays visible. */
    previewBelowMap: Boolean = false,
    fixedViewportHeight: Dp? = null,
    onOfflineRegionsDialogVisibilityChanged: (Boolean) -> Unit = {},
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

    var mapControlsBounds by remember { mutableStateOf<Rect?>(null) }
    val earth = rememberEarthLayerSession(active, windowMode, uiState.territoryOptions, mapControlsBounds)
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
            var previewTop by remember(requestedId) { mutableStateOf<Float?>(null) }
            val showPinSwitch = windowMode == null && !densityMode && !uiState.hasActiveFilters && selectedPlace == null
            var pinSwitchBounds by remember { mutableStateOf<Rect?>(null) }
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
                basemap = earth.requestedBasemap,
                osmBasemapContent = earth.basemapSlot,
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
                    // The compact control bar spans most of the top edge, so the switch takes the free bottom corner.
                    Modifier.align(if (maxWidth < 520.dp) Alignment.BottomStart else Alignment.TopStart)
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                        .onGloballyPositioned { pinSwitchBounds = it.boundsInParent() },
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    listOf(false, true).forEach { all ->
                        ExplorePill(
                            selected = uiState.showAllPins == all,
                            onClick = { viewModel.setShowAllPins(all) },
                            label = strings.text(if (all) UiTextWorld.EXPLORE_CAT_ALL else UiTextWorld.HOME_SIGHTS_FILTER_VISITED),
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
                    showPosition = session.locationResolved,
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

            if (!densityMode && !previewBelowMap && selectedPlace != null) {
                PlacePreview(
                    selectedPlace,
                    Modifier.align(Alignment.BottomStart)
                        .padding(6.dp)
                        .widthIn(max = if (compactControls) maxWidth else 340.dp)
                        .heightIn(max = if (compactControls) PHONE_PREVIEW_MAX_HEIGHT else 320.dp)
                        .onGloballyPositioned { previewTop = it.boundsInParent().top },
                )
                // The phone card floats over the map, so the map itself never moves or resizes.
                // Slide the camera once, and only if the card would hide the marker just chosen.
                val markerClearance = with(LocalDensity.current) { 28.dp.toPx() }
                LaunchedEffect(selectedPlace.id, compactControls) {
                    if (!compactControls) return@LaunchedEffect
                    val top = snapshotFlow { previewTop }.filterNotNull().first()
                    val camera = viewModel.camera
                    val marker = viewModel.anchorFor(selectedPlace.id)?.let(camera::project) ?: return@LaunchedEffect
                    val shift = previewCameraShift(marker, camera.viewportSize, mapControlsBounds?.bottom ?: 0f, top, markerClearance)
                    if (shift != 0f) {
                        camera.panBy(Offset(0f, shift))
                        viewModel.onMapSettled(camera.visibleBounds, camera.integerZoom)
                    }
                }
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

            // Phone controls stay in one place whether or not a place is selected.
            val controlsAlignment = if (compactControls && windowMode != null) Alignment.BottomEnd else Alignment.TopEnd
            Box(
                Modifier.align(controlsAlignment).padding(6.dp).onGloballyPositioned { coordinates ->
                    mapControlsBounds = coordinates.boundsInParent()
                }
            ) {
                val controlFace: @Composable (ImageVector, Boolean) -> Unit = { icon, enabled ->
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.45f),
                        modifier = Modifier.size(19.dp),
                    )
                }
                val controls: @Composable () -> Unit = {
                    if (windowMode == null && !densityMode) {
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
                    if (windowMode == null) ExploreInfoButton()
                }
                // One calm control group. Its face is inset so every target keeps the full 48 dp.
                Surface(
                    modifier = Modifier.matchParentSize().padding(4.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                ) {}
                if (compactControls) Row { controls() } else Column { controls() }
            }
        }
    }

    Box(modifier) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
            modifier = if (fixedViewportHeight == null) Modifier.fillMaxSize() else Modifier.fillMaxWidth(),
        ) {
            Column(if (fixedViewportHeight == null) Modifier.fillMaxSize() else Modifier.fillMaxWidth()) {
                // Keep the usable phone viewport independent of layer controls and attribution.
                // A fixed outer card height would let those controls consume nearly all map pixels.
                val viewport = if (fixedViewportHeight == null) Modifier.weight(1f) else Modifier.height(fixedViewportHeight)
                MapViewport(viewport.fillMaxWidth())
                with(earth) { Controls(viewModel.camera.zoom) }
                if (windowMode == null) {
                    OfflineRegionsEntry(earth.offlineRegions, viewModel.camera, uiState.territoryOptions,
                        Modifier.align(Alignment.Start).padding(horizontal = 6.dp),
                        onDialogVisibilityChanged = onOfflineRegionsDialogVisibilityChanged)
                }
            }
        }
        if (previewBelowMap && !densityMode && selectedPlace != null) {
            PlacePreview(
                selectedPlace,
                Modifier.align(Alignment.BottomStart).hangBelow(4.dp).fillMaxWidth().heightIn(max = 300.dp),
            )
        }
    }
}

/** Draws from the anchor's bottom edge downwards without taking any height, so nothing else moves. */
private fun Modifier.hangBelow(gap: Dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
    layout(placeable.width, 0) { placeable.place(0, gap.roundToPx()) }
}
