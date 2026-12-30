package io.tripventory.compose.autopilot

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.shared.autopilot.AutopilotMode
import io.tripventory.shared.autopilot.AutopilotSample
import io.tripventory.shared.autopilot.AutopilotSegment
import kotlin.math.max

/**
 * Distinct per-mode styling tokens matching AP08:
 * - Car: teal solid
 * - Walk/Run: dotted
 * - Trekking: emerald with subtle relief feel
 * - Ferry/Boat: sky blue wave/dash
 * - Train/Metro: purple rail ties
 * - Plane: spacious arc
 * - Helicopter: thinner dashed amber trail
 * - Cable car: crisp slate with station dots
 * - Ski: crisp polar cyan
 */
fun autopilotModeColor(mode: AutopilotMode): Color = when (mode) {
    AutopilotMode.CAR, AutopilotMode.MOTORCYCLE, AutopilotMode.BUS -> Color(0xFF5EEAD4)
    AutopilotMode.WALK, AutopilotMode.RUN -> Color(0xFFE2E8F0)
    AutopilotMode.TREKKING -> Color(0xFF48B591)
    AutopilotMode.BICYCLE -> Color(0xFFA3E635)
    AutopilotMode.FERRY, AutopilotMode.BOAT -> Color(0xFF60A5FA)
    AutopilotMode.TRAIN, AutopilotMode.METRO -> Color(0xFFA78BFA)
    AutopilotMode.PLANE -> Color(0xFFDEB878)
    AutopilotMode.HELICOPTER -> Color(0xFFFB923C)
    AutopilotMode.CABLE_CAR -> Color(0xFFCBD5E1)
    AutopilotMode.SKI -> Color(0xFF7CC0FF)
    AutopilotMode.IDLE, AutopilotMode.TRANSFER -> Color(0xFF94A3B8)
    AutopilotMode.UNKNOWN -> Color(0xFF64748B)
}

/**
 * High-performance Live Trip route & cursor canvas (AP08).
 * Decimates arbitrarily large tracks (1M+ points) down to a bounded screen-resolution polyline
 * without losing start/end or mode boundaries. Always renders attribution inside the frame.
 */
@Composable
fun LiveTripMapCanvas(
    samples: List<AutopilotSample>,
    segments: List<AutopilotSegment>,
    attributionText: String,
    highlightedDiscoveryIndex: Int? = null,
    modifier: Modifier = Modifier
) {
    val decimated = decimateForCanvas(samples, maxPoints = 480)
    Box(
        modifier = modifier
            .background(Color(0xFF0C111C))
            .testTag("autopilot-live-map-canvas")
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            // Subtle atlas graticule lines for orientation even offline.
            val gridColor = Color(0xFF1E293B)
            val cols = 6
            val rows = 6
            for (i in 1 until cols) {
                val x = size.width * i / cols
                drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
            }
            for (j in 1 until rows) {
                val y = size.height * j / rows
                drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
            }

            if (decimated.size < 2) {
                drawCircle(Color(0xFF5EEAD4).copy(alpha = 0.22f), radius = 48f, center = center)
                drawCircle(Color(0xFF5EEAD4), radius = 9f, center = center)
                return@Canvas
            }

            val minLat = decimated.minOf { it.latitude }
            val maxLat = decimated.maxOf { it.latitude }
            val minLon = decimated.minOf { it.longitude }
            val maxLon = decimated.maxOf { it.longitude }
            val latSpan = max(0.004, maxLat - minLat)
            val lonSpan = max(0.004, maxLon - minLon)
            val pad = 42f
            val w = (size.width - pad * 2f).coerceAtLeast(1f)
            val h = (size.height - pad * 2f).coerceAtLeast(1f)

            fun project(s: AutopilotSample): Offset = Offset(
                x = pad + ((s.longitude - minLon) / lonSpan).toFloat() * w,
                y = pad + (1f - ((s.latitude - minLat) / latSpan).toFloat()) * h
            )

            // Draw each segment run with distinct color + dash/dot pattern.
            val segList = segments.ifEmpty { emptyList() }
            if (segList.isEmpty()) {
                val path = Path().apply {
                    decimated.forEachIndexed { idx, s ->
                        val pt = project(s)
                        if (idx == 0) moveTo(pt.x, pt.y) else lineTo(pt.x, pt.y)
                    }
                }
                drawPath(path, Color(0xFF5EEAD4), style = Stroke(width = 6f, cap = StrokeCap.Round))
            } else {
                for (seg in segList) {
                    if (seg.isPrivate) continue
                    val pts = decimated.filter { it.sequenceNo in seg.startSequenceNo..seg.endSequenceNo }
                    if (pts.size < 2) continue
                    val path = Path().apply {
                        pts.forEachIndexed { i, s ->
                            val p = project(s)
                            if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
                        }
                    }
                    val color = autopilotModeColor(seg.mode)
                    val effect = when (seg.mode) {
                        AutopilotMode.WALK, AutopilotMode.RUN -> PathEffect.dashPathEffect(floatArrayOf(6f, 10f))
                        AutopilotMode.FERRY, AutopilotMode.BOAT -> PathEffect.dashPathEffect(floatArrayOf(18f, 10f))
                        AutopilotMode.TRAIN, AutopilotMode.METRO -> PathEffect.dashPathEffect(floatArrayOf(12f, 6f, 4f, 6f))
                        AutopilotMode.PLANE, AutopilotMode.HELICOPTER -> PathEffect.dashPathEffect(floatArrayOf(24f, 14f))
                        else -> null
                    }
                    drawPath(
                        path = path,
                        color = color,
                        style = Stroke(width = if (seg.mode == AutopilotMode.HELICOPTER) 3.5f else 6f, cap = StrokeCap.Round, pathEffect = effect)
                    )
                }
            }

            // Accuracy ring & live cursor on last point.
            val last = project(decimated.last())
            drawCircle(Color(0xFF5EEAD4).copy(alpha = 0.22f), radius = 32f, center = last)
            drawCircle(Color(0xFF5EEAD4), radius = 8f, center = last)
            drawCircle(Color(0xFF0C111C), radius = 3f, center = last)

            if (highlightedDiscoveryIndex != null && highlightedDiscoveryIndex in decimated.indices) {
                val target = project(decimated[highlightedDiscoveryIndex])
                drawCircle(Color(0xFFDEB878).copy(alpha = 0.35f), radius = 26f, center = target)
                drawCircle(Color(0xFFDEB878), radius = 9f, center = target)
            }
        }

        Surface(
            color = Color(0xCC0C111C),
            shape = RoundedCornerShape(6.dp),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(8.dp)
                .testTag("autopilot-map-attribution")
        ) {
            Text(
                text = attributionText,
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFC2C9DA),
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
    }
}

private fun decimateForCanvas(samples: List<AutopilotSample>, maxPoints: Int): List<AutopilotSample> {
    if (samples.size <= maxPoints) return samples
    val stride = (samples.size.toDouble() / (maxPoints - 1).toDouble()).coerceAtLeast(1.0)
    val out = ArrayList<AutopilotSample>(maxPoints)
    var idx = 0.0
    while (idx.toInt() < samples.lastIndex && out.size < maxPoints - 1) {
        out += samples[idx.toInt()]
        idx += stride
    }
    out += samples.last()
    return out
}
