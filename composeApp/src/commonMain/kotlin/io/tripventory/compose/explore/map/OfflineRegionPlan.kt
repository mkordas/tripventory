package io.tripventory.compose.explore.map

import io.tripventory.compose.map.WorldMapRing
import io.tripventory.shared.explore.GeoBounds
import kotlinx.serialization.Serializable
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Consecutive tiles `x0..x1` in one row of one zoom level. */
@Serializable
internal data class TileRun(val z: Int, val y: Int, val x0: Int, val x1: Int) {
    val count: Int get() = x1 - x0 + 1
}

/**
 * The exact tiles of one region, ordered from the coarsest level down. A tile's position is its storage
 * index, so cutting the finest levels off never moves the tiles that stay.
 */
internal class TilePlan(val runs: List<TileRun>) {
    private class Start(val run: TileRun, val index: Int)

    private val rows: Map<Pair<Int, Int>, List<Start>>
    val size: Int
    val maxZoom: Int get() = runs.lastOrNull()?.z ?: -1

    init {
        var next = 0
        rows = runs.map { run -> Start(run, next).also { next += run.count } }.groupBy { it.run.z to it.run.y }
        size = next
    }

    /** Storage index of [key], or -1 when the region does not contain it. */
    fun indexOf(key: TileKey): Int {
        val start = rows[key.z to key.y]?.firstOrNull { key.x in it.run.x0..it.run.x1 } ?: return -1
        return start.index + key.x - start.run.x0
    }

    fun keys(): List<TileKey> = runs.flatMap { run -> (run.x0..run.x1).map { TileKey(run.z, it, run.y) } }

    fun through(zoom: Int): TilePlan = TilePlan(runs.filter { it.z <= zoom })
}

/** Raster tiles first appear at camera zoom 3.5, which draws level 3. */
internal const val OFFLINE_MIN_TILE_ZOOM: Int = 3

/** Adds whole levels while they fit, so a small area gets more detail than a large one. Null when nothing fits. */
internal fun planLevels(maxZoom: Int, maxTiles: Int, level: (Int) -> List<TileRun>): TilePlan? {
    val runs = mutableListOf<TileRun>()
    var total = 0
    for (z in OFFLINE_MIN_TILE_ZOOM..min(maxZoom, OSM_MAX_TILE_ZOOM)) {
        val next = level(z)
        val count = next.sumOf { it.count }
        if (count == 0 || total + count > maxTiles) break
        runs += next
        total += count
    }
    return TilePlan(runs).takeIf { it.size > 0 }
}

/** Tiles touching [bounds]; a box across the antimeridian becomes one run on each side. */
internal fun boundsLevel(bounds: GeoBounds, z: Int): List<TileRun> {
    val n = 1 shl z
    fun first(value: Double) = floor(value * n).toInt().coerceIn(0, n - 1)
    fun last(value: Double, from: Int) = (ceil(value * n).toInt() - 1).coerceIn(from, n - 1)
    val y0 = first(MapCameraState.latToMercatorY(bounds.north))
    val y1 = last(MapCameraState.latToMercatorY(bounds.south), y0)
    val west = MapCameraState.lonToMercatorX(bounds.west)
    val east = MapCameraState.lonToMercatorX(bounds.east)
    val spans = if (west <= east) listOf(west to east) else listOf(0.0 to east, west to 1.0)
    return (y0..y1).flatMap { y ->
        val columns = spans.flatMap { (from, to) -> first(from).let { it..last(to, it) } }
        rowRuns(z, y, columns)
    }
}

/**
 * Tiles that touch the outline or lie inside it. Outline tiles come from clipping each edge to the rows it
 * crosses. The rest of a row is inside or outside as a whole, so one even-odd scan at the row centre settles it.
 */
internal fun outlineLevel(rings: List<WorldMapRing>, z: Int): List<TileRun> {
    val n = 1 shl z
    val columns = HashMap<Int, MutableSet<Int>>()
    val crossings = HashMap<Int, MutableList<Double>>()
    fun column(value: Double) = floor(value).toInt().coerceIn(0, n - 1)
    for (ring in rings) {
        val points = ring.coordinates
        val count = points.size / 2
        if (count == 0) continue
        var ax = MapCameraState.lonToMercatorX(points[(count - 1) * 2].toDouble()) * n
        var ay = MapCameraState.latToMercatorY(points[(count - 1) * 2 + 1].toDouble()) * n
        for (i in 0 until count) {
            val bx = MapCameraState.lonToMercatorX(points[i * 2].toDouble()) * n
            val by = MapCameraState.latToMercatorY(points[i * 2 + 1].toDouble()) * n
            for (row in column(min(ay, by))..column(max(ay, by))) {
                fun xAt(y: Double) = if (ay == by) ax else ax + (bx - ax) * ((y - ay) / (by - ay)).coerceIn(0.0, 1.0)
                val from = if (ay == by) ax else xAt(row.toDouble())
                val to = if (ay == by) bx else xAt(row + 1.0)
                columns.getOrPut(row) { mutableSetOf() }.addAll(column(min(from, to))..column(max(from, to)))
                val centre = row + 0.5
                if ((ay > centre) != (by > centre)) crossings.getOrPut(row) { mutableListOf() } += xAt(centre)
            }
            ax = bx
            ay = by
        }
    }
    for ((row, xs) in crossings) {
        xs.sort()
        for (i in 0 until xs.size - 1 step 2) {
            columns.getOrPut(row) { mutableSetOf() }.addAll(ceil(xs[i]).toInt() until floor(xs[i + 1]).toInt())
        }
    }
    return columns.keys.sorted().flatMap { rowRuns(z, it, columns.getValue(it)) }
}

private fun rowRuns(z: Int, y: Int, columns: Collection<Int>): List<TileRun> {
    val runs = mutableListOf<TileRun>()
    for (x in columns.toSet().sorted()) {
        val last = runs.lastOrNull()
        if (last != null && last.x1 + 1 == x) runs[runs.lastIndex] = last.copy(x1 = x) else runs += TileRun(z, y, x, x)
    }
    return runs
}
