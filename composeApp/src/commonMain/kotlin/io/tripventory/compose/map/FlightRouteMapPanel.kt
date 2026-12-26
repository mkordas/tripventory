package io.tripventory.compose.map

import io.tripventory.compose.UiTextAviation
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiText
import io.tripventory.shared.flight.FlightRoute
import io.tripventory.shared.flight.FlightRouteMap

/** Shared notice for withheld (missing model) or closure-omitted flight route estimates. */
@Composable
internal fun FlightRouteAirspaceNotice(
    map: FlightRouteMap?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant
) {
    if (map == null || (!map.airspaceUnavailable && map.airspaceOmittedFlights == 0)) return
    val strings = LocalUiStrings.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (map.airspaceUnavailable) {
            Text(strings.text(UiTextAviation.FM_AIRSPACE_UNAVAILABLE), style = MaterialTheme.typography.bodySmall, color = color, modifier = Modifier.testTag("flight-route-airspace-unavailable"))
        }
        if (map.airspaceOmittedFlights > 0) {
            Text(strings.text(UiTextAviation.FM_AIRSPACE_OMITTED, map.airspaceOmittedFlights), style = MaterialTheme.typography.bodySmall, color = color, modifier = Modifier.testTag("flight-route-airspace-omitted"))
        }
    }
}

/**
 * Offline map of the user's flights as estimated routes. Completed flights are solid, planned dashed, unconfirmed dotted;
 * cancelled flights are not drawn. Lines and airport dots only show where flights went: they never mark a country, city or
 * airport as visited.
 */
@Composable
internal fun FlightRouteMapPanel(map: FlightRouteMap?) {
    val strings = LocalUiStrings.current
    if (map == null) return
    var allRings by remember { mutableStateOf(WorldMapData.rings) }
    LaunchedEffect(Unit) { if (allRings.isEmpty()) allRings = WorldMapData.ensureLoaded() }
    val darkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val land = if (darkTheme) Color(0xFF2B3A4F) else Color(0xFFD7DEE8)
    val ocean = if (darkTheme) Color(0xFF091524) else Color(0xFFEAF4FB)
    val palette = rememberFlightRoutePalette()

    Card(
        modifier = Modifier.fillMaxWidth().testTag("flight-route-map"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(strings.text(UiTextAviation.FM_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(strings.text(UiTextAviation.FM_INTRO), style = MaterialTheme.typography.bodySmall)
            if (map.routes.isEmpty()) {
                if (!map.airspaceUnavailable && map.airspaceOmittedFlights == 0 && map.unplottableFlights == 0) {
                    Text(strings.text(UiTextAviation.FM_EMPTY), style = MaterialTheme.typography.bodyMedium)
                }
            } else {
                val summary = strings.text(UiTextAviation.FM_SUMMARY, map.routes.size, map.airports.size)
                androidx.compose.foundation.text.selection.DisableSelection { BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val mapWidth = maxWidth.coerceAtMost(640.dp)
                    val mapHeight = mapWidth / WorldMapProjection.ASPECT_RATIO
                    val density = androidx.compose.ui.platform.LocalDensity.current
                    val widthPx = with(density) { mapWidth.toPx() }.coerceAtLeast(1f)
                    val heightPx = with(density) { mapHeight.toPx() }.coerceAtLeast(1f)
                    val atlas = remember(allRings, widthPx, heightPx) {
                        buildProjectedAtlas(WorldMapData.visibleRings(sourceRings = allRings), widthPx, heightPx)
                    }
                    var tapped by remember(map) { mutableStateOf<FlightRoute?>(null) }
                    Box(Modifier.width(mapWidth).height(mapHeight)) {
                        Canvas(
                            Modifier.matchParentSize().clip(RoundedCornerShape(12.dp)).background(ocean)
                                .semantics { contentDescription = summary }
                                .pointerInput(map) {
                                    detectTapGestures { tap ->
                                        tapped = FlightRouteHitTest.nearest(map, tap.x, tap.y, size.width.toFloat(), size.height.toFloat(), 10.dp.toPx())
                                    }
                                }
                        ) {
                            atlas.rings.forEach { drawPath(it.path, land) }
                            drawFlightRoutes(map, palette)
                        }
                        tapped?.let { FlightRoutePopup(it, map, onDismiss = { tapped = null }, modifier = Modifier.align(Alignment.TopStart).padding(8.dp)) }
                    }
                } }
                Text(summary, style = MaterialTheme.typography.bodySmall)
                Text(strings.text(UiTextAviation.FM_LEGEND), style = MaterialTheme.typography.bodySmall)
            }
            FlightRouteAirspaceNotice(map)
            if (map.unplottableFlights > 0) {
                Text(strings.text(UiTextAviation.FM_UNPLOTTABLE, map.unplottableFlights), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
