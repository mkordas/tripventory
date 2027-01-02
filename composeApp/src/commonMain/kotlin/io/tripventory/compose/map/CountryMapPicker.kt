package io.tripventory.compose.map

import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.AtlasControls
import io.tripventory.compose.AtlasLayer
import io.tripventory.compose.AtlasButton
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.platformPrefersReducedMotion
import io.tripventory.compose.common.rememberReducedMotion
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.graphics.lerp
import androidx.compose.foundation.layout.FlowRow
import io.tripventory.compose.countries.CountryCategorySelection
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.layout.onSizeChanged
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
    controls: AtlasControls? = null,
    focusedAirports: Set<String> = emptySet(),
    countryPanel: (@Composable () -> Unit)? = null,
    history: io.tripventory.compose.AtlasHistory? = null,
    clearCountry: () -> Unit = {},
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
    val window = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    var zoom by remember {
        mutableFloatStateOf(if (controls?.full == true && window.height > window.width) 2.7f else 1f)
    }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
    var tappedRoute by remember(flightRoutes) { mutableStateOf<FlightRoute?>(null) }
    var tapOnLeft by remember { mutableStateOf(false) }
    val dismissCountry by androidx.compose.runtime.rememberUpdatedState(clearCountry)
    val selectCountry by androidx.compose.runtime.rememberUpdatedState(onSelect)
    val overview = controls != null
    val hidden = controls?.hidden.orEmpty()
    val visits = AtlasLayer.VISITS !in hidden
    val arcs = AtlasLayer.ROUTES !in hidden
    val airports = AtlasLayer.AIRPORTS !in hidden
    var airport by remember(flightRoutes, hidden) { mutableStateOf<AtlasHub?>(null) }
    var hover by remember(flightRoutes, hidden) { mutableStateOf<FlightRoute?>(null) }
    val measurer = rememberTextMeasurer(cacheSize = 64)
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = Color.White)
    val reduced = rememberReducedMotion() || platformPrefersReducedMotion()
    val ids = remember(countries) { countries.filter { it.visited }.mapTo(hashSetOf()) { it.geoEntityId } }
    val routes = remember(flightRoutes) { flightRoutes?.routes.orEmpty().mapTo(hashSetOf()) { it.atlasKey() } }
    var oldIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var oldRoutes by remember { mutableStateOf<Set<String>>(emptySet()) }
    val landReveal = remember { Animatable(1f) }
    val reveal = remember { Animatable(1f) }
    LaunchedEffect(ids, reduced) {
        if (overview && !reduced && ids.isNotEmpty()) {
            landReveal.snapTo(0f)
            landReveal.animateTo(1f, tween(360))
        } else landReveal.snapTo(1f)
        oldIds = ids
    }
    LaunchedEffect(routes, reduced) {
        if (overview && !reduced && routes.isNotEmpty()) {
            reveal.snapTo(0f)
            reveal.animateTo(1f, tween(360))
        } else reveal.snapTo(1f)
        oldRoutes = routes
    }
    // Collected-landmark pins are on by default; the pill in the control row switches them off.
    var showLandmarks by remember { mutableStateOf(true) }
    val sights = showLandmarks && AtlasLayer.SIGHTS !in hidden
    val landmarkIcons = CollectibleCategory.entries.map { category ->
        category to rememberVectorPainter(CollectibleEmblems.of(category))
    }.toMap()
    var tappedLandmark by remember(landmarkPins) { mutableStateOf<CollectedLandmarkPin?>(null) }
    val landmarkPoints = remember(landmarkPins) {
        landmarkPins.map { it to WorldMapProjection.project(it.longitude, it.latitude) }
    }
    LaunchedEffect(hidden) { tappedRoute = null; tappedLandmark = null }
    LaunchedEffect(zoom, panX, panY) { hover = null }
    LaunchedEffect(selectedCountryId) {
        if (selectedCountryId != null) { airport = null; tappedRoute = null; tappedLandmark = null }
    }

    val selected = countries.firstOrNull { it.geoEntityId == selectedCountryId }
    val darkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val landmarkGlyphSize = with(androidx.compose.ui.platform.LocalDensity.current) { 24.dp.roundToPx() }.coerceAtLeast(1)
    val landmarkGlyphs = rememberCollectedLandmarkGlyphs(if (overview) listOfNotNull(tappedLandmark) else landmarkPins, darkTheme, landmarkGlyphSize)
    val oceanTop = if (darkTheme) (if (overview) Color(0xFF102940) else Color(0xFF0E2238)) else Color(0xFFD9EEFA)
    val oceanBottom = if (darkTheme) (if (overview) Color(0xFF0B1C2F) else Color(0xFF0A192B)) else Color(0xFFC2E2F5)
    val markColor = io.tripventory.compose.explore.airportContactMarkColor(darkTheme)
    val globeFrame = if (darkTheme) (if (overview) Color(0xFF203B54) else Color(0xFF2B4C73)) else Color(0xFF9AC5E0)
    val graticule = if (darkTheme) Color(0x1893C5FD) else Color(0x385B8FB9)
    val normalLand = if (darkTheme) (if (overview) Color(0xFF30435A) else Color(0xFF2D3C4E)) else Color(0xFFF3F2EE)
    val mutedLand = if (darkTheme) Color(0xFF202B38) else Color(0xFFE4E7EA)
    val normalBorder = if (darkTheme) (if (overview) Color(0xFF50657B) else Color(0xFF4F647B)) else Color(0xFFBAC1B5)
    val visitedLand = if (darkTheme) (if (overview) Color(0xFF248875) else Color(0xFF34B882)) else Color(0xFF2A9D6F)
    val visitedMutedLand = if (darkTheme) (if (overview) Color(0xFF23544F) else Color(0xFF23664C)) else Color(0xFF8CC5AC)
    val visitedBorder = if (darkTheme) (if (overview) Color(0xFF60BD9F) else Color(0xFF7BE0B5)) else Color(0xFF1D7350)
    val chosenLand = if (darkTheme) (if (overview) Color(0xFFCD8847) else Color(0xFFF5B041)) else Color(0xFFF59E0B)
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
            val mapWidth = when {
                !overview -> maxWidth.coerceAtMost(640.dp)
                constraints.hasBoundedHeight -> minOf(maxWidth, maxHeight * WorldMapProjection.ASPECT_RATIO)
                else -> maxWidth
            }
            val mapHeight = mapWidth / WorldMapProjection.ASPECT_RATIO
            val density = androidx.compose.ui.platform.LocalDensity.current
            val widthPx = with(density) { mapWidth.toPx() }.coerceAtLeast(1f)
            val heightPx = with(density) { mapHeight.toPx() }.coerceAtLeast(1f)
            val full = controls?.full == true && constraints.hasBoundedHeight
            val canvasWidth = if (full) maxWidth else mapWidth
            val canvasHeight = if (full) maxHeight else mapHeight
            val pad = with(density) { Offset((canvasWidth.toPx() - widthPx) / 2, (canvasHeight.toPx() - heightPx) / 2) }
            // The whole world cannot show every point of the coasts, and drawing them all stalls slow devices.
            val detailed = zoom >= 2f
            val cachedAtlas = remember(mapRings, widthPx, heightPx, detailed, density) {
                buildProjectedAtlas(mapRings, widthPx, heightPx, minStep = if (detailed) 0f else density.density)
            }
            val network = remember(flightRoutes, widthPx, heightPx, density) {
                AtlasNetwork(flightRoutes.takeIf { overview }, widthPx, heightPx, density.density)
            }
            val hubs = remember(network, zoom, airport) { network.visibleHubs(zoom, airport?.code) }
            val focus = airport?.let { setOf(it.code) } ?: focusedAirports
            fun transform(at: Offset, pan: Offset, factor: Float) {
                val next = (zoom * factor).coerceIn(1f, MAX_MAP_ZOOM)
                val ratio = next / zoom
                fun axis(length: Float, pivot: Float, old: Float, delta: Float): Float {
                    val limit = length * (next - 1f) / 2f
                    return (old * ratio + (pivot - length / 2) * (1 - ratio) + delta).coerceIn(-limit, limit)
                }
                panX = axis(widthPx, at.x - pad.x, panX, pan.x)
                panY = axis(heightPx, at.y - pad.y, panY, pan.y)
                zoom = next
            }
            val docked = !full && canvasWidth < 720.dp
            Box(
                Modifier.align(Alignment.TopCenter).width(canvasWidth).height(canvasHeight)
                    .clip(RoundedCornerShape(if (overview) 0.dp else 16.dp))
                    .background(if (overview) Color(0xFF0D1D30) else if (darkTheme) Color(0xFF091524) else Color(0xFFEAF4FB))
            ) {
                Canvas(
                    Modifier.matchParentSize()
                        .mapPinchRegion()
                        .semantics { contentDescription = description }
                        .testTag("country-map-canvas")
                        .pointerInput(network, arcs, pad) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull() ?: continue
                                    when (event.type) {
                                        PointerEventType.Exit -> hover = null
                                        PointerEventType.Move -> if (overview && arcs && !change.pressed) {
                                            val center = Offset(widthPx / 2, heightPx / 2)
                                            hover = network.nearest((change.position - pad - center - Offset(panX, panY)) / zoom + center, 3.dp.toPx() / zoom)
                                        }
                                        PointerEventType.Scroll -> {
                                            val dy = change.scrollDelta.y.coerceIn(-3f, 3f)
                                            if (dy == 0f || (overview && dy > 0 && zoom == 1f)) continue
                                            transform(change.position, Offset.Zero, 1.15f.pow(-dy))
                                            change.consume()
                                        }
                                    }
                                }
                            }
                        }
                        .pointerInput(widthPx, heightPx, pad) {
                            detectTransformGestures { at, pan, factor, _ -> transform(at, pan, factor) }
                        }
                        .pointerInput(
                            countries, mapRings, includeUkConstituents, isoExpandedGroups, includeDisputedOverlays,
                            flightRoutes, landmarkPoints, landmarkGlyphs, zoom, panX, panY, hidden, network, sights, pad
                        ) {
                            detectTapGestures(onDoubleTap = { transform(it, Offset.Zero, 2f) }) { tap ->
                                val cx = widthPx * 0.5f
                                val cy = heightPx * 0.5f
                                val mapX = (tap.x - pad.x - cx - panX) / zoom + cx
                                val mapY = (tap.y - pad.y - cy - panY) / zoom + cy
                                val nx = mapX / widthPx
                                val ny = mapY / heightPx
                                val hitRadius = (if (overview) 4.dp else 10.dp).toPx() / zoom
                                val hitRadiusSq = hitRadius * hitRadius
                                // A tap on a landmark names it and does not pick a country underneath.
                                val landmark = if (sights) nextLandmark(landmarkPoints.asSequence()
                                    .map { (pin, p) ->
                                        val dx = mapX - p.first * widthPx
                                        val dy = mapY - p.second * heightPx
                                        val hit = (if (overview) 7.dp else 18.dp).toPx() / zoom
                                        pin to (dx * dx + dy * dy).takeIf { it <= hit * hit }
                                    }
                                    .mapNotNull { (pin, distance) -> distance?.let { pin to it } }
                                    .toList(), tappedLandmark) else null
                                val point = Offset(mapX, mapY)
                                val hub = if (airports && landmark == null) hubs.minByOrNull {
                                    (it.point - point).getDistanceSquared()
                                }?.takeIf { (it.point - point).getDistance() <= 6.dp.toPx() / zoom } else null
                                tappedLandmark = landmark
                                tappedRoute = null
                                airport = hub
                                hover = null
                                if (landmark != null || hub != null) {
                                    dismissCountry()
                                    return@detectTapGestures
                                }
                                if (overview && arcs) {
                                    tappedRoute = network.nearest(point, 3.5.dp.toPx() / zoom)
                                    if (tappedRoute != null) {
                                        dismissCountry()
                                        return@detectTapGestures
                                    }
                                } else if (!overview) {
                                    tappedRoute = flightRoutes?.let {
                                        FlightRouteHitTest.nearest(it, mapX, mapY, size.width.toFloat(), size.height.toFloat(), 8.dp.toPx() / zoom)
                                    }
                                }
                                val marker = countries.asSequence()
                                    .filter {
                                        WorldMapData.isVisibleKey(it.mapKey, includeUkConstituents, false, includeDisputedOverlays, isoExpandedGroups) &&
                                            (it.mapKey !in WorldMapData.selectableKeys || it.mapKey in WorldMapData.microTerritoryKeys) &&
                                            it.mapLatitude != null && it.mapLongitude != null
                                    }
                                    .map { item ->
                                        val (mx, my) = WorldMapProjection.project(item.mapLongitude!!, item.mapLatitude!!)
                                        val px = mx * widthPx
                                        val py = my * heightPx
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
                                    ?: if (overview) {
                                        // Only assist near misses over water. A real land hit always wins.
                                        val key = nearbyIsland(mapRings, point, widthPx, heightPx, 9.dp.toPx() / zoom)
                                        countries.firstOrNull { it.mapKey == key }
                                    } else null
                                if (picked != null) {
                                    tapOnLeft = tap.x < size.width / 2f
                                    selectCountry(picked)
                                } else dismissCountry()
                            }
                        }
                ) {
                    inset(pad.x, pad.y) {
                        val w = size.width
                        val h = size.height
                        val invZoom = 1f / zoom
                        val selectedStrokePx = 1.35.dp.toPx()
                        val visibleTerritories = if (zoom > 1f && !full) {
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
                            val baseStroke = (if (overview && zoom >= 3f) .85.dp else .55.dp).toPx() * invZoom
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
                                val isVisited = visits && item?.visited == true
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
                                val paint = if (isVisited && !isSelected && item.geoEntityId !in oldIds)
                                    lerp(if (counted) normalLand else mutedLand, fill, landReveal.value) else fill
                                drawPath(projected.path, paint)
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
                            if (!overview) flightRoutes?.let { drawFlightRoutes(it, routePalette, invZoom) }
                            else if (arcs) clipPath(cachedAtlas.globePath) {
                                network.draw(this, zoom, tappedRoute ?: hover.takeIf { focus.isEmpty() }, focus, oldRoutes, reveal.value, visibleTerritories)
                            }

                            // Small islands and micro-territories receive tap-assist markers that stay crisp when zoomed
                            markerItems.forEach { (item, projectedPoint) ->
                                val (nx, ny) = projectedPoint
                                val point = Offset(nx * w, ny * h)
                                val counted = isCounted(item)
                                if (overview && item.geoEntityId != selectedCountryId && (!visits || !item.visited) && zoom < 3f) return@forEach
                                val color = when {
                                    item.geoEntityId == selected?.geoEntityId -> markerSelected
                                    visits && item.visited && counted -> markerVisited
                                    visits && item.visited -> markerVisitedMuted
                                    counted -> markerDefault
                                    else -> markerMuted
                                }
                                val radius = (if (!overview) 3.4.dp else if (zoom < 3) 1.25.dp else 2.4.dp).toPx() * invZoom
                                drawCircle(color, radius = radius, center = point)
                                if (!overview) drawCircle(markerOutline, radius = radius + 0.8.dp.toPx() * invZoom, center = point, style = Stroke(width = 0.8.dp.toPx() * invZoom))
                                if (item.mapKey in airportContactKeys && !item.visited) {
                                    drawCircle(markColor, radius = radius + 2.4.dp.toPx() * invZoom, center = point, style = Stroke(width = 1.4.dp.toPx() * invZoom))
                                }
                            }

                            // Collected landmarks: emblem pins above the tap-assist markers, so they are never hidden by them
                            if (overview && airports) {
                                drawAtlasHubs(hubs, focus, tappedRoute, zoom, visibleTerritories, measurer, labelStyle)
                            }
                            if (overview && sights) {
                                val occupied = mutableListOf<Offset>()
                                landmarkPoints.forEach { (pin, projected) ->
                                    val point = Offset(projected.first * w, projected.second * h)
                                    val r = 3.dp.toPx() * invZoom
                                    if (occupied.none { (it - point).getDistance() < 3 * r }) {
                                        occupied.add(point)
                                        drawCircle(Color(0xFF122438), r * 1.4f, point)
                                        drawCircle(Color(0xFFA8B7FF), r, point, style = Stroke(r * .55f))
                                    }
                                    if (pin == tappedLandmark) drawCollectedLandmarkPins(
                                        listOf(pin to projected), landmarkIcons, invZoom, markerVisited,
                                        pin.geoEntityId, markerSelected, landmarkGlyphs
                                    )
                                }
                            } else if (sights) {
                                drawCollectedLandmarkPins(
                                    landmarkPoints, landmarkIcons, invZoom,
                                    fill = markerVisited, selectedId = tappedLandmark?.geoEntityId, selectedFill = markerSelected,
                                    glyphs = landmarkGlyphs
                                )
                            }
                        }
                    }
                }
                if (overview) airport?.let { hub ->
                    val text = listOfNotNull(hub.code, flightRoutes?.airportLabels?.get(hub.code),
                        strings.text(UiTextWorld.ATLAS_ROUTES) + " · " + flightRoutes?.routes.orEmpty().count {
                            it.originIata == hub.code || it.destinationIata == hub.code
                        }).joinToString("  ·  ")
                    Surface(onClick = { airport = null }, shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.align(Alignment.TopStart).padding(6.dp).testTag("atlas-airport")) {
                        Text(text, Modifier.padding(12.dp), style = MaterialTheme.typography.labelLarge)
                    }
                }
                tappedLandmark?.let { landmark ->
                    Surface(
                        onClick = { tappedLandmark = null },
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
                    if (history != null) io.tripventory.compose.CorridorDetail(popupRoute, history,
                        close = { tappedRoute = null }, modifier = Modifier.align(Alignment.TopStart).padding(6.dp))
                    else FlightRoutePopup(popupRoute, flightRoutes, onDismiss = { tappedRoute = null }, modifier = Modifier.align(Alignment.TopStart).padding(8.dp))
                }

                // Compact overlay zoom controls for both touch and mouse/desktop/web users
                if (overview) {
                    Row(Modifier.align(Alignment.BottomEnd), verticalAlignment = Alignment.CenterVertically) {
                        val center = Offset(widthPx / 2, heightPx / 2) + pad
                        if (zoom > 1f) {
                            AtlasButton(TripventoryIcons.CenterFocusStrong, strings.text(UiTextWorld.COUNTRY_MAP_ZOOM_RESET), "atlas-reset") {
                                zoom = 1f; panX = 0f; panY = 0f
                            }
                            AtlasButton(TripventoryIcons.Remove, strings.text(UiTextWorld.COUNTRY_MAP_ZOOM_OUT), "atlas-minus") {
                                transform(center, Offset.Zero, 1f / 1.6f)
                            }
                        }
                        AtlasButton(Icons.Default.Add, strings.text(UiTextWorld.COUNTRY_MAP_ZOOM_IN), "atlas-plus") {
                            transform(center, Offset.Zero, 1.6f)
                        }
                    }
                } else Row(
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
            // One composition slot preserves an expanded comparison through a resize.
            if (selected != null && countryPanel != null) {
                val corner = when {
                    docked -> Alignment.TopCenter
                    tapOnLeft -> Alignment.TopEnd
                    else -> Alignment.TopStart
                }
                val panelHeight = if (docked) 420.dp else (canvasHeight - 56.dp).coerceAtLeast(0.dp)
                val reveal = remember { BringIntoViewRequester() }
                var measuredHeight by remember { mutableStateOf(0) }
                var revealGrowth by remember { mutableStateOf(0) }
                LaunchedEffect(docked, selectedCountryId, revealGrowth) {
                    if (docked) reveal.bringIntoView()
                }
                Box(Modifier.align(corner).padding(horizontal = 8.dp)
                    .padding(top = if (docked) canvasHeight else 8.dp)
                    .widthIn(max = 360.dp).heightIn(max = panelHeight).bringIntoViewRequester(reveal)
                    .onSizeChanged { size ->
                        // An opened definition can grow past the phone navigation edge after
                        // the initial reveal. Reveal the enlarged card, not each list scroll
                        // or collapse; desktop overlays do not move the surrounding page.
                        if (docked && measuredHeight > 0 && size.height > measuredHeight) revealGrowth++
                        measuredHeight = size.height
                    }.testTag("atlas-country")) {
                    countryPanel()
                }
            }
        } }
        if (controls?.full != true) FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
            itemVerticalAlignment = Alignment.CenterVertically) {
            if (visits) MapLegendDot(visitedLand, strings.text(UiTextWorld.COUNTRY_MAP_LEGEND_VISITED))
            if (!overview || selected != null) MapLegendDot(chosenLand, strings.text(UiTextWorld.COUNTRY_MAP_LEGEND_SELECTED))
            if (visits) MapLegendDot(normalLand, strings.text(UiTextWorld.COUNTRY_MAP_LEGEND_UNVISITED), borderColor = normalBorder)
            if (overview && arcs && flightRoutes != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.width(20.dp).height(10.dp)) {
                    drawLine(champagne, Offset(0f, center.y), Offset(size.width, center.y), 1.dp.toPx())
                }
                Text(strings.text(UiText.NAV_FLIGHTS), Modifier.padding(start = 5.dp), style = MaterialTheme.typography.labelSmall)
            }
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

internal fun buildProjectedAtlas(mapRings: List<WorldMapRing>, w: Float, h: Float, lonOffsetDegrees: Double = 0.0, minStep: Float = 0f): ProjectedAtlas {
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
        var previousY = 0f
        // A small island keeps at least about eight points, so it does not vanish.
        val sparse = (ring.coordinates.size / 16).coerceAtLeast(1) * 2
        var skipped = 0
        var index = 0
        while (index < ring.coordinates.size) {
            val lon = ring.coordinates[index].toDouble()
            val lat = ring.coordinates[index + 1].toDouble()
            val (nx, ny) = WorldMapProjection.projectUnwrapped(lon + lonOffsetDegrees, lat)
            val x = nx * w
            val y = ny * h
            // The two ends of the South Pole are one continuous map edge.
            // Splitting there closes both halves diagonally back to the coast.
            val polarEdge = lat == -90.0 && index >= 2 && ring.coordinates[index - 1] == -90f
            index += 2
            skipped += 2
            if (hasPoint && skipped < sparse && lat != -90.0 && kotlin.math.abs(x - previousX) < minStep &&
                kotlin.math.abs(y - previousY) < minStep
            ) continue
            skipped = 0
            if (!hasPoint || (!polarEdge && kotlin.math.abs(x - previousX) > w * 0.45f)) {
                path.moveTo(x, y)
            } else path.lineTo(x, y)
            hasPoint = true
            previousX = x
            previousY = y
        }
        if (hasPoint) {
            path.close()
            projectedRings.add(ProjectedRing(ring.countryKey, path))
        }
    }
    return ProjectedAtlas(globePath, parallels, meridians, projectedRings)
}

/** Small island rings can be just a pixel wide on a phone, even for a larger archipelago. */
internal fun nearbyIsland(rings: List<WorldMapRing>, tap: Offset, width: Float, height: Float, radius: Float): String? {
    var nearest: String? = null
    var best = radius * radius
    for (ring in rings) {
        if (ring.spanDegrees > 3f) continue
        val (x, y) = WorldMapProjection.project((ring.minLon + ring.maxLon) / 2.0, (ring.minLat + ring.maxLat) / 2.0)
        val distance = (Offset(x * width, y * height) - tap).getDistanceSquared()
        if (distance < best) {
            nearest = ring.countryKey
            best = distance
        }
    }
    return nearest
}
