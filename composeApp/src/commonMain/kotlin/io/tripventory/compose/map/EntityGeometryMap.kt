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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.text.drawText
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.api.EntityRefDto
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.PathEffect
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
import androidx.compose.ui.unit.Dp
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

    // Compact sites get local context even when a separate official point prevents a single art glyph.
    fun localAnchor(includeCluster: Boolean = false): UnwrappedPoint? {
        if (!includeCluster && (points.size > 1 || components.size > 1)) return null
        val primary = points.firstOrNull() ?: components.firstOrNull() ?: return null
        return primary.takeIf {
            all.all { vertex ->
                kotlin.math.abs(vertex.latitude - primary.latitude) <= 0.06 &&
                    kotlin.math.abs(vertex.longitude - primary.longitude) <= 0.09
            }
        }
    }

    fun fitViewport(
        width: Float, height: Float, attractionContext: Boolean, closeLinks: Boolean = false, regional: Boolean = false, countryScale: Boolean = false,
    ): FlightRouteViewport {
        if (all.isEmpty()) return FlightRouteViewport(1f, 0f, 0f)
        val minLat = all.minOf { it.latitude }
        val maxLat = all.maxOf { it.latitude }
        val minLon = all.minOf { it.longitude }
        val maxLon = all.maxOf { it.longitude }
        val local = !regional && !countryScale && attractionContext && localAnchor(includeCluster = closeLinks) != null
        val close = local && (closeLinks || all.size > 1)
        val halfLat = maxOf((maxLat - minLat) / 2, if (close) 0.055 else if (regional) REGIONAL_HALF_SPAN_LAT else if (local) 0.19 else if (attractionContext) CONTEXT_HALF_SPAN_LAT else MIN_HALF_SPAN_LAT)
        val halfLon = maxOf((maxLon - minLon) / 2, if (close) 0.095 else if (regional) REGIONAL_HALF_SPAN_LON else if (local) 0.34 else if (attractionContext) CONTEXT_HALF_SPAN_LON else MIN_HALF_SPAN_LON)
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
    catalogue: PlaceOfflineCatalogue? = null,
    links: List<EntityRefDto> = emptyList(),
    entityId: String? = null,
    /** Frames a city or hub in its wider region (coast, neighbours, nearby places) instead of a close crop. */
    regional: Boolean = false,
    corner: Dp = 16.dp,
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
    val attractionContext = shape.all.isNotEmpty() && (regional || placeLabel != null || !artKey.isNullOrBlank())
    val contextCenterLon = shape.centerLongitude.takeIf { attractionContext }
    // Eligibility for a single art glyph is intentionally narrower than geographic context.
    val landmarkAnchor = shape.localAnchor(includeCluster = true).takeIf { attractionContext }
    val linked = remember(links, landmarkAnchor) {
        if (landmarkAnchor == null) emptyList() else links.mapNotNull { ref ->
            val p = ref.mapPoint ?: return@mapNotNull null
            val lon = p.longitude + 360.0 * kotlin.math.round((landmarkAnchor.longitude - p.longitude) / 360.0)
            LocalLandmark(ref.name, lon, p.latitude)
        }
    }
    val closeLinks = !regional && landmarkAnchor != null && linked.all {
        kotlin.math.abs(it.lat - landmarkAnchor.latitude) <= 0.055 &&
            kotlin.math.abs(it.lon - landmarkAnchor.longitude) <= 0.095
    }
    val revision = catalogue?.snapshotUpdates?.collectAsState()?.value
    val languageCode = LocalUiStrings.current.language.code
    var resolvedLandmarks by remember(catalogue, landmarkAnchor, entityId, revision, languageCode) {
        mutableStateOf<List<LocalLandmark>?>(null)
    }
    LaunchedEffect(catalogue, landmarkAnchor, entityId, revision, languageCode) {
        if (catalogue != null && landmarkAnchor != null && entityId != null) {
            resolvedLandmarks = cancellableRunCatching {
                nearbyLandmarks(catalogue.all(), landmarkAnchor, entityId, languageCode)
            }.getOrNull().orEmpty()
        }
    }
    val landmarks = resolvedLandmarks.orEmpty()
    // An unresolved catalogue is not an empty neighbourhood. Start with the local frame and
    // use country context for a confirmed lone place (or when no catalogue can resolve one).
    val contextResolved = catalogue == null || entityId == null || resolvedLandmarks != null
    val alone = !regional && landmarkAnchor != null && contextResolved && linked.isEmpty() &&
        landmarks.none { it.isBeside(landmarkAnchor) }
    val markerPoint = shape.singleLandmarkAnchor()?.takeIf { attractionContext }?.takeIf { !artKey.isNullOrBlank() }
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
    // The hero card names the country itself; a regional map labels it in place.
    val mapCaption = if (regional) "" else countryContext.ifBlank { placeLabel.orEmpty() }
    val captionStyle = MaterialTheme.typography.labelMedium
    val visible = remember(allRings) { WorldMapData.visibleRings(sourceRings = allRings) }
    val labelRegions = remember(visible, attractionContext) { if (attractionContext) countryLabelRegions(visible) else emptyList() }
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = if (dark) Color(0xFFE0EDF5) else Color(0xFF24384E))
    val labelMeasurer = rememberTextMeasurer(cacheSize = 32)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val height = if (regional) (maxWidth * 0.6f).coerceIn(200.dp, 280.dp)
            else if (sidePanel) 248.dp else if (landmarkAnchor != null) (maxWidth * 0.6f).coerceIn(196.dp, 240.dp)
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
        val viewport = remember(shape, widthPx, heightPx, attractionContext, closeLinks, regional, alone) {
            shape.fitViewport(widthPx, heightPx, attractionContext, closeLinks, regional, countryScale = alone)
        }
        fun screen(lon: Double, lat: Double): Offset {
            val (nx, ny) = WorldMapProjection.projectUnwrapped(lon, lat)
            return Offset(nx * widthPx * viewport.zoom + viewport.translateX, ny * baseHeight * viewport.zoom + viewport.translateY)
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
            ).clip(RoundedCornerShape(corner)).background(ocean)
                .then(if (regional && dark) Modifier.background(Brush.radialGradient(listOf(Color(0xFF173252), ocean))) else Modifier)
                .semantics { contentDescription = description }) {
                clipRect {
                    withTransform({
                        translate(viewport.translateX, viewport.translateY)
                        scale(viewport.zoom, viewport.zoom, pivot = Offset.Zero)
                    }) {
                        inset(0f, 0f, size.width - widthPx, size.height - baseHeight) {
                            // A soft glow under the coast lifts the land off the water.
                            if (regional) for (width in listOf(14f, 8f, 4f)) atlases.forEach { atlas -> atlas.rings.forEach {
                                drawPath(it.path, accent.copy(alpha = 0.07f), style = Stroke(width = width.dp.toPx() / viewport.zoom))
                            } }
                            atlases.forEach { atlas -> atlas.rings.forEach { drawPath(it.path, land) } }
                            atlases.forEach { atlas -> atlas.rings.forEach { drawPath(it.path, border, style = Stroke(width = 0.9.dp.toPx() / viewport.zoom)) } }
                            drawEntity(shape, accent, scale = 1f / viewport.zoom, skipPoint = markerDrawing != null)
                        }
                    }
                    // Whole-degree graticule, like a printed atlas plate.
                    if (regional) shape.points.firstOrNull()?.let { point ->
                        val lat = kotlin.math.round(point.latitude)
                        val lon = kotlin.math.round(point.longitude)
                        val ink = accent.copy(alpha = 0.13f)
                        val dash = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 4.dp.toPx()))
                        for (step in -14..14 step 2) {
                            drawLine(ink, screen(lon + step, lat - 16), screen(lon + step, lat + 16), 1.dp.toPx(), pathEffect = dash)
                            drawLine(ink, screen(lon - 16, lat + step), screen(lon + 16, lat + step), 1.dp.toPx(), pathEffect = dash)
                        }
                    }
                    if (contextCenterLon != null) {
                        val avoided = mutableListOf(
                            Rect(size.width / 2f - 28.dp.toPx(), size.height / 2f - 28.dp.toPx(),
                                size.width / 2f + 28.dp.toPx(), size.height / 2f + 28.dp.toPx()),
                            Rect(0f, size.height - (captionSize?.height ?: 0) - 26.dp.toPx(),
                                size.width.coerceAtMost((captionSize?.width ?: 0) + 34.dp.toPx()), size.height),
                        )
                        if (landmarkAnchor != null) {
                            val center = screen(landmarkAnchor.longitude, landmarkAnchor.latitude)
                            // A local east-west scale remains useful inland, even without an offline catalogue.
                            val lat = landmarkAnchor.latitude
                            val lon = landmarkAnchor.longitude
                            val kmPerDegree = 111.195 * kotlin.math.cos(lat * kotlin.math.PI / 180)
                            val ink = labelStyle.color.copy(alpha = 0.8f)
                            if (kmPerDegree > 1.0) {
                                val pxPerKm = (screen(lon + 1.0, lat).x - center.x) / kmPerDegree.toFloat()
                                val steps = when {
                                    regional -> listOf(500, 200, 100, 50)
                                    alone -> listOf(200, 100, 50, 20, 10, 5, 2, 1)
                                    else -> listOf(50, 20, 10, 5, 2, 1)
                                }
                                val km = steps.firstOrNull { it * pxPerKm <= 82.dp.toPx() }
                                if (km != null) {
                                    val scaleText = labelMeasurer.measure("$km km", style = labelStyle)
                                    val end = if (regional) 16.dp.toPx() + km * pxPerKm else size.width - 16.dp.toPx()
                                    val start = end - km * pxPerKm
                                    // The hero card covers the foot of a regional map.
                                    val baseline = if (regional) scaleText.size.height + 16.dp.toPx() else size.height - 16.dp.toPx()
                                    val top = baseline - scaleText.size.height - 6.dp.toPx()
                                    val textLeft = if (regional) start else end - scaleText.size.width
                                    val left = minOf(start, textLeft)
                                    val area = Rect(left - 8.dp.toPx(), top - 4.dp.toPx(), if (regional) maxOf(end, start + scaleText.size.width) else size.width, if (regional) baseline else size.height)
                                    if (avoided.none { it.overlaps(area) }) {
                                        avoided.add(area)
                                        drawText(scaleText, topLeft = Offset(textLeft, top))
                                        drawLine(ink, Offset(start, baseline), Offset(end, baseline), 1.5.dp.toPx())
                                        for (x in listOf(start, end)) {
                                            drawLine(ink, Offset(x, baseline), Offset(x, baseline - 4.dp.toPx()), 1.5.dp.toPx())
                                        }
                                    }
                                }
                            }
                            // Use the scale of the projected parallel for distance guides, never synthetic terrain.
                            if (kmPerDegree > 1.0) {
                                val unit = (screen(lon + 1.0, lat).x - center.x) / kmPerDegree.toFloat()
                                val interval = listOf(1, 2, 5, 10, 20, 50).firstOrNull { it * unit >= 40.dp.toPx() }
                                if (interval != null) {
                                    for (i in 1..3) drawCircle(
                                        ink.copy(alpha = 0.12f), unit * interval * i, center,
                                        style = Stroke(width = 1.dp.toPx()),
                                    )
                                }
                            }
                            if (markerDrawing == null) {
                                drawCircle(accent.copy(alpha = 0.16f), 19.dp.toPx(), center)
                                drawCircle(accent.copy(alpha = 0.65f), 13.dp.toPx(), center, style = Stroke(1.dp.toPx()))
                                drawCircle(Color.White, 7.dp.toPx(), center)
                                drawCircle(accent, 5.dp.toPx(), center)
                            }
                            // The caption and primary marker always win. Reserve the actual measured
                            // text bounds before allowing any secondary or country labels to draw.
                            val gap = 6.dp.toPx()
                            val linkedDots = linked.map { screen(it.lon, it.lat) }
                            var count = 0
                            for (place in (linked + landmarks).distinctBy { it.lon to it.lat }) {
                                val dot = screen(place.lon, place.lat)
                                if (dot.x !in gap..(size.width - gap) || dot.y !in gap..(size.height - gap)) continue
                                val label = labelMeasurer.measure(place.name, style = labelStyle, maxLines = 1, softWrap = false)
                                val w = label.size.width.toFloat()
                                val h = label.size.height.toFloat()
                                val near = (dot - center).getDistance() < 30.dp.toPx()
                                val right = dot.x + gap * 2
                                val left = dot.x - w - gap * 2
                                val top = dot.y - h / 2
                                val above = minOf(center.y - 36.dp.toPx(), dot.y - gap * 2) - h
                                val below = maxOf(center.y + 36.dp.toPx(), dot.y + gap * 2)
                                val candidates = mutableListOf<Offset>()
                                if (!near) {
                                    candidates.add(Offset(right, top))
                                    candidates.add(Offset(left, top))
                                }
                                if (place in linked) {
                                    val x = (dot.x - w / 2).coerceIn(gap, (size.width - w - gap).coerceAtLeast(gap))
                                    candidates.add(Offset(x, if (dot.y > center.y) below else above))
                                    candidates.add(Offset(x, if (dot.y > center.y) above else below))
                                    candidates.add(Offset(x, gap))
                                    candidates.add(Offset(x, size.height - h - 48.dp.toPx()))
                                }
                                val position = candidates.firstOrNull { pos ->
                                    val bounds = Rect(pos.x - gap, pos.y - gap, pos.x + w + gap, pos.y + h + gap)
                                    bounds.left >= 0 && bounds.right <= size.width && bounds.top >= 0 && bounds.bottom <= size.height &&
                                        linkedDots.none { bounds.contains(it) } &&
                                        avoided.none { it.overlaps(bounds) }
                                } ?: continue
                                avoided.add(Rect(position.x - gap, position.y - gap, position.x + w + gap, position.y + h + gap))
                                if (position.y != top) {
                                    val end = Offset(position.x + w / 2, if (position.y < dot.y) position.y + h + gap / 2 else position.y - gap / 2)
                                    drawLine(ink, dot, end, 1.dp.toPx())
                                }
                                drawCircle(labelStyle.color, 2.5.dp.toPx(), dot)
                                drawText(label, topLeft = position)
                                count++
                                if (count == 5) break
                            }
                        }
                        // A regional map leaves naming to the card: atlas labels can contradict it on disputed ground.
                        drawCountryLabels(if (regional || (closeLinks && !alone)) emptyList() else labelRegions, names, labelMeasurer, dark, avoided, priorityKeys) { point ->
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

internal data class LocalLandmark(val name: String, val lon: Double, val lat: Double) {
    /** True when the close view around [anchor] can show this place. */
    fun isBeside(anchor: UnwrappedPoint): Boolean =
        kotlin.math.abs(lat - anchor.latitude) <= 0.055 && kotlin.math.abs(lon - anchor.longitude) <= 0.095
}

internal fun nearbyLandmarks(
    entries: List<PlaceSnapshotEntryDto>, anchor: UnwrappedPoint, id: String, language: String = "en",
): List<LocalLandmark> =
    entries.asSequence().filter { it.geoEntityId != id && it.lifecycleStatus == "ACTIVE" &&
        (it.entityType == "ATTRACTION" || it.isCuratedCity) && it.name.isNotBlank() }
        .mapNotNull { entry ->
            val lat = entry.latitude ?: return@mapNotNull null
            val lon = entry.longitude ?: return@mapNotNull null
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0 || kotlin.math.abs(lat - anchor.latitude) > 1.0) return@mapNotNull null
            val unwrapped = lon + 360.0 * kotlin.math.round((anchor.longitude - lon) / 360.0)
            if (kotlin.math.abs(unwrapped - anchor.longitude) > 2.0) return@mapNotNull null
            LocalLandmark(entry.explore?.localizedNames?.get(language) ?: entry.name, unwrapped, lat)
        }.sortedBy { kotlin.math.abs(it.lon - anchor.longitude) + kotlin.math.abs(it.lat - anchor.latitude) }
        .take(64).toList()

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
private const val REGIONAL_HALF_SPAN_LON = 3.0
private const val REGIONAL_HALF_SPAN_LAT = 2.0
private const val MAX_ZOOM = 1800f
