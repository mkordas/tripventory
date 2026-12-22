package io.tripventory.compose.map

import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.countries.CountryCategorySelection
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.pow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.icons.CollectibleEmblems
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import io.tripventory.compose.UiText
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.flight.FlightRoute

/**
 * Interactive, 100% offline world atlas rendered with Compose Canvas from bundled
 * Natural Earth 1:10m outlines (`files/map/world_territories.bin`) using the Robinson projection.
 * Works identically on Android, iOS, JVM Desktop, and Web/Wasm.
 */
/** Far enough in to tell apart and tap Guernsey, Alderney and Sark. */
private const val MAX_MAP_ZOOM = 40f

@Composable
internal fun CountryMapPicker(
    countries: List<CountryItemDto>,
    selectedCountryId: String?,
    description: String,
    selection: CountryCategorySelection = CountryCategorySelection(emptySet()),
    flightRoutes: io.tripventory.shared.flight.FlightRouteMap? = null,
    landmarkPins: List<CollectedLandmarkPin> = emptyList(),
    /** Session-only marks over airport-contact-only countries (TV-341); never alters the actual fill. */
    airportContactKeys: Set<String> = emptySet(),
    onSelect: (CountryItemDto) -> Unit
) {
    val includeUkConstituents = selection.includeUkConstituents
    val isoExpandedGroups = selection.isoExpandedGroups
    val includeDisputedOverlays = selection.includeDisputedOverlays
    val routePalette = rememberFlightRoutePalette()
    val strings = LocalUiStrings.current
    var allRings by remember { mutableStateOf(WorldMapData.rings) }
    LaunchedEffect(Unit) {
        if (allRings.isEmpty()) {
            allRings = WorldMapData.ensureLoaded()
        }
    }
    val mapRings = remember(allRings, includeUkConstituents, isoExpandedGroups, includeDisputedOverlays) {
        WorldMapData.visibleRings(
            includeUkConstituents = includeUkConstituents,
            expandedGroups = isoExpandedGroups,
            sourceRings = allRings,
            includeDisputedOverlays = includeDisputedOverlays
        ).sortedBy { ring ->
            when (ring.countryKey) {
                in WorldMapData.PRIORITY_OVERLAY_KEYS -> 2
                in WorldMapData.SUBUNIT_KEYS -> 1
                else -> 0
            }
        }
    }
    var zoom by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
    var tappedRoute by remember(flightRoutes) { mutableStateOf<FlightRoute?>(null) }
    // Collected-landmark pins are on by default; the pill in the control row switches them off.
    var showLandmarks by remember { mutableStateOf(true) }
    val landmarkIcons = CollectibleCategory.entries.map { category ->
        category to rememberVectorPainter(CollectibleEmblems.of(category))
    }.toMap()
    var tappedLandmark by remember(landmarkPins) { mutableStateOf<CollectedLandmarkPin?>(null) }
    val landmarkPoints = remember(landmarkPins) {
        landmarkPins.map { it to WorldMapProjection.project(it.longitude, it.latitude) }
    }
    LaunchedEffect(zoom, panX, panY, selectedCountryId) { tappedRoute = null; tappedLandmark = null }

    val selected = countries.firstOrNull { it.geoEntityId == selectedCountryId }
    val darkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val landmarkGlyphSize = with(androidx.compose.ui.platform.LocalDensity.current) { 24.dp.roundToPx() }.coerceAtLeast(1)
    val landmarkGlyphs = rememberCollectedLandmarkGlyphs(landmarkPins, darkTheme, landmarkGlyphSize)
    val oceanTop = if (darkTheme) Color(0xFF0E2238) else Color(0xFFD9EEFA)
    val oceanBottom = if (darkTheme) Color(0xFF0A192B) else Color(0xFFC2E2F5)
    val markColor = io.tripventory.compose.explore.airportContactMarkColor(darkTheme)
    val globeFrame = if (darkTheme) Color(0xFF2B4C73) else Color(0xFF9AC5E0)
    val graticule = if (darkTheme) Color(0x2893C5FD) else Color(0x385B8FB9)
    val normalLand = if (darkTheme) Color(0xFF2D3C4E) else Color(0xFFF3F2EE)
    val mutedLand = if (darkTheme) Color(0xFF202B38) else Color(0xFFE4E7EA)
    val normalBorder = if (darkTheme) Color(0xFF4F647B) else Color(0xFFBAC1B5)
    val visitedLand = if (darkTheme) Color(0xFF34B882) else Color(0xFF2A9D6F)
    val visitedMutedLand = if (darkTheme) Color(0xFF23664C) else Color(0xFF8CC5AC)
    val visitedBorder = if (darkTheme) Color(0xFF7BE0B5) else Color(0xFF1D7350)
    val chosenLand = if (darkTheme) Color(0xFFF5B041) else Color(0xFFF59E0B)
    val chosenBorder = if (darkTheme) Color(0xFFFFE082) else Color(0xFFB45309)
    val markerDefault = if (darkTheme) Color(0xFF7D90A8) else Color(0xFF8E9DB2)
    val markerMuted = if (darkTheme) Color(0xFF56657A) else Color(0xFFB5C0CE)
    val markerVisited = visitedLand
    val markerVisitedMuted = visitedMutedLand
    val markerSelected = chosenLand
    val markerOutline = if (darkTheme) Color(0xFF0F172A) else Color.White

    val countryByKey = remember(countries) { countries.associateBy { it.mapKey } }

    // Evaluated once per data change, not once per territory per drawn frame.
    val countedByKey = remember(countries, selection) {
        countries.associate { it.mapKey to selection.isCounted(it) }
    }
    fun isCounted(item: CountryItemDto?): Boolean = item == null || countedByKey[item.mapKey] != false
    val markerItems = remember(countries, includeUkConstituents, isoExpandedGroups, includeDisputedOverlays) {
        countries.filter {
            WorldMapData.isVisibleKey(it.mapKey, includeUkConstituents, false, includeDisputedOverlays, isoExpandedGroups) &&
                (it.mapKey !in WorldMapData.selectableKeys || it.mapKey in WorldMapData.microTerritoryKeys)
        }.mapNotNull { item ->
            val lat = item.mapLatitude ?: return@mapNotNull null
            val lon = item.mapLongitude ?: return@mapNotNull null
            item to WorldMapProjection.project(lon, lat)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        androidx.compose.foundation.text.selection.DisableSelection { BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val mapWidth = maxWidth.coerceAtMost(640.dp)
            val mapHeight = mapWidth / WorldMapProjection.ASPECT_RATIO
            val density = androidx.compose.ui.platform.LocalDensity.current
            val widthPx = with(density) { mapWidth.toPx() }.coerceAtLeast(1f)
            val heightPx = with(density) { mapHeight.toPx() }.coerceAtLeast(1f)
            val cachedAtlas = remember(mapRings, widthPx, heightPx) {
                buildProjectedAtlas(mapRings, widthPx, heightPx)
            }
            Box(
                Modifier.width(mapWidth).height(mapHeight)
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (darkTheme) Color(0xFF091524) else Color(0xFFEAF4FB))
            ) {
                Canvas(
                    Modifier.matchParentSize()
                        .semantics { contentDescription = description }
                        .testTag("country-map-canvas")
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    if (event.type != PointerEventType.Scroll) continue
                                    val change = event.changes.firstOrNull() ?: continue
                                    val dy = change.scrollDelta.y.coerceIn(-3f, 3f)
                                    if (dy == 0f) continue
                                    val nextZoom = (zoom * 1.15f.pow(-dy)).coerceIn(1f, MAX_MAP_ZOOM)
                                    val ratio = nextZoom / zoom
                                    val cx = size.width * 0.5f
                                    val cy = size.height * 0.5f
                                    val maxPanX = size.width * (nextZoom - 1f) * 0.5f
                                    val maxPanY = size.height * (nextZoom - 1f) * 0.5f
                                    val at = change.position
                                    panX = (at.x - cx - (at.x - cx - panX) * ratio).coerceIn(-maxPanX, maxPanX)
                                    panY = (at.y - cy - (at.y - cy - panY) * ratio).coerceIn(-maxPanY, maxPanY)
                                    zoom = nextZoom
                                    change.consume()
                                }
                            }
                        }
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, gestureZoom, _ ->
                                val nextZoom = (zoom * gestureZoom).coerceIn(1f, MAX_MAP_ZOOM)
                                val maxPanX = size.width * (nextZoom - 1f) * 0.5f
                                val maxPanY = size.height * (nextZoom - 1f) * 0.5f
                                zoom = nextZoom
                                panX = (panX + pan.x).coerceIn(-maxPanX, maxPanX)
                                panY = (panY + pan.y).coerceIn(-maxPanY, maxPanY)
                            }
                        }
                        .pointerInput(
                            countries, mapRings, includeUkConstituents, isoExpandedGroups, includeDisputedOverlays,
                            flightRoutes, landmarkPoints, landmarkGlyphs, zoom, panX, panY
                        ) {
                            detectTapGestures { tap ->
                                val cx = size.width * 0.5f
                                val cy = size.height * 0.5f
                                val mapX = (tap.x - cx - panX) / zoom + cx
                                val mapY = (tap.y - cy - panY) / zoom + cy
                                val nx = mapX / size.width
                                val ny = mapY / size.height
                                val hitRadius = (10.dp.toPx() / zoom)
                                val hitRadiusSq = hitRadius * hitRadius
                                // A tap on a landmark names it and does not pick a country underneath.
                                val landmark = if (showLandmarks) landmarkPoints.asSequence()
                                    .map { (pin, p) ->
                                        val dx = mapX - p.first * size.width
                                        val dy = mapY - p.second * size.height
                                        val hit = 18.dp.toPx() / zoom
                                        pin to (dx * dx + dy * dy).takeIf { it <= hit * hit }
                                    }
                                    .mapNotNull { (pin, distance) -> distance?.let { pin to it } }
                                    .minByOrNull { it.second }?.first else null
                                tappedLandmark = landmark
                                if (landmark != null) {
                                    tappedRoute = null
                                    return@detectTapGestures
                                }
                                val route = flightRoutes?.let {
                                    FlightRouteHitTest.nearest(it, mapX, mapY, size.width.toFloat(), size.height.toFloat(), 8.dp.toPx() / zoom)
                                }
                                tappedRoute = route
                                val marker = countries.asSequence()
                                    .filter {
                                        WorldMapData.isVisibleKey(it.mapKey, includeUkConstituents, false, includeDisputedOverlays, isoExpandedGroups) &&
                                            (it.mapKey !in WorldMapData.selectableKeys || it.mapKey in WorldMapData.microTerritoryKeys) &&
                                            it.mapLatitude != null && it.mapLongitude != null
                                    }
                                    .map { item ->
                                        val (mx, my) = WorldMapProjection.project(item.mapLongitude!!, item.mapLatitude!!)
                                        val px = mx * size.width
                                        val py = my * size.height
                                        val dx = mapX - px
                                        val dy = mapY - py
                                        item to (dx * dx + dy * dy)
                                    }
                                    .filter { it.second <= hitRadiusSq }
                                    .minByOrNull { it.second }?.first
                                val geo = WorldMapProjection.unproject(nx, ny)
                                val picked = marker ?: geo?.let { (longitude, latitude) ->
                                    WorldMapData.countriesAt(
                                        longitude = longitude,
                                        latitude = latitude,
                                        includeUkConstituents = includeUkConstituents,
                                        expandedGroups = isoExpandedGroups,
                                        includeDisputedOverlays = includeDisputedOverlays
                                    ).firstNotNullOfOrNull { key -> countries.firstOrNull { it.mapKey == key } }
                                }
                                if (picked != null) onSelect(picked)
                            }
                        }
                ) {
                    val w = size.width
                    val h = size.height
                    val invZoom = 1f / zoom
                    val selectedStrokePx = 1.35.dp.toPx()
                    val visibleTerritories = if (zoom > 1f) {
                        atlasRenderViewport(
                            w, h, zoom, panX, panY,
                            atlasTerritoryStrokeMargin(selectedStrokePx, 1.dp.toPx()),
                        )
                    } else null

                    withTransform({
                        translate(left = w * 0.5f + panX, top = h * 0.5f + panY)
                        scale(scaleX = zoom, scaleY = zoom, pivot = Offset.Zero)
                        translate(left = -w * 0.5f, top = -h * 0.5f)
                    }) {
                        // Curved Robinson ocean globe backdrop (pre-built Path)
                        drawPath(cachedAtlas.globePath, brush = Brush.verticalGradient(listOf(oceanTop, oceanBottom)))
                        drawPath(cachedAtlas.globePath, color = globeFrame, style = Stroke(width = 1.dp.toPx() * invZoom))

                        // Subtle latitude/longitude graticule (pre-built geometry)
                        val gridStroke = Stroke(width = 0.5.dp.toPx() * invZoom)
                        cachedAtlas.parallels.forEach { (isEquator, start, end) ->
                            drawLine(
                                color = if (isEquator) graticule.copy(alpha = graticule.alpha * 1.5f) else graticule,
                                start = start,
                                end = end,
                                strokeWidth = 0.55.dp.toPx() * invZoom
                            )
                        }
                        cachedAtlas.meridians.forEach { meridian ->
                            drawPath(meridian, color = graticule, style = gridStroke)
                        }

                        // Pre-projected territory polygons (zero per-frame Path allocation)
                        val baseStroke = 0.55.dp.toPx() * invZoom
                        val selectedStroke = selectedStrokePx * invZoom
                        val baseStrokeStyle = Stroke(width = baseStroke, miter = ATLAS_BORDER_MITER_LIMIT)
                        val selectedStrokeStyle = Stroke(width = selectedStroke, miter = ATLAS_BORDER_MITER_LIMIT)
                        cachedAtlas.rings.forEach { projected ->
                            // Contacts can draw a halo outside the polygon; keep those in full.
                            val hasContact = projected.countryKey in airportContactKeys
                            if (!hasContact && visibleTerritories != null && !visibleTerritories.overlaps(projected.bounds)) {
                                return@forEach
                            }
                            val item = countryByKey[projected.countryKey]
                            val isSelected = isAtlasTerritorySelected(item?.geoEntityId, selected?.geoEntityId)
                            val isVisited = item?.visited == true
                            val counted = isCounted(item)
                            val fill = when {
                                isSelected -> chosenLand
                                isVisited && counted -> visitedLand
                                isVisited -> visitedMutedLand
                                counted -> normalLand
                                else -> mutedLand
                            }
                            val border = when {
                                isSelected -> chosenBorder
                                isVisited && counted -> visitedBorder
                                else -> normalBorder
                            }
                            drawPath(projected.path, fill)
                            if (hasContact && !isVisited) {
                                drawPath(projected.path, markColor.copy(alpha = 0.35f))
                                // Small territories are a few pixels wide at world scale: an outline and halo keep them findable.
                                drawPath(projected.path, markColor, style = Stroke(width = 1.6.dp.toPx() * invZoom))
                                val box = projected.bounds
                                val halo = (maxOf(box.width, box.height) / 2f + 3.dp.toPx() * invZoom).coerceAtLeast(7.dp.toPx() * invZoom)
                                drawCircle(markColor, radius = halo, center = box.center, style = Stroke(width = 1.4.dp.toPx() * invZoom))
                            }
                            drawPath(projected.path, border, style = if (isSelected) selectedStrokeStyle else baseStrokeStyle)
                        }

                        // Optional flight arcs, drawn above the land and below the tap-assist markers
                        flightRoutes?.let { drawFlightRoutes(it, routePalette, invZoom) }

                        // Small islands and micro-territories receive tap-assist markers that stay crisp when zoomed
                        markerItems.forEach { (item, projectedPoint) ->
                            val (nx, ny) = projectedPoint
                            val point = Offset(nx * w, ny * h)
                            val counted = isCounted(item)
                            val color = when {
                                item.geoEntityId == selected?.geoEntityId -> markerSelected
                                item.visited && counted -> markerVisited
                                item.visited -> markerVisitedMuted
                                counted -> markerDefault
                                else -> markerMuted
                            }
                            val radius = (3.4.dp.toPx() * invZoom).coerceAtLeast(1.4.dp.toPx() * invZoom)
                            drawCircle(color, radius = radius, center = point)
                            drawCircle(markerOutline, radius = radius + 0.8.dp.toPx() * invZoom, center = point, style = Stroke(width = 0.8.dp.toPx() * invZoom))
                            if (item.mapKey in airportContactKeys && !item.visited) {
                                drawCircle(markColor, radius = radius + 2.4.dp.toPx() * invZoom, center = point, style = Stroke(width = 1.4.dp.toPx() * invZoom))
                            }
                        }

                        // Collected landmarks: emblem pins above the tap-assist markers, so they are never hidden by them
                        if (showLandmarks) {
                            drawCollectedLandmarkPins(
                                landmarkPoints, landmarkIcons, invZoom,
                                fill = markerVisited, selectedId = tappedLandmark?.geoEntityId, selectedFill = markerSelected,
                                glyphs = landmarkGlyphs
                            )
                        }
                    }
                }

                // The name of the landmark last tapped; tapping the map again clears it.
                tappedLandmark?.let { landmark ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                        tonalElevation = 2.dp,
                        modifier = Modifier.align(Alignment.TopStart).padding(8.dp).testTag("collected-landmark-popup")
                    ) {
                        Text(
                            text = landmark.name,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                val popupRoute = tappedRoute
                if (popupRoute != null && flightRoutes != null) {
                    FlightRoutePopup(popupRoute, flightRoutes, onDismiss = { tappedRoute = null }, modifier = Modifier.align(Alignment.TopStart).padding(8.dp))
                }

                // Compact overlay zoom controls for both touch and mouse/desktop/web users
                Row(
                    modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    MapControlPill("−", strings.text(UiTextWorld.COUNTRY_MAP_ZOOM_OUT), enabled = zoom > 1f) {
                        val next = (zoom / 1.6f).coerceIn(1f, MAX_MAP_ZOOM)
                        zoom = next
                        if (next <= 1.01f) { panX = 0f; panY = 0f }
                    }
                    MapControlPill("+", strings.text(UiTextWorld.COUNTRY_MAP_ZOOM_IN), enabled = zoom < MAX_MAP_ZOOM) {
                        zoom = (zoom * 1.6f).coerceIn(1f, MAX_MAP_ZOOM)
                    }
                    if (landmarkPins.isNotEmpty()) {
                        // Clickable in both states; "inactive" only dims it while the pins are hidden.
                        MapControlPill(
                            label = "★",
                            description = strings.text(UiTextWorld.GM_COLLECTED_LANDMARKS),
                            enabled = true,
                            inactive = !showLandmarks,
                            fontSize = 11.sp,
                            selectedState = showLandmarks,
                            onClick = {
                                // Keep the tap detector alive when only layer visibility changes.
                                // Its callback reads the current state; clear the popup explicitly.
                                showLandmarks = !showLandmarks
                                tappedLandmark = null
                            }
                        )
                    }
                    if (zoom > 1.01f || panX != 0f || panY != 0f) {
                        MapControlPill("↺", strings.text(UiTextWorld.COUNTRY_MAP_ZOOM_RESET), enabled = true) {
                            zoom = 1f; panX = 0f; panY = 0f
                        }
                    }
                }
            }
        } }
        // Compact cartographic legend
        Row(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MapLegendDot(visitedLand, strings.text(UiTextWorld.COUNTRY_MAP_LEGEND_VISITED))
            MapLegendDot(chosenLand, strings.text(UiTextWorld.COUNTRY_MAP_LEGEND_SELECTED))
            MapLegendDot(normalLand, strings.text(UiTextWorld.COUNTRY_MAP_LEGEND_UNVISITED), borderColor = normalBorder)
        }
    }
}

/**
 * A small map button. [enabled] decides whether it can be clicked. [inactive] only changes how it looks, so a toggle can stay
 * clickable while showing that it is switched off. By default a disabled button looks inactive, as before.
 */
@Composable
private fun MapControlPill(
    label: String,
    description: String,
    enabled: Boolean,
    inactive: Boolean = !enabled,
    fontSize: TextUnit? = null,
    selectedState: Boolean? = null,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = if (inactive) 0.5f else 0.9f),
        tonalElevation = 2.dp,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .semantics {
                contentDescription = description
                selectedState?.let { selected = it }
            }
    ) {
        val base = MaterialTheme.typography.labelLarge
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = if (fontSize == null) base else base.copy(fontSize = fontSize),
            fontWeight = FontWeight.Bold,
            color = if (inactive) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun MapLegendDot(color: Color, label: String, borderColor: Color? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Canvas(Modifier.size(10.dp).clip(CircleShape)) {
            drawCircle(color)
            if (borderColor != null) {
                drawCircle(borderColor, style = Stroke(width = 1.dp.toPx()))
            }
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

internal data class ProjectedRing(val countryKey: String, val path: Path, val bounds: Rect = path.getBounds())

private const val ATLAS_BORDER_MITER_LIMIT = 4f

/** An acute join may extend by half the stroke width times its miter limit. */
internal fun atlasTerritoryStrokeMargin(strokeWidthPx: Float, antialiasPaddingPx: Float): Float =
    strokeWidthPx * ATLAS_BORDER_MITER_LIMIT * 0.5f + antialiasPaddingPx

/** Invert the Canvas transform and retain a screen-pixel margin for strokes at the edges. */
internal fun atlasRenderViewport(w: Float, h: Float, zoom: Float, panX: Float, panY: Float, screenMargin: Float): Rect {
    val cx = w * 0.5f
    val cy = h * 0.5f
    return Rect(
        cx + (-screenMargin - cx - panX) / zoom,
        cy + (-screenMargin - cy - panY) / zoom,
        cx + (w + screenMargin - cx - panX) / zoom,
        cy + (h + screenMargin - cy - panY) / zoom,
    )
}
internal fun isAtlasTerritorySelected(itemId: String?, selectedId: String?): Boolean =
    selectedId != null && itemId == selectedId

internal data class ProjectedParallel(val isEquator: Boolean, val start: Offset, val end: Offset)
internal data class ProjectedAtlas(
    val globePath: Path,
    val parallels: List<ProjectedParallel>,
    val meridians: List<Path>,
    val rings: List<ProjectedRing>
)

internal fun buildProjectedAtlas(mapRings: List<WorldMapRing>, w: Float, h: Float, lonOffsetDegrees: Double = 0.0): ProjectedAtlas {
    val globePath = Path().apply {
        var lat = 90
        while (lat >= -90) {
            val (nx, ny) = WorldMapProjection.project(-180.0, lat.toDouble())
            if (lat == 90) moveTo(nx * w, ny * h) else lineTo(nx * w, ny * h)
            lat -= 5
        }
        lat = -90
        while (lat <= 90) {
            val (nx, ny) = WorldMapProjection.project(180.0, lat.toDouble())
            lineTo(nx * w, ny * h)
            lat += 5
        }
        close()
    }
    val parallels = listOf(-60, -30, 0, 30, 60).map { lat ->
        val (x1, y1) = WorldMapProjection.project(-180.0, lat.toDouble())
        val (x2, y2) = WorldMapProjection.project(180.0, lat.toDouble())
        ProjectedParallel(lat == 0, Offset(x1 * w, y1 * h), Offset(x2 * w, y2 * h))
    }
    val meridians = listOf(-120, -60, 0, 60, 120).map { lon ->
        Path().apply {
            var lat = 90
            while (lat >= -90) {
                val (nx, ny) = WorldMapProjection.project(lon.toDouble(), lat.toDouble())
                if (lat == 90) moveTo(nx * w, ny * h) else lineTo(nx * w, ny * h)
                lat -= 10
            }
        }
    }
    val projectedRings = ArrayList<ProjectedRing>(mapRings.size)
    for (ring in mapRings) {
        val path = Path()
        var hasPoint = false
        var previousX = 0f
        var index = 0
        while (index < ring.coordinates.size) {
            val lon = ring.coordinates[index].toDouble()
            val lat = ring.coordinates[index + 1].toDouble()
            val (nx, ny) = WorldMapProjection.projectUnwrapped(lon + lonOffsetDegrees, lat)
            val x = nx * w
            val y = ny * h
            if (!hasPoint || kotlin.math.abs(x - previousX) > w * 0.45f) path.moveTo(x, y) else path.lineTo(x, y)
            hasPoint = true
            previousX = x
            index += 2
        }
        if (hasPoint) {
            path.close()
            projectedRings.add(ProjectedRing(ring.countryKey, path))
        }
    }
    return ProjectedAtlas(globePath, parallels, meridians, projectedRings)
}
