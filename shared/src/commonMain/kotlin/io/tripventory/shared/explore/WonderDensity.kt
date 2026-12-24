package io.tripventory.shared.explore

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sinh

/** One exact filtered place position used by [WonderDensity.aggregate]. */
data class WonderDensityPoint(
    val id: String,
    val point: GeoPoint,
)

/** A local aggregation cell at a fixed map zoom and screen scale. */
data class WonderDensityCell(
    val key: String,
    val zoom: Int,
    val cellSizeDp: Double,
    val memberIds: List<String>,
    val anchor: GeoPoint,
    val count: Int,
    val areaSquareKm: Double,
    val placesPerThousandSquareKm: Double,
)

/**
 * Local Wonder Density aggregation over exact distinct filtered IDs.
 *
 * The grid is shifted by half a cell in both axes so the antimeridian and equator lie inside cells.
 * Latitude rows are clipped at the Mercator limits, not wrapped. Area is normalized by the
 * spherical area of that same clipped cell, never by viewport area or catalogue size.
 */
object WonderDensity {
    const val CELL_SIZE_DP: Double = 128.0

    /** Exact globally filtered mapped IDs; the viewport only culls rendered labels, never cell numerators. */
    fun filteredPoints(
        index: ExploreIndex?,
        filter: ExploreFilter,
        state: ExploreState,
    ): List<WonderDensityPoint> =
        index?.query(ExploreQuery(filter = filter), state)?.mappedIds?.mapNotNull { id ->
            index.anchorFor(id)?.let { point -> WonderDensityPoint(id, point) }
        }.orEmpty()

    fun aggregate(points: List<WonderDensityPoint>, zoom: Int): List<WonderDensityCell> {
        val safeZoom = zoom.coerceIn(1, 18)
        val cellCount = 1 shl (safeZoom + 1)
        val distinct = points
            .filter { it.id.isNotBlank() && it.point.isValid }
            .sortedWith(
                compareBy<WonderDensityPoint> { it.id }
                    .thenBy { it.point.lat }
                    .thenBy { Geodesic.normalizeLonHalfOpen(it.point.lon) },
            )
            .distinctBy { it.id }
        if (distinct.isEmpty()) return emptyList()

        val cells = LinkedHashMap<String, MutableList<WonderDensityPoint>>()
        for (entry in distinct) {
            val x = Geodesic.mercatorX(entry.point.lon)
            val y = Geodesic.mercatorY(entry.point.lat)
            val wrappedX = ((x + 0.5 / cellCount) % 1.0 + 1.0) % 1.0
            val cellX = floor(wrappedX * cellCount).toInt().coerceIn(0, cellCount - 1)
            val cellY = floor(y * cellCount + 0.5).toInt().coerceIn(0, cellCount)
            cells.getOrPut("$cellX:$cellY") { mutableListOf() }.add(entry)
        }

        return cells.map { (key, members) ->
            val cellX = key.substringBefore(':').toInt()
            val cellY = key.substringAfter(':').toInt()
            val northY = ((cellY - 0.5) / cellCount).coerceIn(0.0, 1.0)
            val southY = ((cellY + 0.5) / cellCount).coerceIn(0.0, 1.0)
            val north = mercatorYToLatitude(northY)
            val south = mercatorYToLatitude(southY)
            val longitudeSpanRadians = 2.0 * PI / cellCount
            val areaSquareKm = Geodesic.EARTH_RADIUS_M * Geodesic.EARTH_RADIUS_M *
                (sin(north * PI / 180.0) - sin(south * PI / 180.0)) *
                longitudeSpanRadians / 1_000_000.0
            WonderDensityCell(
                key = key,
                zoom = safeZoom,
                cellSizeDp = CELL_SIZE_DP,
                memberIds = members.map { it.id },
                // Fixed projected grid center, not a moving centroid near another cell's label.
                anchor = GeoPoint(
                    mercatorYToLatitude((northY + southY) / 2.0),
                    Geodesic.normalizeLonHalfOpen(cellX.toDouble() / cellCount * 360.0 - 180.0),
                ),
                count = members.size,
                areaSquareKm = areaSquareKm,
                placesPerThousandSquareKm = members.size * 1_000.0 / areaSquareKm,
            )
        }.sortedWith(compareBy({ it.key.substringAfter(':').toInt() }, { it.key.substringBefore(':').toInt() }))
    }

    private fun mercatorYToLatitude(y: Double): Double =
        atan(sinh(PI * (1.0 - 2.0 * y))) * 180.0 / PI
}
