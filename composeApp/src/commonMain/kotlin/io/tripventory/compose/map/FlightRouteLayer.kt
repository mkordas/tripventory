package io.tripventory.compose.map

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.flight.FlightRouteMap
import io.tripventory.shared.flight.FlightRouteStyle

/** Colours of the flight overlay; the same palette is used on every map that shows flights. */
internal class FlightRoutePalette(val completed: Color, val planned: Color, val unconfirmed: Color, val airportDot: Color)

@Composable
internal fun rememberFlightRoutePalette(): FlightRoutePalette {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return if (dark) FlightRoutePalette(Color(0xFFFFD166), Color(0xFF7DB7F5), Color(0xFFF5B041), Color.White)
    else FlightRoutePalette(Color(0xFFC2410C), Color(0xFF1D5FA8), Color(0xFFB45309), Color(0xFF0F172A))
}

/**
 * Generic flight overlay for any map drawn in the Robinson atlas coordinates (the picker and the flights-only map both call
 * it). Route estimates are split at the antimeridian before projection.
 * Call it inside the map's own transform; pass `1f / zoom` as [scale] so lines and dots keep their size when zoomed.
 * Lines and dots only show where flights went and never mark anything as visited.
 */
internal fun DrawScope.drawFlightRoutes(map: FlightRouteMap, palette: FlightRoutePalette, scale: Float = 1f, focus: Pair<String, String>? = null) {
    val width = size.width
    val height = size.height
    val line = 1.6.dp.toPx() * scale
    map.routes.forEach { route ->
        val color: Color
        val effect: PathEffect?
        when (route.style) {
            FlightRouteStyle.COMPLETED -> { color = palette.completed; effect = null }
            FlightRouteStyle.PLANNED -> { color = palette.planned; effect = PathEffect.dashPathEffect(floatArrayOf(9.dp.toPx() * scale, 5.dp.toPx() * scale)) }
            FlightRouteStyle.UNCONFIRMED -> { color = palette.unconfirmed; effect = PathEffect.dashPathEffect(floatArrayOf(1.dp.toPx() * scale, 4.dp.toPx() * scale)) }
        }
        route.segments.forEach { segment ->
            val path = Path()
            segment.forEachIndexed { i, point ->
                val o = point.offset(width, height)
                if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y)
            }
            val active = focus == (route.originIata to route.destinationIata) || focus == (route.destinationIata to route.originIata)
            drawPath(path, if (focus == null || active) color else color.copy(alpha = .4f), style = Stroke(width = if (active) line * 2 else line, cap = StrokeCap.Round, pathEffect = effect))
        }
    }
    map.airports.values.forEach { drawCircle(palette.airportDot, radius = 2.2.dp.toPx() * scale, center = it.offset(width, height)) }
}

private fun GeoCoordinate.offset(width: Float, height: Float): Offset {
    val (nx, ny) = WorldMapProjection.project(longitude, latitude)
    return Offset(nx * width, ny * height)
}
