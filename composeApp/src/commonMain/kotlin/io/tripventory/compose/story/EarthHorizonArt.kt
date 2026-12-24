package io.tripventory.compose.story

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.map.WorldMapRing
import kotlinx.coroutines.CancellationException
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val DEG_TO_RAD = (PI / 180.0).toFloat()

/**
 * Static night-flight Earth horizon built strictly from Tripventory's bundled offline
 * coastlines (`WorldMapData`), with orthographic back-face clipping, cool atmospheric
 * limb glow, and a seamless bottom fade into [backgroundColor].
 *
 * Purely decorative (excluded from accessibility tree, zero gestures, zero fake pins/routes,
 * zero heavy GeoJSON parsing, zero new dependencies). Pre-projects paths per size so fast
 * sibling updates such as recording timers never re-project coastlines.
 */
@Composable
internal fun EarthHorizonArt(
    height: Dp,
    modifier: Modifier = Modifier,
    shallow: Boolean = false,
    centerLonDeg: Float = 12f,
    centerLatDeg: Float = 36f,
    backgroundColor: Color = MaterialTheme.colorScheme.background,
) {
    var rings by remember { mutableStateOf(WorldMapData.rings) }
    LaunchedEffect(Unit) {
        if (rings.isEmpty()) {
            rings = try {
                WorldMapData.ensureLoaded()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    // Visual visualization palette harmonised with Tripventory's sole dark canvas.
    val oceanDeep = Color(0xFF070C18)
    val oceanMid = Color(0xFF0E182B)
    val oceanLit = Color(0xFF1A2D4A)
    val landFill = Color(0xFF21314B)
    val landStroke = Color(0xFF4F7AA3).copy(alpha = 0.42f)
    val atmosphereCyan = Color(0xFF79D9ED)
    val atmosphereIndigo = Color(0xFF879CF3)
    val starColor = Color(0xFFDCE6FF)

    val pathCache = remember { HorizonPathCache() }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clearAndSetSemantics {}
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@Canvas

            val radius = if (shallow) {
                w * 0.92f
            } else {
                // Keep a graceful upper arc spanning ~72% of phone width (wider frames cap by height).
                minOf(w * 0.62f, h * 1.42f).coerceAtLeast(w * 0.36f)
            }
            val cx = w / 2f
            val cy = if (shallow) {
                radius + h * 0.24f
            } else {
                radius + h * 0.14f
            }
            val center = Offset(cx, cy)

            // Faint static starfield outside the planet silhouette (deterministic, zero flicker).
            if (!shallow) {
                for (i in HORIZON_STARS.indices step 3) {
                    val sx = HORIZON_STARS[i] * w
                    val sy = HORIZON_STARS[i + 1] * h * 0.78f
                    val dx = sx - cx
                    val dy = sy - cy
                    if (dx * dx + dy * dy > (radius + 14f) * (radius + 14f)) {
                        drawCircle(
                            color = starColor.copy(alpha = HORIZON_STARS[i + 2]),
                            radius = if (i % 9 == 0) 1.5f else 1.0f,
                            center = Offset(sx, sy)
                        )
                    }
                }
            }

            // Soft outer atmospheric bloom above the upper-left terminator.
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        atmosphereCyan.copy(alpha = 0.24f),
                        atmosphereIndigo.copy(alpha = 0.11f),
                        Color.Transparent
                    ),
                    center = Offset(cx - radius * 0.12f, cy - radius * 0.08f),
                    radius = radius * 1.18f
                ),
                radius = radius * 1.18f,
                center = center
            )

            // Planet disk clip path.
            val diskPath = Path().apply {
                addOval(
                    androidx.compose.ui.geometry.Rect(
                        left = cx - radius,
                        top = cy - radius,
                        right = cx + radius,
                        bottom = cy + radius
                    )
                )
            }

            clipPath(diskPath) {
                // Dark ocean sphere shading lit gently from upper-left.
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(oceanLit, oceanMid, oceanDeep),
                        center = Offset(cx - radius * 0.32f, cy - radius * 0.68f),
                        radius = radius * 1.45f
                    ),
                    radius = radius,
                    center = center
                )

                // Subtle latitude/longitude graticule arcs for atlas feel.
                val graticuleColor = atmosphereCyan.copy(alpha = 0.06f)
                for (lat in listOf(-15f, 15f, 35f, 55f)) {
                    val gp = pathCache.graticuleLat(lat, cx, cy, radius, centerLonDeg, centerLatDeg)
                    drawPath(gp, color = graticuleColor, style = Stroke(width = 1f))
                }

                // Real orthographic coastlines from bundled Natural Earth binary rings.
                if (rings.isNotEmpty()) {
                    val landPath = pathCache.landPath(rings, cx, cy, radius, centerLonDeg, centerLatDeg)
                    drawPath(path = landPath, color = landFill)
                    drawPath(
                        path = landPath,
                        color = landStroke,
                        style = Stroke(width = if (shallow) 0.9f else 1.15f, cap = StrokeCap.Round)
                    )
                }

                // Subtle night terminator inner shadow on lower-right side.
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color.Transparent,
                            oceanDeep.copy(alpha = 0.55f),
                            oceanDeep.copy(alpha = 0.88f)
                        ),
                        center = Offset(cx - radius * 0.34f, cy - radius * 0.62f),
                        radius = radius * 1.38f
                    ),
                    radius = radius,
                    center = center
                )

                // Crisp inner atmospheric rim highlight along the horizon limb.
                drawCircle(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            atmosphereCyan.copy(alpha = 0.52f),
                            atmosphereIndigo.copy(alpha = 0.24f),
                            Color.Transparent
                        ),
                        start = Offset(cx - radius * 0.68f, cy - radius),
                        end = Offset(cx + radius * 0.72f, cy - radius * 0.22f)
                    ),
                    radius = radius - 1.2f,
                    center = center,
                    style = Stroke(width = if (shallow) 2.2f else 3.0f)
                )
            }

            // Crisp razor-thin outer horizon line on the upper arc.
            drawArc(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.Transparent,
                        atmosphereCyan.copy(alpha = 0.68f),
                        atmosphereCyan.copy(alpha = 0.36f),
                        atmosphereIndigo.copy(alpha = 0.22f),
                        Color.Transparent
                    ),
                    start = Offset(cx - radius * 0.85f, cy - radius * 0.38f),
                    end = Offset(cx + radius * 0.85f, cy - radius * 0.38f)
                ),
                startAngle = 198f,
                sweepAngle = 144f,
                useCenter = false,
                topLeft = Offset(cx - radius, cy - radius),
                size = androidx.compose.ui.geometry.Size(radius * 2f, radius * 2f),
                style = Stroke(width = if (shallow) 1.3f else 1.8f, cap = StrokeCap.Round)
            )

            // Seamless fade over the bottom 34% into the canvas background (zero rectangular edge).
            drawRect(
                brush = Brush.verticalGradient(
                    0.0f to Color.Transparent,
                    0.62f to Color.Transparent,
                    0.82f to backgroundColor.copy(alpha = 0.68f),
                    1.0f to backgroundColor
                ),
                topLeft = Offset.Zero,
                size = size
            )
        }
    }
}

private class HorizonPathCache {
    private var lastKey: String? = null
    private var cachedLand: Path = Path()
    private var cachedGratKey: String? = null
    private val cachedGrats = mutableMapOf<Float, Path>()

    fun landPath(
        rings: List<WorldMapRing>,
        cx: Float,
        cy: Float,
        radius: Float,
        centerLonDeg: Float,
        centerLatDeg: Float
    ): Path {
        val key = "${rings.size}:${cx.toInt()}:${cy.toInt()}:${radius.toInt()}:${centerLonDeg.toInt()}:${centerLatDeg.toInt()}"
        if (key == lastKey) return cachedLand
        lastKey = key
        val path = Path()
        val lon0 = centerLonDeg * DEG_TO_RAD
        val lat0 = centerLatDeg * DEG_TO_RAD
        val sinLat0 = sin(lat0)
        val cosLat0 = cos(lat0)

        for (ring in rings) {
            val coords = ring.coordinates
            if (coords.size < 6) continue
            // Quick bounding-box skip for rings completely behind the visible hemisphere.
            val midLon = ((ring.minLon + ring.maxLon) * 0.5f) * DEG_TO_RAD
            val midLat = ((ring.minLat + ring.maxLat) * 0.5f) * DEG_TO_RAD
            val midCosC = sinLat0 * sin(midLat) + cosLat0 * cos(midLat) * cos(midLon - lon0)
            if (midCosC < -0.35f && ring.spanDegrees < 65f) continue

            val step = if (coords.size > 160) 4 else 2
            var moved = false
            var i = 0
            while (i + 1 < coords.size) {
                val lon = coords[i] * DEG_TO_RAD
                val lat = coords[i + 1] * DEG_TO_RAD
                val dLon = lon - lon0
                val sinLat = sin(lat)
                val cosLat = cos(lat)
                val cosC = sinLat0 * sinLat + cosLat0 * cosLat * cos(dLon)
                if (cosC >= 0f) {
                    val x = cx + radius * cosLat * sin(dLon)
                    val y = cy - radius * (cosLat0 * sinLat - sinLat0 * cosLat * cos(dLon))
                    if (!moved) {
                        path.moveTo(x, y)
                        moved = true
                    } else {
                        path.lineTo(x, y)
                    }
                } else {
                    moved = false
                }
                i += step
            }
        }
        cachedLand = path
        return path
    }

    fun graticuleLat(
        latDeg: Float,
        cx: Float,
        cy: Float,
        radius: Float,
        centerLonDeg: Float,
        centerLatDeg: Float
    ): Path {
        val key = "${cx.toInt()}:${cy.toInt()}:${radius.toInt()}:${centerLonDeg.toInt()}:${centerLatDeg.toInt()}"
        if (key != cachedGratKey) {
            cachedGratKey = key
            cachedGrats.clear()
        }
        return cachedGrats.getOrPut(latDeg) {
            val path = Path()
            val lon0 = centerLonDeg * DEG_TO_RAD
            val lat0 = centerLatDeg * DEG_TO_RAD
            val sinLat0 = sin(lat0)
            val cosLat0 = cos(lat0)
            val lat = latDeg * DEG_TO_RAD
            val sinLat = sin(lat)
            val cosLat = cos(lat)
            var started = false
            var lonDeg = -180
            while (lonDeg <= 180) {
                val dLon = lonDeg * DEG_TO_RAD - lon0
                val cosC = sinLat0 * sinLat + cosLat0 * cosLat * cos(dLon)
                if (cosC >= 0f) {
                    val x = cx + radius * cosLat * sin(dLon)
                    val y = cy - radius * (cosLat0 * sinLat - sinLat0 * cosLat * cos(dLon))
                    if (!started) {
                        path.moveTo(x, y)
                        started = true
                    } else {
                        path.lineTo(x, y)
                    }
                } else {
                    started = false
                }
                lonDeg += 4
            }
            path
        }
    }
}

// Deterministic (xNorm, yNorm, alpha) triplets for subtle night-sky stars above the horizon.
private val HORIZON_STARS = floatArrayOf(
    0.08f, 0.14f, 0.34f,
    0.16f, 0.30f, 0.22f,
    0.22f, 0.10f, 0.28f,
    0.31f, 0.22f, 0.18f,
    0.42f, 0.08f, 0.26f,
    0.58f, 0.11f, 0.24f,
    0.67f, 0.20f, 0.18f,
    0.76f, 0.12f, 0.32f,
    0.84f, 0.28f, 0.22f,
    0.91f, 0.16f, 0.30f,
    0.05f, 0.42f, 0.18f,
    0.94f, 0.40f, 0.20f,
    0.14f, 0.50f, 0.14f,
    0.87f, 0.48f, 0.14f
)
