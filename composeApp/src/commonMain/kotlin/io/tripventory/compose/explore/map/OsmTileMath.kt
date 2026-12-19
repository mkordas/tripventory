package io.tripventory.compose.explore.map

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.pow

/** Slippy-map tile address (`z/x/y`, `x` wrapped into `0 until 2^z`). */
internal data class TileKey(val z: Int, val x: Int, val y: Int) {
    fun parent(levels: Int = 1): TileKey = TileKey(z - levels, x shr levels, y shr levels)
}

/** A tile together with its screen placement in viewport pixels (unwrapped, `Double` precision). */
internal data class PlacedTile(val key: TileKey, val left: Double, val top: Double, val sizePx: Double)

internal const val OSM_MIN_TILE_ZOOM: Int = 0
internal const val OSM_MAX_TILE_ZOOM: Int = 18

/** `ATLAS` → `OSM` cross-fade is centred on zoom 4 (`ATLAS_MAX_ZOOM_DEFAULT`) over `3.5..4.5`. */
internal const val OSM_FADE_START_ZOOM: Double = 3.5
internal const val OSM_FADE_END_ZOOM: Double = 4.5

/** Linear cross-fade alpha of the tile layer over `ATLAS`. */
internal fun osmCrossFadeAlpha(zoom: Double): Float =
    ((zoom - OSM_FADE_START_ZOOM) / (OSM_FADE_END_ZOOM - OSM_FADE_START_ZOOM)).coerceIn(0.0, 1.0).toFloat()

internal fun osmTileLevel(zoom: Double): Int =
    floor(zoom + 1e-9).toInt().coerceIn(OSM_MIN_TILE_ZOOM, OSM_MAX_TILE_ZOOM)

/**
 * Tiles that intersect the viewport, nearest to the centre first, computed in `Double` world-Mercator
 * space so tile origins and marker projections share one frame (TV-800 §3.1 binding invariant).
 * Only displayed tiles are returned: no adjacent-tile prefetch (TV-888 condition 2).
 */
internal fun placeVisibleTiles(
    centerMercatorX: Double,
    centerMercatorY: Double,
    worldSizePx: Double,
    viewportWidthPx: Double,
    viewportHeightPx: Double,
    zoom: Double,
    maxTiles: Int = MAX_VISIBLE_TILES,
): List<PlacedTile> {
    if (zoom < OSM_FADE_START_ZOOM) return emptyList()
    if (viewportWidthPx <= 0.0 || viewportHeightPx <= 0.0 || worldSizePx <= 0.0) return emptyList()
    val z = osmTileLevel(zoom)
    val n = 1 shl z
    val size = worldSizePx / n
    val cx = centerMercatorX * worldSizePx
    val cy = centerMercatorY * worldSizePx
    val originX = cx - viewportWidthPx / 2.0
    val originY = cy - viewportHeightPx / 2.0
    val x0 = floor(originX / size).toInt()
    val x1 = ceil((originX + viewportWidthPx) / size).toInt() - 1
    val y0 = floor(originY / size).toInt().coerceAtLeast(0)
    val y1 = (ceil((originY + viewportHeightPx) / size).toInt() - 1).coerceAtMost(n - 1)
    val result = ArrayList<PlacedTile>()
    for (ty in y0..y1) {
        for (tx in x0..x1) {
            val wrapped = ((tx % n) + n) % n
            result += PlacedTile(
                key = TileKey(z, wrapped, ty),
                left = tx * size - originX,
                top = ty * size - originY,
                sizePx = size,
            )
        }
    }
    if (result.size > maxTiles) {
        val mx = viewportWidthPx / 2.0
        val my = viewportHeightPx / 2.0
        result.sortBy { t ->
            val dx = t.left + t.sizePx / 2 - mx
            val dy = t.top + t.sizePx / 2 - my
            dx * dx + dy * dy
        }
        return result.subList(0, maxTiles).toList()
    }
    return result
}

/** 36 decoded `@2x` tiles (1 MiB each) stay inside the 48 MiB budget, so displayed tiles never need over-budget pinning. */
internal const val MAX_VISIBLE_TILES: Int = 36

internal fun tilesAcross(zoomLevel: Int): Double = 2.0.pow(zoomLevel)
