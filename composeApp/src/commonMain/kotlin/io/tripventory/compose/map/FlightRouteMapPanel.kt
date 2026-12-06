package io.tripventory.compose.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiText
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.flight.FlightRouteMap
import io.tripventory.shared.flight.FlightRouteStyle

/**
 * Offline map of the user's flights as great-circle lines. Completed flights are solid, planned dashed, unconfirmed dotted;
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
    val completed = if (darkTheme) Color(0xFF7BE0B5) else Color(0xFF1D7350)
    val planned = if (darkTheme) Color(0xFF7DB7F5) else Color(0xFF1D5FA8)
    val unconfirmed = if (darkTheme) Color(0xFFF5B041) else Color(0xFFB45309)
    val dot = if (darkTheme) Color.White else Color(0xFF0F172A)

    Card(
        modifier = Modifier.fillMaxWidth().testTag("flight-route-map"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(strings.text(UiText.FM_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(strings.text(UiText.FM_INTRO), style = MaterialTheme.typography.bodySmall)
            if (map.routes.isEmpty()) {
                Text(strings.text(UiText.FM_EMPTY), style = MaterialTheme.typography.bodyMedium)
            } else {
                val summary = strings.text(UiText.FM_SUMMARY, map.routes.size, map.airports.size)
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val mapWidth = maxWidth.coerceAtMost(640.dp)
                    val mapHeight = mapWidth / WorldMapProjection.ASPECT_RATIO
                    val density = androidx.compose.ui.platform.LocalDensity.current
                    val widthPx = with(density) { mapWidth.toPx() }.coerceAtLeast(1f)
                    val heightPx = with(density) { mapHeight.toPx() }.coerceAtLeast(1f)
                    val atlas = remember(allRings, widthPx, heightPx) {
                        buildProjectedAtlas(WorldMapData.visibleRings(sourceRings = allRings), widthPx, heightPx)
                    }
                    Canvas(
                        Modifier.width(mapWidth).height(mapHeight).clip(RoundedCornerShape(12.dp)).background(ocean)
                            .semantics { contentDescription = summary }
                    ) {
                        atlas.rings.forEach { drawPath(it.path, land) }
                        val stroke = 2.dp.toPx()
                        map.routes.forEach { route ->
                            val (color, effect) = when (route.style) {
                                FlightRouteStyle.COMPLETED -> completed to null
                                FlightRouteStyle.PLANNED -> planned to PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 6.dp.toPx()))
                                FlightRouteStyle.UNCONFIRMED -> unconfirmed to PathEffect.dashPathEffect(floatArrayOf(1.dp.toPx(), 5.dp.toPx()))
                            }
                            route.segments.forEach { segment ->
                                val path = Path()
                                segment.forEachIndexed { i, p ->
                                    val o = p.offset(size.width, size.height)
                                    if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y)
                                }
                                drawPath(path, color, style = Stroke(width = stroke, cap = StrokeCap.Round, pathEffect = effect))
                            }
                        }
                        map.airports.values.forEach { drawCircle(dot, radius = 2.5.dp.toPx(), center = it.offset(size.width, size.height)) }
                    }
                }
                Text(summary, style = MaterialTheme.typography.bodySmall)
                Text(strings.text(UiText.FM_LEGEND), style = MaterialTheme.typography.bodySmall)
            }
            if (map.unplottableFlights > 0) {
                Text(strings.text(UiText.FM_UNPLOTTABLE, map.unplottableFlights), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private fun GeoCoordinate.offset(width: Float, height: Float): Offset {
    val (nx, ny) = WorldMapProjection.project(longitude, latitude)
    return Offset(nx * width, ny * height)
}
