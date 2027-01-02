package io.tripventory.compose.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Brush
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.flight.journey.UiTextFlightJourney
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import kotlin.math.abs
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.jetbrains.compose.resources.MissingResourceException
import io.tripventory.shared.flight.FlightRouteMap
import io.tripventory.shared.flight.FlightRouteStyle
import io.tripventory.shared.domain.GeoCoordinate

/** Treat only unavailable decoration as optional. Do not cache the fallback or hide decoding failures. */
internal suspend fun loadFlightRouteBasemap(
    load: suspend () -> List<WorldMapRing> = WorldMapData::ensureLoaded
): List<WorldMapRing> = try {
    load()
} catch (_: MissingResourceException) {
    // The Web resource reader can report a missing asset after this screen leaves composition.
    currentCoroutineContext().ensureActive()
    emptyList()
}

/** Centre a split single-flight view on the route so both Bering crossings stay continuous. */
internal fun centreFlightMap(map: FlightRouteMap): Pair<Double, FlightRouteMap> {
    val route = map.routes.singleOrNull() ?: return 0.0 to map
    if (route.segments.size <= 1) return 0.0 to map
    val points = unwrapLongitudes(route.segments.flatten())
    val west = points.minOf { it.longitude }
    val east = points.maxOf { it.longitude }
    if (east - west >= 360.0) return 0.0 to map
    val centre = (west + east) / 2
    val path = points.map { GeoCoordinate(it.latitude, it.longitude - centre) }.distinct()
    return centre to map.copy(
        routes = listOf(route.copy(segments = listOf(path))),
        airports = mapOf(route.originIata to path.first(), route.destinationIata to path.last())
    )
}

/** The route of one flight, zoomed in so both airports and the estimated route fill the card. Offline, like the world map. */
@Composable
internal fun FlightZoomedRouteMap(map: FlightRouteMap, description: String, modifier: Modifier = Modifier, hero: Boolean = false, countries: Map<String, String> = emptyMap(), focus: Pair<String, String>? = null, measurement: GeoCoordinate? = null, heading: Double? = null, openGlobe: (() -> Unit)? = null) {
    val (centre, drawing) = remember(map) { centreFlightMap(map) }
    var allRings by remember { mutableStateOf(WorldMapData.rings) }
    LaunchedEffect(Unit) { if (allRings.isEmpty()) allRings = loadFlightRouteBasemap() }
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val land = if (dark) Color(0xFF34465E) else Color(0xFFD7DEE8)
    val ocean = if (dark) Color(0xFF091321) else Color(0xFFEAF4FB)
    val palette = rememberFlightRoutePalette()
    var globe by remember(map) { mutableStateOf(false) }
    val showGlobe: () -> Unit = openGlobe ?: { globe = true }
    val globeLabel = LocalUiStrings.current.text(UiTextFlightJourney.VIEW_GLOBE) + " 3D"
    if (globe) FlightRouteGlobe(map, description, countries) { globe = false }
    androidx.compose.foundation.text.selection.DisableSelection { BoxWithConstraints(modifier.fillMaxWidth()) {
        val contentWidth = maxWidth
        val height = if (hero) 244.dp else (contentWidth * 0.62f).coerceIn(220.dp, 380.dp)
        val density = LocalDensity.current
        val widthPx = with(density) { contentWidth.toPx() }.coerceAtLeast(1f)
        val heightPx = with(density) { height.toPx() }.coerceAtLeast(1f)
        val baseHeight = widthPx / WorldMapProjection.ASPECT_RATIO
        val safeHeight = heightPx - with(density) { 42.dp.toPx() }
        val fitted = remember(map, widthPx, safeHeight) {
            FlightRouteViewport.fit(drawing.routes.flatMap { it.segments.flatten() }, widthPx, safeHeight)
        }
        var viewport by remember(fitted) { mutableStateOf(fitted) }
        fun adjust(factor: Float, pan: Offset = Offset.Zero) {
            viewport = viewport.adjusted(factor, pan, widthPx, heightPx, safeHeight)
        }
        val transform = rememberTransformableState { zoom, pan, _ -> adjust(zoom, pan) }
        val landRings = remember(allRings, widthPx, centre) {
            val visible = WorldMapData.visibleRings(sourceRings = allRings)
            val copies = if (centre == 0.0) listOf(0) else worldCopiesFor(centre - 180, centre + 180)
            copies.flatMap { buildProjectedAtlas(visible, widthPx, baseHeight, 360.0 * it - centre).rings }
        }
        val border = MaterialTheme.colorScheme.onSurfaceVariant
        Box(Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(16.dp)).testTag("flight-detail-map")) {
            Canvas(Modifier.matchParentSize()
                .background(Brush.verticalGradient(listOf(Color(0xFF112E49), ocean)))
                .semantics { contentDescription = description }
                .clickable(onClickLabel = globeLabel, onClick = showGlobe)
                .transformable(transform, canPan = { viewport.zoom > fitted.zoom + .01f })) {
                clipRect {
                    withTransform({
                        translate(viewport.translateX, viewport.translateY)
                        scale(viewport.zoom, viewport.zoom, pivot = Offset.Zero)
                    }) {
                        inset(0f, 0f, size.width - widthPx, size.height - baseHeight) {
                            val terrain = Brush.verticalGradient(listOf(land, Color(0xFF345865), land))
                            landRings.forEach {
                                drawPath(it.path, terrain)
                                drawPath(it.path, border.copy(alpha = 0.34f), style = Stroke(width = 0.75.dp.toPx() / viewport.zoom))
                            }
                            drawFlightRoutes(drawing, palette, scale = 1f / viewport.zoom, focus = focus)
                            drawSingleFlightDirection(drawing, palette, 1f / viewport.zoom, focus)
                            measurement?.let { fix ->
                                val lon = (fix.longitude - centre + 540.0) % 360.0 - 180.0
                                val (x, y) = WorldMapProjection.project(lon, fix.latitude)
                                val here = Offset(x * size.width, y * size.height)
                                val radius = 6.dp.toPx() / viewport.zoom
                                drawCircle(terrain, radius * 1.5f, here)
                                drawCircle(palette.airportDot, radius, here)
                                drawCircle(palette.airportDot, radius * 2, here, style = Stroke(radius / 4))
                                heading?.let {
                                    val angle = it * kotlin.math.PI / 180.0
                                    val direction = Offset(kotlin.math.sin(angle).toFloat(), -kotlin.math.cos(angle).toFloat())
                                    val side = Offset(-direction.y, direction.x) * radius
                                    val tip = here + direction * radius * 3f
                                    val base = here + direction * radius * 1.8f
                                    for (wing in listOf(base + side, base - side)) {
                                        drawLine(palette.airportDot, wing, tip, strokeWidth = radius / 2, cap = StrokeCap.Round)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            // Place labels next to the real projected endpoints; never fabricate a location.
            // Very short/overlapping routes keep their dots and omit the labels.
            val points = drawing.airports.filterKeys { focus == null || it == focus.first || it == focus.second }
                .map { (iata, coordinate) ->
                val (x, y) = WorldMapProjection.project(coordinate.longitude, coordinate.latitude)
                iata to Offset(x * widthPx * viewport.zoom + viewport.translateX, y * baseHeight * viewport.zoom + viewport.translateY)
            }
            val fontScale = density.fontScale.coerceAtLeast(1f)
            val labelWidth = 56.dp * fontScale
            val positions = with(density) {
                flightEndpointLabelPositions(
                    points.map { it.second }, widthPx, safeHeight, labelWidth.toPx(),
                    (32.dp * fontScale).toPx(), 8.dp.toPx()
                )
            }
            positions.forEachIndexed { index, position ->
                val (iata, point) = points[index]
                if (point.x !in 0f..widthPx || point.y !in 0f..heightPx) return@forEachIndexed
                Surface(
                    modifier = Modifier.offset(
                        x = with(density) { position.x.toDp() },
                        y = with(density) { position.y.toDp() }
                    ).width(labelWidth).testTag("flight-map-label-$iata"),
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
                ) {
                    Text(iata, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                }
            }
            Surface(onClick = showGlobe,
                modifier = Modifier.align(Alignment.BottomStart).padding(8.dp).testTag("flight-map-3d"),
                shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = .94f)) {
                Row(Modifier.heightIn(min = 44.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(TripventoryIcons.Public, globeLabel, Modifier.size(19.dp), tint = MaterialTheme.colorScheme.primary)
                    Text("3D", Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelLarge)
                }
            }
            FlightMapZoom("flight-map-zoom", onZoom = { adjust(it.toFloat()) }, reset = { viewport = fitted },
                modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
                canZoomOut = viewport.zoom > 1f, canZoomIn = viewport.zoom < 80f)
        }
    } }
}

/** Reject collisions after clamping, at the same positions used by the label overlays. */
internal fun flightEndpointLabelPositions(
    points: List<Offset>,
    contentWidthPx: Float,
    contentHeightPx: Float,
    labelWidthPx: Float,
    labelHeightPx: Float,
    insetPx: Float
): List<Offset> {
    if (points.size != 2 || labelWidthPx > contentWidthPx / 2 || labelHeightPx > contentHeightPx) return emptyList()
    val minEndpointGap = labelWidthPx + insetPx
    if (abs(points[0].x - points[1].x) < minEndpointGap &&
        abs(points[0].y - points[1].y) < minEndpointGap
    ) return emptyList()

    val positions = points.map { point ->
        Offset(
            (point.x - labelWidthPx / 2).coerceIn(0f, contentWidthPx - labelWidthPx),
            (point.y + insetPx).coerceIn(0f, contentHeightPx - labelHeightPx)
        )
    }
    val (first, second) = positions
    return if (abs(first.x - second.x) >= labelWidthPx || abs(first.y - second.y) >= labelHeightPx) {
        positions
    } else {
        emptyList()
    }
}

/** A single segment has a known direction, unlike an aggregated bidirectional map.
 * Keep the departure outlined and the arrival solid; use a chevron following the actual projected arc.
 * The overlay changes only the drawing, not airport visit or status semantics.
 */
private fun DrawScope.drawSingleFlightDirection(map: FlightRouteMap, palette: FlightRoutePalette, scale: Float, focus: Pair<String, String>?) {
    val route = if (focus == null) map.routes.singleOrNull() ?: return else map.routes.firstOrNull {
        focus == (it.originIata to it.destinationIata) || focus == (it.destinationIata to it.originIata)
    } ?: return
    fun project(point: GeoCoordinate): Offset {
        val (x, y) = WorldMapProjection.project(point.longitude, point.latitude)
        return Offset(x * size.width, y * size.height)
    }
    val start = map.airports[focus?.first ?: route.originIata]?.let(::project) ?: return
    val end = map.airports[focus?.second ?: route.destinationIata]?.let(::project) ?: return
    val distance = (end - start).getDistance()
    if (distance < 24.dp.toPx() * scale) return
    drawCircle(palette.airportDot, radius = 4.5.dp.toPx() * scale, center = start, style = Stroke(width = 1.dp.toPx() * scale))
    drawCircle(palette.airportDot, radius = 3.8.dp.toPx() * scale, center = end)

    // Choose a contiguous segment, so the arrow never bridges the antimeridian split.
    val segment = route.segments.maxByOrNull { it.size } ?: return
    if (segment.size < 2 || (project(segment.last()) - project(segment.first())).getDistance() < 48.dp.toPx() * scale) return
    val index = (segment.lastIndex - 1) / 2
    val before = project(segment[index])
    val after = project(segment[index + 1])
    val tangent = if (focus?.first == route.destinationIata) before - after else after - before
    val length = tangent.getDistance()
    if (length <= 0.001f) return
    val direction = tangent / length
    val normal = Offset(-direction.y, direction.x)
    val tip = (before + after) / 2f + direction * (4.dp.toPx() * scale)
    val base = tip - direction * (8.dp.toPx() * scale)
    val wing = normal * (4.dp.toPx() * scale)
    val color = when (route.style) {
        FlightRouteStyle.COMPLETED -> palette.completed
        FlightRouteStyle.PLANNED -> palette.planned
        FlightRouteStyle.UNCONFIRMED -> palette.unconfirmed
    }
    drawLine(color, base + wing, tip, strokeWidth = 1.8.dp.toPx() * scale, cap = StrokeCap.Round)
    drawLine(color, base - wing, tip, strokeWidth = 1.8.dp.toPx() * scale, cap = StrokeCap.Round)
}
