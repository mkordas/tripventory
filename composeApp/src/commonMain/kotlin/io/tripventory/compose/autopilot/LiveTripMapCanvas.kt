package io.tripventory.compose.autopilot

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.map.WorldMapProjection
import io.tripventory.shared.autopilot.AutopilotMode
import io.tripventory.shared.autopilot.AutopilotSample
import io.tripventory.shared.autopilot.AutopilotSegment
import io.tripventory.shared.autopilot.ConfirmedDiscoveryFact
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Interactive 2D/3D Autopilot map built on Tripventory's first-party vector world atlas
 * ([WorldMapData] + [WorldMapProjection]) — zero CARTO tile downloads offline (OD-38 / AP15).
 *
 * Supports:
 * - Pinch/drag pan & zoom via [detectTransformGestures] plus external zoom/recenter state.
 * - 2D flat atlas vs 3D perspective/relief pitch mode.
 * - Mode-colored route segments with Douglas-Peucker decimation preserving turns & mode changes.
 * - Explicit privacy-gap breaks: NEVER draws lines bridging private segments or large gaps.
 * - Discovery pins, current position halo, and always-visible first-party attribution.
 */
@Composable
fun LiveTripMapCanvas(
    segments: List<AutopilotSegment>,
    samples: List<AutopilotSample>,
    discoveries: List<ConfirmedDiscoveryFact>,
    is3D: Boolean,
    zoomMultiplier: Float,
    panOffset: Offset,
    onTransformGesture: (panDelta: Offset, zoomFactor: Float) -> Unit,
    replayFraction: Float? = null,
    privacyZones: List<io.tripventory.shared.autopilot.LocalPrivacyZone> = emptyList(),
    modifier: Modifier = Modifier,
    flightKey: String? = null,
    highlightedSampleSeq: Long? = null
) {
    var ringsLoaded by remember { mutableStateOf(WorldMapData.isLoaded) }
    LaunchedEffect(Unit) {
        if (!WorldMapData.isLoaded) {
            runCatching { WorldMapData.ensureLoaded() }
            ringsLoaded = WorldMapData.isLoaded
        }
    }

    val projection = remember(segments, samples, discoveries, privacyZones, flightKey) {
        val full = io.tripventory.shared.autopilot.AutopilotPublicProjection.build(
            title = "",
            segments = segments,
            samples = samples,
            discoveries = discoveries,
            privacyZones = privacyZones
        )
        if (flightKey == null) full else {
            val track = io.tripventory.shared.autopilot.recordedFlightTracks(segments, full)
                .firstOrNull { it.key == flightKey }
            full.copy(runs = track?.runs.orEmpty(), publicDiscoveries = emptyList(),
                publicDistanceMeters = track?.distanceMeters ?: 0.0)
        }
    }
    val visibleRuns = remember(projection, replayFraction) {
        if (replayFraction == null) {
            projection.runs.map { run ->
                run.copy(samples = decimatePreservingTurns(run.samples, toleranceDeg = 0.00025, maxPoints = 600))
            }
        } else {
            val allCount = projection.allPublicSamples.size
            var budget = (allCount * replayFraction.coerceIn(0f, 1f)).toInt().coerceAtLeast(1)
            buildList {
                for (run in projection.runs) {
                    if (budget <= 0) break
                    val decimated = decimatePreservingTurns(run.samples, toleranceDeg = 0.00025, maxPoints = 600)
                    val take = minOf(budget, run.samples.size)
                    val ratio = if (run.samples.isNotEmpty()) take.toFloat() / run.samples.size else 1f
                    add(run.copy(samples = decimated.take((decimated.size * ratio).toInt().coerceAtLeast(1))))
                    budget -= take
                }
            }
        }
    }
    val visibleSamples = remember(visibleRuns) { visibleRuns.flatMap { it.samples } }
    val publicDiscoveries = projection.publicDiscoveries

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF070D18), Color(0xFF0C1628), Color(0xFF070D18))
                )
            )
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    onTransformGesture(pan, zoom)
                }
            }
            .testTag("autopilot-live-map")
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            if (w <= 1f || h <= 1f) return@Canvas

            val rings = if (ringsLoaded) WorldMapData.rings else emptyList()

            // Determine geographic focus box: active route/discoveries if present, else Europe/World overview.
            val allLats = buildList {
                visibleSamples.forEach { add(it.latitude) }
                publicDiscoveries.forEach { add(it.latitude) }
            }
            val allLons = buildList {
                visibleSamples.forEach { add(it.longitude) }
                publicDiscoveries.forEach { add(it.longitude) }
            }

            val acrossDateLine = allLons.isNotEmpty() && allLons.max() - allLons.min() > 180.0 &&
                allLons.all { abs(it) > 90.0 }
            fun worldX(lon: Double): Float {
                val x = WorldMapProjection.project(lon, 0.0).first
                return if (acrossDateLine && lon < 0.0) x + 1f else x
            }
            val baseScale: Float
            val centerNormX: Float
            val centerNormY: Float

            if (allLats.isNotEmpty() && allLons.isNotEmpty()) {
                val pMin = WorldMapProjection.project(allLons.min(), allLats.max())
                val pMax = WorldMapProjection.project(allLons.max(), allLats.min())
                val left = if (acrossDateLine) allLons.minOf { worldX(it) } else pMin.first
                val right = if (acrossDateLine) allLons.maxOf { worldX(it) } else pMax.first
                val spanX = (right - left).coerceAtLeast(0.00018f)
                val spanY = (pMax.second - pMin.second).coerceAtLeast(0.00018f)
                baseScale = minOf(0.56f / spanX, 0.56f / spanY).coerceIn(1f, 2200f)
                centerNormX = (left + right) * 0.5f
                centerNormY = (pMin.second + pMax.second) * 0.5f
            } else {
                // Balanced global atlas framing when user has no recorded track yet.
                baseScale = 1.05f
                centerNormX = 0.5f
                centerNormY = 0.44f
            }

            val elevationState = AutopilotMapElevationProjection.analyze(visibleSamples, requested3D = is3D)
            val effScale = (baseScale * zoomMultiplier).coerceIn(0.8f, 4096f)

            fun toScreen(lon: Double, lat: Double, altitudeMeters: Double? = null): Offset {
                val (nx, ny) = WorldMapProjection.project(lon, lat)
                val wrapped = if (acrossDateLine && lon < 0.0) nx + 1f else nx
                val dx = (wrapped - centerNormX) * effScale * w
                val dyRaw = (ny - centerNormY) * effScale * h
                val projected = AutopilotMapElevationProjection.projectPoint(
                    dx = dx,
                    dy = dyRaw,
                    altitudeMeters = altitudeMeters,
                    viewportHeight = h,
                    centerX = w * 0.5f + panOffset.x,
                    centerY = h * 0.5f + panOffset.y,
                    state = elevationState
                )
                return Offset(projected.x, projected.y)
            }

            // 1. Render Tripventory bundled vector territory outlines (zero CARTO tiles!).
            val landFill = if (elevationState.effective3D) Color(0xFF142136) else Color(0xFF101B2D)
            val landStroke = Color(0xFF233856)
            for (ring in rings) {
                val coords = ring.coordinates
                if (coords.size < 6) continue
                if (acrossDateLine && abs(coords[0].toDouble()) < 50.0) continue
                val first = toScreen(coords[0].toDouble(), coords[1].toDouble())
                val path = Path()
                path.moveTo(first.x, first.y)
                var minX = first.x; var maxX = first.x
                var minY = first.y; var maxY = first.y
                var idx = 2
                while (idx + 1 < coords.size) {
                    val sx = toScreen(coords[idx].toDouble(), coords[idx + 1].toDouble())
                    if (sx.x < minX) minX = sx.x; if (sx.x > maxX) maxX = sx.x
                    if (sx.y < minY) minY = sx.y; if (sx.y > maxY) maxY = sx.y
                    path.lineTo(sx.x, sx.y)
                    idx += 2
                }
                path.close()
                if (maxX < -40f || minX > w + 40f || maxY < -40f || minY > h + 40f) continue
                drawPath(path, color = landFill)
                drawPath(path, color = landStroke, style = Stroke(width = 1f))
            }

            // 1b. Subtle local orientation grid when zoomed into a regional track.
            if (effScale >= 120f) {
                val gridColor = Color(0xFF233856).copy(alpha = 0.35f)
                val stepPx = 72f
                var gx = ((w * 0.5f + panOffset.x) % stepPx)
                while (gx < w) {
                    drawLine(gridColor, Offset(gx, 0f), Offset(gx, h), strokeWidth = 1f)
                    gx += stepPx
                }
                var gy = ((h * 0.5f + panOffset.y) % stepPx)
                while (gy < h) {
                    drawLine(gridColor, Offset(0f, gy), Offset(w, gy), strokeWidth = 1f)
                    gy += stepPx
                }
            }

            // 2. Draw each PublicPolylineRun separately — NEVER bridge across private gaps or fall back to CAR.
            for (run in visibleRuns) {
                val color = modeColor(run.mode)
                for (i in 1 until run.samples.size) {
                    val prev = run.samples[i - 1]
                    val curr = run.samples[i]
                    if (!acrossDateLine && abs(curr.longitude - prev.longitude) > 180.0) continue
                    val a = toScreen(prev.longitude, prev.latitude, prev.altitudeMeters)
                    val b = toScreen(curr.longitude, curr.latitude, curr.altitudeMeters)
                    if (elevationState.effective3D) {
                        val aGround = toScreen(prev.longitude, prev.latitude, elevationState.minAltitudeMeters)
                        val bGround = toScreen(curr.longitude, curr.latitude, elevationState.minAltitudeMeters)
                        drawLine(
                            color = color.copy(alpha = 0.24f),
                            start = aGround,
                            end = bGround,
                            strokeWidth = 6f,
                            cap = StrokeCap.Round
                        )
                        // Subtle vertical drop-line showing real elevation height above baseline
                        drawLine(
                            color = color.copy(alpha = 0.16f),
                            start = aGround,
                            end = a,
                            strokeWidth = 1.5f
                        )
                    }
                    drawLine(
                        color = color,
                        start = a,
                        end = b,
                        strokeWidth = if (elevationState.effective3D) 5f else 4f,
                        cap = StrokeCap.Round
                    )
                }
                // Explicit disconnected run endpoints so GPS/privacy gaps remain unmistakably visible.
                if (visibleRuns.size > 1 && run.samples.isNotEmpty()) {
                    val startPt = run.samples.first()
                    val endPt = run.samples.last()
                    val sp = toScreen(startPt.longitude, startPt.latitude, startPt.altitudeMeters)
                    val ep = toScreen(endPt.longitude, endPt.latitude, endPt.altitudeMeters)
                    drawCircle(color, radius = 5f, center = sp)
                    drawCircle(Color(0xFF0F172A), radius = 5f, center = ep)
                    drawCircle(color, radius = 5f, center = ep, style = Stroke(width = 2f))
                }
            }

            // 3. Discovery pins
            publicDiscoveries.forEach { d ->
                val p = toScreen(d.longitude, d.latitude, d.altitudeMeters)
                drawCircle(Color(0x55F59E0B), radius = 12f, center = p)
                drawCircle(Color(0xFFF59E0B), radius = 6f, center = p)
                drawCircle(Color(0xFFFFFBEB), radius = 2.5f, center = p)
            }

            // 3b. Highlighted point-boundary marker (public samples only — never reveals hidden points)
            if (highlightedSampleSeq != null) {
                projection.allPublicSamples.firstOrNull { it.sequenceNo == highlightedSampleSeq }?.let { pt ->
                    val hp = toScreen(pt.longitude, pt.latitude, pt.altitudeMeters)
                    drawCircle(Color(0x6638BDF8), radius = 16f, center = hp)
                    drawCircle(Color(0xFF38BDF8), radius = 8f, center = hp)
                    drawCircle(Color(0xFFFFFFFF), radius = 3.5f, center = hp)
                }
            }

            // 4. Current/active marker halo
            visibleSamples.lastOrNull()?.let { head ->
                val p = toScreen(head.longitude, head.latitude, head.altitudeMeters)
                val lastRun = visibleRuns.lastOrNull()
                if (lastRun?.mode == AutopilotMode.PLANE) {
                    val previous = lastRun.samples.getOrNull(lastRun.samples.lastIndex - 1)
                    val prior = previous?.let { toScreen(it.longitude, it.latitude, it.altitudeMeters) }
                    val angle = if (prior != null) kotlin.math.atan2(p.y - prior.y, p.x - prior.x) else -1.5707964f
                    val unit = 1.dp.toPx()
                    fun point(x: Float, y: Float) = Offset(
                        p.x + unit * (x * cos(angle) - y * sin(angle)),
                        p.y + unit * (x * sin(angle) + y * cos(angle))
                    )
                    drawCircle(Color(0x554C1D95), radius = 18f * unit, center = p)
                    fun line(x: Float, y: Float, width: Float) {
                        drawLine(Color.White, point(x, -y), point(x, y), strokeWidth = unit * width, cap = StrokeCap.Round)
                    }
                    drawLine(Color.White, point(-9f, 0f), point(10f, 0f), strokeWidth = 3f * unit, cap = StrokeCap.Round)
                    line(1f, 9f, 2.6f)
                    line(-8f, 3f, 2f)
                } else {
                    drawCircle(Color(0x442DD4BF), radius = 18f, center = p)
                    drawCircle(Color(0xFF2DD4BF), radius = 7f, center = p)
                    drawCircle(Color.White, radius = 3f, center = p)
                }
            }
        }

        val mapElevation = remember(visibleSamples, is3D) {
            AutopilotMapElevationProjection.analyze(visibleSamples, requested3D = is3D)
        }
        // First-party attribution (always visible per OD-38 / AP15 / AP19). Honest 2D fallback when altitude absent.
        Surface(
            color = Color(0xCC0B1320),
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(10.dp)
                .testTag("autopilot-map-attribution")
        ) {
            Text(
                text = when {
                    mapElevation.effective3D -> "Tripventory Vector Atlas · 3D Elevation (${mapElevation.reliefMeters.toInt()}m) · Offline"
                    is3D -> "Tripventory Vector Atlas · 2D (no elevation data) · Offline"
                    else -> "Tripventory Vector Atlas · 2D · Offline"
                },
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFCBD5E1),
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

private fun modeColor(mode: AutopilotMode): Color = when (mode) {
    AutopilotMode.WALK, AutopilotMode.RUN, AutopilotMode.TREKKING -> Color(0xFF34D399)
    AutopilotMode.FERRY, AutopilotMode.BOAT -> Color(0xFF38BDF8)
    AutopilotMode.PLANE, AutopilotMode.HELICOPTER -> Color(0xFFC084FC)
    AutopilotMode.TRAIN, AutopilotMode.METRO -> Color(0xFFFBBF24)
    AutopilotMode.CABLE_CAR, AutopilotMode.SKI -> Color(0xFF93C5FD)
    else -> Color(0xFF2DD4BF)
}

/** Douglas-Peucker decimation preserving endpoints and sharp turns for smooth rendering. */
private fun decimatePreservingTurns(
    points: List<AutopilotSample>,
    toleranceDeg: Double,
    maxPoints: Int
): List<AutopilotSample> {
    if (points.size <= 3 || points.size <= maxPoints) return points
    val keep = BooleanArray(points.size)
    keep[0] = true
    keep[points.lastIndex] = true
    val stack = ArrayDeque<Pair<Int, Int>>()
    stack.addLast(0 to points.lastIndex)
    while (stack.isNotEmpty()) {
        val (lo, hi) = stack.removeLast()
        if (hi - lo <= 1) continue
        var maxDist = 0.0
        var idx = lo
        val a = points[lo]
        val b = points[hi]
        for (i in (lo + 1) until hi) {
            val d = perpDistanceDeg(points[i], a, b)
            if (d > maxDist) {
                maxDist = d
                idx = i
            }
        }
        if (maxDist > toleranceDeg) {
            keep[idx] = true
            stack.addLast(lo to idx)
            stack.addLast(idx to hi)
        }
    }
    val simplified = points.filterIndexed { i, _ -> keep[i] }
    return if (simplified.size <= maxPoints) simplified
    else simplified.filterIndexed { i, _ -> i == 0 || i == simplified.lastIndex || i % ((simplified.size / maxPoints) + 1) == 0 }
}

private fun perpDistanceDeg(p: AutopilotSample, a: AutopilotSample, b: AutopilotSample): Double {
    val dx = b.longitude - a.longitude
    val dy = b.latitude - a.latitude
    if (dx == 0.0 && dy == 0.0) {
        return sqrt((p.longitude - a.longitude) * (p.longitude - a.longitude) + (p.latitude - a.latitude) * (p.latitude - a.latitude))
    }
    val num = abs(dy * p.longitude - dx * p.latitude + b.longitude * a.latitude - b.latitude * a.longitude)
    val den = sqrt(dx * dx + dy * dy)
    return num / den
}
