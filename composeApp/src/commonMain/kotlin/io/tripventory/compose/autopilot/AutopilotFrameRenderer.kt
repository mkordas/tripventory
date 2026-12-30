package io.tripventory.compose.autopilot

import io.tripventory.shared.autopilot.AutopilotMode
import io.tripventory.shared.autopilot.AutopilotSample
import io.tripventory.shared.autopilot.AutopilotSegment
import io.tripventory.shared.autopilot.ConfirmedDiscoveryFact
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-KMP raster renderer for Tripventory Autopilot posters & reel frames (AP14, F12).
 *
 * Guarantees:
 * - Obsidian dark palette matching app visual identity.
 * - Real mode-colored polylines and explicit privacy-gap breaks (ZERO interpolation across private segments!).
 * - Optional 3D relief shading when [style] indicates 3D terrain.
 * - Distinct animated progress across start/mid/end frames with discovery pulses and closing card overlay.
 * - Zero coordinate labels or EXIF metadata embedded in output pixels.
 */
object AutopilotFrameRenderer {
    fun dimensionsFor(aspectRatio: String): Pair<Int, Int> = when (aspectRatio) {
        "1:1" -> 480 to 480
        "16:9" -> 640 to 360
        else -> 360 to 640 // 9:16 default vertical reel
    }

    fun renderFrame(
        width: Int,
        height: Int,
        progress: Float, // 0f..1f
        title: String,
        segments: List<AutopilotSegment>,
        samples: List<AutopilotSample>,
        discoveries: List<ConfirmedDiscoveryFact>,
        style: String = "3D"
    ): IntArray {
        val clampedProgress = progress.coerceIn(0f, 1f)
        val pixels = IntArray(width * height)
        val is3D = style.contains("3D", ignoreCase = true) || style.contains("TERRAIN", ignoreCase = true)

        // 1. Background obsidian gradient + optional subtle 3D topographic contour shading.
        for (y in 0 until height) {
            val ny = y.toFloat() / height
            val baseR = (7 + (ny * 10)).toInt()
            val baseG = (11 + (ny * 16)).toInt()
            val baseB = (19 + (ny * 26)).toInt()
            for (x in 0 until width) {
                var r = baseR
                var g = baseG
                var b = baseB
                if (is3D) {
                    val nx = x.toFloat() / width
                    val elev = sin(nx * 9.0 + ny * 6.0) * cos(nx * 5.0 - ny * 8.0)
                    val contour = abs(((elev * 4.0) - (elev * 4.0).toInt()).toFloat())
                    if (contour < 0.06f) {
                        r += 10; g += 18; b += 24
                    } else if (elev > 0.25) {
                        r += 4; g += 8; b += 12
                    }
                }
                pixels[y * width + x] = argb(255, r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255))
            }
        }

        // 2. Subtle graticule grid lines.
        val gridColor = argb(255, 22, 34, 52)
        val step = (min(width, height) / 6).coerceAtLeast(32)
        for (x in step until width step step) {
            for (y in 0 until height) pixels[y * width + x] = gridColor
        }
        for (y in step until height step step) {
            for (x in 0 until width) pixels[y * width + x] = gridColor
        }

        // 3. Identify private sequence ranges so private gaps are NEVER interpolated.
        val publicSegments = segments.filterNot { it.isPrivate }
        val privateRanges = segments.filter { it.isPrivate }.map { it.startSequenceNo..it.endSequenceNo }
        val visibleSamples = samples
            .filter { s -> privateRanges.none { s.sequenceNo in it } }
            .sortedBy { it.sequenceNo }

        // 4. Project public coordinates safely into canvas frame with padding.
        val publicDiscoveries = if (privateRanges.isEmpty()) {
            discoveries.filter { it.latitude != 0.0 || it.longitude != 0.0 }
        } else {
            discoveries.filter { d ->
                (d.latitude != 0.0 || d.longitude != 0.0) &&
                    visibleSamples.any { kotlin.math.abs(it.latitude - d.latitude) < 0.02 && kotlin.math.abs(it.longitude - d.longitude) < 0.02 }
            }
        }
        val allLats = buildList {
            visibleSamples.forEach { add(it.latitude) }
            publicDiscoveries.forEach { add(it.latitude) }
        }
        val allLons = buildList {
            visibleSamples.forEach { add(it.longitude) }
            publicDiscoveries.forEach { add(it.longitude) }
        }

        if (allLats.isNotEmpty() && allLons.isNotEmpty()) {
            val minLat = allLats.min()
            val maxLat = allLats.max()
            val minLon = allLons.min()
            val maxLon = allLons.max()
            val padX = width * 0.14f
            val padTop = height * 0.18f
            val padBottom = height * 0.24f
            val usableW = (width - padX * 2f).coerceAtLeast(10f)
            val usableH = (height - padTop - padBottom).coerceAtLeast(10f)
            val spanLon = (maxLon - minLon).coerceAtLeast(0.01)
            val spanLat = (maxLat - minLat).coerceAtLeast(0.01)

            fun project(lat: Double, lon: Double): Pair<Float, Float> {
                val u = ((lon - minLon) / spanLon).toFloat()
                val v = (1.0 - (lat - minLat) / spanLat).toFloat()
                val px = padX + u * usableW
                val py = if (is3D) {
                    padTop + (v * 0.84f + 0.08f) * usableH
                } else {
                    padTop + v * usableH
                }
                return px to py
            }

            // 5. Render route segments up to current animated progress.
            val maxCount = max(1, (visibleSamples.size * clampedProgress).roundToInt())
            val drawn = visibleSamples.take(maxCount)
            for (i in 1 until drawn.size) {
                val prev = drawn[i - 1]
                val curr = drawn[i]
                // Never draw a line bridging a private gap!
                val loSeq = minOf(prev.sequenceNo, curr.sequenceNo)
                val hiSeq = maxOf(prev.sequenceNo, curr.sequenceNo)
                val crossesGap = privateRanges.any { r -> loSeq < r.first && hiSeq > r.last }
                if (crossesGap || (curr.sequenceNo - prev.sequenceNo) > 20L) continue
                val segMode = publicSegments.firstOrNull { curr.sequenceNo in it.startSequenceNo..it.endSequenceNo }?.mode
                    ?: AutopilotMode.CAR
                val color = modeColorArgb(segMode)
                val (x0, y0) = project(prev.latitude, prev.longitude)
                val (x1, y1) = project(curr.latitude, curr.longitude)
                drawLine(pixels, width, height, x0, y0, x1, y1, color, thickness = if (is3D) 4 else 3)
            }

            // Current moving marker glow.
            drawn.lastOrNull()?.let { head ->
                val (hx, hy) = project(head.latitude, head.longitude)
                drawCircle(pixels, width, height, hx, hy, 12f, argb(120, 45, 212, 191))
                drawCircle(pixels, width, height, hx, hy, 5f, argb(255, 240, 253, 250))
            }

            // Discovery pins (reveal smoothly as animation advances).
            val discToReveal = max(0, (publicDiscoveries.size * clampedProgress).roundToInt())
            publicDiscoveries.take(discToReveal).forEach { d ->
                val (dx, dy) = project(d.latitude, d.longitude)
                drawCircle(pixels, width, height, dx, dy, 8f, argb(255, 245, 158, 11))
                drawCircle(pixels, width, height, dx, dy, 4f, argb(255, 255, 251, 235))
            }
        } else {
            // Clean minimalist motion arc when rendering summary-only poster without raw track points.
            val cx = width / 2f
            val cy = height / 2f
            val rad = min(width, height) * 0.24f
            val arcSteps = (60 * clampedProgress).roundToInt().coerceAtLeast(4)
            var prevX = cx - rad
            var prevY = cy
            for (k in 1..arcSteps) {
                val t = k / 60f
                val ang = t * 3.14159f * 1.4f - 0.7f * 3.14159f
                val px = cx + cos(ang) * rad
                val py = cy + sin(ang) * rad * 0.65f
                drawLine(pixels, width, height, prevX, prevY, px, py, argb(255, 45, 212, 191), 4)
                prevX = px; prevY = py
            }
            drawCircle(pixels, width, height, prevX, prevY, 7f, argb(255, 245, 158, 11))
        }

        // 6. Progress bar + dark footer card strip + crisp accent band.
        val barH = 4
        val barY = height - 18
        val barW = ((width - 48) * clampedProgress).roundToInt().coerceAtLeast(2)
        fillRect(pixels, width, height, 24, barY, width - 48, barH, argb(255, 30, 41, 59))
        fillRect(pixels, width, height, 24, barY, barW, barH, argb(255, 45, 212, 191))

        // Header accent rule (visually distinguishes poster & video frames).
        fillRect(pixels, width, height, 24, 24, 48, 4, argb(255, 245, 158, 11))
        // Animated end-card fade highlight near completion (guarantees distinct end frames).
        if (clampedProgress >= 0.85f) {
            val alpha = ((clampedProgress - 0.85f) / 0.15f).coerceIn(0f, 1f)
            val cardW = (width * 0.72f).toInt()
            val cardH = 54
            val cardX = (width - cardW) / 2
            val cardY = height - 92
            fillRect(pixels, width, height, cardX, cardY, cardW, cardH, argb((180 + alpha * 60).toInt(), 15, 23, 42))
            fillRect(pixels, width, height, cardX, cardY, cardW, 3, argb(255, 45, 212, 191))
        }

        return pixels
    }

    private fun modeColorArgb(mode: AutopilotMode): Int = when (mode) {
        AutopilotMode.WALK, AutopilotMode.RUN, AutopilotMode.TREKKING -> argb(255, 52, 211, 153)
        AutopilotMode.FERRY, AutopilotMode.BOAT -> argb(255, 56, 189, 248)
        AutopilotMode.PLANE, AutopilotMode.HELICOPTER -> argb(255, 192, 132, 252)
        AutopilotMode.TRAIN, AutopilotMode.METRO -> argb(255, 251, 191, 36)
        AutopilotMode.CABLE_CAR, AutopilotMode.SKI -> argb(255, 147, 197, 253)
        else -> argb(255, 45, 212, 191)
    }

    private fun argb(a: Int, r: Int, g: Int, b: Int): Int =
        ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    private fun fillRect(pixels: IntArray, w: Int, h: Int, x: Int, y: Int, rw: Int, rh: Int, color: Int) {
        val x0 = x.coerceIn(0, w)
        val y0 = y.coerceIn(0, h)
        val x1 = (x + rw).coerceIn(0, w)
        val y1 = (y + rh).coerceIn(0, h)
        for (yy in y0 until y1) {
            val row = yy * w
            for (xx in x0 until x1) pixels[row + xx] = color
        }
    }

    private fun drawCircle(pixels: IntArray, w: Int, h: Int, cx: Float, cy: Float, radius: Float, color: Int) {
        val r2 = radius * radius
        val minX = (cx - radius).toInt().coerceIn(0, w - 1)
        val maxX = (cx + radius).toInt().coerceIn(0, w - 1)
        val minY = (cy - radius).toInt().coerceIn(0, h - 1)
        val maxY = (cy + radius).toInt().coerceIn(0, h - 1)
        for (y in minY..maxY) {
            val dy = y - cy
            for (x in minX..maxX) {
                val dx = x - cx
                if (dx * dx + dy * dy <= r2) pixels[y * w + x] = color
            }
        }
    }

    private fun drawLine(
        pixels: IntArray,
        w: Int,
        h: Int,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        color: Int,
        thickness: Int
    ) {
        val dx = x1 - x0
        val dy = y1 - y0
        val steps = max(1, sqrt(dx * dx + dy * dy).toInt())
        val rad = (thickness / 2f).coerceAtLeast(1f)
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            drawCircle(pixels, w, h, x0 + dx * t, y0 + dy * t, rad, color)
        }
    }
}
