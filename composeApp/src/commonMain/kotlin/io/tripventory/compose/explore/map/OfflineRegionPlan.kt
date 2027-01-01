package io.tripventory.compose.explore.map

import kotlinx.serialization.Serializable

/** Consecutive tiles `x0..x1` in one row of one zoom level. */
@Serializable
internal data class TileRun(val z: Int, val y: Int, val x0: Int, val x1: Int) {
    val count: Int get() = x1 - x0 + 1
}

/**
 * The exact tiles of one region, ordered from the coarsest level down. A tile's position is its storage
 * index and its place in the downloaded file, so leaving the finest levels out never moves the others.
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
