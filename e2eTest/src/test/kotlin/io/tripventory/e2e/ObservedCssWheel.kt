package io.tripventory.e2e

import kotlin.math.abs

/** Geometry in browser CSS pixels, never backing-canvas pixels. */
internal data class WheelCssRect(val x: Double, val y: Double, val width: Double, val height: Double) {
    fun sameShape(other: WheelCssRect): Boolean =
        abs(x - other.x) < 1.0 && abs(width - other.width) < 1.0 && abs(height - other.height) < 1.0
    fun same(other: WheelCssRect): Boolean = sameShape(other) && abs(y - other.y) < 1.0
}

internal data class WheelCssFrame(
    val pane: WheelCssRect,
    val viewportWidth: Double,
    val viewportHeight: Double,
    val dpr: Double,
    val members: List<WheelCssRect?>,
)

/**
 * The Playwright wheel is physical input. Browser/Compose versions have delivered
 * different CSS distances for the same delta. Start at CSS 1:1, and learn only
 * from a settled, coherent displacement in the same actual pane and viewport.
 * One command per caller's bounded step; never accumulate guessed wheel events.
 */
internal class ObservedCssWheel {
    private var gain = 1.0

    fun command(desiredCss: Double, limitCss: Double): Double {
        require(desiredCss.isFinite() && limitCss.isFinite() && limitCss > 0.0)
        // The former DPR-based path could send up to 3× this bound. A measured
        // small gain may use that same budget; the desired CSS motion never grows.
        return (desiredCss.coerceIn(-limitCss, limitCss) / gain).coerceIn(-3 * limitCss, 3 * limitCss)
    }

    /** Returns the observed gain only on a coherent significant signed movement. */
    fun observe(before: WheelCssFrame, after: WheelCssFrame, command: Double): Double? {
        if (!samePane(before, after)) {
            gain = 1.0
            return null
        }
        if (!command.isFinite() || abs(command) < 1.0 || before.members.size != after.members.size) return null
        val movements = before.members.zip(after.members).mapNotNull { (a, b) ->
            if (a == null || b == null || !a.sameShape(b)) null
            else (a.y - before.pane.y) - (b.y - after.pane.y)
        }.sorted()
        if (movements.isEmpty() || movements.any { !it.isFinite() }) return null
        val middle = movements.size / 2
        val displacement = if (movements.size % 2 == 0) (movements[middle - 1] + movements[middle]) / 2
            else movements[middle]
        if (abs(displacement) < 1.0 || displacement * command <= 0.0 ||
            movements.any { abs(it - displacement) > maxOf(2.0, abs(displacement) * 0.15) }) return null
        val actual = displacement / command
        gain = actual.coerceIn(1.0 / 3.0, 3.0)
        return actual
    }

    private fun samePane(a: WheelCssFrame, b: WheelCssFrame): Boolean =
        a.pane.same(b.pane) && abs(a.viewportWidth - b.viewportWidth) < 1.0 &&
            abs(a.viewportHeight - b.viewportHeight) < 1.0 && abs(a.dpr - b.dpr) < 0.001
}
