package io.tripventory.compose.map

import androidx.compose.foundation.Canvas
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
import io.tripventory.shared.flight.FlightRouteMap

/** The route of one flight, zoomed in so both airports and the great-circle arc fill the card. Offline, like the world map. */
@Composable
internal fun FlightZoomedRouteMap(map: FlightRouteMap, description: String, modifier: Modifier = Modifier, hero: Boolean = false) {
    var allRings by remember { mutableStateOf(WorldMapData.rings) }
    LaunchedEffect(Unit) { if (allRings.isEmpty()) allRings = WorldMapData.ensureLoaded() }
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val land = if (dark) Color(0xFF34465E) else Color(0xFFD7DEE8)
    val ocean = if (dark) Color(0xFF091321) else Color(0xFFEAF4FB)
    val palette = rememberFlightRoutePalette()
    androidx.compose.foundation.text.selection.DisableSelection { BoxWithConstraints(modifier.fillMaxWidth()) {
        val contentWidth = maxWidth
        val height = if (hero) 244.dp else (contentWidth * 0.62f).coerceIn(220.dp, 380.dp)
        val density = LocalDensity.current
        val widthPx = with(density) { contentWidth.toPx() }.coerceAtLeast(1f)
        val heightPx = with(density) { height.toPx() }.coerceAtLeast(1f)
        val viewport = remember(map, widthPx, heightPx) {
            FlightRouteViewport.fit(map.airports.values.toList(), widthPx, heightPx)
        }
        val baseHeight = widthPx / WorldMapProjection.ASPECT_RATIO
        val atlas = remember(allRings, widthPx) { buildProjectedAtlas(WorldMapData.visibleRings(sourceRings = allRings), widthPx, baseHeight) }
        val border = MaterialTheme.colorScheme.onSurfaceVariant
        Box(Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(16.dp)).testTag("flight-detail-map")) {
            Canvas(Modifier.matchParentSize().clip(RoundedCornerShape(16.dp)).background(ocean).semantics { contentDescription = description }) {
                clipRect {
                    withTransform({
                        translate(viewport.translateX, viewport.translateY)
                        scale(viewport.zoom, viewport.zoom, pivot = Offset.Zero)
                    }) {
                        inset(0f, 0f, size.width - widthPx, size.height - baseHeight) {
                            atlas.rings.forEach {
                                drawPath(it.path, land)
                                drawPath(it.path, border.copy(alpha = 0.48f), style = Stroke(width = 0.75.dp.toPx() / viewport.zoom))
                            }
                            drawFlightRoutes(map, palette, scale = 1f / viewport.zoom)
                        }
                    }
                }
            }
            if (allRings.isNotEmpty()) {
                // Place labels next to the real projected endpoints; never fabricate a location.
                // Very short/overlapping routes keep their dots and omit the labels.
                val points = map.airports.map { (iata, coordinate) ->
                    val (x, y) = WorldMapProjection.project(coordinate.longitude, coordinate.latitude)
                    iata to Offset(x * widthPx * viewport.zoom + viewport.translateX, y * baseHeight * viewport.zoom + viewport.translateY)
                }
                val labelWidth = 56.dp * density.fontScale.coerceAtLeast(1f)
                val minGap = with(density) { (labelWidth + 8.dp).toPx() }
                val separated = points.size == 2 && labelWidth <= contentWidth / 2 && (abs(points[0].second.x - points[1].second.x) >= minGap || abs(points[0].second.y - points[1].second.y) >= minGap)
                if (separated) points.forEach { (iata, point) ->
                    val x = with(density) { point.x.toDp() }
                    val y = with(density) { point.y.toDp() }
                    Surface(
                        modifier = Modifier.offset(
                            x = (x - labelWidth / 2).coerceIn(0.dp, (contentWidth - labelWidth).coerceAtLeast(0.dp)),
                            y = (y + 8.dp).coerceIn(0.dp, (height - 32.dp * density.fontScale.coerceAtLeast(1f)).coerceAtLeast(0.dp))
                        ).width(labelWidth).testTag("flight-map-label-$iata"),
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
                    ) {
                        Text(iata, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    } }
}
