package io.tripventory.compose.explore.map

import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.pow

/**
 * A WMTS tile matrix adapted to the existing slippy-map camera.
 *
 * Coordinates are in EPSG:3857 metres. Regional matrices may clip the standard global
 * rows and columns, but their origin, resolution and tile geometry must remain compatible
 * with the camera's Web Mercator projection. [TileKey] contains this matrix's coordinates,
 * not a complete cache identity: a caller must also retain [id] and the provider/layer/
 * edition tuple. In particular, slippy-map parent addresses are not inferred for a 512px
 * or regional matrix.
 */
internal data class EarthGrid(
    val id: String,
    val level: Int,
    val matrixWidth: Int,
    val matrixHeight: Int,
    val minColumn: Int,
    val maxColumn: Int,
    val minRow: Int,
    val maxRow: Int,
    val originX: Double,
    val originY: Double,
    val resolution: Double,
    val tileSizePx: Int,
) {
    // Constructor and data-class copy obey the same compatibility gate as fromWmts.
    init {
        require(isCompatible(id, level, matrixWidth, matrixHeight, minColumn, maxColumn,
            minRow, maxRow, originX, originY, resolution, tileSizePx)) {
            "Incompatible Web-Mercator tile matrix"
        }
    }

    private val standardPixels = STANDARD_TILE_PX.toLong() * (1 shl level)
    private val canonicalLastIndex = (standardPixels + tileSizePx - 1L) / tileSizePx - 1L
    private val global: Boolean =
        matrixWidth.toLong() * tileSizePx == standardPixels &&
            matrixHeight.toLong() * tileSizePx == standardPixels &&
            minColumn == 0 && maxColumn == matrixWidth - 1 &&
            minRow == 0 && maxRow == matrixHeight - 1

    fun tileAt(point: GeoPoint): TileKey? {
        if (!point.isValid) return null

        val x = projectedX(point.lon)
        val y = projectedY(point.lat)
        var column = floor((x - originX) / tileSpan).toLong()
        var row = floor((originY - y) / tileSpan).toLong()

        // Exact world edges must survive accepted origin/resolution rounding. A
        // partial matrix still has to contain the resulting canonical index; do
        // not clamp an out-of-region point to its local first/last row or column.
        if (point.lat >= Geodesic.MAX_MERCATOR_LAT) row = 0L
        if (point.lat <= -Geodesic.MAX_MERCATOR_LAT) row = canonicalLastIndex
        if (point.lon == -180.0) column = 0L
        if (point.lon == 180.0) column = if (global) 0L else canonicalLastIndex

        if (global) {
            column = wrapColumn(column).toLong()
            row = row.coerceIn(0L, matrixHeight.toLong() - 1L)
        } else {
            if (column !in minColumn.toLong()..maxColumn.toLong() ||
                row !in minRow.toLong()..maxRow.toLong()
            ) return null
        }
        return TileKey(level, column.toInt(), row.toInt())
    }

    fun visibleTiles(
        camera: MapCameraState,
        maxTiles: Int = MAX_VISIBLE_TILES,
    ): List<PlacedTile> {
        val limit = maxTiles.coerceAtMost(MAX_VISIBLE_TILES)
        if (camera.integerZoom != level || limit <= 0) return emptyList()

        val viewport = camera.viewportSize
        if (viewport.width <= 0 || viewport.height <= 0) return emptyList()

        val worldSize = camera.worldSizePx
        if (!worldSize.isFinite() || worldSize <= 0.0) return emptyList()

        val metersPerPixel = WEB_MERCATOR_EXTENT_M * 2.0 / worldSize
        val tileScreenSize = tileSpan / metersPerPixel
        if (!tileScreenSize.isFinite() || tileScreenSize <= 0.0) return emptyList()
        val centerX = projectedX(camera.center.lon)
        val centerY = projectedY(camera.center.lat)
        val west = centerX - viewport.width * 0.5 * metersPerPixel
        val east = centerX + viewport.width * 0.5 * metersPerPixel
        val north = centerY + viewport.height * 0.5 * metersPerPixel
        val south = centerY - viewport.height * 0.5 * metersPerPixel

        // Unwrapped columns may exceed Int bounds for a very wide viewport. The
        // bounded matrix address is converted to Int only after wrapping/clipping.
        var firstColumn = floor((west - originX) / tileSpan).toLong()
        var lastColumn = ceil((east - originX) / tileSpan).toLong() - 1L
        val firstRow = floor((originY - north) / tileSpan).toLong().coerceAtLeast(minRow.toLong())
        val lastRow = (ceil((originY - south) / tileSpan).toLong() - 1L).coerceAtMost(maxRow.toLong())

        if (!global) {
            firstColumn = firstColumn.coerceAtLeast(minColumn.toLong())
            lastColumn = lastColumn.coerceAtMost(maxColumn.toLong())
        }
        if (firstColumn > lastColumn || firstRow > lastRow) return emptyList()

        val columns = lastColumn - firstColumn + 1L
        val rows = lastRow - firstRow + 1L
        // Preserve row-major placement for viewports already within budget.
        // For larger ones, no tile outside the nearest 'limit' columns (or rows)
        // can be among the nearest 'limit' positions: keeping that same row
        // (column) supplies at least 'limit' equally close or closer candidates.
        // This bounds allocation/work to limit², including tiny tiles and repeated worlds.
        val fits = columns <= limit.toLong() && rows <= limit.toLong() / columns
        val visibleColumns: Iterable<Long> = if (fits) firstColumn..lastColumn else
            nearestIndices(firstColumn, lastColumn, (centerX - originX) / tileSpan - 0.5, limit)
        val visibleRows: Iterable<Long> = if (fits) firstRow..lastRow else
            nearestIndices(firstRow, lastRow, (originY - centerY) / tileSpan - 0.5, limit)

        val originScreenX = (originX - centerX) / metersPerPixel + viewport.width * 0.5
        val originScreenY = (centerY - originY) / metersPerPixel + viewport.height * 0.5
        val result = ArrayList<PlacedTile>()
        for (row in visibleRows) {
            for (column in visibleColumns) {
                val wrappedColumn = if (global) wrapColumn(column) else column.toInt()
                result += PlacedTile(
                    key = TileKey(level, wrappedColumn, row.toInt()),
                    left = originScreenX + column * tileScreenSize,
                    top = originScreenY + row * tileScreenSize,
                    sizePx = tileScreenSize,
                )
            }
        }
        if (!fits) {
            val mx = viewport.width * 0.5
            val my = viewport.height * 0.5
            // Explicit row/column tie-break matches the original row-major ordering.
            result.sortWith(compareBy<PlacedTile> { tile ->
                val dx = tile.left + tile.sizePx / 2.0 - mx
                val dy = tile.top + tile.sizePx / 2.0 - my
                dx * dx + dy * dy
            }.thenBy { it.top }.thenBy { it.left })
            return result.take(limit)
        }
        return result
    }

    private fun wrapColumn(column: Long): Int =
        (((column % matrixWidth.toLong()) + matrixWidth) % matrixWidth).toInt()

    private val tileSpan: Double
        get() = resolution * tileSizePx

    private fun projectedX(lon: Double): Double =
        MapCameraState.lonToMercatorX(lon) * WEB_MERCATOR_EXTENT_M * 2.0 - WEB_MERCATOR_EXTENT_M

    private fun projectedY(lat: Double): Double =
        (1.0 - MapCameraState.latToMercatorY(lat)) * WEB_MERCATOR_EXTENT_M * 2.0 - WEB_MERCATOR_EXTENT_M

    companion object {
        private const val STANDARD_TILE_PX: Int = 256
        private const val WEB_MERCATOR_EXTENT_M: Double = 20_037_508.342789244
        private const val ORIGIN_TOLERANCE_M: Double = 1e-5
        private const val RESOLUTION_TOLERANCE: Double = 1e-9

        private fun isCompatible(
            id: String,
            level: Int,
            matrixWidth: Int,
            matrixHeight: Int,
            minColumn: Int,
            maxColumn: Int,
            minRow: Int,
            maxRow: Int,
            originX: Double,
            originY: Double,
            resolution: Double,
            tileSizePx: Int,
        ): Boolean {
            if (id.isBlank()) return false
            if (level !in OSM_MIN_TILE_ZOOM..OSM_MAX_TILE_ZOOM) return false
            if (matrixWidth <= 0 || matrixHeight <= 0 || tileSizePx <= 0) return false
            if (minColumn !in 0 until matrixWidth || maxColumn !in minColumn until matrixWidth) return false
            if (minRow !in 0 until matrixHeight || maxRow !in minRow until matrixHeight) return false
            if (!originX.isFinite() || !originY.isFinite()) return false
            if (!resolution.isFinite() || resolution <= 0.0) return false

            val standardResolution = WEB_MERCATOR_EXTENT_M * 2.0 /
                (STANDARD_TILE_PX * 2.0.pow(level))
            if (abs(originX + WEB_MERCATOR_EXTENT_M) > ORIGIN_TOLERANCE_M) return false
            if (abs(originY - WEB_MERCATOR_EXTENT_M) > ORIGIN_TOLERANCE_M) return false
            if (abs(resolution - standardResolution) > standardResolution * RESOLUTION_TOLERANCE) return false
            val standardPixels = STANDARD_TILE_PX.toLong() * (1 shl level)
            if (matrixWidth.toLong() * tileSizePx > standardPixels) return false
            if (matrixHeight.toLong() * tileSizePx > standardPixels) return false
            return true
        }

        fun fromWmts(
            id: String,
            level: Int,
            matrixWidth: Int,
            matrixHeight: Int,
            minColumn: Int,
            maxColumn: Int,
            minRow: Int,
            maxRow: Int,
            originX: Double,
            originY: Double,
            resolution: Double,
            tileSizePx: Int,
        ): EarthGrid? {
            if (!isCompatible(id, level, matrixWidth, matrixHeight, minColumn, maxColumn,
                    minRow, maxRow, originX, originY, resolution, tileSizePx)
            ) return null
            return EarthGrid(id, level, matrixWidth, matrixHeight, minColumn, maxColumn,
                minRow, maxRow, originX, originY, resolution, tileSizePx)
        }
    }
}

/** At most 'limit' indices nearest to the continuous centre, lower index first on ties. */
private fun nearestIndices(first: Long, last: Long, center: Double, limit: Int): List<Long> {
    val lower = floor(center).toLong()
    var left = lower.coerceAtMost(last)
    var right = (lower + 1L).coerceAtLeast(first)
    val result = ArrayList<Long>(limit)
    while (result.size < limit && (left >= first || right <= last)) {
        if (left >= first &&
            (right > last || abs(center - left) <= abs(right - center))
        ) {
            result += left
            left--
        } else {
            result += right
            right++
        }
    }
    return result
}
