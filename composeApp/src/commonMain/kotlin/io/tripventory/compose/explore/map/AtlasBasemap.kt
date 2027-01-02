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
    // All shores share the same two opaque strokes. Preserve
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
    val land: Color,
    val border: Color,
)

internal fun atlasPaletteFor(darkTheme: Boolean): AtlasPalette = if (darkTheme) {
    AtlasPalette(
        oceanTop = Color(0xFF0E2238),
        oceanBottom = Color(0xFF0A192B),
        graticule = Color(0x2293C5FD),
        land = Color(0xFF304454),
        border = Color(0xFF71889B),
    )
} else {
    AtlasPalette(
        oceanTop = Color(0xFFDCEEF8),
        oceanBottom = Color(0xFFC8E3F3),
        graticule = Color(0x2E5B8FB9),
        land = Color(0xFFF3EFE6),
        border = Color(0xFFB9B5A8),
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

/** Degrees between local grid lines, keeping them a comfortable distance apart at every close zoom. */
internal fun localGridStep(worldSizePx: Double, minSpacingPx: Double): Double? =
    LOCAL_GRID_STEPS.firstOrNull { it / 360.0 * worldSizePx >= minSpacingPx }

private val LOCAL_GRID_STEPS = doubleArrayOf(0.01, 0.02, 0.05, 0.1, 0.2, 0.5, 1.0, 2.0, 5.0)
private const val LOCAL_GRID_MIN_ZOOM = 7.0

/** Territory overlay switches for [AtlasBasemap] matching Tripventory's counting settings. */
data class AtlasTerritoryOptions(
    val includeUkConstituents: Boolean = false,
    val isoExpandedGroups: Set<String> = emptySet(),
    val includeDisputedOverlays: Boolean = true,
)

/**
 * Offline zero-network `ATLAS` basemap rendered from bundled `world_territories.bin` geometry
 * re-based on Web Mercator, with horizontal world wrap. Every
 * country shares one land colour: on Explore the places are the only thing that stands out.
 */
@Composable
fun AtlasBasemap(
    camera: MapCameraState,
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
                drawPath(geometry.contours, Color(0xFF10273E), style = shelf)
                drawPath(geometry.contours, Color(0xFF17324C), style = inshore)
            }
            // Territory polygons
            for (ring in geometry.rings) {
                drawPath(
                    path = ring.path,
                    color = palette.land,
                )
            }
            // Keep shared borders legible even when the neighbouring polygon is drawn later.
            for (ring in geometry.rings) {
                drawPath(
                    path = ring.path,
                    color = palette.border,
                    style = borderStroke,
                )
            }
        }
    }

    // Bundled outlines have no local detail. A quiet grid keeps scale and motion readable up close.
    if (camera.zoom >= LOCAL_GRID_MIN_ZOOM) {
        val step = localGridStep(camera.worldSizePx, 72.dp.toPx().toDouble()) ?: return
        val bounds = camera.visibleBounds
        val line = palette.graticule.copy(alpha = palette.graticule.alpha * 0.7f)
        val stroke = 0.8.dp.toPx()
        val halfSpan = size.width * 0.5 / world * 360.0
        var lon = floor((camera.center.lon - halfSpan) / step) * step
        while (lon <= camera.center.lon + halfSpan) {
            val x = size.width * 0.5f + ((lon - camera.center.lon) / 360.0 * world).toFloat()
            drawLine(line, Offset(x, 0f), Offset(x, size.height), stroke)
            lon += step
        }
        var lat = floor(bounds.south / step) * step
        while (lat <= bounds.north) {
            val y = camera.project(GeoPoint(lat, camera.center.lon)).y
            drawLine(line, Offset(0f, y), Offset(size.width, y), stroke)
            lat += step
        }
    }
}
