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
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.shared.flight.FlightRouteMap

/** The route of one flight, zoomed in so both airports and the great-circle arc fill the card. Offline, like the world map. */
@Composable
internal fun FlightZoomedRouteMap(map: FlightRouteMap, description: String, modifier: Modifier = Modifier) {
    var allRings by remember { mutableStateOf(WorldMapData.rings) }
    LaunchedEffect(Unit) { if (allRings.isEmpty()) allRings = WorldMapData.ensureLoaded() }
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val land = if (dark) Color(0xFF2B3A4F) else Color(0xFFD7DEE8)
    val ocean = if (dark) Color(0xFF091524) else Color(0xFFEAF4FB)
    val palette = rememberFlightRoutePalette()
    androidx.compose.foundation.text.selection.DisableSelection { BoxWithConstraints(modifier.fillMaxWidth()) {
        val height = (maxWidth * 0.62f).coerceIn(220.dp, 380.dp)
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val heightPx = with(density) { height.toPx() }.coerceAtLeast(1f)
        val viewport = remember(map, widthPx, heightPx) {
            FlightRouteViewport.fit(map.airports.values.toList(), widthPx, heightPx)
        }
        val baseHeight = widthPx / WorldMapProjection.ASPECT_RATIO
        val atlas = remember(allRings, widthPx) { buildProjectedAtlas(WorldMapData.visibleRings(sourceRings = allRings), widthPx, baseHeight) }
        Box(Modifier.fillMaxWidth().height(height).testTag("flight-detail-map")) {
            Canvas(Modifier.matchParentSize().clip(RoundedCornerShape(16.dp)).background(ocean).semantics { contentDescription = description }) {
                clipRect {
                    withTransform({
                        translate(viewport.translateX, viewport.translateY)
                        scale(viewport.zoom, viewport.zoom, pivot = Offset.Zero)
                    }) {
                        inset(0f, 0f, size.width - widthPx, size.height - baseHeight) {
                            atlas.rings.forEach { drawPath(it.path, land) }
                            drawFlightRoutes(map, palette, scale = 1f / viewport.zoom)
                        }
                    }
                }
            }
        }
    } }
}
