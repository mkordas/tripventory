package io.tripventory.compose.explore.map

import io.tripventory.shared.explore.GeoPoint
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.pow

/**
 * A WMTS tile matrix adapted to the existing slippy-map camera.
 *
 * Coordinates are in EPSG:3857 metres. Regional matrices may clip the standard global
 * rows and columns, but their origin, resolution and tile geometry must remain compatible
 * with the camera's Web Mercator projection.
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
    init {
        require(id.isNotBlank())
        require(level in OSM_MIN_TILE_ZOOM..OSM_MAX_TILE_ZOOM)
        require(matrixWidth > 0 && matrixHeight > 0)
        require(minColumn in 0 until matrixWidth)
        require(maxColumn in minColumn until matrixWidth)
        require(minRow in 0 until matrixHeight)
        require(maxRow in minRow until matrixHeight)
        require(originX.isFinite() && originY.isFinite())
        require(resolution.isFinite() && resolution > 0.0)
        require(tileSizePx > 0)
    }

    private val global: Boolean =
        matrixWidth.toLong() * tileSizePx == STANDARD_TILE_PX.toLong() * (1 shl level) &&
            matrixHeight.toLong() * tileSizePx == STANDARD_TILE_PX.toLong() * (1 shl level) &&
            minColumn == 0 && maxColumn == matrixWidth - 1 &&
            minRow == 0 && maxRow == matrixHeight - 1

    fun tileAt(point: GeoPoint): TileKey? {
        if (!point.isValid) return null

        val x = projectedX(point.lon)
        val y = projectedY(point.lat)
        var column = floor((x - originX) / tileSpan).toInt()
        var row = floor((originY - y) / tileSpan).toInt()

        if (global) {
            column = ((column % matrixWidth) + matrixWidth) % matrixWidth
            row = row.coerceIn(0, matrixHeight - 1)
        } else {
            if (column !in minColumn..maxColumn || row !in minRow..maxRow) return null
        }
        return TileKey(level, column, row)
    }

    fun visibleTiles(
        camera: MapCameraState,
        maxTiles: Int = MAX_VISIBLE_TILES,
    ): List<PlacedTile> {
        if (camera.integerZoom != level || maxTiles <= 0) return emptyList()

        val viewport = camera.viewportSize
        if (viewport.width <= 0 || viewport.height <= 0) return emptyList()

        val worldSize = camera.worldSizePx
        if (worldSize <= 0.0) return emptyList()

        val metersPerPixel = WEB_MERCATOR_EXTENT_M * 2.0 / worldSize
        val tileScreenSize = tileSpan / metersPerPixel
        val centerX = projectedX(camera.center.lon)
        val centerY = projectedY(camera.center.lat)
        val west = centerX - viewport.width * 0.5 * metersPerPixel
        val east = centerX + viewport.width * 0.5 * metersPerPixel
        val north = centerY + viewport.height * 0.5 * metersPerPixel
        val south = centerY - viewport.height * 0.5 * metersPerPixel

        var firstColumn = floor((west - originX) / tileSpan).toInt()
        var lastColumn = (ceil((east - originX) / tileSpan).toInt() - 1)
        val firstRow = floor((originY - north) / tileSpan).toInt().coerceAtLeast(minRow)
        val lastRow = (ceil((originY - south) / tileSpan).toInt() - 1).coerceAtMost(maxRow)

        if (!global) {
            firstColumn = firstColumn.coerceAtLeast(minColumn)
            lastColumn = lastColumn.coerceAtMost(maxColumn)
        }
        if (firstColumn > lastColumn || firstRow > lastRow) return emptyList()

        val originScreenX = (originX - centerX) / metersPerPixel + viewport.width * 0.5
        val originScreenY = (centerY - originY) / metersPerPixel + viewport.height * 0.5
        val result = ArrayList<PlacedTile>()
        for (row in firstRow..lastRow) {
            for (column in firstColumn..lastColumn) {
                val wrappedColumn = if (global) {
                    ((column % matrixWidth) + matrixWidth) % matrixWidth
                } else {
                    column
                }
                result += PlacedTile(
                    key = TileKey(level, wrappedColumn, row),
                    left = originScreenX + column * tileScreenSize,
                    top = originScreenY + row * tileScreenSize,
                    sizePx = tileScreenSize,
                )
            }
        }
        if (result.size > maxTiles) {
            val mx = viewport.width * 0.5
            val my = viewport.height * 0.5
            result.sortBy { tile ->
                val dx = tile.left + tile.sizePx / 2.0 - mx
                val dy = tile.top + tile.sizePx / 2.0 - my
                dx * dx + dy * dy
            }
            return result.subList(0, maxTiles).toList()
        }
        return result
    }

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
            if (id.isBlank()) return null
            if (level !in OSM_MIN_TILE_ZOOM..OSM_MAX_TILE_ZOOM) return null
            if (matrixWidth <= 0 || matrixHeight <= 0 || tileSizePx <= 0) return null
            if (minColumn !in 0 until matrixWidth || maxColumn !in minColumn until matrixWidth) return null
            if (minRow !in 0 until matrixHeight || maxRow !in minRow until matrixHeight) return null
            if (!originX.isFinite() || !originY.isFinite()) return null
            if (!resolution.isFinite() || resolution <= 0.0) return null

            val standardResolution = WEB_MERCATOR_EXTENT_M * 2.0 /
                (STANDARD_TILE_PX * 2.0.pow(level))
            if (abs(originX + WEB_MERCATOR_EXTENT_M) > ORIGIN_TOLERANCE_M) return null
            if (abs(originY - WEB_MERCATOR_EXTENT_M) > ORIGIN_TOLERANCE_M) return null
            if (abs(resolution - standardResolution) > standardResolution * RESOLUTION_TOLERANCE) return null
            val standardPixels = STANDARD_TILE_PX.toLong() * (1 shl level)
            if (matrixWidth.toLong() * tileSizePx > standardPixels) return null
            if (matrixHeight.toLong() * tileSizePx > standardPixels) return null

            return EarthGrid(
                id = id,
                level = level,
                matrixWidth = matrixWidth,
                matrixHeight = matrixHeight,
                minColumn = minColumn,
                maxColumn = maxColumn,
                minRow = minRow,
                maxRow = maxRow,
                originX = originX,
                originY = originY,
                resolution = resolution,
                tileSizePx = tileSizePx,
            )
        }
    }
}
