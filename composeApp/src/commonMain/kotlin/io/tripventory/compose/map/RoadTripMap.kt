package io.tripventory.compose.map

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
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
 * The places of one trip on the offline world map, zoomed to fit via shared [InteractiveWorldMapBox]:
 * a dashed straight line from place to place for a remembered trip, or the recorded GPS track as a solid line.
 */
@Composable
internal fun RoadTripMap(stops: List<RoadTripMapStop>, track: List<GeoCoordinate>, description: String, modifier: Modifier = Modifier, trackBreaks: Set<Int> = emptySet()) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val land = if (dark) Color(0xFF2B3A4F) else Color(0xFFD7DEE8)
    val ocean = if (dark) Color(0xFF091524) else Color(0xFFEAF4FB)
    val line = MaterialTheme.colorScheme.primary
    val ring = MaterialTheme.colorScheme.surface
    val thinnedRuns = remember(track, trackBreaks) {
        val starts = (listOf(0) + trackBreaks.filter { it in 1 until track.size }.sorted() + track.size).distinct()
        starts.zipWithNext().map { (from, to) -> thinTrack(track.subList(from, to)) }
    }
    val thinned = remember(thinnedRuns) { thinnedRuns.flatten() }
    val thinnedBreaks = remember(thinnedRuns) {
        thinnedRuns.runningFold(0) { count, run -> count + run.size }.drop(1).dropLast(1).toSet()
    }
    val unwrappedStops = remember(stops) { unwrapLongitudes(stops.map { it.coordinate }) }
    val unwrappedTrack = remember(unwrappedStops, thinned) {
        val own = unwrapLongitudes(thinned)
        val turns = if (own.isEmpty() || unwrappedStops.isEmpty()) 0.0
        else kotlin.math.round((unwrappedStops.map { it.longitude }.average() - own.map { it.longitude }.average()) / 360.0) * 360.0
        own.map { it.copy(longitude = it.longitude + turns) }
    }
    val unwrapped = remember(unwrappedStops, unwrappedTrack) { unwrappedStops + unwrappedTrack }
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
    val labelBackground = ocean.copy(alpha = 0.82f)

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val height = (maxWidth * 0.62f).coerceIn(240.dp, 400.dp)
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val baseHeight = widthPx / WorldMapProjection.ASPECT_RATIO
        val projectedTrack = remember(unwrappedTrack, thinnedBreaks, widthPx, baseHeight) {
            val points = roadGpsOffsets(unwrappedTrack, widthPx, baseHeight)
            if (points.size < 2) null else ProjectedRoadGpsTrack(
                Path().apply {
                    moveTo(points.first().x, points.first().y)
                    for (i in 1 until points.size) {
                        if (i in thinnedBreaks) moveTo(points[i].x, points[i].y)
                        else lineTo(points[i].x, points[i].y)
                    }
                },
                points.first(), points.last(),
            )
        }
        val transitFlags = remember(stops) { stops.map { it.transit } }

        InteractiveWorldMapBox(
            framingPoints = unwrapped,
            description = description,
            height = height,
            mapTestTag = "road-trip-detail-map",
            minHalfSpanLat = MIN_HALF_SPAN_LAT_DEGREES,
            minHalfSpanLon = MIN_HALF_SPAN_LON_DEGREES,
            maxFitZoom = roadTripFitZoom(stops.size, track.isNotEmpty()),
            minUserZoom = MIN_USER_ZOOM,
            maxUserZoom = MAX_USER_ZOOM,
            oceanColor = ocean,
            landColor = land,
            controlsAlignment = Alignment.TopEnd,
            zoomStepFactor = 1.6f,
            zoomInTag = "road-trip-map-zoom-in",
            zoomOutTag = "road-trip-map-zoom-out",
            resetTag = "road-trip-map-zoom-reset",
            alwaysShowReset = true,
            drawWorldOverlay = { scale ->
                drawRoadTrip(transitFlags, unwrappedStops, projectedTrack, line, ring, scale = scale)
            }
        ) { camera ->
            if (unwrappedTrack.isEmpty() && stops.size <= MAX_LABELLED_STOPS) {
                unwrappedStops.forEachIndexed { index, point ->
                    val text = stops.getOrNull(index)?.label.orEmpty()
                    if (text.isBlank()) return@forEachIndexed
                    val pt = camera.screenOffset(point)
                    val layout = textMeasurer.measure(
                        text, labelStyle, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        constraints = androidx.compose.ui.unit.Constraints(maxWidth = (size.width * 0.5f).toInt().coerceAtLeast(1))
                    )
                    val gap = 11.dp.toPx()
                    val topLeft = Offset(
                        (pt.x - layout.size.width / 2f).coerceIn(4f, (size.width - layout.size.width - 4f).coerceAtLeast(4f)),
                        if (index % 2 == 0) pt.y - gap - layout.size.height else pt.y + gap
                    )
                    drawRoundRect(
                        labelBackground,
                        topLeft - Offset(4.dp.toPx(), 1.dp.toPx()),
                        androidx.compose.ui.geometry.Size(layout.size.width + 8.dp.toPx(), layout.size.height + 2.dp.toPx()),
                        androidx.compose.ui.geometry.CornerRadius(6.dp.toPx())
                    )
                    drawText(layout, topLeft = topLeft)
                }
            }
        }
    }
}

private const val MIN_HALF_SPAN_LON_DEGREES = 0.4
private const val MIN_HALF_SPAN_LAT_DEGREES = 0.25
// The offline atlas draws coastlines, without street detail. A lone inland stop
// needs a regional view. Keep the much closer fit for actual routes and GPS.
internal fun roadTripFitZoom(stopCount: Int, hasTrack: Boolean): Float =
    if (stopCount == 1 && !hasTrack) 10f else 600f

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
