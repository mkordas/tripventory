package io.tripventory.e2e

import java.awt.image.BufferedImage

/** A calendar cell paints a solid rounded tile behind its centered count, colored bar
 * and month label. A stale rectangle over the row below may contain many colors but
 * has no continuous tile surface or centered bar in its middle. */
internal fun hasPaintedCalendarMonthTile(image: BufferedImage): Boolean {
    val w = image.width
    val h = image.height
    if (w < 40 || h < 48) return false
    fun near(rgb: Int, expected: Int) = listOf(0, 8, 16).all { shift ->
        kotlin.math.abs(((rgb shr shift) and 255) - ((expected shr shift) and 255)) <= 5
    }
    // These are the actual dark-theme default, selected and peak calendar surfaces.
    val fills = listOf(0x1C2535, 0x333F5D, 0x262D3A)
    val shoulderXs = listOf(w / 6, w * 5 / 6)
    val upper = h / 8 until h / 3
    val lower = h * 2 / 3 until h * 7 / 8
    if (fills.none { color ->
        listOf(upper, lower).all { ys ->
            ys.sumOf { y -> shoulderXs.count { x -> near(image.getRGB(x, y), color) } } * 100 >=
                ys.count() * shoulderXs.size * 75
        }
    }) return false
    fun colored(rgb: Int): Boolean {
        val r = (rgb shr 16) and 255
        val g = (rgb shr 8) and 255
        val b = rgb and 255
        return (g >= 105 && g - r >= 25) || (b >= 145 && b - r >= 24)
    }
    // The test fixture has strictly positive March/April counts. Verify a
    // central painted bar, not just an incidental bright label or edge.
    val middleRows = (h / 3 until h * 2 / 3).count { y ->
        (w / 3 until w * 2 / 3).count { x -> colored(image.getRGB(x, y)) } >= maxOf(5, w / 12)
    }
    val labelInk = (h * 2 / 3 until h * 9 / 10).sumOf { y ->
        (w / 4 until w * 3 / 4).count { x ->
            val rgb = image.getRGB(x, y)
            minOf((rgb shr 16) and 255, (rgb shr 8) and 255, rgb and 255) >= 120
        }
    }
    return middleRows >= 3 && labelInk >= maxOf(5, w * h / 1300)
}
