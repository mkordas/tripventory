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
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.tripventory.compose.explore.map.MapCameraState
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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Nocturnal aviation-atlas palette harmonious with TripventoryDarkColors. */
private object JourneyMapPalette {
    val OceanTop = Color(0xFF060C18)
    val OceanMid = Color(0xFF0A1426)
    val OceanBottom = Color(0xFF050A14)
    val Graticule = Color(0x18879CF3)
    val Land = Color(0xFF1A2840)
    val LandBorder = Color(0xFF334968)
    val NightShade = Color(0x7002050D)
    val TwilightLine = Color(0x30879CF3)
    val ScheduledDiverted = Color(0x6694A3B8)
    val RemainingLine = Color(0x99879CF3)
    val FlownBloom = Color(0x28879CF3)
    val FlownMidGlow = Color(0x66879CF3)
    val FlownCore = Color(0xFFC8D4FF)
    val FlownCoreLive = Color(0xFF7BE8C2)
    val FlownCoreEstimate = Color(0xFFB5C4FF)
    val AircraftHalo = Color(0x33879CF3)
    val AircraftHaloLive = Color(0x3848B591)
    val AircraftBody = Color(0xFFF3F6FF)
    val AircraftShadow = Color(0x8002060E)
    val AirportSurface = Color(0xE8131C2E)
}

/**
 * Interactive map-first canvas for Live Flight Journey.
 * Reuses [MapCameraState] (Web-Mercator with continuous ±180° world wrap — antimeridian-safe)
 * and offline [WorldMapData] coastlines, with atmospheric solar terminator, luminous multi-pass
 * trajectories, airport markers, and smooth directional aircraft rendering.
 */
@Composable
internal fun LiveFlightMapCanvas(
    origin: FlightJourneyAirportDto?,
    destination: FlightJourneyAirportDto?,
    actualDestination: FlightJourneyAirportDto?,
    aircraftPosition: GeoCoordinate?,
    aircraftHeading: Double?,
    flownSegments: List<List<GeoCoordinate>>,
    positionSource: PositionSource,
    camera: MapCameraState,
    cameraMode: JourneyCameraMode,
    showDayNight: Boolean,
    utcEpochMs: Long,
    reducedMotion: Boolean,
    description: String,
    onUserGesture: () -> Unit,
    modifier: Modifier = Modifier,
    osmOverlay: (@Composable (MapCameraState, Modifier) -> Unit)? = null,
    isSynthetic: Boolean = false,
) {
    var allRings by remember { mutableStateOf(WorldMapData.rings) }
    LaunchedEffect(Unit) { if (allRings.isEmpty()) allRings = loadFlightRouteBasemap() }
    val geometry = remember(allRings) {
        buildMercatorAtlasGeometry(WorldMapData.visibleRings(sourceRings = allRings))
    }

    val effectiveDest = actualDestination ?: destination
    val originCoord = remember(origin) { origin?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) } }
    val scheduledDestCoord = remember(destination) { destination?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) } }
    val destCoord = remember(effectiveDest) { effectiveDest?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) } }

    val remainingSegments = remember(aircraftPosition, originCoord, destCoord) {
        val from = aircraftPosition ?: originCoord
        if (from != null && destCoord != null) FlightRouteGeometry.segments(from, destCoord, maxStepDegrees = 2.0)
        else emptyList()
    }
    val divertedScheduledSegments = remember(actualDestination, originCoord, scheduledDestCoord) {
        if (actualDestination != null && originCoord != null && scheduledDestCoord != null) {
            FlightRouteGeometry.segments(originCoord, scheduledDestCoord, maxStepDegrees = 2.0)
        } else emptyList()
    }
    val terminatorPoints = remember(showDayNight, utcEpochMs / 60_000L) {
        if (showDayNight) FlightJourneyEngine.solarTerminatorCurve(utcEpochMs, stepDegrees = 4) else emptyList()
    }
    val sunPoint = remember(showDayNight, utcEpochMs / 60_000L) {
        if (showDayNight) FlightJourneyEngine.subsolarPoint(utcEpochMs) else null
    }

    // Smooth shortest-arc heading & position interpolation (instant under reduced motion, never starting at 0,0).
    var initializedAircraft by remember { mutableStateOf(aircraftPosition != null) }
    val targetLat = (aircraftPosition?.latitude ?: originCoord?.latitude ?: 0.0).toFloat()
    val targetLon = (aircraftPosition?.longitude ?: originCoord?.longitude ?: 0.0).toFloat()
    val targetHeading = (aircraftHeading ?: 0.0).toFloat()

    val snapNow = reducedMotion || !initializedAircraft
    val animatedLat by animateFloatAsState(
        targetValue = targetLat,
        animationSpec = if (snapNow) snap() else tween(durationMillis = 650),
        label = "journey-lat"
    )
    val animatedHeading by animateFloatAsState(
        targetValue = targetHeading,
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
    LaunchedEffect(cameraMode, originCoord, destCoord, camera.viewportSize.width, camera.viewportSize.height) {
        if (camera.viewportSize.width <= 0 || camera.viewportSize.height <= 0) return@LaunchedEffect
        if (cameraMode == JourneyCameraMode.FIT_ROUTE && originCoord != null && destCoord != null) {
            val bounds = antimeridianSafeBounds(originCoord, destCoord)
            camera.fit(bounds, padding = 72.dp)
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
        val isEstimate = isSynthetic || positionSource == PositionSource.ESTIMATED || positionSource == PositionSource.ESTIMATED_HISTORICAL_ROUTE
        val isLive = positionSource == PositionSource.LIVE_OBSERVED && !isSynthetic

        // 1. Ocean + nocturnal continents + optional atmospheric day/night terminator.
        Canvas(Modifier.fillMaxSize()) {
            drawRect(
                Brush.verticalGradient(
                    colors = listOf(JourneyMapPalette.OceanTop, JourneyMapPalette.OceanMid, JourneyMapPalette.OceanBottom)
                )
            )
            clipRect {
                val worldPx = camera.worldSizePx.toFloat()
                val scale = worldPx / 256f
                val cx = (MapCameraState.lonToMercatorX(camera.center.lon) * worldPx).toFloat()
                val cy = (MapCameraState.latToMercatorY(camera.center.lat) * worldPx).toFloat()
                val halfW = size.width * 0.5f
                val halfH = size.height * 0.5f
                val copies = visibleWorldCopies(camera, size.width)
                val borderStroke = Stroke(width = 0.75.dp.toPx(), join = StrokeJoin.Round)
                val gratStroke = Stroke(width = 0.6.dp.toPx())

                for (copy in copies) {
                    val tx = halfW - cx + copy * worldPx
                    val ty = halfH - cy
                    translate(left = tx, top = ty) {
                        geometry.parallelsY.forEach { (_, y) ->
                            val py = y * scale
                            drawLine(JourneyMapPalette.Graticule, Offset(0f, py), Offset(worldPx, py), gratStroke.width)
                        }
                        geometry.meridiansX.forEach { x ->
                            val px = x * scale
                            drawLine(JourneyMapPalette.Graticule, Offset(px, 0f), Offset(px, worldPx), gratStroke.width)
                        }
                        val scaledTransform = androidx.compose.ui.graphics.Matrix().apply { scale(scale, scale) }
                        geometry.rings.forEach { ring ->
                            val path = Path().apply {
                                addPath(ring.path)
                                transform(scaledTransform)
                            }
                            drawPath(path, JourneyMapPalette.Land)
                            drawPath(path, JourneyMapPalette.LandBorder, style = borderStroke)
                        }
                        if (showDayNight && terminatorPoints.size >= 2 && sunPoint != null) {
                            drawSolarNightOverlay(terminatorPoints, sunPoint.latitude, worldPx)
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
                    drawGeodesicPath(
                        points = seg,
                        projector = projector,
                        color = JourneyMapPalette.ScheduledDiverted,
                        strokeWidth = 1.6.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 6.dp.toPx()))
                    )
                }

                // Remaining route (dashed brand indigo).
                remainingSegments.forEach { seg ->
                    drawGeodesicPath(
                        points = seg,
                        projector = projector,
                        color = JourneyMapPalette.RemainingLine,
                        strokeWidth = 2.0.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 6.dp.toPx()))
                    )
                }

                // Flown trajectory (multi-pass luminous glow; dashed when estimated).
                for (flownPoints in flownSegments) {
                    if (flownPoints.size < 2) continue
                    val coreColor = when {
                        isLive -> JourneyMapPalette.FlownCoreLive
                        isEstimate -> JourneyMapPalette.FlownCoreEstimate
                        else -> JourneyMapPalette.FlownCore
                    }
                    val dash = if (isEstimate) PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 5.dp.toPx())) else null
                    drawGeodesicPath(flownPoints, projector, JourneyMapPalette.FlownBloom, 10.dp.toPx(), dash)
                    drawGeodesicPath(flownPoints, projector, JourneyMapPalette.FlownMidGlow, 4.5.dp.toPx(), dash)
                    drawGeodesicPath(flownPoints, projector, coreColor, 2.2.dp.toPx(), dash)
                }

                // Origin marker: crisp outlined ring.
                originCoord?.let {
                    val o = projector(GeoPoint(it.latitude, it.longitude))
                    drawCircle(JourneyMapPalette.AirportSurface, radius = 6.dp.toPx(), center = o)
                    drawCircle(Color.White, radius = 4.8.dp.toPx(), center = o, style = Stroke(width = 1.8.dp.toPx()))
                }
                // Scheduled destination marker when diverted (muted ring).
                if (actualDestination != null && scheduledDestCoord != null) {
                    val s = projector(GeoPoint(scheduledDestCoord.latitude, scheduledDestCoord.longitude))
                    drawCircle(JourneyMapPalette.ScheduledDiverted, radius = 4.dp.toPx(), center = s, style = Stroke(width = 1.4.dp.toPx()))
                }
                // Effective destination marker: solid luminous pin.
                destCoord?.let {
                    val d = projector(GeoPoint(it.latitude, it.longitude))
                    drawCircle(JourneyMapPalette.FlownBloom, radius = 9.dp.toPx(), center = d)
                    drawCircle(Color.White, radius = 4.5.dp.toPx(), center = d)
                    drawCircle(Color(0xFF879CF3), radius = 2.2.dp.toPx(), center = d)
                }

                // Directional aircraft marker with subtle spotlight halo.
                displayAircraft?.let { ac ->
                    val p = projector(GeoPoint(ac.latitude, ac.longitude))
                    val haloColor = if (isLive) JourneyMapPalette.AircraftHaloLive else JourneyMapPalette.AircraftHalo
                    drawCircle(
                        Brush.radialGradient(
                            colors = listOf(haloColor, Color.Transparent),
                            center = p,
                            radius = 28.dp.toPx()
                        ),
                        radius = 28.dp.toPx(),
                        center = p
                    )
                    drawAircraftGlyph(
                        center = p,
                        headingDegrees = if (reducedMotion) targetHeading else animatedHeading,
                        sizePx = 22.dp.toPx(),
                        bodyColor = JourneyMapPalette.AircraftBody,
                        shadowColor = JourneyMapPalette.AircraftShadow
                    )
                }
            }
        }

        // 4. Crisp collision-aware IATA airport labels.
        val labelPoints = buildList {
            if (origin != null && originCoord != null) {
                add(origin.iataCode to camera.project(GeoPoint(originCoord.latitude, originCoord.longitude)))
            }
            if (effectiveDest != null && destCoord != null) {
                add(effectiveDest.iataCode to camera.project(GeoPoint(destCoord.latitude, destCoord.longitude)))
            }
        }
        val showBothLabels = labelPoints.size < 2 ||
            abs(labelPoints[0].second.x - labelPoints[1].second.x) > with(density) { 56.dp.toPx() } ||
            abs(labelPoints[0].second.y - labelPoints[1].second.y) > with(density) { 30.dp.toPx() }
        if (showBothLabels) {
            labelPoints.forEach { (iata, pos) ->
                val xPx = (pos.x - with(density) { 22.dp.toPx() }).roundToInt().coerceIn(8, (widthPx - with(density) { 52.dp.toPx() }).roundToInt().coerceAtLeast(8))
                val yPx = (pos.y + with(density) { 10.dp.toPx() }).roundToInt().coerceIn(8, (heightPx - with(density) { 32.dp.toPx() }).roundToInt().coerceAtLeast(8))
                Surface(
                    modifier = Modifier
                        .offset { IntOffset(xPx, yPx) }
                        .testTag("journey-airport-label-$iata"),
                    shape = RoundedCornerShape(8.dp),
                    color = JourneyMapPalette.AirportSurface,
                    shadowElevation = 2.dp
                ) {
                    Text(
                        text = iata,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawSolarNightOverlay(
    terminatorPoints: List<GeoCoordinate>,
    subsolarLatitude: Double,
    worldPx: Float
) {
    val nightIsNorth = subsolarLatitude < 0.0
    val edgeY = if (nightIsNorth) 0f else worldPx
    val path = Path()
    terminatorPoints.forEachIndexed { idx, pt ->
        val x = (MapCameraState.lonToMercatorX(pt.longitude) * worldPx).toFloat()
        val y = (MapCameraState.latToMercatorY(pt.latitude) * worldPx).toFloat()
        if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.lineTo(worldPx, edgeY)
    path.lineTo(0f, edgeY)
    path.close()
    drawPath(path, JourneyMapPalette.NightShade)

    val linePath = Path()
    terminatorPoints.forEachIndexed { idx, pt ->
        val x = (MapCameraState.lonToMercatorX(pt.longitude) * worldPx).toFloat()
        val y = (MapCameraState.latToMercatorY(pt.latitude) * worldPx).toFloat()
        if (idx == 0) linePath.moveTo(x, y) else linePath.lineTo(x, y)
    }
    drawPath(linePath, Color(0x10879CF3), style = Stroke(width = 18.dp.toPx()))
    drawPath(linePath, Color(0x14879CF3), style = Stroke(width = 6.dp.toPx()))
}

private fun DrawScope.drawGeodesicPath(
    points: List<GeoCoordinate>,
    projector: (GeoPoint) -> Offset,
    color: Color,
    strokeWidth: Float,
    pathEffect: PathEffect? = null
) {
    if (points.size < 2) return
    val maxJump = size.width * 0.45f
    val path = Path()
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
    drawPath(
        path = path,
        color = color,
        style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = pathEffect)
    )
}

/** Crisp, original vector commercial jet silhouette pointing north before rotation. */
private fun DrawScope.drawAircraftGlyph(
    center: Offset,
    headingDegrees: Float,
    sizePx: Float,
    bodyColor: Color,
    shadowColor: Color
) {
    val s = sizePx * 0.5f
    val silhouette = Path().apply {
        // Nose
        moveTo(0f, -s * 1.1f)
        // Right forward fuselage to wing leading edge
        cubicTo(s * 0.16f, -s * 0.85f, s * 0.18f, -s * 0.45f, s * 0.18f, -s * 0.25f)
        // Right swept wing
        lineTo(s * 0.98f, s * 0.18f)
        lineTo(s * 0.96f, s * 0.34f)
        lineTo(s * 0.18f, s * 0.08f)
        // Right aft fuselage to tailplane
        lineTo(s * 0.14f, s * 0.62f)
        lineTo(s * 0.46f, s * 0.88f)
        lineTo(s * 0.44f, s * 1.00f)
        lineTo(0f, s * 0.84f)
        // Left aft fuselage
        lineTo(-s * 0.44f, s * 1.00f)
        lineTo(-s * 0.46f, s * 0.88f)
        lineTo(-s * 0.14f, s * 0.62f)
        // Left swept wing
        lineTo(-s * 0.18f, s * 0.08f)
        lineTo(-s * 0.96f, s * 0.34f)
        lineTo(-s * 0.98f, s * 0.18f)
        lineTo(-s * 0.18f, -s * 0.25f)
        cubicTo(-s * 0.18f, -s * 0.45f, -s * 0.16f, -s * 0.85f, 0f, -s * 1.1f)
        close()
    }
    translate(left = center.x, top = center.y + 1.5f) {
        rotate(degrees = headingDegrees, pivot = Offset.Zero) {
            drawPath(silhouette, shadowColor)
        }
    }
    translate(left = center.x, top = center.y) {
        rotate(degrees = headingDegrees, pivot = Offset.Zero) {
            drawPath(silhouette, bodyColor)
        }
    }
}

private fun antimeridianSafeBounds(a: GeoCoordinate, b: GeoCoordinate): GeoBounds {
    val dLon = abs(a.longitude - b.longitude)
    val minLat = min(a.latitude, b.latitude)
    val maxLat = max(a.latitude, b.latitude)
    val padLat = max(4.0, (maxLat - minLat) * 0.12)
    val clampedMinLat = (minLat - padLat).coerceAtLeast(-75.0)
    val clampedMaxLat = (maxLat + padLat).coerceAtMost(80.0)
    return if (dLon > 180.0) {
        // Wrap east across the antimeridian so the shorter Pacific arc fills the viewport.
        val west = max(a.longitude, b.longitude)
        val east = min(a.longitude, b.longitude)
        GeoBounds(south = clampedMinLat, west = west, north = clampedMaxLat, east = east)
    } else {
        val west = min(a.longitude, b.longitude)
        val east = max(a.longitude, b.longitude)
        val padLon = max(5.0, (east - west) * 0.12)
        GeoBounds(
            south = clampedMinLat,
            west = (west - padLon).coerceAtLeast(-180.0),
            north = clampedMaxLat,
            east = (east + padLon).coerceAtMost(180.0)
        )
    }
}
