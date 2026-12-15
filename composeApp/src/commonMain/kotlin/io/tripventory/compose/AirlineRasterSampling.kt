package io.tripventory.compose

import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

/** Fit to actual device pixels, preserving aspect ratio and never enlarging the source. */
internal fun airlineRasterFit(source: IntSize, available: IntSize): IntSize {
    require(source.width > 0 && source.height > 0 && available.width > 0 && available.height > 0)
    val scale = minOf(1.0, available.width.toDouble() / source.width, available.height.toDouble() / source.height)
    return IntSize((source.width * scale).roundToInt().coerceIn(1, available.width),
        (source.height * scale).roundToInt().coerceIn(1, available.height))
}

/** A direct, large-ratio cubic/linear sample can miss thin strokes entirely on 1x.
 * Prefilter with successive at-most-2x reductions in premultiplied-alpha canvas
 * storage. No new disk assets, pixel readback, platform APIs, or per-frame work.
 */
internal fun airlineRasterReductionSizes(source: IntSize, target: IntSize): List<IntSize> {
    require(target.width in 1..source.width && target.height in 1..source.height)
    val steps = mutableListOf<IntSize>()
    var current = source
    while (current.width > target.width || current.height > target.height) {
        current = IntSize(maxOf(target.width, (current.width + 1) / 2),
            maxOf(target.height, (current.height + 1) / 2))
        steps += current
    }
    return steps
}

internal data class AirlineRasterPass(val offset: IntOffset, val source: IntSize, val target: IntSize)

/** The first pass crops to approved ink; subsequent passes operate on that output. */
internal fun airlineRasterPasses(bitmap: IntSize, ink: AirlineInkBounds, target: IntSize): List<AirlineRasterPass> {
    require(ink.left >= 0 && ink.top >= 0 && ink.left + ink.width <= bitmap.width && ink.top + ink.height <= bitmap.height)
    val source = IntSize(ink.width, ink.height)
    val steps = airlineRasterReductionSizes(source, target)
    if (steps.isEmpty() && ink.left == 0 && ink.top == 0 && source == bitmap) return emptyList()
    var offset = IntOffset(ink.left, ink.top)
    var size = source
    return steps.ifEmpty { listOf(target) }.map { next ->
        AirlineRasterPass(offset, size, next).also {
            offset = IntOffset.Zero
            size = next
        }
    }
}

/** The returned image contains only the approved ink, at the exact physical display size. */
internal fun prefilterAirlineRaster(bitmap: ImageBitmap, ink: AirlineInkBounds, target: IntSize): ImageBitmap {
    val passes = airlineRasterPasses(IntSize(bitmap.width, bitmap.height), ink, target)
    if (passes.isEmpty()) return bitmap
    val paint = Paint().apply { filterQuality = FilterQuality.Low; blendMode = BlendMode.Src }
    var current = bitmap
    for (pass in passes) {
        val output = ImageBitmap(pass.target.width, pass.target.height)
        Canvas(output).drawImageRect(current, pass.offset, pass.source, IntOffset.Zero, pass.target, paint)
        current = output
    }
    return current
}
