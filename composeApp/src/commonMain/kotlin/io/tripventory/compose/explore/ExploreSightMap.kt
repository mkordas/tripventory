package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.IconButton
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.OneShotLocationRequest
import io.tripventory.compose.rememberOneShotLocation
import io.tripventory.compose.rememberOpenMapPoint
import io.tripventory.compose.UiTextWorld
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.tripventory.compose.explore.map.AtlasTerritoryOptions
import io.tripventory.compose.explore.map.EarthLayerText
import io.tripventory.compose.explore.map.EarthSightGeometry
import io.tripventory.compose.explore.map.frameEarthSight
import io.tripventory.compose.explore.map.rememberEarthLayerSession
import io.tripventory.shared.api.EntityGeometryDto
import io.tripventory.shared.api.GeoPointDto
import io.tripventory.compose.explore.map.ExploreMap
import io.tripventory.compose.explore.map.MapCameraState
import io.tripventory.compose.explore.map.MapNodeMetadata
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.ExploreIndex
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.ExploreQuery
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.GeoBounds
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.MapNode
import io.tripventory.shared.explore.InkState
import io.tripventory.compose.UiText

/** The existing catalogue snapshot supplies real coordinates, identity and visit progress.
 * Serial components not supplied by this endpoint are not synthesized. */
internal fun sightMapPlaces(sights: List<SightCatalogItemDto>): List<ExplorePlace> =
    sights.distinctBy { it.geoEntityId }.map { sight ->
        ExplorePlace(
            id = sight.geoEntityId, name = sight.name, lat = sight.latitude, lon = sight.longitude,
            categoryCode = sight.categoryCode, unescoKind = unescoKind(sight.unescoKind),
            rarity = RarityTier.entries.firstOrNull { it.name == sight.rarityTier },
            prominence = sight.rank, countryIso3 = emptyList(), setCodes = sight.worldSetCodes,
            artKey = sight.illustrationAssetKey, componentCount = sight.componentCount,
            componentPoints = emptyList(), autoVisit = AutoVisitMode.OFF,
        )
    }

/** In Web Mercator the inhabited continents and Greenland span about 66% of a world
 * in Y (84°N to 57°S). Keep a little space around that envelope for marker centres. */
internal fun sightOverviewHeightDp(widthDp: Float): Float =
    if (widthDp < 520f) 256f else (widthDp * 0.70f).coerceAtLeast(360f)

private fun sightOverviewCenter(widthDp: Float): GeoPoint {
    if (widthDp < 520f) return GeoPoint(15.0, 0.0)
    val midY = (MapCameraState.latToMercatorY(84.0) + MapCameraState.latToMercatorY(-57.0)) / 2.0
    return GeoPoint(MapCameraState.mercatorYToLat(midY), 0.0)
}

internal fun resetSightOverview(camera: MapCameraState) {
    val widthDp = camera.viewportSize.width / camera.density
    camera.moveTo(sightOverviewCenter(widthDp), camera.minimumZoom)
}

private fun atSightOverview(camera: MapCameraState, widthDp: Float): Boolean {
    val center = sightOverviewCenter(widthDp)
    return abs(camera.zoom - camera.minimumZoom) < 1e-6 &&
        abs(camera.center.lat - center.lat) < 1e-6 && abs(camera.center.lon) < 1e-6
}

/** The offline atlas carries national outlines, not local street/terrain detail. */
internal fun fitSightSearch(camera: MapCameraState, points: List<GeoPoint>) {
    if (points.isEmpty()) return
    if (points.size == 1) {
        camera.moveTo(points.single(), 5.0)
    } else {
        camera.fit(GeoBounds.fromPoints(points))
        if (camera.zoom > 6.0) camera.moveTo(camera.center, 6.0)
    }
}

/** A viewport-only change must not take control of a camera the user has moved. */
internal fun fitChangedSightSearch(
    camera: MapCameraState, previousKey: String, previousPoints: List<GeoPoint>,
    key: String, points: List<GeoPoint>,
) {
    if (key.isNotEmpty() && (key != previousKey || points != previousPoints)) fitSightSearch(camera, points)
}

@Composable
internal fun ExploreSightMap(
    sights: List<SightCatalogItemDto>,
    snapshot: ExploreStoreSnapshot,
    query: String,
    title: String,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val places = remember(sights) { sightMapPlaces(sights) }
    val focusedCountry = if (query.isNotBlank()) {
        val id = places.singleOrNull { it.isMappable }?.id
        sights.firstOrNull { it.geoEntityId == id }?.countryName
    } else null
    ExplorePlaceMap(places, snapshot, query, title, onOpen, modifier, focusedCountry)
}

/** Reuse the same camera, clustering, renderer and controls for authoritative and research maps.
 * A null snapshot is a read-only research preview, not an empty personal visit history.
 */
@Composable
internal fun ExplorePlaceMap(
    places: List<ExplorePlace>,
    snapshot: ExploreStoreSnapshot?,
    query: String,
    title: String,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
    focusedCountry: String? = null,
    fitKey: String = query,
) {
    val strings = LocalUiStrings.current
    // Keep the 44 dp illustrated markers and their hit targets separated.
    val index = remember(places) { ExploreIndex(places, minMarkerSpacingDp = 52.0) }
    val state = snapshot?.state ?: ExploreState.EMPTY
    val camera = remember { MapCameraState(center = GeoPoint(15.0, 0.0), zoom = 1.0, preventRepeatedWorld = true) }
    var viewport by remember { mutableStateOf(GeoBounds.WORLD to 1) }
    var previousQuery by remember { mutableStateOf("") }
    var previousSearchPoints by remember { mutableStateOf(emptyList<GeoPoint>()) }
    var beforeSearch by remember { mutableStateOf(camera.center to camera.zoom) }
    var beforeSearchWasOverview by remember { mutableStateOf(true) }
    var overviewWidthDp by remember { mutableStateOf(0f) }
    var overlapMembers by remember(places) { mutableStateOf<List<String>>(emptyList()) }
    val mappedPoints = remember(places) { places.mapNotNull { it.primaryPoint } }
    val focused = query.isNotBlank() && mappedPoints.size == 1
    val mappedVisited = remember(places, state) {
        places.count {
            it.isMappable && when (state.inkStateOf(it.id)) {
                InkState.INKED, InkState.GO_AGAIN -> true
                else -> false
            }
        }
    }
    // Fit a search once after its results and viewport are known. Panning only
    // updates the settled viewport, never refits on each frame.
    LaunchedEffect(fitKey, mappedPoints, camera.viewportSize) {
        if (camera.viewportSize.width <= 0 || mappedPoints.isEmpty()) return@LaunchedEffect
        val currentQuery = fitKey.trim()
        val widthDp = camera.viewportSize.width / camera.density
        if (currentQuery.isNotEmpty()) {
            if (previousQuery.isEmpty()) {
                beforeSearchWasOverview = overviewWidthDp == 0f || atSightOverview(camera, overviewWidthDp)
                beforeSearch = camera.center to camera.zoom
            }
            fitChangedSightSearch(camera, previousQuery, previousSearchPoints, currentQuery, mappedPoints)
            previousSearchPoints = mappedPoints
        } else {
            previousSearchPoints = emptyList()
            if (previousQuery.isNotEmpty()) {
                if (beforeSearchWasOverview) resetSightOverview(camera)
                else camera.moveTo(beforeSearch.first, beforeSearch.second)
            } else if (overviewWidthDp == 0f ||
                (widthDp != overviewWidthDp && atSightOverview(camera, overviewWidthDp))
            ) {
                resetSightOverview(camera)
            }
            overviewWidthDp = widthDp
        }
        previousQuery = currentQuery
        viewport = camera.visibleBounds to camera.integerZoom
    }
    val nodes = remember(index, state, viewport) {
        index.nodes(ExploreQuery(bounds = viewport.first), state, viewport.second)
    }
    val metadata: (MapNode) -> MapNodeMetadata? = remember(index, state) {
        { node ->
            val id = when (node) {
                is MapNode.Place -> node.id
                is MapNode.Cluster -> node.topPlaceId
            }
            index.findById(id)?.let { place ->
                MapNodeMetadata(
                    name = place.name, prominence = place.prominence,
                    inkState = state.inkStateOf(id), artKey = place.artKey,
                    categoryCode = place.categoryCode,
                )
            }
        }
    }
    if (mappedPoints.isEmpty()) return
    Surface(
        modifier = modifier.fillMaxWidth().testTag(if (snapshot == null) "candidate-preview-map-card" else "explore-sight-map-card"),
        shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    focusedCountry?.takeIf { focused && it.isNotBlank() }?.let { country ->
                        Text(country, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text(when {
                    snapshot == null -> mappedPoints.size.toString()
                    snapshot.serverRevision == null -> strings.text(UiText.STATE_UNKNOWN)
                    else -> "$mappedVisited / ${mappedPoints.size}"
                }, style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (snapshot != null && snapshot.isStale && snapshot.serverRevision != null) {
                Text(strings.text(if (snapshot.freshness == ExploreFreshness.STALE_OFFLINE) UiText.STATE_OFFLINE else UiText.STATE_UNKNOWN), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val compact = maxWidth < 520.dp
                val mapHeight = if (query.isNotBlank()) {
                    if (compact) 204.dp else 232.dp
                } else {
                    sightOverviewHeightDp(maxWidth.value).dp
                }
                Box(Modifier.fillMaxWidth().height(mapHeight).clip(RoundedCornerShape(14.dp))) {
                    ExploreMap(
                        camera = camera, nodes = nodes, selectedId = null,
                        modifier = Modifier.matchParentSize().testTag(if (snapshot == null) "candidate-preview-map" else "explore-sight-map"),
                        nodeMetadata = metadata,
                        wheelZoomRequiresModifier = true,
                        showSinglePlaceLabel = focused,
                        onSettled = { bounds, zoom -> viewport = bounds to zoom; overlapMembers = emptyList() },
                        onTap = { node ->
                            when (node) {
                                is MapNode.Place -> onOpen(node.id)
                                is MapNode.Cluster -> {
                                    if (node.isOverlap || camera.integerZoom == MapCameraState.MAX_ZOOM.toInt()) {
                                        overlapMembers = node.memberIds
                                    } else {
                                        val previousZoom = camera.zoom
                                        camera.fit(node.bounds)
                                        if (camera.zoom <= previousZoom) camera.moveTo(GeoPoint(node.lat, node.lon), previousZoom + 1.0)
                                        viewport = camera.visibleBounds to camera.integerZoom
                                        overlapMembers = emptyList()
                                    }
                                }
                            }
                        },
                    )
                    Box(Modifier.align(Alignment.TopEnd).padding(6.dp)) {
                        val controlFace: @Composable (String, Boolean) -> Unit = { symbol, enabled ->
                            Surface(
                                modifier = Modifier.size(32.dp),
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(symbol, style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.38f))
                                }
                            }
                        }
                        val controls: @Composable () -> Unit = {
                            IconButton(
                                onClick = {
                                    camera.moveTo(camera.center, camera.zoom + 1.0)
                                    viewport = camera.visibleBounds to camera.integerZoom
                                    overlapMembers = emptyList()
                                },
                                enabled = camera.zoom < MapCameraState.MAX_ZOOM,
                                modifier = Modifier.size(48.dp).semantics { contentDescription = strings.text(UiTextWorld.COUNTRY_MAP_ZOOM_IN) }.testTag("explore-map-zoom-in"),
                            ) { controlFace("+", camera.zoom < MapCameraState.MAX_ZOOM) }
                            IconButton(
                                onClick = {
                                    camera.moveTo(camera.center, camera.zoom - 1.0)
                                    viewport = camera.visibleBounds to camera.integerZoom
                                    overlapMembers = emptyList()
                                },
                                enabled = camera.zoom > camera.minimumZoom + 0.000001,
                                modifier = Modifier.size(48.dp).semantics { contentDescription = strings.text(UiTextWorld.COUNTRY_MAP_ZOOM_OUT) }.testTag("explore-map-zoom-out"),
                            ) { controlFace("−", camera.zoom > camera.minimumZoom + 0.000001) }
                            IconButton(
                                onClick = {
                                    if (fitKey.isNotBlank()) fitSightSearch(camera, mappedPoints)
                                    else resetSightOverview(camera)
                                    viewport = camera.visibleBounds to camera.integerZoom
                                    overlapMembers = emptyList()
                                },
                                modifier = Modifier.size(48.dp).semantics { contentDescription = strings.text(UiTextWorld.COUNTRY_MAP_ZOOM_RESET) }.testTag("explore-map-reset"),
                            ) { controlFace("↺", true) }
                        }
                        if (compact) Row { controls() } else Column { controls() }
                    }
                }
            }
            overlapMembers.forEach { id ->
                index.findById(id)?.let { place ->
                    TextButton(onClick = { onOpen(id) }, modifier = Modifier.fillMaxWidth()) { Text(place.name) }
                }
            }
        }
    }
}

/** Vertices an attraction can be framed on. Invalid coordinates are dropped, never repaired. */
internal class SightShape(val rings: List<List<GeoPoint>>, val markers: List<GeoPoint>) {
    val all: List<GeoPoint> = rings.flatten() + markers
}

internal fun sightShape(geometry: EntityGeometryDto): SightShape {
    fun valid(points: List<GeoPointDto>) = points.map { GeoPoint(it.latitude, it.longitude) }.filter { it.isValid }
    return SightShape(
        rings = geometry.outlines.map(::valid).filter { it.size >= 3 },
        markers = valid(geometry.points + geometry.components),
    )
}

/**
 * What the camera fits: one outline as a polygon, one position as a point, and anything else (islands,
 * serial components) as the box around it. Several outlines are not treated as a shell with holes.
 */
internal fun sightFrameGeometry(shape: SightShape): EarthSightGeometry? {
    val points = shape.all.distinct()
    return when {
        points.isEmpty() -> null
        points.size == 1 -> EarthSightGeometry.Point(points.single())
        shape.rings.size == 1 && shape.markers.all { it in shape.rings.single() } ->
            EarthSightGeometry.Polygon(shape.rings)
        else -> EarthSightGeometry.Bounds(GeoBounds.fromPoints(points))
    }
}

/** Frames [shape]; falls back to the plain camera fit where approved framing is unsupported. */
internal fun frameSight(camera: MapCameraState, shape: SightShape, maxZoom: Double) {
    val geometry = sightFrameGeometry(shape) ?: return
    if (camera.frameEarthSight(geometry, sourceMaxZoom = maxZoom) != null) return
    val points = shape.all
    camera.fit(GeoBounds.fromPoints(points))
    if (camera.zoom > maxZoom) camera.moveTo(camera.center, maxZoom)
}

/** The Atlas carries country outlines only, so closer than this it is a blank sheet. */
private const val ATLAS_SIGHT_MAX_ZOOM = 6.0

/**
 * Adds the explicit full-screen action to an attraction's overview map. Nothing extra loads until it is
 * tapped, and closing returns to the same scroll position because the page stays composed underneath.
 */
@Composable
internal fun ExpandableSightMap(
    name: String,
    geometry: EntityGeometryDto,
    modifier: Modifier = Modifier,
    /** Raised by the page to open the viewer from its own navigation action. */
    open: Boolean,
    onOpenChange: (Boolean) -> Unit,
    canCopy: Boolean,
    overview: @Composable () -> Unit,
) {
    val strings = LocalUiStrings.current
    val openMap = rememberOpenMapPoint()
    // Requested here, outside the dialog, so the platform permission prompt belongs to the page.
    val locate = rememberOneShotLocation()
    val shape = remember(geometry) { sightShape(geometry) }
    Box(modifier) {
        overview()
        if (shape.all.isNotEmpty()) {
            IconButton(
                onClick = { onOpenChange(true) },
                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(48.dp)
                    .semantics { contentDescription = strings.text(SIGHT_MAP_EXPAND) }
                    .testTag("sight-map-expand"),
            ) {
                Surface(
                    modifier = Modifier.size(32.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
                ) {
                    val ink = MaterialTheme.colorScheme.onSurface
                    Canvas(Modifier.padding(9.dp)) {
                        val arm = size.width * 0.36f
                        val stroke = 1.8.dp.toPx()
                        for (x in listOf(0f, size.width)) for (y in listOf(0f, size.height)) {
                            drawLine(ink, Offset(x, y), Offset(if (x == 0f) arm else x - arm, y), stroke)
                            drawLine(ink, Offset(x, y), Offset(x, if (y == 0f) arm else y - arm), stroke)
                        }
                    }
                }
            }
        }
    }
    // Dragging the map must not start a text selection in the surrounding page.
    if (open && shape.all.isNotEmpty()) DisableSelection {
        SightMapViewer(name, shape, sightNavigationPoints(geometry), locate, openMap, canCopy, onClose = { onOpenChange(false) })
    }
}

private const val SIGHT_MAP_EXPAND = "explore.sight_map_expand"

@Composable
internal fun SightMapViewer(
    name: String,
    shape: SightShape,
    points: List<GeoPoint>,
    locate: OneShotLocationRequest,
    openMap: (Double, Double, String) -> Boolean,
    canCopy: Boolean,
    onClose: () -> Unit,
) {
    val strings = LocalUiStrings.current
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
            val territories = remember { AtlasTerritoryOptions() }
            val earth = rememberEarthLayerSession(active = true, windowMode = LocalWindow.current, territoryOptions = territories)
            val camera = remember(shape) {
                MapCameraState(center = shape.all.first(), zoom = 3.0, preventRepeatedWorld = true)
            }
            var framed by remember(camera) { mutableStateOf(false) }
            val navigation = remember(points) { SightNavigationState(points) }
            // A detailed basemap or imagery can carry a close frame; the offline Atlas alone cannot.
            val maxZoom = if (earth.basemapSlot != null || earth.imagerySelectable) MapCameraState.MAX_ZOOM
                else ATLAS_SIGHT_MAX_ZOOM
            SightLocationEffect(navigation, locate, camera, maxZoom)
            // Frame once. Layer changes and later resizes keep the camera the user chose.
            LaunchedEffect(camera, camera.viewportSize) {
                if (!framed && camera.viewportSize.width > 0 && camera.viewportSize.height > 0) {
                    frameSight(camera, shape, maxZoom)
                    framed = true
                }
            }
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp).testTag("sight-map-viewer"),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(name, style = MaterialTheme.typography.titleLarge, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    TextButton(onClick = onClose, modifier = Modifier.testTag("sight-map-close")) {
                        Text(strings.text(EarthLayerText.CLOSE))
                    }
                }
                Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(14.dp))) {
                    ExploreMap(
                        camera = camera, nodes = emptyList(), selectedId = null,
                        onTap = {}, onSettled = { _, _ -> },
                        modifier = Modifier.matchParentSize().testTag("sight-map-surface"),
                        basemap = earth.requestedBasemap,
                        osmBasemapContent = earth.basemapSlot,
                        contextLayer = { cam, layerModifier ->
                            SightOutline(cam, shape, layerModifier)
                            SightNavigationMarks(cam, navigation, layerModifier)
                        },
                        onAuxiliaryTap = { navigation.selectNear(camera, it) },
                        // With no nodes this adds only the Atlas country names, for orientation.
                        showSinglePlaceLabel = true,
                    )
                }
                Row(Modifier.align(Alignment.CenterHorizontally)) {
                    SightZoomButton("+", strings.text(UiTextWorld.COUNTRY_MAP_ZOOM_IN), "sight-map-zoom-in") {
                        camera.moveTo(camera.center, camera.zoom + 1.0)
                    }
                    SightZoomButton("−", strings.text(UiTextWorld.COUNTRY_MAP_ZOOM_OUT), "sight-map-zoom-out") {
                        camera.moveTo(camera.center, camera.zoom - 1.0)
                    }
                    SightZoomButton("↺", strings.text(UiTextWorld.COUNTRY_MAP_ZOOM_RESET), "sight-map-reset") {
                        frameSight(camera, shape, maxZoom)
                    }
                }
                SightNavigationPanel(name, navigation, camera, openMap, canCopy)
                Box(Modifier.fillMaxWidth().testTag("sight-map-layer")) {
                    Column(Modifier.fillMaxWidth()) {
                        with(earth) { Controls(camera.zoom) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SightZoomButton(symbol: String, label: String, tag: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp)
        .semantics { contentDescription = label }.testTag(tag)) {
        Text(symbol, style = MaterialTheme.typography.titleLarge)
    }
}

/** The catalogue outline and positions over whichever basemap is chosen; a light casing keeps both readable. */
@Composable
private fun SightOutline(camera: MapCameraState, shape: SightShape, modifier: Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    Canvas(modifier) {
        shape.rings.forEach { ring ->
            val path = Path()
            ring.forEachIndexed { index, point ->
                val at = camera.project(point)
                if (index == 0) path.moveTo(at.x, at.y) else path.lineTo(at.x, at.y)
            }
            path.close()
            drawPath(path, accent.copy(alpha = 0.18f))
            drawPath(path, Color.White, style = Stroke(width = 4.dp.toPx()))
            drawPath(path, accent, style = Stroke(width = 2.dp.toPx()))
        }
        // Draw the casings first so neighbouring components share a continuous
        // outline at country scale without obscuring one another's centres.
        val centres = shape.markers.map { camera.project(it) }
        centres.forEach { drawCircle(Color.White, 8.dp.toPx(), it) }
        centres.forEach { drawCircle(accent, 5.dp.toPx(), it) }
    }
}
