package io.tripventory.compose.map

import io.tripventory.compose.UiTextWorld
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
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import io.tripventory.compose.TripventoryIcons
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiText
import io.tripventory.shared.domain.GeoCoordinate

/** A place on a trip; transit places are drawn hollow because their country is not counted. */
internal data class RoadTripMapStop(val coordinate: GeoCoordinate, val transit: Boolean, val label: String = "")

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
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
    val labelBackground = ocean.copy(alpha = 0.82f)
    val strings = LocalUiStrings.current
    androidx.compose.foundation.text.selection.DisableSelection { BoxWithConstraints(modifier.fillMaxWidth()) {
        val height = (maxWidth * 0.62f).coerceIn(240.dp, 400.dp)
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val heightPx = with(density) { height.toPx() }.coerceAtLeast(1f)
        val viewport = remember(unwrapped, widthPx, heightPx) {
            // Never closer than a small area around the places: two stops a few km apart stay readable instead of landing on one pixel.
            val framed = if (unwrapped.isEmpty()) unwrapped else {
                val minLat = unwrapped.minOf { it.latitude }; val maxLat = unwrapped.maxOf { it.latitude }
                val minLon = unwrapped.minOf { it.longitude }; val maxLon = unwrapped.maxOf { it.longitude }
                val centreLat = (minLat + maxLat) / 2; val centreLon = (minLon + maxLon) / 2
                val halfLat = maxOf((maxLat - minLat) / 2, MIN_HALF_SPAN_LAT_DEGREES); val halfLon = maxOf((maxLon - minLon) / 2, MIN_HALF_SPAN_LON_DEGREES)
                listOf(
                    UnwrappedPoint((centreLat + halfLat).coerceAtMost(89.0), centreLon - halfLon), UnwrappedPoint((centreLat - halfLat).coerceAtLeast(-89.0), centreLon + halfLon)
                ) + (if (unwrapped.size > 1) unwrapped else emptyList())
            }
            FlightRouteViewport.fitProjected(framed.map { WorldMapProjection.projectUnwrapped(it.longitude, it.latitude) }, widthPx, heightPx, maxZoom = MAX_TRIP_ZOOM)
        }
        // Zoom and pan the user adds on top of the fitted view; both reset when the trip or the size changes.
        var userZoom by remember(viewport) { mutableFloatStateOf(1f) }
        var pan by remember(viewport) { mutableStateOf(Offset.Zero) }
        val centre = Offset(widthPx / 2f, heightPx / 2f)
        fun zoomAt(focus: Offset, factor: Float) {
            val next = (userZoom * factor).coerceIn(MIN_USER_ZOOM, MAX_USER_ZOOM)
            val z = next / userZoom
            pan = (focus - centre) * (1f - z) + pan * z
            userZoom = next
        }
        val zoom = viewport.zoom * userZoom
        val translateX = centre.x + userZoom * (viewport.translateX - centre.x) + pan.x
        val translateY = centre.y + userZoom * (viewport.translateY - centre.y) + pan.y
        val baseHeight = widthPx / WorldMapProjection.ASPECT_RATIO
        val copies = remember(unwrapped) {
            if (unwrapped.isEmpty()) listOf(0) else worldCopiesFor(unwrapped.minOf { it.longitude }, unwrapped.maxOf { it.longitude }).ifEmpty { listOf(0) }
        }
        val atlases = remember(allRings, widthPx, copies) {
            val visible = WorldMapData.visibleRings(sourceRings = allRings)
            copies.map { buildProjectedAtlas(visible, widthPx, baseHeight, lonOffsetDegrees = 360.0 * it) }
        }
        // Pan and zoom transform the same geometry; do not project and allocate a GPS path every frame.
        val projectedTrack = remember(unwrappedTrack, widthPx, baseHeight) {
            val points = roadGpsOffsets(unwrappedTrack, widthPx, baseHeight)
            if (points.size < 2) null else ProjectedRoadGpsTrack(
                Path().apply {
                    moveTo(points.first().x, points.first().y)
                    for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
                },
                points.first(), points.last(),
            )
        }
        Box(Modifier.fillMaxWidth().height(height).testTag("road-trip-detail-map")) {
            Canvas(
                Modifier.matchParentSize().clip(RoundedCornerShape(16.dp)).background(ocean).semantics { contentDescription = description }
                    .pointerInput(viewport) { detectTransformGestures { focus, panChange, zoomChange, _ -> zoomAt(focus, zoomChange); pan += panChange } }
                    .pointerInput(viewport) {
                        // Mouse wheel (web and desktop); touch devices use pinch above.
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                if (event.type == PointerEventType.Scroll) {
                                    val change = event.changes.firstOrNull() ?: continue
                                    zoomAt(change.position, if (change.scrollDelta.y < 0f) 1.25f else 0.8f)
                                    change.consume()
                                }
                            }
                        }
                    }
            ) {
                clipRect {
                    withTransform({
                        translate(translateX, translateY)
                        scale(zoom, zoom, pivot = Offset.Zero)
                    }) {
                        inset(0f, 0f, size.width - widthPx, size.height - baseHeight) {
                            atlases.forEach { atlas -> atlas.rings.forEach { drawPath(it.path, land) } }
                            drawRoadTrip(stops.map { it.transit }, unwrappedStops, projectedTrack, line, ring, scale = 1f / zoom)
                        }
                    }
                    // Names of the places, drawn in screen space so they keep their size; neighbours alternate above and below.
                    if (unwrappedTrack.isEmpty() && stops.size <= MAX_LABELLED_STOPS) {
                        unwrappedStops.forEachIndexed { index, point ->
                            val text = stops.getOrNull(index)?.label.orEmpty()
                            if (text.isBlank()) return@forEachIndexed
                            val (nx, ny) = WorldMapProjection.projectUnwrapped(point.longitude, point.latitude)
                            val x = nx * widthPx * zoom + translateX
                            val y = ny * baseHeight * zoom + translateY
                            val layout = textMeasurer.measure(text, labelStyle, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                constraints = androidx.compose.ui.unit.Constraints(maxWidth = (size.width * 0.5f).toInt().coerceAtLeast(1)))
                            val gap = 11.dp.toPx()
                            val topLeft = Offset(
                                (x - layout.size.width / 2f).coerceIn(4f, (size.width - layout.size.width - 4f).coerceAtLeast(4f)),
                                if (index % 2 == 0) y - gap - layout.size.height else y + gap
                            )
                            drawRoundRect(labelBackground, topLeft - Offset(4.dp.toPx(), 1.dp.toPx()), androidx.compose.ui.geometry.Size(layout.size.width + 8.dp.toPx(), layout.size.height + 2.dp.toPx()), androidx.compose.ui.geometry.CornerRadius(6.dp.toPx()))
                            drawText(layout, topLeft = topLeft)
                        }
                    }
                }
            }
            Column(Modifier.align(Alignment.TopEnd).padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                MapZoomButton(Icons.Filled.Add, strings.text(UiTextWorld.ROAD_ZOOM_IN), "road-trip-map-zoom-in") { zoomAt(centre, 1.6f) }
                MapZoomButton(TripventoryIcons.Remove, strings.text(UiTextWorld.ROAD_ZOOM_OUT), "road-trip-map-zoom-out") { zoomAt(centre, 1f / 1.6f) }
                MapZoomButton(TripventoryIcons.CenterFocusStrong, strings.text(UiTextWorld.ROAD_ZOOM_RESET), "road-trip-map-zoom-reset") { userZoom = 1f; pan = Offset.Zero }
            }
        }
    } }
}

@Composable
private fun MapZoomButton(icon: ImageVector, description: String, tag: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick, shape = CircleShape, color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f), shadowElevation = 2.dp,
        modifier = Modifier.size(48.dp).semantics { contentDescription = description }.testTag(tag)
    ) { Box(contentAlignment = Alignment.Center) { Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp)) } }
}

private const val MIN_HALF_SPAN_LON_DEGREES = 0.4
private const val MIN_HALF_SPAN_LAT_DEGREES = 0.25
private const val MAX_TRIP_ZOOM = 600f
private const val MIN_USER_ZOOM = 0.5f
private const val MAX_USER_ZOOM = 40f
private const val MAX_LABELLED_STOPS = 12

private data class ProjectedRoadGpsTrack(val path: Path, val start: Offset, val end: Offset)

internal fun roadGpsOffsets(track: List<UnwrappedPoint>, width: Float, height: Float): List<Offset> =
    track.map { point ->
        val (x, y) = WorldMapProjection.projectUnwrapped(point.longitude, point.latitude)
        Offset(x * width, y * height)
    }

private fun DrawScope.drawRoadTrip(transit: List<Boolean>, stops: List<UnwrappedPoint>, track: ProjectedRoadGpsTrack?, line: Color, ring: Color, scale: Float) {
    fun at(c: UnwrappedPoint): Offset {
        val (nx, ny) = WorldMapProjection.projectUnwrapped(c.longitude, c.latitude)
        return Offset(nx * size.width, ny * size.height)
    }
    val width = 2.dp.toPx() * scale
    if (track != null) {
        drawPath(track.path, line, style = Stroke(width = width, cap = StrokeCap.Round))
        drawCircle(Color(0xFF2E7D32), 5.dp.toPx() * scale, track.start)
        drawCircle(Color(0xFFC62828), 5.dp.toPx() * scale, track.end)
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
