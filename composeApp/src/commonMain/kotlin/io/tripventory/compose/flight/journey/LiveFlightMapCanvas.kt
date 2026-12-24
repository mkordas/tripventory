package io.tripventory.compose.flight.journey

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.explore.map.MapCameraState
import io.tripventory.compose.explore.map.atlasPaletteFor
import io.tripventory.compose.explore.map.buildMercatorAtlasGeometry
import io.tripventory.compose.explore.map.visibleWorldCopies
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.map.loadFlightRouteBasemap
import io.tripventory.shared.api.FlightJourneyAirportDto
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.explore.GeoBounds
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.flight.FlightRouteGeometry
import io.tripventory.shared.flight.journey.FlightJourneyEngine
import io.tripventory.shared.flight.journey.PositionSource
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Interactive map-first canvas for Live Flight Journey.
 * Reuses [MapCameraState] (Web-Mercator with continuous ±180° world wrap — antimeridian-safe),
 * [atlasPaletteFor] semantic colors, and offline [WorldMapData] coastlines rendered via
 * zero-allocation GPU `withTransform` scaling.
 */
@Composable
internal fun LiveFlightMapCanvas(
    origin: FlightJourneyAirportDto?,
    destination: FlightJourneyAirportDto?,
    actualDestination: FlightJourneyAirportDto?,
    aircraftPosition: GeoCoordinate?,
    aircraftHeading: Double?,
    flownSegments: List<List<GeoCoordinate>>,
    routeBounds: GeoBounds?,
    positionSource: PositionSource,
    camera: MapCameraState,
    cameraMode: JourneyCameraMode,
    showDayNight: Boolean,
    utcEpochMs: Long?,
    reducedMotion: Boolean,
    description: String,
    onUserGesture: () -> Unit,
    modifier: Modifier = Modifier,
    osmOverlay: (@Composable (MapCameraState, Modifier) -> Unit)? = null,
    isSynthetic: Boolean = false,
    flownRouteSource: PositionSource = positionSource,
    showRemaining: Boolean = true,
) {
    var allRings by remember { mutableStateOf(WorldMapData.rings) }
    LaunchedEffect(Unit) { if (allRings.isEmpty()) allRings = loadFlightRouteBasemap() }
    val geometry = remember(allRings) {
        buildMercatorAtlasGeometry(WorldMapData.visibleRings(sourceRings = allRings))
    }

    val atlas = remember { atlasPaletteFor(darkTheme = true) }
    val primaryColor = MaterialTheme.colorScheme.primary
    val surfaceColor = MaterialTheme.colorScheme.surfaceContainerLow
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val mutedColor = MaterialTheme.colorScheme.onSurfaceVariant
    val successColor = TripventorySemanticColors.success
    val backgroundColor = MaterialTheme.colorScheme.background
    val oceanBrush = remember(atlas, backgroundColor) {
        Brush.verticalGradient(colors = listOf(backgroundColor, atlas.oceanTop, atlas.oceanBottom))
    }

    val effectiveDest = actualDestination ?: destination
    val originCoord = remember(origin) { origin?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) } }
    val scheduledDestCoord = remember(destination) { destination?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) } }
    val destCoord = remember(effectiveDest) { effectiveDest?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) } }

    val remainingSegments = remember(aircraftPosition, originCoord, destCoord, showRemaining) {
        val from = aircraftPosition ?: originCoord
        if (showRemaining && from != null && destCoord != null) FlightRouteGeometry.segments(from, destCoord, maxStepDegrees = 2.0)
        else emptyList()
    }
    val divertedScheduledSegments = remember(actualDestination, originCoord, scheduledDestCoord) {
        if (actualDestination != null && originCoord != null && scheduledDestCoord != null) {
            FlightRouteGeometry.segments(originCoord, scheduledDestCoord, maxStepDegrees = 2.0)
        } else emptyList()
    }
    val terminatorPoints = remember(showDayNight, utcEpochMs?.div(60_000L)) {
        if (showDayNight && utcEpochMs != null) FlightJourneyEngine.solarTerminatorCurve(utcEpochMs, stepDegrees = 4) else emptyList()
    }
    val sunPoint = remember(showDayNight, utcEpochMs?.div(60_000L)) {
        if (showDayNight && utcEpochMs != null) FlightJourneyEngine.subsolarPoint(utcEpochMs) else null
    }

    // Smooth shortest-arc heading & position interpolation (instant under reduced motion, never starting at 0,0).
    var initializedAircraft by remember { mutableStateOf(aircraftPosition != null) }
    val targetLat = (aircraftPosition?.latitude ?: originCoord?.latitude ?: 0.0).toFloat()
    val targetLon = (aircraftPosition?.longitude ?: originCoord?.longitude ?: 0.0).toFloat()
    val rawHeading = aircraftHeading ?: 0.0

    val snapNow = reducedMotion || !initializedAircraft
    val animatedLat by animateFloatAsState(
        targetValue = targetLat,
        animationSpec = if (snapNow) snap() else tween(durationMillis = 650),
        label = "journey-lat"
    )
    var unwrappedTargetHeading by remember { mutableStateOf(rawHeading) }
    LaunchedEffect(rawHeading, aircraftPosition != null) {
        if (!initializedAircraft && aircraftPosition != null) {
            unwrappedTargetHeading = rawHeading
            return@LaunchedEffect
        }
        val delta = FlightJourneyEngine.signedAngleDelta(unwrappedTargetHeading, rawHeading)
        unwrappedTargetHeading += delta
    }
    val animatedHeading by animateFloatAsState(
        targetValue = unwrappedTargetHeading.toFloat(),
        animationSpec = if (snapNow) snap() else tween(durationMillis = 450),
        label = "journey-heading"
    )
    var unwrappedTargetLon by remember { mutableStateOf(targetLon.toDouble()) }
    LaunchedEffect(targetLon, aircraftPosition != null) {
        if (!initializedAircraft && aircraftPosition != null) {
            unwrappedTargetLon = targetLon.toDouble()
            initializedAircraft = true
            return@LaunchedEffect
        }
        var delta = targetLon.toDouble() - unwrappedTargetLon
        while (delta > 180.0) delta -= 360.0
        while (delta < -180.0) delta += 360.0
        unwrappedTargetLon += delta
    }
    val animatedLon by animateFloatAsState(
        targetValue = unwrappedTargetLon.toFloat(),
        animationSpec = if (snapNow) snap() else tween(durationMillis = 650),
        label = "journey-lon"
    )

    val displayAircraft = remember(aircraftPosition, animatedLat, animatedLon, snapNow) {
        if (aircraftPosition == null) null
        else if (snapNow) aircraftPosition
        else {
            var normLon = animatedLon.toDouble() % 360.0
            if (normLon > 180.0) normLon -= 360.0
            if (normLon < -180.0) normLon += 360.0
            GeoCoordinate(animatedLat.toDouble().coerceIn(-89.5, 89.5), normLon)
        }
    }

    // Camera framing: smoothly fit route with clearance for top bar and bottom overlays.
    LaunchedEffect(cameraMode, routeBounds, camera.viewportSize.width, camera.viewportSize.height) {
        if (camera.viewportSize.width <= 0 || camera.viewportSize.height <= 0) return@LaunchedEffect
        if (cameraMode == JourneyCameraMode.FIT_ROUTE && routeBounds != null) {
            camera.fit(routeBounds, padding = 88.dp)
        }
    }
    LaunchedEffect(cameraMode, aircraftPosition, camera.viewportSize.width, camera.viewportSize.height) {
        if (camera.viewportSize.width <= 0 || camera.viewportSize.height <= 0) return@LaunchedEffect
        if (cameraMode == JourneyCameraMode.FOLLOW_AIRCRAFT && aircraftPosition != null) {
            val targetZoom = max(camera.zoom, 3.8).coerceAtMost(6.5)
            camera.moveTo(GeoPoint(aircraftPosition.latitude, aircraftPosition.longitude), targetZoom)
        }
    }

    val latestOnUserGesture by rememberUpdatedState(onUserGesture)
    val density = LocalDensity.current
    val unitAircraftPath = remember { buildUnitAircraftPath() }
    val divertedDash = remember(density) {
        with(density) { PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 6.dp.toPx())) }
    }
    val remainingDash = remember(density) {
        with(density) { PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 6.dp.toPx())) }
    }
    val gapDash = remember(density) {
        with(density) { PathEffect.dashPathEffect(floatArrayOf(0.6.dp.toPx(), 5.dp.toPx())) }
    }
    val estimateDash = remember(density) {
        with(density) { PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 5.dp.toPx())) }
    }
    val reusablePath = remember { Path() }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .focusable()
            .testTag("flight-journey-map")
            .semantics { contentDescription = description }
            .onSizeChanged { camera.updateViewport(it, density.density) }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.Plus, Key.Equals, Key.NumPadAdd -> {
                        latestOnUserGesture(); camera.zoomBy(1.35); true
                    }
                    Key.Minus, Key.NumPadSubtract -> {
                        latestOnUserGesture(); camera.zoomBy(1.0 / 1.35); true
                    }
                    Key.DirectionLeft -> {
                        latestOnUserGesture(); camera.panBy(Offset(80f, 0f)); true
                    }
                    Key.DirectionRight -> {
                        latestOnUserGesture(); camera.panBy(Offset(-80f, 0f)); true
                    }
                    Key.DirectionUp -> {
                        latestOnUserGesture(); camera.panBy(Offset(0f, 80f)); true
                    }
                    Key.DirectionDown -> {
                        latestOnUserGesture(); camera.panBy(Offset(0f, -80f)); true
                    }
                    else -> false
                }
            }
            .pointerInput(camera) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var moved = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val anyPressed = event.changes.any { it.pressed }
                        if (!anyPressed) break
                        val pan = event.calculatePan()
                        val zoom = event.calculateZoom()
                        if (abs(pan.x) > 1.5f || abs(pan.y) > 1.5f || abs(zoom - 1f) > 0.01f) {
                            if (!moved) {
                                moved = true
                                latestOnUserGesture()
                            }
                            if (abs(zoom - 1f) > 0.01f) {
                                camera.zoomBy(zoom.toDouble(), event.changes.first().position)
                            }
                            if (pan != Offset.Zero) {
                                camera.panBy(pan)
                            }
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    }
                }
            }
            .pointerInput(camera) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type == PointerEventType.Scroll) {
                            val change = event.changes.firstOrNull() ?: continue
                            val deltaY = change.scrollDelta.y
                            if (deltaY != 0f) {
                                latestOnUserGesture()
                                val factor = if (deltaY < 0f) 1.25 else 1.0 / 1.25
                                camera.zoomBy(factor, change.position)
                                change.consume()
                            }
                        }
                    }
                }
            }
    ) {
        val widthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val heightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
        val fontScale = density.fontScale.coerceAtLeast(1f)
        val isEstimate = isSynthetic || flownRouteSource == PositionSource.ESTIMATED || flownRouteSource == PositionSource.ESTIMATED_HISTORICAL_ROUTE
        val isFlownLive = flownRouteSource == PositionSource.LIVE_OBSERVED && !isSynthetic
        val isLive = positionSource == PositionSource.LIVE_OBSERVED && !isSynthetic
        val landColor = atlas.unvisitedLand.copy(alpha = 0.72f)
        val borderColor = atlas.border.copy(alpha = 0.45f)
        val nightShade = backgroundColor.copy(alpha = 0.44f)
        val terminatorGlow = primaryColor.copy(alpha = 0.08f)
        val terminatorCore = primaryColor.copy(alpha = 0.14f)

        // 1. Ocean + zero-allocation GPU-transformed continents + optional atmospheric day/night terminator.
        Canvas(Modifier.fillMaxSize()) {
            drawRect(oceanBrush)
            clipRect {
                val worldPx = camera.worldSizePx.toFloat()
                val scale = (worldPx / 256f).coerceAtLeast(0.0001f)
                val cx = (MapCameraState.lonToMercatorX(camera.center.lon) * worldPx).toFloat()
                val cy = (MapCameraState.latToMercatorY(camera.center.lat) * worldPx).toFloat()
                val halfW = size.width * 0.5f
                val halfH = size.height * 0.5f
                val copies = visibleWorldCopies(camera, size.width)
                val borderStroke = Stroke(width = 0.75.dp.toPx() / scale, join = StrokeJoin.Round)
                val gratStrokePx = 0.6.dp.toPx() / scale

                for (copy in copies) {
                    val tx = halfW - cx + copy * worldPx
                    val ty = halfH - cy
                    withTransform({
                        translate(left = tx, top = ty)
                        scale(scaleX = scale, scaleY = scale, pivot = Offset.Zero)
                    }) {
                        geometry.parallelsY.forEach { (_, y) ->
                            drawLine(atlas.graticule, Offset(0f, y), Offset(256f, y), gratStrokePx)
                        }
                        geometry.meridiansX.forEach { x ->
                            drawLine(atlas.graticule, Offset(x, 0f), Offset(x, 256f), gratStrokePx)
                        }
                        geometry.rings.forEach { ring ->
                            drawPath(ring.path, landColor)
                            drawPath(ring.path, borderColor, style = borderStroke)
                        }
                    }
                    if (showDayNight && terminatorPoints.size >= 2 && sunPoint != null) {
                        translate(left = tx, top = ty) {
                            drawSolarNightOverlay(
                                terminatorPoints = terminatorPoints,
                                subsolarLatitude = sunPoint.latitude,
                                worldPx = worldPx,
                                shadeColor = nightShade,
                                glowColor = terminatorGlow,
                                coreColor = terminatorCore,
                                path = reusablePath
                            )
                        }
                    }
                }
            }
        }

        // 2. Optional OSM tile overlay when configured.
        osmOverlay?.invoke(camera, Modifier.fillMaxSize())

        // 3. Luminous routes, airport dots, and directional aircraft.
        Canvas(Modifier.fillMaxSize()) {
            val projector = camera.projector()
            clipRect {
                // Original scheduled route for diversions (subtle dotted guide).
                divertedScheduledSegments.forEach { seg ->
                    buildGeodesicPath(reusablePath, seg, projector, size.width)
                    drawPath(
                        reusablePath, mutedColor.copy(alpha = 0.45f),
                        style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = divertedDash)
                    )
                }

                // Remaining route (dashed brand indigo).
                remainingSegments.forEach { seg ->
                    buildGeodesicPath(reusablePath, seg, projector, size.width)
                    drawPath(
                        reusablePath, primaryColor.copy(alpha = 0.62f),
                        style = Stroke(width = 2.0.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = remainingDash)
                    )
                }

                // Link only the observed endpoints of a missing interval, not an asserted flown path.
                flownSegments.filter { it.isNotEmpty() }.zipWithNext { before, after ->
                    buildGeodesicPath(reusablePath, listOf(before.last(), after.first()), projector, size.width)
                    drawPath(reusablePath, mutedColor.copy(alpha = 0.7f),
                        style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, pathEffect = gapDash))
                }

                // Flown trajectory: build Path once per segment and stroke 3 times (bloom / mid-glow / core).
                val coreColor = when {
                    isFlownLive -> successColor
                    isEstimate -> primaryColor.copy(alpha = 0.92f)
                    else -> onSurfaceColor
                }
                val flownDash = if (isEstimate) estimateDash else null
                for (flownPoints in flownSegments) {
                    if (flownPoints.size < 2) continue
                    buildGeodesicPath(reusablePath, flownPoints, projector, size.width)
                    drawPath(
                        reusablePath, primaryColor.copy(alpha = 0.16f),
                        style = Stroke(width = 10.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = flownDash)
                    )
                    drawPath(
                        reusablePath, primaryColor.copy(alpha = 0.40f),
                        style = Stroke(width = 4.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = flownDash)
                    )
                    drawPath(
                        reusablePath, coreColor,
                        style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = flownDash)
                    )
                }

                // Origin marker: crisp outlined ring.
                originCoord?.let {
                    val o = projector(GeoPoint(it.latitude, it.longitude))
                    drawCircle(surfaceColor, radius = 6.dp.toPx(), center = o)
                    drawCircle(onSurfaceColor, radius = 4.8.dp.toPx(), center = o, style = Stroke(width = 1.8.dp.toPx()))
                }
                // Scheduled destination marker when diverted (muted ring).
                if (actualDestination != null && scheduledDestCoord != null) {
                    val s = projector(GeoPoint(scheduledDestCoord.latitude, scheduledDestCoord.longitude))
                    drawCircle(mutedColor.copy(alpha = 0.5f), radius = 4.dp.toPx(), center = s, style = Stroke(width = 1.4.dp.toPx()))
                }
                // Effective destination marker: solid luminous pin.
                destCoord?.let {
                    val d = projector(GeoPoint(it.latitude, it.longitude))
                    drawCircle(primaryColor.copy(alpha = 0.22f), radius = 9.dp.toPx(), center = d)
                    drawCircle(onSurfaceColor, radius = 4.5.dp.toPx(), center = d)
                    drawCircle(primaryColor, radius = 2.2.dp.toPx(), center = d)
                }

                // Directional aircraft marker with subtle spotlight halo.
                displayAircraft?.let { ac ->
                    val p = projector(GeoPoint(ac.latitude, ac.longitude))
                    val haloColor = if (isLive) successColor.copy(alpha = 0.22f) else primaryColor.copy(alpha = 0.20f)
                    val haloRadius = 28.dp.toPx()
                    drawCircle(
                        Brush.radialGradient(
                            colors = listOf(haloColor, Color.Transparent),
                            center = p,
                            radius = haloRadius
                        ),
                        radius = haloRadius,
                        center = p
                    )
                    drawAircraftGlyph(
                        center = p,
                        headingDegrees = if (reducedMotion) rawHeading.toFloat() else animatedHeading,
                        sizePx = 22.dp.toPx(),
                        unitSilhouette = unitAircraftPath,
                        bodyColor = onSurfaceColor,
                        shadowColor = backgroundColor.copy(alpha = 0.6f)
                    )
                }
            }
        }

        // 4. Crisp collision-aware IATA airport labels (fontScale-aware, muted from screen readers since map describes route).
        val labelPoints = buildList<Pair<String, Offset>> {
            if (origin != null && originCoord != null) {
                add(origin.iataCode to camera.project(GeoPoint(originCoord.latitude, originCoord.longitude)))
            }
            if (effectiveDest != null && destCoord != null) {
                add(effectiveDest.iataCode to camera.project(GeoPoint(destCoord.latitude, destCoord.longitude)))
            }
        }.filter { (_, p) -> p.x in 0f..widthPx && p.y in 0f..heightPx }
        val minGapX = with(density) { (56.dp * fontScale).toPx() }
        val minGapY = with(density) { (30.dp * fontScale).toPx() }
        val showBothLabels = labelPoints.size < 2 ||
            abs(labelPoints[0].second.x - labelPoints[1].second.x) > minGapX ||
            abs(labelPoints[0].second.y - labelPoints[1].second.y) > minGapY
        if (showBothLabels) {
            val labelHalfW = with(density) { (22.dp * fontScale).toPx() }
            val rightMargin = with(density) { (54.dp * fontScale).toPx() }
            val bottomMargin = with(density) { (32.dp * fontScale).toPx() }
            labelPoints.forEach { (iata, pos) ->
                val xPx = (pos.x - labelHalfW).roundToInt().coerceIn(8, (widthPx - rightMargin).roundToInt().coerceAtLeast(8))
                val yPx = (pos.y + with(density) { 10.dp.toPx() }).roundToInt().coerceIn(8, (heightPx - bottomMargin).roundToInt().coerceAtLeast(8))
                Surface(
                    modifier = Modifier
                        .offset { IntOffset(xPx, yPx) }
                        .clearAndSetSemantics {}
                        .testTag("journey-airport-label-$iata"),
                    shape = RoundedCornerShape(8.dp),
                    color = surfaceColor.copy(alpha = 0.92f),
                    shadowElevation = 2.dp
                ) {
                    Text(
                        text = iata,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = onSurfaceColor
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawSolarNightOverlay(
    terminatorPoints: List<GeoCoordinate>,
    subsolarLatitude: Double,
    worldPx: Float,
    shadeColor: Color,
    glowColor: Color,
    coreColor: Color,
    path: Path
) {
    val nightIsNorth = subsolarLatitude < 0.0
    val edgeY = if (nightIsNorth) 0f else worldPx
    path.reset()
    terminatorPoints.forEachIndexed { idx, pt ->
        val x = (MapCameraState.lonToMercatorX(pt.longitude) * worldPx).toFloat()
        val y = (MapCameraState.latToMercatorY(pt.latitude) * worldPx).toFloat()
        if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.lineTo(worldPx, edgeY)
    path.lineTo(0f, edgeY)
    path.close()
    drawPath(path, shadeColor)

    path.reset()
    terminatorPoints.forEachIndexed { idx, pt ->
        val x = (MapCameraState.lonToMercatorX(pt.longitude) * worldPx).toFloat()
        val y = (MapCameraState.latToMercatorY(pt.latitude) * worldPx).toFloat()
        if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    drawPath(path, glowColor, style = Stroke(width = 18.dp.toPx()))
    drawPath(path, coreColor, style = Stroke(width = 6.dp.toPx()))
}

private fun buildGeodesicPath(
    path: Path,
    points: List<GeoCoordinate>,
    projector: (GeoPoint) -> Offset,
    viewportWidth: Float
) {
    path.reset()
    if (points.size < 2) return
    val maxJump = viewportWidth * 0.45f
    var prev: Offset? = null
    for (pt in points) {
        val current = projector(GeoPoint(pt.latitude, pt.longitude))
        if (prev == null || abs(current.x - prev.x) > maxJump) {
            path.moveTo(current.x, current.y)
        } else {
            path.lineTo(current.x, current.y)
        }
        prev = current
    }
}

/** Prebuilt unit-radius commercial jet silhouette pointing north before scaling/rotation. */
private fun buildUnitAircraftPath(): Path = Path().apply {
    moveTo(0f, -1.1f)
    cubicTo(0.16f, -0.85f, 0.18f, -0.45f, 0.18f, -0.25f)
    lineTo(0.98f, 0.18f)
    lineTo(0.96f, 0.34f)
    lineTo(0.18f, 0.08f)
    lineTo(0.14f, 0.62f)
    lineTo(0.46f, 0.88f)
    lineTo(0.44f, 1.00f)
    lineTo(0f, 0.84f)
    lineTo(-0.44f, 1.00f)
    lineTo(-0.46f, 0.88f)
    lineTo(-0.14f, 0.62f)
    lineTo(-0.18f, 0.08f)
    lineTo(-0.96f, 0.34f)
    lineTo(-0.98f, 0.18f)
    lineTo(-0.18f, -0.25f)
    cubicTo(-0.18f, -0.45f, -0.16f, -0.85f, 0f, -1.1f)
    close()
}

private fun DrawScope.drawAircraftGlyph(
    center: Offset,
    headingDegrees: Float,
    sizePx: Float,
    unitSilhouette: Path,
    bodyColor: Color,
    shadowColor: Color
) {
    val half = sizePx * 0.5f
    withTransform({
        translate(left = center.x, top = center.y + 1.5f)
        rotate(degrees = headingDegrees, pivot = Offset.Zero)
        scale(scaleX = half, scaleY = half, pivot = Offset.Zero)
    }) {
        drawPath(unitSilhouette, shadowColor)
    }
    withTransform({
        translate(left = center.x, top = center.y)
        rotate(degrees = headingDegrees, pivot = Offset.Zero)
        scale(scaleX = half, scaleY = half, pivot = Offset.Zero)
    }) {
        drawPath(unitSilhouette, bodyColor)
    }
}

/** Include detours and the polar apex, without refitting on each replay frame. */
internal fun journeyBounds(planned: List<GeoCoordinate>, recorded: List<GeoCoordinate>): GeoBounds? {
    if (planned.isEmpty() && recorded.isEmpty()) return null
    return GeoBounds.fromPoints((planned + recorded).map { GeoPoint(it.latitude, it.longitude) })
}
