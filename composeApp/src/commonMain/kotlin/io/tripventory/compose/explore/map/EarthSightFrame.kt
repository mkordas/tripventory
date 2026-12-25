package io.tripventory.compose.explore.map

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.tripventory.shared.explore.GeoBounds
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.min

/** Safe-area reservations in logical pixels around an Earth sight map. */
internal data class EarthSightSafeInsets(
    val left: Dp = 0.dp,
    val top: Dp = 0.dp,
    val right: Dp = 0.dp,
    val bottom: Dp = 0.dp,
)

/** Approved geometry used to frame an attraction. Property boundaries are never inferred. */
internal sealed interface EarthSightGeometry {
    data class Point(val point: GeoPoint) : EarthSightGeometry
    data class Bounds(val bounds: GeoBounds) : EarthSightGeometry
    data class Polygon(val rings: List<List<GeoPoint>>) : EarthSightGeometry
}

/** Camera target computed from approved attraction geometry. */
internal data class EarthSightFrame(
    val center: GeoPoint,
    val zoom: Double,
)

/**
 * Fits approved attraction geometry with a 12% margin outside directional safe insets.
 *
 * Point-only records use the map's detail zoom, capped by the imagery source. Invalid geometry
 * returns `null` instead of falling back to a point or an inferred boundary.
 */
internal object EarthSightFraming {
    private const val PADDING_FRACTION = 0.12
    private const val EPSILON = 1e-9

    fun fit(
        geometry: EarthSightGeometry,
        viewportWidthPx: Int,
        viewportHeightPx: Int,
        density: Float,
        safeInsets: EarthSightSafeInsets = EarthSightSafeInsets(),
        sourceMaxZoom: Double = MapCameraState.MAX_ZOOM,
    ): EarthSightFrame? {
        if (viewportWidthPx <= 0 || viewportHeightPx <= 0 || !density.isFinite() || density <= 0f) return null
        if (!sourceMaxZoom.isFinite() || sourceMaxZoom < MapCameraState.MIN_ZOOM) return null
        if (!safeInsets.isValid) return null

        val renderDensity = density.coerceAtLeast(0.5f).toDouble()
        val paddingPx = PADDING_FRACTION * min(viewportWidthPx, viewportHeightPx)
        val leftPx = safeInsets.left.value * renderDensity
        val rightPx = safeInsets.right.value * renderDensity
        val topPx = safeInsets.top.value * renderDensity
        val bottomPx = safeInsets.bottom.value * renderDensity
        val availableWidth = viewportWidthPx - leftPx - rightPx - 2 * paddingPx
        val availableHeight = viewportHeightPx - topPx - bottomPx - 2 * paddingPx
        if (availableWidth <= 0.0 || availableHeight <= 0.0) return null

        val maxZoom = min(sourceMaxZoom, MapCameraState.MAX_ZOOM)
        if (geometry is EarthSightGeometry.Point) {
            if (!geometry.point.isValid) return null
            return EarthSightFrame(
                center = geometry.point.normalized(),
                zoom = MapCameraState.SINGLE_POINT_FIT_ZOOM.coerceAtMost(maxZoom),
            )
        }

        val bounds = when (geometry) {
            is EarthSightGeometry.Bounds -> geometry.bounds.takeIf(::isValidBounds) ?: return null
            is EarthSightGeometry.Polygon -> {
                if (!isValidPolygon(geometry.rings)) return null
                GeoBounds.fromPoints(geometry.rings.flatten())
            }
            is EarthSightGeometry.Point -> return null
        }
        val south = bounds.south.coerceIn(-Geodesic.MAX_MERCATOR_LAT, Geodesic.MAX_MERCATOR_LAT)
        val north = bounds.north.coerceIn(-Geodesic.MAX_MERCATOR_LAT, Geodesic.MAX_MERCATOR_LAT)
        val southY = MapCameraState.latToMercatorY(south)
        val northY = MapCameraState.latToMercatorY(north)
        val ySpan = abs(southY - northY)
        val lonSpan = longitudeSpan(bounds)
        val centerLat = MapCameraState.mercatorYToLat((southY + northY) * 0.5)
        val centerLon = Geodesic.normalizeLon(bounds.west + lonSpan * 0.5)

        val targetZoom = if (lonSpan < EPSILON && ySpan < EPSILON) {
            MapCameraState.SINGLE_POINT_FIT_ZOOM
        } else {
            val zoomX = if (lonSpan > EPSILON) {
                log2((availableWidth / (MapCameraState.TILE_SIZE_DP * renderDensity)) * (360.0 / lonSpan))
            } else {
                MapCameraState.MAX_ZOOM
            }
            val zoomY = if (ySpan > EPSILON) {
                log2(availableHeight / (MapCameraState.TILE_SIZE_DP * renderDensity) / ySpan)
            } else {
                MapCameraState.MAX_ZOOM
            }
            min(zoomX, zoomY)
        }
        return EarthSightFrame(GeoPoint(centerLat, centerLon), targetZoom.coerceIn(MapCameraState.MIN_ZOOM, maxZoom))
    }

    private val EarthSightSafeInsets.isValid: Boolean
        get() = listOf(left, top, right, bottom).all { it.value.isFinite() && it.value >= 0f }

    private fun isValidBounds(bounds: GeoBounds): Boolean {
        if (!bounds.south.isFinite() || !bounds.north.isFinite()) return false
        if (!bounds.west.isFinite() || !bounds.east.isFinite()) return false
        if (bounds.south < -90.0 || bounds.north > 90.0 || bounds.south > bounds.north) return false
        if (bounds.west < -180.0 || bounds.west > 180.0 || bounds.east < -180.0 || bounds.east > 180.0) return false
        return if (bounds.west <= bounds.east) {
            bounds.east - bounds.west <= 360.0
        } else {
            longitudeSpan(bounds) > 0.0
        }
    }

    private fun isValidPolygon(rings: List<List<GeoPoint>>): Boolean =
        rings.isNotEmpty() && rings.all { ring ->
            ring.size >= 3 && ring.all { it.isValid } && hasThreeDistinctPositions(ring)
        }

    private fun hasThreeDistinctPositions(ring: List<GeoPoint>): Boolean =
        ring.map { GeoPoint(it.lat, Geodesic.normalizeLonHalfOpen(it.lon)) }.distinct().size >= 3

    private fun longitudeSpan(bounds: GeoBounds): Double =
        if (bounds.west <= bounds.east) {
            bounds.east - bounds.west
        } else {
            (180.0 - bounds.west) + (bounds.east + 180.0)
        }
}

internal fun MapCameraState.frameEarthSight(
    geometry: EarthSightGeometry,
    safeInsets: EarthSightSafeInsets = EarthSightSafeInsets(),
    sourceMaxZoom: Double = MapCameraState.MAX_ZOOM,
): EarthSightFrame? {
    val frame = EarthSightFraming.fit(
        geometry = geometry,
        viewportWidthPx = viewportSize.width,
        viewportHeightPx = viewportSize.height,
        density = density,
        safeInsets = safeInsets,
        sourceMaxZoom = sourceMaxZoom,
    ) ?: return null
    if (frame.zoom < minimumZoom) return null
    moveTo(frame.center, frame.zoom)
    return frame
}
