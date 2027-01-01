package io.tripventory.compose.explore.map

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Lines or areas that lie near each other. They are drawn only when [box] is in view, and only with as many points as the screen can
 * show. A whole tile in full detail took most of a frame: it has up to 30,000 points in one layer, of which a phone sees a few.
 */
internal class AtlasPart(private val runs: List<IntArray>, private val closed: Boolean) {
    val box: Rect = boxOf(runs)
    /** One value, so that the painter in the background and the screen never see a path with the wrong detail. */
    private var drawn: Pair<Int, Path>? = null

    /** The path without points that are closer than [detail] to the one before. */
    fun path(detail: Int): Path {
        drawn?.let { (at, path) -> if (at == detail) return path }
        return Path().apply {
            fillType = PathFillType.EvenOdd
            for (run in runs) trace(thinned(run, detail), closed)
        }.also { drawn = detail to it }
    }
}

/** Step between points, in the units of the map, that is finer than a dp. It grows in jumps of a half, so it changes seldom. */
internal fun atlasDetail(unitsPerDp: Float): Int {
    val allowed = unitsPerDp * 0.8f
    var step = 1
    while (step < 4096) {
        val next = maxOf(step + 1, step * 3 / 2)
        if (next > allowed) break
        step = next
    }
    return step
}

/** Keeps the ends and every point that is at least [detail] away from the last kept one. What would collapse stays as it is. */
internal fun thinned(run: IntArray, detail: Int): IntArray {
    if (detail <= 1 || run.size <= 8) return run
    val kept = IntArray(run.size)
    var n = 0
    fun keep(i: Int) { kept[n++] = run[i]; kept[n++] = run[i + 1] }
    keep(0)
    for (i in 2 until run.size - 2 step 2) if (abs(run[i] - kept[n - 2]) >= detail || abs(run[i + 1] - kept[n - 1]) >= detail) keep(i)
    keep(run.size - 2)
    return if (n < 8) run else kept.copyOf(n)
}

/** Parts of open [lines]. Long ones are cut, with a common point, unless [whole]. */
internal fun linesInParts(lines: List<IntArray>, whole: Boolean = false): List<AtlasPart> =
    inCells(if (whole) lines else lines.flatMap(::cut)) { it }.map { AtlasPart(it, closed = false) }

/** Parts of closed [rings]. A ring inside another stays with it, because it may be a hole. */
internal fun areasInParts(rings: List<IntArray>): List<AtlasPart> {
    val boxes = rings.map { boxOf(listOf(it)) }
    val large = rings.indices.filter { rings[it].size > 32 }.sortedByDescending { boxes[it].width * boxes[it].height }
    val owner = rings.indices.associateWith { i ->
        large.firstOrNull { o -> val a = boxes[o]; val b = boxes[i]; a.left <= b.left && a.top <= b.top && a.right >= b.right && a.bottom >= b.bottom } ?: i
    }
    return inCells(rings.indices.toList().groupBy { owner.getValue(it) }.values.map { family -> family.map { rings[it] } }) { it.first() }
        .map { AtlasPart(it.flatten(), closed = true) }
}

private fun cut(line: IntArray): List<IntArray> {
    if (line.size <= 2 * CUT_AFTER) return listOf(line)
    return (0 until line.size - 2 step 2 * (CUT_AFTER - 1)).map { line.copyOfRange(it, minOf(line.size, it + 2 * CUT_AFTER)) }
}

private fun <T> inCells(items: List<T>, shape: (T) -> IntArray): List<List<T>> {
    val cells = sqrt(items.sumOf { shape(it).size } / 800.0).toInt().coerceIn(1, 7)
    if (cells == 1) return if (items.isEmpty()) emptyList() else listOf(items)
    fun cell(middle: Float) = (middle / ATLAS_TILE_EXTENT * cells).toInt().coerceIn(0, cells - 1)
    return items.groupBy { item -> boxOf(listOf(shape(item))).center.let { cell(it.y) * cells + cell(it.x) } }.values.toList()
}

private fun boxOf(runs: List<IntArray>): Rect {
    var left = Int.MAX_VALUE
    var top = Int.MAX_VALUE
    var right = Int.MIN_VALUE
    var bottom = Int.MIN_VALUE
    for (run in runs) for (i in run.indices step 2) {
        left = minOf(left, run[i]); right = maxOf(right, run[i])
        top = minOf(top, run[i + 1]); bottom = maxOf(bottom, run[i + 1])
    }
    return if (left > right) Rect.Zero else Rect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
}

private fun Path.trace(p: IntArray, close: Boolean) {
    for (i in p.indices step 2) {
        if (i == 0) moveTo(p[0].toFloat(), p[1].toFloat()) else lineTo(p[i].toFloat(), p[i + 1].toFloat())
    }
    if (close && p.isNotEmpty()) close()
}

private const val CUT_AFTER = 96
