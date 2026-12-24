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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.map.WorldMapRing
import kotlinx.coroutines.CancellationException
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

private const val DEG_TO_RAD = (PI / 180.0).toFloat()

/**
 * Static orbital Earth horizon rendered strictly from Tripventory's bundled offline Natural Earth
 * coastlines (`WorldMapData`).
 *
 * Key visual techniques:
 * - Centered near the Equator/Sahara (`centerLonDeg = 14f, centerLatDeg = -6f`) so the visible
 *   upper orbital arc showcases **Europe, Italy, the Mediterranean, Iberia, UK, Scandinavia,
 *   North Africa, and Arabia** in crisp orthographic projection with exact limb-crossing math.
 * - **Stroke-under-fill coastline pass**: strokes the outer glow beneath the filled landmass path
 *   so internal country-to-country political borders disappear cleanly, leaving only true ocean
 *   coastlines like orbital photography.
 * - Clipped strictly to its layout bounds (`clipToBounds()`), with a feathered outer Rayleigh halo
 *   and seamless multi-stop dissolve into [backgroundColor] (zero rectangular seams or hard cuts).
 * - All paths and gradients are cached per geometry, size, density, and background color.
 */
@Composable
internal fun EarthHorizonArt(
    height: Dp,
    modifier: Modifier = Modifier,
    shallow: Boolean = false,
    fadeEdges: Boolean = false,
    centerLonDeg: Float = 14f,
    centerLatDeg: Float = -6f,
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

    val density = LocalDensity.current.density
    val renderCache = remember { HorizonRenderCache() }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clipToBounds()
            .clearAndSetSemantics {}
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@Canvas

            val scene = renderCache.getOrBuild(
                rings = rings,
                w = w,
                h = h,
                density = density,
                shallow = shallow,
                centerLonDeg = centerLonDeg,
                centerLatDeg = centerLatDeg,
                backgroundColor = backgroundColor
            )
            val cx = scene.cx
            val cy = scene.cy
            val r = scene.radius
            val center = Offset(cx, cy)

            // 1. Subtle deterministic starfield strictly outside the planet silhouette.
            if (!shallow) {
                val starColor = Color(0xFFDCE8FF)
                val bloomClearSq = (r + 18f * density) * (r + 18f * density)
                val maxStarY = h * 0.72f
                for (i in HORIZON_STARS.indices step 4) {
                    val sx = HORIZON_STARS[i] * w
                    val sy = HORIZON_STARS[i + 1] * maxStarY
                    val dx = sx - cx
                    val dy = sy - cy
                    if (dx * dx + dy * dy > bloomClearSq) {
                        val starR = HORIZON_STARS[i + 3] * density
                        val alpha = HORIZON_STARS[i + 2] * (1f - (sy / maxStarY) * 0.58f)
                        drawCircle(color = starColor.copy(alpha = alpha), radius = starR, center = Offset(sx, sy))
                    }
                }
            }

            // 2. Smoothly feathered Rayleigh outer atmospheric scatter (zero hard circular boundary).
            drawCircle(brush = scene.outerAtmosBrush, radius = r * 1.48f, center = center)

            // 3. Planet interior clipped to the exact sphere disk.
            clipPath(scene.diskPath) {
                // Deep orbital ocean shading lit gently from upper-left.
                drawCircle(brush = scene.oceanBrush, radius = r, center = center)

                // Restrained specular sheen across the upper-left Atlantic/Mediterranean basin.
                drawCircle(brush = scene.oceanSpecularBrush, radius = r * 0.65f, center = scene.specularCenter)

                // Whisper-quiet latitude/longitude atlas graticule.
                drawPath(scene.graticulePath, color = scene.graticuleColor, style = Stroke(width = 0.65f * density))

                // True ocean coastlines only: stroke coastline halo FIRST, then fill solid landmasses
                // over top so internal shared country borders disappear completely.
                if (rings.isNotEmpty()) {
                    drawPath(
                        path = scene.landPath,
                        brush = scene.coastHighlightBrush,
                        style = Stroke(
                            width = (if (shallow) 1.5f else 2.2f) * density,
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round
                        )
                    )
                    drawPath(path = scene.landPath, brush = scene.landBrush)
                    // Close sub-pixel anti-aliasing seams between adjacent quantized country polygons.
                    drawPath(
                        path = scene.landPath,
                        brush = scene.landBrush,
                        style = Stroke(width = 0.85f * density, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }

                // Smooth night terminator shadow curving around the lower-right hemisphere.
                drawCircle(brush = scene.terminatorBrush, radius = r, center = center)

                // Inner Fresnel atmospheric band hugging the horizon limb.
                drawCircle(
                    brush = scene.innerRimBrush,
                    radius = r - 1.5f * density,
                    center = center,
                    style = Stroke(width = (if (shallow) 5f else 9f) * density)
                )
                drawCircle(
                    brush = scene.innerCrispBrush,
                    radius = r - 0.6f * density,
                    center = center,
                    style = Stroke(width = (if (shallow) 1.5f else 2.1f) * density)
                )
            }

            // 4. Razor-thin luminous outer horizon arc tapering gently into darkness at both flanks.
            drawArc(
                brush = scene.outerArcBrush,
                startAngle = 196f,
                sweepAngle = 148f,
                useCenter = false,
                topLeft = Offset(cx - r, cy - r),
                size = Size(r * 2f, r * 2f),
                style = Stroke(width = (if (shallow) 1.15f else 1.6f) * density, cap = StrokeCap.Round)
            )

            // 5. Seamless eased dissolve into the app canvas (zero abrupt top, bottom, or side edge).
            drawRect(brush = scene.bottomFadeBrush, topLeft = Offset.Zero, size = size)
            if (fadeEdges || shallow || w > h * 1.8f) {
                drawRect(brush = scene.topEdgeFade, topLeft = Offset.Zero, size = size)
            }
            if (fadeEdges || w > h * 2.2f) {
                drawRect(brush = scene.leftEdgeFade, topLeft = Offset.Zero, size = size)
                drawRect(brush = scene.rightEdgeFade, topLeft = Offset.Zero, size = size)
            }
        }
    }
}

private class HorizonScene(
    val key: HorizonCacheKey,
    val cx: Float,
    val cy: Float,
    val radius: Float,
    val diskPath: Path,
    val landPath: Path,
    val graticulePath: Path,
    val graticuleColor: Color,
    val outerAtmosBrush: Brush,
    val oceanBrush: Brush,
    val oceanSpecularBrush: Brush,
    val specularCenter: Offset,
    val landBrush: Brush,
    val coastHighlightBrush: Brush,
    val terminatorBrush: Brush,
    val innerRimBrush: Brush,
    val innerCrispBrush: Brush,
    val outerArcBrush: Brush,
    val bottomFadeBrush: Brush,
    val topEdgeFade: Brush,
    val leftEdgeFade: Brush,
    val rightEdgeFade: Brush,
)

private data class HorizonCacheKey(
    val ringCount: Int,
    val widthPx: Int,
    val heightPx: Int,
    val densityBits: Int,
    val shallow: Boolean,
    val centerLon: Int,
    val centerLat: Int,
    val bgArgb: Int
)

private class HorizonRenderCache {
    private var cached: HorizonScene? = null

    fun getOrBuild(
        rings: List<WorldMapRing>,
        w: Float,
        h: Float,
        density: Float,
        shallow: Boolean,
        centerLonDeg: Float,
        centerLatDeg: Float,
        backgroundColor: Color
    ): HorizonScene {
        val key = HorizonCacheKey(
            ringCount = rings.size,
            widthPx = w.toInt(),
            heightPx = h.toInt(),
            densityBits = (density * 100f).toInt(),
            shallow = shallow,
            centerLon = (centerLonDeg * 10f).toInt(),
            centerLat = (centerLatDeg * 10f).toInt(),
            bgArgb = backgroundColor.hashCode()
        )
        cached?.let { if (it.key == key) return it }

        val radius = if (shallow) {
            maxOf(w * 1.05f, h * 4.8f)
        } else {
            minOf(w * 0.72f, h * 1.72f).coerceAtLeast(minOf(w, h) * 0.92f)
        }
        val cx = w * 0.5f
        val cy = if (shallow) {
            radius + h * 0.28f
        } else {
            radius + h * 0.17f
        }
        val center = Offset(cx, cy)

        val diskPath = Path().apply {
            addOval(Rect(left = cx - radius, top = cy - radius, right = cx + radius, bottom = cy + radius))
        }

        // Cool orbital palette tightly harmonized with Tripventory's dark canvas & primary lavender.
        val atmosCyan = Color(0xFF6DD4F8)
        val atmosSky = Color(0xFF3E78E0)
        val atmosIndigo = Color(0xFF7D93F2)
        val oceanAbyss = Color(0xFF040914)
        val oceanDeep = Color(0xFF081427)
        val oceanMid = Color(0xFF0F264A)
        val oceanLit = Color(0xFF1D487C)

        val sunCenter = Offset(cx - radius * 0.34f, cy - radius * 0.78f)

        // Normalized radial stops relative to radius * 1.48f:
        // Planet limb sits at 1.0 / 1.48 = 0.6757. Glow fades smoothly to exact 0 alpha by 0.95.
        val outerAtmosBrush = Brush.radialGradient(
            0.64f to Color.Transparent,
            0.675f to atmosCyan.copy(alpha = if (shallow) 0.18f else 0.30f),
            0.72f to atmosSky.copy(alpha = if (shallow) 0.10f else 0.17f),
            0.79f to atmosIndigo.copy(alpha = if (shallow) 0.04f else 0.07f),
            0.88f to atmosIndigo.copy(alpha = 0.015f),
            0.96f to Color.Transparent,
            1.00f to Color.Transparent,
            center = center,
            radius = radius * 1.48f
        )

        val oceanBrush = Brush.radialGradient(
            0.0f to oceanLit,
            0.34f to oceanMid,
            0.68f to oceanDeep,
            1.0f to oceanAbyss,
            center = sunCenter,
            radius = radius * 1.46f
        )

        val specularCenter = Offset(cx - radius * 0.16f, cy - radius * 0.84f)
        val oceanSpecularBrush = Brush.radialGradient(
            0.0f to atmosCyan.copy(alpha = 0.15f),
            0.55f to atmosSky.copy(alpha = 0.04f),
            1.0f to Color.Transparent,
            center = specularCenter,
            radius = radius * 0.65f
        )

        // Sculpted landmass gradient (sunlit slate-blue on upper-left → deep night slate on right).
        val landBrush = Brush.linearGradient(
            0.0f to Color(0xFF39567E),
            0.38f to Color(0xFF284062),
            0.72f to Color(0xFF16253E),
            1.0f to Color(0xFF0A1120),
            start = Offset(cx - radius * 0.68f, cy - radius * 0.98f),
            end = Offset(cx + radius * 0.62f, cy - radius * 0.14f)
        )

        // Crisp glacial-cyan ocean coastline highlight drawn *under* solid landmasses so shared
        // internal political borders are completely occluded!
        val coastHighlightBrush = Brush.linearGradient(
            0.0f to Color(0xFF9BE0FA).copy(alpha = 0.72f),
            0.44f to Color(0xFF6BAEE0).copy(alpha = 0.44f),
            0.78f to Color(0xFF3A5C8A).copy(alpha = 0.20f),
            1.0f to Color.Transparent,
            start = Offset(cx - radius * 0.66f, cy - radius * 0.98f),
            end = Offset(cx + radius * 0.58f, cy - radius * 0.20f)
        )

        val terminatorBrush = Brush.radialGradient(
            0.0f to Color.Transparent,
            0.48f to Color.Transparent,
            0.74f to oceanAbyss.copy(alpha = 0.46f),
            1.0f to oceanAbyss.copy(alpha = 0.88f),
            center = sunCenter,
            radius = radius * 1.46f
        )

        val innerRimBrush = Brush.linearGradient(
            0.0f to atmosCyan.copy(alpha = if (shallow) 0.20f else 0.34f),
            0.36f to atmosSky.copy(alpha = if (shallow) 0.12f else 0.22f),
            0.72f to atmosIndigo.copy(alpha = 0.06f),
            1.0f to Color.Transparent,
            start = Offset(cx - radius * 0.72f, cy - radius * 0.92f),
            end = Offset(cx + radius * 0.74f, cy - radius * 0.22f)
        )

        val innerCrispBrush = Brush.linearGradient(
            0.0f to Color(0xFFC8F2FF).copy(alpha = if (shallow) 0.36f else 0.56f),
            0.36f to atmosCyan.copy(alpha = if (shallow) 0.28f else 0.46f),
            0.70f to atmosIndigo.copy(alpha = 0.14f),
            1.0f to Color.Transparent,
            start = Offset(cx - radius * 0.68f, cy - radius * 0.96f),
            end = Offset(cx + radius * 0.68f, cy - radius * 0.26f)
        )

        val outerArcBrush = Brush.linearGradient(
            0.0f to Color.Transparent,
            0.22f to atmosCyan.copy(alpha = if (shallow) 0.38f else 0.60f),
            0.45f to Color(0xFFCFF4FF).copy(alpha = if (shallow) 0.42f else 0.76f),
            0.74f to atmosIndigo.copy(alpha = if (shallow) 0.18f else 0.28f),
            1.0f to Color.Transparent,
            start = Offset(cx - radius * 0.90f, cy - radius * 0.36f),
            end = Offset(cx + radius * 0.90f, cy - radius * 0.36f)
        )

        // Smooth eased dissolve over the bottom 44% into the exact app background color.
        val bottomFadeBrush = Brush.verticalGradient(
            0.00f to Color.Transparent,
            0.50f to Color.Transparent,
            0.66f to backgroundColor.copy(alpha = 0.22f),
            0.80f to backgroundColor.copy(alpha = 0.64f),
            0.92f to backgroundColor.copy(alpha = 0.92f),
            1.00f to backgroundColor,
            startY = 0f,
            endY = h
        )
        val topEdgeFade = Brush.verticalGradient(
            0.00f to backgroundColor,
            0.45f to backgroundColor.copy(alpha = 0.25f),
            1.00f to Color.Transparent,
            startY = 0f,
            endY = h * if (shallow) 0.24f else 0.16f
        )
        val leftEdgeFade = Brush.horizontalGradient(
            0.0f to backgroundColor,
            0.22f to backgroundColor.copy(alpha = 0.55f),
            1.0f to Color.Transparent,
            startX = 0f,
            endX = w * 0.24f
        )
        val rightEdgeFade = Brush.horizontalGradient(
            0.0f to Color.Transparent,
            0.78f to backgroundColor.copy(alpha = 0.55f),
            1.0f to backgroundColor,
            startX = w * 0.76f,
            endX = w
        )

        val landPath = if (rings.isNotEmpty()) {
            buildOrthographicLandPath(rings, cx, cy, radius, centerLonDeg, centerLatDeg)
        } else {
            Path()
        }
        val graticulePath = buildOrthographicGraticule(cx, cy, radius, centerLonDeg, centerLatDeg)

        return HorizonScene(
            key = key,
            cx = cx,
            cy = cy,
            radius = radius,
            diskPath = diskPath,
            landPath = landPath,
            graticulePath = graticulePath,
            graticuleColor = atmosCyan.copy(alpha = 0.04f),
            outerAtmosBrush = outerAtmosBrush,
            oceanBrush = oceanBrush,
            oceanSpecularBrush = oceanSpecularBrush,
            specularCenter = specularCenter,
            landBrush = landBrush,
            coastHighlightBrush = coastHighlightBrush,
            terminatorBrush = terminatorBrush,
            innerRimBrush = innerRimBrush,
            innerCrispBrush = innerCrispBrush,
            outerArcBrush = outerArcBrush,
            bottomFadeBrush = bottomFadeBrush,
            topEdgeFade = topEdgeFade,
            leftEdgeFade = leftEdgeFade,
            rightEdgeFade = rightEdgeFade,
        ).also { cached = it }
    }
}

private val LANDLOCKED_OR_ENCLAVE_NOISE = setOf(
    "VAT", "SMR", "AND", "LIE", "MCO", "GIB", "KOSOVO", "TRANSNISTRIA",
    "SOUTH_OSSETIA", "ABKHAZIA", "LSO", "SWZ", "GMB", "BRN", "PSE", "MAC", "HKG"
)

private fun buildOrthographicLandPath(
    rings: List<WorldMapRing>,
    cx: Float,
    cy: Float,
    radius: Float,
    centerLonDeg: Float,
    centerLatDeg: Float
): Path {
    val path = Path().apply { fillType = PathFillType.NonZero }
    val lon0 = centerLonDeg * DEG_TO_RAD
    val lat0 = centerLatDeg * DEG_TO_RAD
    val sinLat0 = sin(lat0)
    val cosLat0 = cos(lat0)

    for (ring in rings) {
        if (ring.countryKey in LANDLOCKED_OR_ENCLAVE_NOISE) continue
        // Skip tiny sub-country rings inside continental masses to keep orbital coastline silhouettes calm.
        if (ring.spanDegrees < 0.35f && ring.coordinates.size < 24) continue
        val coords = ring.coordinates
        if (coords.size < 6) continue

        val midLon = ((ring.minLon + ring.maxLon) * 0.5f) * DEG_TO_RAD
        val midLat = ((ring.minLat + ring.maxLat) * 0.5f) * DEG_TO_RAD
        val midCosC = sinLat0 * sin(midLat) + cosLat0 * cos(midLat) * cos(midLon - lon0)
        if (midCosC < -0.32f && ring.spanDegrees < 65f) continue

        val step = if (coords.size > 480) 4 else 2
        val count = coords.size / 2
        var moved = false
        var prevX = 0f
        var prevY = 0f
        var prevCosC = -1f
        var firstAdded = false

        var idx = 0
        while (idx < count) {
            val base = idx * 2
            val lon = coords[base] * DEG_TO_RAD
            val lat = coords[base + 1] * DEG_TO_RAD
            val dLon = lon - lon0
            val sinLat = sin(lat)
            val cosLat = cos(lat)
            val cosC = sinLat0 * sinLat + cosLat0 * cosLat * cos(dLon)
            val px = cx + radius * cosLat * sin(dLon)
            val py = cy - radius * (cosLat0 * sinLat - sinLat0 * cosLat * cos(dLon))

            if (cosC >= 0f) {
                if (!moved) {
                    if (firstAdded && prevCosC < 0f) {
                        val edge = limbPoint(prevX, prevY, prevCosC, px, py, cosC, cx, cy, radius)
                        path.moveTo(edge.x, edge.y)
                        path.lineTo(px, py)
                    } else {
                        path.moveTo(px, py)
                    }
                    moved = true
                } else {
                    path.lineTo(px, py)
                }
            } else if (moved && firstAdded) {
                val edge = limbPoint(prevX, prevY, prevCosC, px, py, cosC, cx, cy, radius)
                path.lineTo(edge.x, edge.y)
                moved = false
            }

            prevX = px
            prevY = py
            prevCosC = cosC
            firstAdded = true
            idx += step / 2
        }
        if (moved) path.close()
    }
    return path
}

private fun limbPoint(
    x0: Float, y0: Float, c0: Float,
    x1: Float, y1: Float, c1: Float,
    cx: Float, cy: Float, radius: Float
): Offset {
    val denom = c0 - c1
    val t = if (denom != 0f) (c0 / denom).coerceIn(0f, 1f) else 0.5f
    val lx = x0 + (x1 - x0) * t
    val ly = y0 + (y1 - y0) * t
    val dx = lx - cx
    val dy = ly - cy
    val len = sqrt(dx * dx + dy * dy)
    return if (len > 0.001f) {
        Offset(cx + dx * (radius / len), cy + dy * (radius / len))
    } else {
        Offset(lx, ly)
    }
}

private fun buildOrthographicGraticule(
    cx: Float,
    cy: Float,
    radius: Float,
    centerLonDeg: Float,
    centerLatDeg: Float
): Path {
    val path = Path()
    val lon0 = centerLonDeg * DEG_TO_RAD
    val lat0 = centerLatDeg * DEG_TO_RAD
    val sinLat0 = sin(lat0)
    val cosLat0 = cos(lat0)

    for (latDeg in listOf(0f, 20f, 40f, 60f)) {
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
                if (!started) { path.moveTo(x, y); started = true } else { path.lineTo(x, y) }
            } else {
                started = false
            }
            lonDeg += 3
        }
    }

    for (meridianDeg in listOf(-40f, -10f, 20f, 50f)) {
        val dLon = meridianDeg * DEG_TO_RAD - lon0
        val cosDLon = cos(dLon)
        val sinDLon = sin(dLon)
        var started = false
        var latDeg = -60
        while (latDeg <= 80) {
            val lat = latDeg * DEG_TO_RAD
            val sinLat = sin(lat)
            val cosLat = cos(lat)
            val cosC = sinLat0 * sinLat + cosLat0 * cosLat * cosDLon
            if (cosC >= 0f) {
                val x = cx + radius * cosLat * sinDLon
                val y = cy - radius * (cosLat0 * sinLat - sinLat0 * cosLat * cosDLon)
                if (!started) { path.moveTo(x, y); started = true } else { path.lineTo(x, y) }
            } else {
                started = false
            }
            latDeg += 3
        }
    }
    return path
}

// Deterministic (xNorm, yNorm, alpha, radiusDp) starfield entries outside the orbital limb.
private val HORIZON_STARS = floatArrayOf(
    0.06f, 0.16f, 0.36f, 1.0f,
    0.11f, 0.38f, 0.24f, 0.8f,
    0.16f, 0.12f, 0.22f, 0.7f,
    0.21f, 0.26f, 0.44f, 1.25f,
    0.27f, 0.08f, 0.28f, 0.8f,
    0.34f, 0.19f, 0.20f, 0.7f,
    0.42f, 0.09f, 0.32f, 0.9f,
    0.53f, 0.06f, 0.20f, 0.7f,
    0.61f, 0.13f, 0.38f, 1.15f,
    0.69f, 0.22f, 0.18f, 0.7f,
    0.76f, 0.09f, 0.30f, 0.9f,
    0.82f, 0.29f, 0.46f, 1.2f,
    0.88f, 0.14f, 0.26f, 0.8f,
    0.93f, 0.36f, 0.34f, 1.0f,
    0.04f, 0.56f, 0.22f, 0.8f,
    0.96f, 0.54f, 0.22f, 0.8f,
    0.13f, 0.62f, 0.16f, 0.7f,
    0.85f, 0.60f, 0.18f, 0.7f
)
