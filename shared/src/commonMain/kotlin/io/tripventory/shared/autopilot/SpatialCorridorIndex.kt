package io.tripventory.shared.autopilot

import kotlin.math.floor

/**
 * Scalable 0.25-degree spatial grid index for ferry ports, water corridors, bridges, tunnels,
 * cable-car corridors, and ski slopes (R07 / AP04 / G03).
 *
 * Eliminates linear scans over global corridor arrays and supports arbitrary numbers of
 * dynamically loaded regional pack corridors without hardcoding route names in classifier logic.
 */
class SpatialCorridorIndex<T>(
    items: List<T>,
    boundsOf: (T) -> CorridorBounds
) {
    data class CorridorBounds(val minLat: Double, val maxLat: Double, val minLon: Double, val maxLon: Double)

    private val grid = HashMap<Long, MutableList<T>>()

    init {
        for (item in items) {
            val b = boundsOf(item)
            if (!b.minLat.isFinite() || !b.maxLat.isFinite() || !b.minLon.isFinite() || !b.maxLon.isFinite()) continue
            val rMin = cellIndex(b.minLat)
            val rMax = cellIndex(b.maxLat)
            val cMin = cellIndex(b.minLon)
            val cMax = cellIndex(b.maxLon)
            // Guard against huge bounding boxes (e.g. Baltic Sea) exploding memory.
            val rows = rMax - rMin + 1
            val cols = cMax - cMin + 1
            if (rows.toLong() * cols.toLong() > MAX_CELLS_PER_ITEM) {
                grid.getOrPut(FALLBACK_KEY) { mutableListOf() }.add(item)
            } else {
                for (r in rMin..rMax) {
                    for (c in cMin..cMax) {
                        grid.getOrPut(cellKey(r, c)) { mutableListOf() }.add(item)
                    }
                }
            }
        }
    }

    fun candidatesAt(lat: Double, lon: Double): List<T> {
        if (!lat.isFinite() || !lon.isFinite()) return emptyList()
        val bucket = grid[cellKey(cellIndex(lat), cellIndex(lon))]
        val fallback = grid[FALLBACK_KEY]
        return when {
            bucket == null && fallback == null -> emptyList()
            fallback == null -> bucket!!
            bucket == null -> fallback
            else -> bucket + fallback
        }
    }

    companion object {
        private const val CELL_SIZE_DEG = 0.25
        private const val MAX_CELLS_PER_ITEM = 64L
        private const val FALLBACK_KEY = Long.MIN_VALUE

        private fun cellIndex(deg: Double): Int = floor(deg / CELL_SIZE_DEG).toInt()
        private fun cellKey(r: Int, c: Int): Long = (r.toLong() shl 32) or (c.toLong() and 0xFFFF_FFFFL)
    }
}
