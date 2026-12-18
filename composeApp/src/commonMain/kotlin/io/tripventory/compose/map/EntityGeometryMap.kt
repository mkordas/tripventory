package io.tripventory.compose.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.art.ArtLod
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.LocalPlaceArtStore
import io.tripventory.compose.art.drawPlaceArt
import io.tripventory.shared.api.EntityGeometryDto
import io.tripventory.shared.api.GeoPointDto
import io.tripventory.shared.domain.GeoCoordinate

/** The drawable vertices of an entity, in one list so a single antimeridian unwrap keeps every part on the same turn of the world. */
internal class EntityShape(val points: List<UnwrappedPoint>, val outlines: List<List<UnwrappedPoint>>, val components: List<UnwrappedPoint>) {
    val all: List<UnwrappedPoint> = points + outlines.flatten() + components

    /** Display bounds only. Neither this center nor the surrounding map changes the catalogue geometry. */
    val centerLongitude: Double? = all.takeIf { it.isNotEmpty() }?.let {
        (it.minOf { point -> point.longitude } + it.maxOf { point -> point.longitude }) / 2
    }

    /**
     * Keep a regional minimum span for attraction maps even when the shape is too complex
     * for a single signature-art marker. Larger serial sites retain their full extent.
     */
    fun fitViewport(width: Float, height: Float, attractionContext: Boolean): FlightRouteViewport {
        if (all.isEmpty()) return FlightRouteViewport(1f, 0f, 0f)
        val minLat = all.minOf { it.latitude }
        val maxLat = all.maxOf { it.latitude }
        val minLon = all.minOf { it.longitude }
        val maxLon = all.maxOf { it.longitude }
        val halfLat = maxOf((maxLat - minLat) / 2, if (attractionContext) CONTEXT_HALF_SPAN_LAT else MIN_HALF_SPAN_LAT)
        val halfLon = maxOf((maxLon - minLon) / 2, if (attractionContext) CONTEXT_HALF_SPAN_LON else MIN_HALF_SPAN_LON)
        val cLat = (minLat + maxLat) / 2
        val cLon = (minLon + maxLon) / 2
        val corners = listOf(cLon - halfLon, cLon + halfLon).flatMap { lon ->
            listOf((cLat - halfLat).coerceIn(-90.0, 90.0), (cLat + halfLat).coerceIn(-90.0, 90.0))
                .map { lat -> WorldMapProjection.projectUnwrapped(lon, lat) }
        }
        // Robinson is not rectangular in geographic coordinates. Include the actual vertices
        // as well, so a curved outline or an antimeridian-spanning site never gets cropped.
        val projected = corners + all.map { WorldMapProjection.projectUnwrapped(it.longitude, it.latitude) }
        return FlightRouteViewport.fitProjected(projected, width, height, maxZoom = MAX_ZOOM)
    }

    /** A non-serial place may have both a curated primary and a nearby official component point. */
    fun singleLandmarkAnchor(): UnwrappedPoint? {
        if (outlines.isNotEmpty() || components.size > 1 || points.distinct().size > 1) return null
        val primary = points.firstOrNull()
        val component = components.singleOrNull()
        if (primary == null) return component
        if (component == null) return primary
        // The two sources describe one site only if their coordinates are within ~200 m.
        val dy = (primary.latitude - component.latitude) * 111_195.0
        val dx = (primary.longitude - component.longitude) * 111_195.0 *
            kotlin.math.cos(primary.latitude * kotlin.math.PI / 180.0)
        return primary.takeIf { dx * dx + dy * dy <= 200.0 * 200.0 }
    }

    companion object {
        fun of(geometry: EntityGeometryDto): EntityShape {
            fun coords(list: List<GeoPointDto>) = list.mapNotNull { runCatching { GeoCoordinate(it.latitude, it.longitude) }.getOrNull() }
            val points = coords(geometry.points)
            val outlines = geometry.outlines.map(::coords)
            val components = coords(geometry.components)
            val unwrapped = unwrapLongitudes(points + outlines.flatten() + components)
            var cursor = 0
            fun take(n: Int) = unwrapped.subList(cursor, cursor + n).also { cursor += n }
            return EntityShape(take(points.size), outlines.map { take(it.size) }, take(components.size))
        }
    }
}

/**
 * Small offline map of one entity (TV-284): a dot for a point place, the outline of a polygon place, or one dot per
 * `COMPONENT_POINT` of a serial place. Zoomed to fit, never closer than a small area so a lone point stays readable.
 */
@Composable
internal fun EntityGeometryMap(
    geometry: EntityGeometryDto,
    description: String,
    modifier: Modifier = Modifier,
    artKey: String? = null,
    artState: InkState = InkState.GHOST,
    placeLabel: String? = null,
    sidePanel: Boolean = false,
    priorityCountryNames: Set<String> = emptySet(),
) {
    val store = LocalPlaceArtStore.current
    var drawing by remember(store, artKey) { mutableStateOf(store.getSyncOrNull(artKey)) }
    LaunchedEffect(store, artKey) {
        if (drawing == null && !artKey.isNullOrBlank()) drawing = store.get(artKey)
    }
    var allRings by remember { mutableStateOf(WorldMapData.rings) }
    LaunchedEffect(Unit) { if (allRings.isEmpty()) allRings = WorldMapData.ensureLoaded() }
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val land = if (dark) Color(0xFF304454) else Color(0xFFD7DEE8)
    val ocean = if (dark) Color(0xFF091524) else Color(0xFFEAF4FB)
    val border = if (dark) Color(0xFF71889B) else Color(0xFF9BA8B4)
    val accent = MaterialTheme.colorScheme.primary
    val shape = remember(geometry) { EntityShape.of(geometry) }
    val attractionContext = shape.all.isNotEmpty() && (placeLabel != null || !artKey.isNullOrBlank())
    val contextCenterLon = shape.centerLongitude.takeIf { attractionContext }
    // Eligibility for a single art glyph is intentionally narrower than geographic context.
    val landmarkAnchor = shape.singleLandmarkAnchor().takeIf { attractionContext }
    val markerPoint = landmarkAnchor.takeIf { !artKey.isNullOrBlank() }
    val markerDrawing = drawing?.takeIf { markerPoint != null }
    val language = LocalUiStrings.current.language
    val names = remember(language) { TerritoryNames.allFor(language) }
    val englishNames = remember(language) { TerritoryNames.allFor(UiLanguages.fromTag("en")) }
    val priorityKeys = remember(names, englishNames, priorityCountryNames) {
        names.keys.filterTo(linkedSetOf()) { key ->
            priorityCountryNames.any { name -> name.equals(names[key], ignoreCase = true) || name.equals(englishNames[key], ignoreCase = true) }
        }
    }
    // A compact country context remains readable even when a small country cannot fit
    // an interior map label. The attraction name is already in the card heading.
    val countryContext = remember(names, englishNames, priorityCountryNames) {
        priorityCountryNames.map { country ->
            val key = names.keys.firstOrNull { country.equals(names[it], ignoreCase = true) || country.equals(englishNames[it], ignoreCase = true) }
            key?.let { names[it] } ?: country
        }.distinct().joinToString(" · ")
    }
    val mapCaption = countryContext.ifBlank { placeLabel.orEmpty() }
    val captionStyle = MaterialTheme.typography.labelMedium
    val visible = remember(allRings) { WorldMapData.visibleRings(sourceRings = allRings) }
    val labelRegions = remember(visible, attractionContext) { if (attractionContext) countryLabelRegions(visible) else emptyList() }
    val labelMeasurer = rememberTextMeasurer(cacheSize = 32)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val height = if (sidePanel) 224.dp else if (landmarkAnchor != null) (maxWidth * 0.42f).coerceIn(168.dp, 208.dp)
            else (maxWidth * 0.5f).coerceIn(180.dp, 320.dp)
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val heightPx = with(density) { height.toPx() }.coerceAtLeast(1f)
        val baseHeight = widthPx / WorldMapProjection.ASPECT_RATIO
        val captionMaxWidth = with(density) { (maxWidth - 40.dp).coerceIn(1.dp, 220.dp).roundToPx() }.coerceAtLeast(1)
        val captionSize = if (mapCaption.isNotBlank()) labelMeasurer.measure(
            mapCaption, style = captionStyle, maxLines = 2, overflow = TextOverflow.Ellipsis,
            constraints = Constraints(maxWidth = captionMaxWidth),
        ).size else null
        val viewport = remember(shape, widthPx, heightPx, attractionContext) {
            shape.fitViewport(widthPx, heightPx, attractionContext)
        }
        val copies = remember(viewport, widthPx) {
            val west = (-viewport.translateX / viewport.zoom / widthPx * 360f - 180f).toDouble()
            val east = ((widthPx - viewport.translateX) / viewport.zoom / widthPx * 360f - 180f).toDouble()
            worldCopiesFor(west, east).ifEmpty { listOf(0) }
        }
        val atlases = remember(visible, widthPx, copies) {
            copies.map { buildProjectedAtlas(visible, widthPx, baseHeight, lonOffsetDegrees = 360.0 * it) }
        }
        Box(Modifier.fillMaxWidth().height(height).testTag("entity-geometry-map")) {
            Canvas(Modifier.matchParentSize().then(
                if (markerDrawing != null) Modifier.testTag("entity-geometry-art-ready-${artState.name.lowercase()}") else Modifier
            ).clip(RoundedCornerShape(16.dp)).background(ocean).semantics { contentDescription = description }) {
                clipRect {
                    withTransform({
                        translate(viewport.translateX, viewport.translateY)
                        scale(viewport.zoom, viewport.zoom, pivot = Offset.Zero)
                    }) {
                        inset(0f, 0f, size.width - widthPx, size.height - baseHeight) {
                            atlases.forEach { atlas -> atlas.rings.forEach { drawPath(it.path, land) } }
                            atlases.forEach { atlas -> atlas.rings.forEach { drawPath(it.path, border, style = Stroke(width = 0.9.dp.toPx() / viewport.zoom)) } }
                            drawEntity(shape, accent, scale = 1f / viewport.zoom, skipPoint = markerDrawing != null)
                        }
                    }
                    if (contextCenterLon != null) {
                        val avoided = listOf(
                            Rect(size.width / 2f - 28.dp.toPx(), size.height / 2f - 28.dp.toPx(),
                                size.width / 2f + 28.dp.toPx(), size.height / 2f + 28.dp.toPx()),
                            Rect(0f, size.height - (captionSize?.height ?: 0) - 26.dp.toPx(),
                                size.width.coerceAtMost((captionSize?.width ?: 0) + 34.dp.toPx()), size.height),
                        )
                        drawCountryLabels(labelRegions, names, labelMeasurer, dark, avoided, priorityKeys) { point ->
                            val lon = point.lon + 360.0 * kotlin.math.round((contextCenterLon - point.lon) / 360.0)
                            val (nx, ny) = WorldMapProjection.projectUnwrapped(lon, point.lat)
                            Offset(nx * widthPx * viewport.zoom + viewport.translateX, ny * baseHeight * viewport.zoom + viewport.translateY)
                        }
                    }
                    // Render in screen pixels after the geographic transform. A 36 dp
                    // glyph must stay 36 dp at every zoom, including the renderer's
                    // own inset and minimum-size calculations.
                    if (markerDrawing != null && markerPoint != null) {
                        val (nx, ny) = WorldMapProjection.projectUnwrapped(markerPoint.longitude, markerPoint.latitude)
                        val center = Offset(
                            nx * widthPx * viewport.zoom + viewport.translateX,
                            ny * baseHeight * viewport.zoom + viewport.translateY,
                        )
                        val side = 36.dp.toPx()
                        val left = center.x - side / 2f
                        val top = center.y - side / 2f
                        drawCircle(if (dark) Color(0xFF182336) else Color(0xFFF7F4EC), side * 0.61f, center)
                        drawCircle(accent, side * 0.61f, center, style = Stroke(width = 1.dp.toPx()))
                        inset(left, top, size.width - left - side, size.height - top - side) {
                            drawPlaceArt(drawing = markerDrawing, category = null, state = artState, lod = ArtLod.GLYPH, darkTheme = dark)
                        }
                    }
                }
            }
            if (attractionContext && mapCaption.isNotBlank()) {
                Surface(
                    modifier = Modifier.align(Alignment.BottomStart).padding(10.dp).widthIn(max = 240.dp),
                    shape = RoundedCornerShape(9.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
                ) {
                    Text(mapCaption, style = captionStyle, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp).testTag("entity-map-country-context"))
                }
            }
        }
    }
}

private fun DrawScope.drawEntity(
    shape: EntityShape,
    color: Color,
    scale: Float,
    skipPoint: Boolean,
) {
    fun at(p: UnwrappedPoint): Offset {
        val (nx, ny) = WorldMapProjection.projectUnwrapped(p.longitude, p.latitude)
        return Offset(nx * size.width, ny * size.height)
    }
    shape.outlines.forEach { ring ->
        val path = Path()
        ring.forEachIndexed { i, p -> val o = at(p); if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
        path.close()
        drawPath(path, color.copy(alpha = 0.35f))
        drawPath(path, color, style = Stroke(width = 1.6.dp.toPx() * scale))
    }
    (shape.points + shape.components).forEach { p ->
        val c = at(p)
        if (!skipPoint) {
            drawCircle(Color.White, 6.dp.toPx() * scale, c)
            drawCircle(color, 4.dp.toPx() * scale, c)
        }
    }
}

private const val CONTEXT_HALF_SPAN_LON = 5.0
private const val CONTEXT_HALF_SPAN_LAT = 3.5
private const val MIN_HALF_SPAN_LON = 0.4
private const val MIN_HALF_SPAN_LAT = 0.25
private const val MAX_ZOOM = 600f
