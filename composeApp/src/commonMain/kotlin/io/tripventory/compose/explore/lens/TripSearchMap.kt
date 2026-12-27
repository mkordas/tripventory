package io.tripventory.compose.explore.lens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.explore.ExploreStoreSnapshot
import io.tripventory.compose.explore.nextOverlapSelection
import io.tripventory.compose.explore.map.ExploreMap
import io.tripventory.compose.explore.map.MapCameraState
import io.tripventory.compose.explore.map.MapNodeMetadata
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.explore.*
import io.tripventory.shared.flight.journey.FlightJourneyEngine
import kotlin.math.abs
import kotlin.math.ceil

/** Sample only the recorded segments, using the same great-circle interpolation as the local corridor query. */
internal fun recordedTripMapPoints(search: TripSearch): List<GeoPoint> {
    if (search.area != TripArea.TRACK || search.points.isEmpty()) return emptyList()
    return buildList {
        add(search.points.first())
        for ((a, b) in search.points.zipWithNext()) {
            val steps = ceil(Geodesic.distanceMeters(a, b) / 20_000.0).toInt().coerceAtLeast(1)
            for (step in 1..steps) {
                if (step == steps) {
                    add(b) // Preserve even a numerically near-coincident saved endpoint.
                    continue
                }
                val point = FlightJourneyEngine.interpolateGreatCircle(
                    GeoCoordinate(a.lat, a.lon), GeoCoordinate(b.lat, b.lon), step.toDouble() / steps,
                ).first
                add(GeoPoint(point.latitude, point.longitude))
            }
        }
    }
}

/** Frame the actual search geometry, not only its hits. Even an empty search has a real location. */
internal fun tripMapFramePoints(search: TripSearch, track: List<GeoPoint>, hits: List<Hit>): List<GeoPoint> =
    (if (search.area == TripArea.TRACK) track else search.points).flatMap { point ->
        listOf(point) + listOf(0.0, 90.0, 180.0, 270.0).map { bearing ->
            geodesicDestination(point, bearing, search.area.km * 1000.0)
        }
    } + hits.map { it.matchedPoint }

/** Reuse the normal clustering algorithm, but retain each hit's actual matched component point. */
internal fun tripMapIndex(index: ExploreIndex, hits: List<Hit>): ExploreIndex =
    ExploreIndex(hits.mapNotNull { hit ->
        index.findById(hit.placeId)?.copy(
            lat = hit.matchedPoint.lat, lon = hit.matchedPoint.lon,
            componentCount = 0, componentPoints = emptyList(),
        )
    })

/** Unknown member history is not a zero or partially-known cluster progress estimate. */
internal fun tripMapClusterHistoryKnown(node: MapNode.Cluster, snapshot: ExploreStoreSnapshot): Boolean =
    !snapshot.state.isPartial && node.memberIds.isNotEmpty() && node.memberIds.all { snapshot.knownInk(it) != null }

internal fun tripMapHistorySafeNodes(nodes: List<MapNode>, snapshot: ExploreStoreSnapshot): List<MapNode> =
    nodes.map { node ->
        if (node is MapNode.Cluster && !tripMapClusterHistoryKnown(node, snapshot)) node.copy(been = 0, want = 0)
        else node
    }

@Composable
internal fun TripMap(
    search: TripSearch,
    hits: List<Hit>,
    selected: String?,
    index: ExploreIndex,
    snapshot: ExploreStoreSnapshot,
    mapHeight: Dp = 192.dp,
    select: (String) -> Unit,
) {
    val strings = LocalUiStrings.current
    val camera = remember { MapCameraState(preventRepeatedWorld = true) }
    val track = remember(search) { recordedTripMapPoints(search) }
    val frame = remember(search, track, hits) { tripMapFramePoints(search, track, hits) }
    val mapped = remember(index, hits) { tripMapIndex(index, hits) }
    val knownState = remember(snapshot) {
        if (snapshot.serverRevision == null || snapshot.editionMismatch) ExploreState()
        else snapshot.state.copy(
            footprintBeenIds = snapshot.state.footprintBeenIds - snapshot.uncertainPlaces,
            evidencesByPlace = snapshot.state.evidencesByPlace.filterKeys { it !in snapshot.uncertainPlaces },
            wantEpisodesByPlace = snapshot.state.wantEpisodesByPlace.filterKeys { it !in snapshot.uncertainPlaces },
        )
    }
    val nodes = remember(mapped, knownState, snapshot, camera.integerZoom) {
        tripMapHistorySafeNodes(mapped.nodes(ExploreQuery(), knownState, camera.integerZoom), snapshot)
    }
    var framed by remember { mutableStateOf(false) }
    LaunchedEffect(camera.viewportSize, selected) {
        if (camera.viewportSize.width == 0) return@LaunchedEffect
        val point = hits.firstOrNull { it.placeId == selected }?.matchedPoint
        if (point != null) camera.moveTo(point, maxOf(camera.zoom, 11.0))
        else if (frame.isNotEmpty()) camera.fit(GeoBounds.fromPoints(frame))
        framed = true
    }
    Box(Modifier.fillMaxWidth().height(mapHeight).clip(MaterialTheme.shapes.medium).testTag("next-trip-map")) {
        ExploreMap(
            camera, nodes, selected,
            { node ->
                when (node) {
                    is MapNode.Place -> select(node.id)
                    is MapNode.Cluster -> select(nextOverlapSelection(node, selected))
                }
            },
            { _, _ -> },
            modifier = Modifier.fillMaxSize(),
            showSinglePlaceLabel = true,
            wheelZoomRequiresModifier = true, // A normal wheel scroll must reach the results list.
            nodeMetadata = { node ->
                val id = when (node) {
                    is MapNode.Place -> node.id
                    is MapNode.Cluster -> node.topPlaceId
                }
                index.findById(id)?.let {
                    val unknownCluster = node is MapNode.Cluster && !tripMapClusterHistoryKnown(node, snapshot)
                    val description = if (node is MapNode.Cluster && unknownCluster)
                        strings.text(UiTextWorld.EXPLORE_COUNTER_PLACES_HERE, node.total) + " · " + it.name else null
                    MapNodeMetadata(name = it.name, prominence = it.prominence, artKey = it.artKey,
                        categoryCode = it.categoryCode, inkState = snapshot.knownInk(it.id).takeUnless { unknownCluster },
                        contentDescription = description)
                }
            },
            contextLayer = { current, modifier ->
                TripMapContext(search, track, current, modifier)
            },
        )
        if (framed) TripMapScale(camera, Modifier.align(Alignment.TopStart).padding(6.dp))
    }
}

@Composable
private fun TripMapContext(search: TripSearch, track: List<GeoPoint>, camera: MapCameraState, modifier: Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    val background = MaterialTheme.colorScheme.surface
    Box(modifier.fillMaxSize().testTag("next-trip-map-context")) {
        if (search.area != TripArea.TRACK) {
            // Independent stop radii: never join stops into a fictional corridor.
            search.points.distinct().forEach { origin ->
                AroundMeRing(origin, search.area.km * 1000.0, camera)
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            val project = camera.projector()
            if (search.area == TripArea.TRACK) {
                // The path is sampled from the actual stored recording, never the stop list.
                for ((a, b) in track.zipWithNext()) {
                    val start = project(a)
                    val end = project(b)
                    // The wrapped projector can put the two sides of the world far apart.
                    if (abs(start.x - end.x) <= camera.worldSizePx / 2.0) {
                        drawLine(accent, start, end, strokeWidth = 3.dp.toPx())
                    }
                }
            }
            val anchors = if (search.area == TripArea.TRACK) listOfNotNull(track.firstOrNull(), track.lastOrNull())
                else search.points.distinct()
            anchors.forEach { origin ->
                val point = project(origin)
                drawCircle(background, radius = 7.dp.toPx(), center = point)
                drawCircle(accent, radius = 6.dp.toPx(), center = point, style = Stroke(2.dp.toPx()))
                drawCircle(accent, radius = 2.dp.toPx(), center = point)
            }
        }
    }
}

/** North-up map scale measured in the current camera, with no network/provider. */
@Composable
private fun TripMapScale(camera: MapCameraState, modifier: Modifier) {
    if (camera.viewportSize.width <= 0 || camera.viewportSize.height <= 0) return
    val strings = LocalUiStrings.current
    val maximumDp = 72.0
    val center = camera.viewportCenter
    val delta = (maximumDp * camera.density).toFloat() / 2f
    val available = Geodesic.distanceMeters(
        camera.unproject(center - Offset(delta, 0f)), camera.unproject(center + Offset(delta, 0f)),
    )
    if (!available.isFinite() || available <= 0.0) return
    val scale = listOf(10_000_000, 5_000_000, 2_000_000, 1_000_000, 500_000, 200_000, 100_000,
        50_000, 20_000, 10_000, 5_000, 2_000, 1_000, 500, 200, 100, 50, 20, 10, 5, 2, 1)
        .firstOrNull { it <= available } ?: return
    val label = if (scale >= 1000) strings.text(UiTextWorld.EXPLORE_LENS_RADIUS, strings.decimal(scale / 1000.0, 0))
        else strings.integer(scale.toLong()) + "\u00A0m"
    Surface(modifier.testTag("next-trip-scale"), shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)) {
        Column(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall)
            Box(Modifier.width((maximumDp * scale / available).dp).height(2.dp).background(MaterialTheme.colorScheme.onSurface))
        }
    }
}
