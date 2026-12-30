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
    modifier: Modifier = Modifier
) {
    var ringsLoaded by remember { mutableStateOf(WorldMapData.isLoaded) }
    LaunchedEffect(Unit) {
        if (!WorldMapData.isLoaded) {
            runCatching { WorldMapData.ensureLoaded() }
            ringsLoaded = WorldMapData.isLoaded
        }
    }

    val projection = remember(segments, samples, discoveries, privacyZones) {
        io.tripventory.shared.autopilot.AutopilotPublicProjection.build(
            title = "",
            segments = segments,
            samples = samples,
            discoveries = discoveries,
            privacyZones = privacyZones
        )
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

            val baseScale: Float
            val centerNormX: Float
            val centerNormY: Float

            if (allLats.isNotEmpty() && allLons.isNotEmpty()) {
                val pMin = WorldMapProjection.project(allLons.min(), allLats.max())
                val pMax = WorldMapProjection.project(allLons.max(), allLats.min())
                val spanX = (pMax.first - pMin.first).coerceAtLeast(0.008f)
                val spanY = (pMax.second - pMin.second).coerceAtLeast(0.008f)
                baseScale = minOf(0.72f / spanX, 0.72f / spanY).coerceIn(1f, 36f)
                centerNormX = (pMin.first + pMax.first) * 0.5f
                centerNormY = (pMin.second + pMax.second) * 0.5f
            } else {
                // Balanced global atlas framing when user has no recorded track yet.
                baseScale = 1.05f
                centerNormX = 0.5f
                centerNormY = 0.44f
            }

            val elevationState = AutopilotMapElevationProjection.analyze(visibleSamples, requested3D = is3D)
            val effScale = (baseScale * zoomMultiplier).coerceIn(0.8f, 64f)

            fun toScreen(lon: Double, lat: Double, altitudeMeters: Double? = null): Offset {
                val (nx, ny) = WorldMapProjection.project(lon, lat)
                val dx = (nx - centerNormX) * effScale * w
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

            // 2. Draw each PublicPolylineRun separately — NEVER bridge across private gaps or fall back to CAR.
            for (run in visibleRuns) {
                val color = modeColor(run.mode)
                for (i in 1 until run.samples.size) {
                    val prev = run.samples[i - 1]
                    val curr = run.samples[i]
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
            }

            // 3. Discovery pins
            publicDiscoveries.forEach { d ->
                val p = toScreen(d.longitude, d.latitude, d.altitudeMeters)
                drawCircle(Color(0x55F59E0B), radius = 12f, center = p)
                drawCircle(Color(0xFFF59E0B), radius = 6f, center = p)
                drawCircle(Color(0xFFFFFBEB), radius = 2.5f, center = p)
            }

            // 4. Current/active marker halo
            visibleSamples.lastOrNull()?.let { head ->
                val p = toScreen(head.longitude, head.latitude, head.altitudeMeters)
                drawCircle(Color(0x442DD4BF), radius = 18f, center = p)
                drawCircle(Color(0xFF2DD4BF), radius = 7f, center = p)
                drawCircle(Color.White, radius = 3f, center = p)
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
