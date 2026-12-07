package io.tripventory.compose.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.shared.domain.GeoCoordinate

/** A place on a trip; transit places are drawn hollow because their country is not counted. */
internal data class RoadTripMapStop(val coordinate: GeoCoordinate, val transit: Boolean)

/** Keeps at most [limit] points of a long GPS track (always the first and the last) so drawing stays light. */
internal fun thinTrack(track: List<GeoCoordinate>, limit: Int = 600): List<GeoCoordinate> {
    if (track.size <= limit) return track
    val step = (track.size - 1).toDouble() / (limit - 1)
    return (0 until limit).map { track[(it * step).toInt().coerceAtMost(track.lastIndex)] }
}

/**
 * The places of one trip on the offline world map, zoomed to fit: a dashed straight line from place to place for a
 * remembered trip (never the road taken), or the recorded GPS track as a solid line with its start and end.
 */
@Composable
internal fun RoadTripMap(stops: List<RoadTripMapStop>, track: List<GeoCoordinate>, description: String, modifier: Modifier = Modifier) {
    var allRings by remember { mutableStateOf(WorldMapData.rings) }
    LaunchedEffect(Unit) { if (allRings.isEmpty()) allRings = WorldMapData.ensureLoaded() }
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val land = if (dark) Color(0xFF2B3A4F) else Color(0xFFD7DEE8)
    val ocean = if (dark) Color(0xFF091524) else Color(0xFFEAF4FB)
    val line = MaterialTheme.colorScheme.primary
    val ring = MaterialTheme.colorScheme.surface
    val thinned = remember(track) { thinTrack(track) }
    // One continuous line even when the trip crosses the antimeridian: longitudes run past ±180 and a second copy of the land is drawn there.
    val unwrappedStops = remember(stops) { unwrapLongitudes(stops.map { it.coordinate }) }
    val unwrappedTrack = remember(unwrappedStops, thinned) {
        val own = unwrapLongitudes(thinned)
        // Put the track on the same turn of the world as the stops.
        val turns = if (own.isEmpty() || unwrappedStops.isEmpty()) 0.0
        else kotlin.math.round((unwrappedStops.map { it.longitude }.average() - own.map { it.longitude }.average()) / 360.0) * 360.0
        own.map { it.copy(longitude = it.longitude + turns) }
    }
    val unwrapped = remember(unwrappedStops, unwrappedTrack) { unwrappedStops + unwrappedTrack }
    androidx.compose.foundation.text.selection.DisableSelection { BoxWithConstraints(modifier.fillMaxWidth()) {
        val height = (maxWidth * 0.62f).coerceIn(220.dp, 380.dp)
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val heightPx = with(density) { height.toPx() }.coerceAtLeast(1f)
        val viewport = remember(unwrapped, widthPx, heightPx) {
            // One lone place would zoom in to street level; frame a few degrees around it instead.
            val framed = if (unwrapped.size == 1) {
                val p = unwrapped.first()
                listOf(p, UnwrappedPoint((p.latitude + 2.0).coerceAtMost(89.0), p.longitude + 2.0), UnwrappedPoint((p.latitude - 2.0).coerceAtLeast(-89.0), p.longitude - 2.0))
            } else unwrapped
            FlightRouteViewport.fitProjected(framed.map { WorldMapProjection.projectUnwrapped(it.longitude, it.latitude) }, widthPx, heightPx)
        }
        val baseHeight = widthPx / WorldMapProjection.ASPECT_RATIO
        val copies = remember(unwrapped) {
            if (unwrapped.isEmpty()) listOf(0) else worldCopiesFor(unwrapped.minOf { it.longitude }, unwrapped.maxOf { it.longitude }).ifEmpty { listOf(0) }
        }
        val atlases = remember(allRings, widthPx, copies) {
            val visible = WorldMapData.visibleRings(sourceRings = allRings)
            copies.map { buildProjectedAtlas(visible, widthPx, baseHeight, lonOffsetDegrees = 360.0 * it) }
        }
        Box(Modifier.fillMaxWidth().height(height).testTag("road-trip-detail-map")) {
            Canvas(Modifier.matchParentSize().clip(RoundedCornerShape(16.dp)).background(ocean).semantics { contentDescription = description }) {
                clipRect {
                    withTransform({
                        translate(viewport.translateX, viewport.translateY)
                        scale(viewport.zoom, viewport.zoom, pivot = Offset.Zero)
                    }) {
                        inset(0f, 0f, size.width - widthPx, size.height - baseHeight) {
                            atlases.forEach { atlas -> atlas.rings.forEach { drawPath(it.path, land) } }
                            drawRoadTrip(stops.map { it.transit }, unwrappedStops, unwrappedTrack, line, ring, scale = 1f / viewport.zoom)
                        }
                    }
                }
            }
        }
    } }
}

private fun DrawScope.drawRoadTrip(transit: List<Boolean>, stops: List<UnwrappedPoint>, track: List<UnwrappedPoint>, line: Color, ring: Color, scale: Float) {
    fun at(c: UnwrappedPoint): Offset {
        val (nx, ny) = WorldMapProjection.projectUnwrapped(c.longitude, c.latitude)
        return Offset(nx * size.width, ny * size.height)
    }
    val width = 2.dp.toPx() * scale
    if (track.size >= 2) {
        val path = Path()
        track.forEachIndexed { i, c -> val o = at(c); if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
        drawPath(path, line, style = Stroke(width = width, cap = StrokeCap.Round))
        drawCircle(Color(0xFF2E7D32), 5.dp.toPx() * scale, at(track.first()))
        drawCircle(Color(0xFFC62828), 5.dp.toPx() * scale, at(track.last()))
    }
    if (stops.size >= 2) {
        val path = Path()
        stops.forEachIndexed { i, s -> val o = at(s); if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
        drawPath(path, line, style = Stroke(width = width, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(9.dp.toPx() * scale, 6.dp.toPx() * scale))))
    }
    stops.forEachIndexed { index, stop ->
        val center = at(stop)
        drawCircle(ring, 6.dp.toPx() * scale, center)
        if (transit.getOrElse(index) { false }) drawCircle(line, 4.dp.toPx() * scale, center, style = Stroke(width = 1.6.dp.toPx() * scale))
        else drawCircle(line, 4.dp.toPx() * scale, center)
    }
}
