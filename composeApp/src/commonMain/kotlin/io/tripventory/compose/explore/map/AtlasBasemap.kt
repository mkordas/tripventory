package io.tripventory.compose.explore.map

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.rememberTextMeasurer
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.compose.map.countryLabelRegions
import io.tripventory.compose.map.drawCountryLabels
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.map.WorldMapRing
import io.tripventory.compose.map.worldCopiesFor
import io.tripventory.shared.explore.Geodesic
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

private const val ATLAS_BASE_WORLD: Float = 256f
private const val ANTIMERIDIAN_JUMP_THRESHOLD: Float = ATLAS_BASE_WORLD * 0.45f

internal data class MercatorRingPath(
    val countryKey: String,
    val path: Path,
)

internal data class MercatorAtlasGeometry(
    val rings: List<MercatorRingPath>,
    val parallelsY: List<Pair<Boolean, Float>>,
    val meridiansX: List<Float>,
) {
    // All unvisited and visited shores share the same two opaque strokes. Preserve
    // disjoint contours, but submit them once per pass instead of once per island.
    // Other maps using only the projected rings need no duplicate path storage.
    val contours: Path by lazy {
        Path().apply { for (ring in rings) addPath(ring.path) }
    }
}

internal data class AtlasPalette(
    val oceanTop: Color,
    val oceanBottom: Color,
    val graticule: Color,
    val unvisitedLand: Color,
    val visitedLand: Color,
    val border: Color,
    val visitedBorder: Color,
)

internal fun atlasPaletteFor(darkTheme: Boolean): AtlasPalette = if (darkTheme) {
    AtlasPalette(
        oceanTop = Color(0xFF0D2732),
        oceanBottom = Color(0xFF071620),
        graticule = Color(0x17A4D9DA),
        unvisitedLand = Color(0xFF28505A),
        visitedLand = Color(0xFF248875),
        border = Color(0xFF628085),
        visitedBorder = Color(0xFF60BD9F),
    )
} else {
    AtlasPalette(
        oceanTop = Color(0xFFDCEEF8),
        oceanBottom = Color(0xFFC8E3F3),
        graticule = Color(0x2E5B8FB9),
        unvisitedLand = Color(0xFFF3EFE6),
        visitedLand = Color(0xFF39A377),
        border = Color(0xFFB9B5A8),
        visitedBorder = Color(0xFF207552),
    )
}

/**
 * Computes the horizontal world copy indices (`k` in turns of 360°) that intersect the current
 * viewport, reusing [worldCopiesFor] for standard antimeridian wraps and extending if a wide
 * low-zoom viewport shows more than three copies.
 */
internal fun visibleWorldCopies(camera: MapCameraState, viewportWidthPx: Float): List<Int> {
    if (viewportWidthPx <= 0f) return listOf(0)
    val world = camera.worldSizePx
    val halfSpanDeg = (viewportWidthPx * 0.5 / world) * 360.0
    val minLon = camera.center.lon - halfSpanDeg
    val maxLon = camera.center.lon + halfSpanDeg
    if (minLon >= -540.0 && maxLon <= 540.0) {
        return worldCopiesFor(minLon, maxLon)
    }
    val minK = floor((minLon + 180.0) / 360.0).toInt()
    val maxK = ceil((maxLon - 180.0) / 360.0).toInt()
    return (minK..maxK).toList()
}

/**
 * Pre-projects [WorldMapRing]s into `[0f..256f] x [0f..256f]` Web-Mercator space once so pan/zoom
 * frames perform zero path allocations and stay 100% aligned with [MapCameraState.project].
 */
internal fun buildMercatorAtlasGeometry(rings: List<WorldMapRing>): MercatorAtlasGeometry {
    val projected = ArrayList<MercatorRingPath>(rings.size)
    for (ring in rings) {
        val path = Path()
        var hasPoint = false
        var prevX = 0f
        var i = 0
        while (i + 1 < ring.coordinates.size) {
            val lon = ring.coordinates[i].toDouble()
            val lat = ring.coordinates[i + 1].toDouble()
            val x = (MapCameraState.lonToMercatorX(lon) * ATLAS_BASE_WORLD).toFloat()
            val y = (MapCameraState.latToMercatorY(lat) * ATLAS_BASE_WORLD).toFloat()
            // The Antarctic closing edge runs along the clipped South Pole from +180 to -180.
            // Splitting it would close both halves diagonally through the continent.
            val polarEdge = i >= 2 && lat <= -Geodesic.MAX_MERCATOR_LAT &&
                ring.coordinates[i - 1] <= -Geodesic.MAX_MERCATOR_LAT
            if (!hasPoint || (!polarEdge && abs(x - prevX) > ANTIMERIDIAN_JUMP_THRESHOLD)) {
                path.moveTo(x, y)
            } else {
                path.lineTo(x, y)
            }
            hasPoint = true
            prevX = x
            i += 2
        }
        if (hasPoint) {
            path.close()
            projected.add(MercatorRingPath(ring.countryKey, path))
        }
    }
    val parallels = listOf(-60.0, -30.0, 0.0, 30.0, 60.0).map { lat ->
        (lat == 0.0) to (MapCameraState.latToMercatorY(lat) * ATLAS_BASE_WORLD).toFloat()
    }
    val meridians = listOf(-180.0, -120.0, -60.0, 0.0, 60.0, 120.0).map { lon ->
        (MapCameraState.lonToMercatorX(lon) * ATLAS_BASE_WORLD).toFloat()
    }
    return MercatorAtlasGeometry(projected, parallels, meridians)
}

/** Territory overlay switches for [AtlasBasemap] matching Tripventory's counting settings. */
data class AtlasTerritoryOptions(
    val includeUkConstituents: Boolean = false,
    val isoExpandedGroups: Set<String> = emptySet(),
    val includeDisputedOverlays: Boolean = true,
)

/**
 * Offline zero-network `ATLAS` basemap rendered from bundled `world_territories.bin` geometry
 * re-based on Web Mercator, with horizontal world wrap and visited-country tinting.
 */
@Composable
fun AtlasBasemap(
    camera: MapCameraState,
    visitedCountryKeys: Set<String> = emptySet(),
    territoryOptions: AtlasTerritoryOptions = AtlasTerritoryOptions(),
    modifier: Modifier = Modifier,
    labelAvoidPoints: List<GeoPoint> = emptyList(),
    showCountryLabels: Boolean = false,
    /** Hybrid imagery draws only the approved vector labels above the pictures. */
    labelsOnly: Boolean = false,
    mapControlsBounds: Rect? = null,
) {
    val darkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val palette = remember(darkTheme) { atlasPaletteFor(darkTheme) }

    var allRings by remember { mutableStateOf(WorldMapData.rings) }
    LaunchedEffect(Unit) {
        if (allRings.isEmpty()) {
            allRings = WorldMapData.ensureLoaded()
        }
    }

    val visibleRings = remember(
        allRings,
        territoryOptions.includeUkConstituents,
        territoryOptions.isoExpandedGroups,
        territoryOptions.includeDisputedOverlays,
    ) {
        WorldMapData.visibleRings(
            includeUkConstituents = territoryOptions.includeUkConstituents,
            expandedGroups = territoryOptions.isoExpandedGroups,
            sourceRings = allRings,
            includeDisputedOverlays = territoryOptions.includeDisputedOverlays,
        ).sortedBy { ring ->
            when (ring.countryKey) {
                in WorldMapData.PRIORITY_OVERLAY_KEYS -> 2
                in WorldMapData.SUBUNIT_KEYS -> 1
                else -> 0
            }
        }
    }

    val geometry = remember(visibleRings) { buildMercatorAtlasGeometry(visibleRings) }
    val language = LocalUiStrings.current.language
    val names = remember(language) { TerritoryNames.allFor(language) }
    val labelRegions = remember(visibleRings, showCountryLabels) {
        if (showCountryLabels) countryLabelRegions(visibleRings) else emptyList()
    }
    val labelMeasurer = rememberTextMeasurer(cacheSize = 32)

    Canvas(modifier = modifier) {
        if (!labelsOnly) drawAtlasBasemap(
            camera = camera,
            geometry = geometry,
            visitedCountryKeys = visitedCountryKeys,
            palette = palette,
        )
        if (showCountryLabels && camera.zoom in 3.0..8.0) {
            val controlsWidth = if (size.width < 520.dp.toPx()) 156.dp.toPx() else 60.dp.toPx()
            val controlsHeight = if (size.width < 520.dp.toPx()) 60.dp.toPx() else 156.dp.toPx()
            val avoided = labelAvoidPoints.map { point ->
                val p = camera.project(point)
                Rect(p.x - 78.dp.toPx(), p.y - 28.dp.toPx(), p.x + 78.dp.toPx(), p.y + 58.dp.toPx())
            } + (mapControlsBounds ?: Rect(size.width - controlsWidth, 0f, size.width, controlsHeight))
            drawCountryLabels(labelRegions, names, labelMeasurer, darkTheme, avoided, project = camera::project)
        }
    }
}

private fun DrawScope.drawAtlasBasemap(
    camera: MapCameraState,
    geometry: MercatorAtlasGeometry,
    visitedCountryKeys: Set<String>,
    palette: AtlasPalette,
) {
    // Calm ocean backdrop
    drawRect(brush = Brush.verticalGradient(listOf(palette.oceanTop, palette.oceanBottom)))

    val world = camera.worldSizePx.toFloat()
    if (world <= 0f) return
    val scale = world / ATLAS_BASE_WORLD
    val invScale = 1f / scale
    val cx = MapCameraState.lonToMercatorX(camera.center.lon).toFloat()
    val cy = MapCameraState.latToMercatorY(camera.center.lat).toFloat()
    val originY = size.height * 0.5f - cy * world
    val copies = visibleWorldCopies(camera, size.width)

    val gridWidth = 0.55.dp.toPx() * invScale
    val equatorWidth = 0.85.dp.toPx() * invScale
    val borderStroke = Stroke(width = 0.65.dp.toPx() * invScale)
    val night = palette.oceanTop.luminance() < .4f
    val inshore = Stroke(width = 2.8.dp.toPx() * invScale, join = StrokeJoin.Round)
    val shelf = Stroke(width = 7.dp.toPx() * invScale, join = StrokeJoin.Round)
    val landWash = Brush.verticalGradient(
        listOf(Color(0xFF203746), Color(0xFF386168), Color(0xFF25424E), Color(0xFF102532)),
        startY = 0f, endY = ATLAS_BASE_WORLD,
    )
    val visitedBorderStroke = Stroke(width = 0.85.dp.toPx() * invScale)

    for (copy in copies) {
        val originX = size.width * 0.5f - cx * world + copy * world
        withTransform({
            translate(left = originX, top = originY)
            scale(scaleX = scale, scaleY = scale, pivot = Offset.Zero)
        }) {
            // Subtle graticule lines
            for ((isEquator, py) in geometry.parallelsY) {
                drawLine(
                    color = if (isEquator) palette.graticule.copy(alpha = palette.graticule.alpha * 1.6f) else palette.graticule,
                    start = Offset(0f, py),
                    end = Offset(ATLAS_BASE_WORLD, py),
                    strokeWidth = if (isEquator) equatorWidth else gridWidth,
                )
            }
            for (mx in geometry.meridiansX) {
                drawLine(
                    color = palette.graticule,
                    start = Offset(mx, 0f),
                    end = Offset(mx, ATLAS_BASE_WORLD),
                    strokeWidth = gridWidth,
                )
            }

            // Draw the two coastal contours before the opaque land fills so inland
            // borders stay fine, even where several countries meet.
            if (night && camera.zoom <= 5.0) {
                // Opaque passes keep island chains from accumulating a bright halo.
                drawPath(geometry.contours, Color(0xFF112E3B), style = shelf)
                drawPath(geometry.contours, Color(0xFF193E48), style = inshore)
            }
            // Territory polygons
            for (ring in geometry.rings) {
                val visited = ring.countryKey in visitedCountryKeys
                if (night && !visited) drawPath(ring.path, landWash)
                else drawPath(ring.path, if (visited) palette.visitedLand else palette.unvisitedLand)
            }
            // Keep shared borders legible even when the neighbouring polygon is drawn later.
            for (ring in geometry.rings) {
                val visited = ring.countryKey in visitedCountryKeys
                drawPath(
                    path = ring.path,
                    color = if (visited) palette.visitedBorder else palette.border,
                    style = if (visited) visitedBorderStroke else borderStroke,
                )
            }
        }
    }
    if (night) {
        drawRect(Brush.radialGradient(
            listOf(Color.Transparent, Color(0x77030E19)),
            center = Offset(size.width / 2, size.height / 2), radius = size.maxDimension * .73f,
        ))
        if (camera.zoom <= 2.0) {
            drawRect(Brush.verticalGradient(
                listOf(Color.Transparent, palette.oceanBottom),
                startY = originY + world * .73f, endY = originY + world,
            ))
        }
    }
}
