package io.tripventory.compose.explore.map

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.rememberTextMeasurer
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.compose.map.countryLabelRegions
import io.tripventory.compose.map.drawCountryLabels
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.map.WorldMapRing
import io.tripventory.compose.map.worldCopiesFor
import kotlinx.coroutines.delay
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
)

internal data class AtlasPalette(
    val oceanTop: Color,
    val oceanBottom: Color,
    val graticule: Color,
    val unvisitedLand: Color,
    val visitedLand: Color,
    val border: Color,
    val visitedBorder: Color,
)

/** Flat colours until the painted atlas is read. The app has one theme, and it is dark. */
internal val FlatAtlasPalette = AtlasPalette(
    oceanTop = Color(0xFF0E2238),
    oceanBottom = Color(0xFF0A192B),
    graticule = Color(0x2293C5FD),
    unvisitedLand = Color(0xFF304454),
    visitedLand = Color(0xFF2E9E72),
    border = Color(0xFF71889B),
    visitedBorder = Color(0xFF6CD6AA),
)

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
            if (!hasPoint || abs(x - prevX) > ANTIMERIDIAN_JUMP_THRESHOLD) {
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

/** Optional deterministic render witness for the native scene fixture. Production leaves it null. */
internal data class AtlasPaintedFrame(
    val base: Boolean,
    val sheet: Boolean,
    val labels: Boolean,
    val waters: Boolean,
    val territories: Boolean,
) {
    val complete get() = base && sheet && labels && waters && territories
}

internal val LocalAtlasPaintedFrame = staticCompositionLocalOf<((AtlasPaintedFrame) -> Unit)?> { null }

/** Territory overlay switches for [AtlasBasemap] matching Tripventory's counting settings. */
data class AtlasTerritoryOptions(
    val includeUkConstituents: Boolean = false,
    val isoExpandedGroups: Set<String> = emptySet(),
    val includeDisputedOverlays: Boolean = true,
)

/**
 * Offline zero-network `ATLAS` basemap: painted relief, coasts, rivers, lakes, borders, roads, runways and names from
 * `files/atlas`, with visited countries tinted from `world_territories.bin` and horizontal world wrap.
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
    /** Places the traveller has been to; of these, the rivers and lakes light up along their course. */
    visitedPlaceIds: Set<String> = emptySet(),
    /** Screen positions of marks that other layers put on top, kept free of names. */
    markers: () -> List<Offset> = { emptyList() },
) {
    val font = MaterialTheme.typography.bodyMedium.fontFamily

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
    val labelRegions = remember(visibleRings, showCountryLabels, labelsOnly) {
        if (showCountryLabels || !labelsOnly) countryLabelRegions(visibleRings) else emptyList()
    }
    val labelMeasurer = rememberTextMeasurer(cacheSize = 192)
    val scope = rememberCoroutineScope()
    val store = remember { AtlasStore(scope) }
    val sheet = remember { AtlasSheet(store) }
    val observePaintedFrame = LocalAtlasPaintedFrame.current
    DisposableEffect(store) { onDispose { sheet.clear(); store.close() } }
    // A browser fetches the tiles. When the connection returns it asks again for those it missed.
    val disconnected by OfflineMode.disconnected.collectAsState()
    val overlay = AtlasOverlay(visibleRings, visitedCountryKeys, store.waters, visitedPlaceIds, camera.density)
    if (!labelsOnly) {
        LaunchedEffect(sheet, camera) { sheet.followZoom(camera) }
        LaunchedEffect(sheet, camera, overlay, disconnected) { sheet.paint(camera, overlay) }
        LaunchedEffect(store, disconnected) { if (store.reachable) retryUntil { store.loadLabels(); store.labels.isNotEmpty() } }
        LaunchedEffect(store, visitedPlaceIds.isEmpty(), disconnected) { if (store.reachable && visitedPlaceIds.isNotEmpty()) retryUntil { store.loadWaters(); store.waters.isNotEmpty() } }
    } else {
        LaunchedEffect(store, sheet) { sheet.clear(); store.close() }
    }

    Canvas(modifier = modifier) {
        store.version // redraw when tiles arrive
        val frame = AtlasFrame(camera, size.width, size.height)
        val plan = atlasPlan(camera)
        val copies = visibleWorldCopies(camera, size.width)
        val painted = !labelsOnly && store.painted
        if (painted) {
            with(sheet) {
                drawSheet(frame, camera.covered, overlay) {
                    drawAtlasGround(frame, store, AtlasPlan(AtlasKind.WORLD_2, near = false, lines = null, points = false)) {
                        drawVisitedCountries(frame, geometry, visitedCountryKeys, copies, onLand = false)
                    }
                    drawVisitedWaters(frame, store.waters, visitedPlaceIds, copies)
                }
            }
        } else if (!labelsOnly) drawAtlasBasemap(
            camera = camera,
            geometry = geometry,
            visitedCountryKeys = visitedCountryKeys,
            palette = FlatAtlasPalette,
        )
        if (painted && !camera.covered) {
            // Tiles that cannot be fetched now leave a blur. The countries come with the app and keep the place readable.
            if (bundledFilesNeedNetwork && disconnected && !sheet.rests(camera)) drawCountryOutlines(frame, geometry, copies)
            drawAtlasRim()
            val controls = listOfNotNull(mapControlsBounds)
            val marks = markers().map { Rect(it, 20.dp.toPx()) }
            val avoided = controls + marks + labelAvoidPoints.map { point ->
                val p = camera.project(point)
                Rect(p.x - 78.dp.toPx(), p.y - 28.dp.toPx(), p.x + 78.dp.toPx(), p.y + 58.dp.toPx())
            }
            val countries = if (camera.zoom in 2.6..5.7) {
                drawCountryLabels(labelRegions, names, labelMeasurer, true, avoided, halo = null, outline = AtlasInk.halo, project = camera::project)
            } else emptyList()
            with(AtlasLettering(labelMeasurer, font, size, avoided + countries)) {
                names(frame, store.labels, language.code, copies, water = true)
                if (plan.points) places(frame, store, language.code)
                names(frame, store.labels, language.code, copies, water = false)
            }
        } else if (showCountryLabels && camera.zoom in 3.0..8.0) {
            val controlsWidth = if (size.width < 520.dp.toPx()) 156.dp.toPx() else 60.dp.toPx()
            val controlsHeight = if (size.width < 520.dp.toPx()) 60.dp.toPx() else 156.dp.toPx()
            val avoided = labelAvoidPoints.map { point ->
                val p = camera.project(point)
                Rect(p.x - 78.dp.toPx(), p.y - 28.dp.toPx(), p.x + 78.dp.toPx(), p.y + 58.dp.toPx())
            } + (mapControlsBounds ?: Rect(size.width - controlsWidth, 0f, size.width, controlsHeight))
            drawCountryLabels(labelRegions, names, labelMeasurer, true, avoided, project = camera::project)
        }
        // Observe the actual frame, not merely a loaded resource or stable fallback.
        observePaintedFrame?.invoke(AtlasPaintedFrame(
            base = painted,
            sheet = sheet.frameComplete(camera),
            labels = store.labels.isNotEmpty(),
            waters = visitedPlaceIds.isEmpty() || store.waters.isNotEmpty(),
            territories = allRings.isNotEmpty(),
        ))
    }
}

/** A server may fail while the browser is online. Two more tries come later; after that the next start of the map has to do. */
private suspend fun retryUntil(done: suspend () -> Boolean) {
    repeat(3) {
        if (done()) return
        delay(15_000)
    }
}

private fun atlasPlan(camera: MapCameraState) = AtlasPlan.of(camera.zoom, camera.density, camera.worldSizePx, camera.covered)

/**
 * Colour over the visited countries. [onLand] keeps it on land that is already drawn, so it ends at the detailed coast although
 * the country shapes are coarser.
 */
internal fun DrawScope.drawVisitedCountries(
    frame: AtlasFrame, geometry: MercatorAtlasGeometry, visited: Set<String>, copies: List<Int>, onLand: Boolean,
) {
    if (visited.isEmpty()) return
    val scale = (frame.world / ATLAS_BASE_WORLD).toFloat()
    val alpha = visitedTintAlpha(frame.zoom)
    val line = Stroke(0.8.dp.toPx() / scale)
    val blend = if (onLand) BlendMode.SrcAtop else BlendMode.SrcOver
    for (copy in copies) withTransform({
        translate(frame.x(0.0, copy), frame.y(0.0))
        scale(scale, scale, pivot = Offset.Zero)
    }) {
        for (ring in geometry.rings) if (ring.countryKey in visited) {
            drawPath(ring.path, AtlasInk.visited, alpha, blendMode = blend)
            if (!onLand) drawPath(ring.path, AtlasInk.visitedLine, alpha * 0.8f, line)
        }
    }
}

private fun DrawScope.drawCountryOutlines(frame: AtlasFrame, geometry: MercatorAtlasGeometry, copies: List<Int>) {
    val scale = (frame.world / ATLAS_BASE_WORLD).toFloat()
    val line = Stroke(0.95.dp.toPx() / scale)
    for (copy in copies) withTransform({
        translate(frame.x(0.0, copy), frame.y(0.0))
        scale(scale, scale, pivot = Offset.Zero)
    }) {
        for (ring in geometry.rings) drawPath(ring.path, FlatAtlasPalette.unvisitedLand, 0.45f)
        for (ring in geometry.rings) drawPath(ring.path, FlatAtlasPalette.border, 1f, line)
    }
}

/** The flat drawing shown until the painted atlas is read, and for good if it cannot be read. */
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
    val borderStroke = Stroke(width = 0.95.dp.toPx() * invScale)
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

            // Territory polygons
            for (ring in geometry.rings) {
                val visited = ring.countryKey in visitedCountryKeys
                drawPath(
                    path = ring.path,
                    color = if (visited) palette.visitedLand else palette.unvisitedLand,
                )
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
}
