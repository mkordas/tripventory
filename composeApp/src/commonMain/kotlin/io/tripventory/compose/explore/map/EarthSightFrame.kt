package io.tripventory.compose.explore.map

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.tripventory.shared.explore.GeoBounds
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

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

    /** The first ring is the outer shell; subsequent rings are holes. */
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
 * returns `null` instead of falling back to a point or an inferred boundary. Geometry outside
 * the Mercator extent, inconsistent ring wrapping, or an impossible safe area is unsupported.
 */
internal object EarthSightFraming {
    private const val PADDING_FRACTION = 0.12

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
        val bounds = when (geometry) {
            is EarthSightGeometry.Point -> {
                val point = geometry.point
                if (!point.isRenderable) return null
                GeoBounds(point.lat, point.lon, point.lat, point.lon)
            }
            is EarthSightGeometry.Bounds -> geometry.bounds.takeIf(::isValidBounds) ?: return null
            is EarthSightGeometry.Polygon -> {
                val rings = geometry.rings
                if (rings.isEmpty() || rings.any { ring -> ring.size < 3 || ring.any { !it.isRenderable } }) return null
                val candidate = GeoBounds.fromPoints(rings.flatten())
                if (!hasValidPolygonTopology(rings, candidate)) return null
                candidate
            }
        }
        val northY = MapCameraState.latToMercatorY(bounds.north)
        val southY = MapCameraState.latToMercatorY(bounds.south)
        val ySpan = southY - northY
        val lonSpan = longitudeSpan(bounds)
        // Both extreme longitudes would represent the same map point for a whole-world box.
        if (lonSpan >= 360.0) return null
        val centerLon = Geodesic.normalizeLon(bounds.west + lonSpan * 0.5)
        val centerY = (northY + southY) * 0.5
        val baseWorldPx = MapCameraState.TILE_SIZE_DP * renderDensity
        val targetZoom = if (geometry is EarthSightGeometry.Point) {
            MapCameraState.SINGLE_POINT_FIT_ZOOM
        } else {
            val zoomX = if (lonSpan > 0.0) log2(availableWidth / baseWorldPx / (lonSpan / 360.0))
                else MapCameraState.MAX_ZOOM
            val zoomY = if (ySpan > 0.0) log2(availableHeight / baseWorldPx / ySpan)
                else MapCameraState.MAX_ZOOM
            min(zoomX, zoomY)
        }
        if (targetZoom < MapCameraState.MIN_ZOOM) return null
        val zoom = targetZoom.coerceAtMost(maxZoom)
        val worldPx = baseWorldPx * 2.0.pow(zoom)
        val halfWidth = viewportWidthPx * 0.5
        val halfHeight = viewportHeightPx * 0.5
        val safeLeft = leftPx + paddingPx
        val safeRight = viewportWidthPx - rightPx - paddingPx
        val safeTop = topPx + paddingPx
        val safeBottom = viewportHeightPx - bottomPx - paddingPx
        val halfSpanX = worldPx * (lonSpan / 360.0) * 0.5
        val halfSpanY = worldPx * ySpan * 0.5
        // The camera renders each point in its closest world copy. The entire interval must
        // remain on that copy, in addition to remaining inside the padded viewport.
        val screenTolerance = max(viewportWidthPx, viewportHeightPx) * 1e-9
        // Stay just inside the copy boundary: +/-180° is ambiguous under floating-point wrap.
        val wrapGuard = max(screenTolerance, worldPx * 1e-12)
        val minX = max(safeLeft, halfWidth - worldPx * 0.5 + wrapGuard) + halfSpanX
        val maxX = min(safeRight, halfWidth + worldPx * 0.5 - wrapGuard) - halfSpanX
        if (minX > maxX + screenTolerance) return null
        val desiredX = ((safeLeft + safeRight) * 0.5).coerceIn(minX, max(minX, maxX))
        val desiredY = (safeTop + safeBottom) * 0.5
        val target = GeoPoint(
            lat = MapCameraState.mercatorYToLat(centerY - (desiredY - halfHeight) / worldPx),
            lon = Geodesic.normalizeLon(centerLon - (desiredX - halfWidth) / worldPx * 360.0),
        )
        val center = MapCameraState.clampCenterForViewport(target, zoom, viewportHeightPx, density)
        // Verify the exact camera arithmetic after normalization and vertical clamping, before
        // changing state. An asymmetric viewport or polar frame can be impossible at this zoom.
        val cameraX = MapCameraState.lonToMercatorX(center.lon)
        fun screenX(lon: Double): Double {
            var dx = MapCameraState.lonToMercatorX(Geodesic.normalizeLon(lon)) - cameraX
            if (dx > 0.5) dx -= 1.0 else if (dx < -0.5) dx += 1.0
            return halfWidth + dx * worldPx
        }
        val westX = screenX(bounds.west)
        val eastX = screenX(bounds.east)
        val actualY = halfHeight + (centerY - MapCameraState.latToMercatorY(center.lat)) * worldPx
        if (westX < safeLeft - screenTolerance || eastX > safeRight + screenTolerance ||
            abs(eastX - westX - 2 * halfSpanX) > screenTolerance ||
            actualY - halfSpanY < safeTop - screenTolerance ||
            actualY + halfSpanY > safeBottom + screenTolerance
        ) return null
        return EarthSightFrame(center, zoom)
    }

    private val GeoPoint.isRenderable: Boolean
        get() = isValid && abs(lat) <= Geodesic.MAX_MERCATOR_LAT

    private val EarthSightSafeInsets.isValid: Boolean
        get() = listOf(left, top, right, bottom).all { it.value.isFinite() && it.value >= 0f }

    private fun isValidBounds(bounds: GeoBounds): Boolean {
        if (!bounds.south.isFinite() || !bounds.north.isFinite()) return false
        if (!bounds.west.isFinite() || !bounds.east.isFinite()) return false
        if (bounds.south < -Geodesic.MAX_MERCATOR_LAT || bounds.north > Geodesic.MAX_MERCATOR_LAT ||
            bounds.south > bounds.north
        ) return false
        if (bounds.west < -180.0 || bounds.west > 180.0 || bounds.east < -180.0 || bounds.east > 180.0) return false
        if (bounds.south == bounds.north || bounds.west == bounds.east) return false
        return if (bounds.west <= bounds.east) {
            bounds.east - bounds.west <= 360.0
        } else {
            longitudeSpan(bounds) > 0.0
        }
    }

    private fun hasValidPolygonTopology(rings: List<List<GeoPoint>>, bounds: GeoBounds): Boolean {
        val projectedRings = rings.map { ring -> projectedRing(ring, bounds) ?: return false }
        if (projectedRings.any { ring ->
                ring.size < 3 || !hasNonZeroArea(ring) || ringSelfIntersects(ring)
            }
        ) return false

        val outer = projectedRings.first()
        for (holeIndex in 1 until projectedRings.size) {
            val hole = projectedRings[holeIndex]
            if (hole.any { !containsPoint(outer, it) } || boundariesIntersect(outer, hole)) return false
            for (previousHoleIndex in 1 until holeIndex) {
                val previousHole = projectedRings[previousHoleIndex]
                if (
                    boundariesIntersect(hole, previousHole) ||
                        containsPoint(hole, previousHole.first()) ||
                        containsPoint(previousHole, hole.first())
                ) return false
            }
        }
        return true
    }

    private fun hasNonZeroArea(vertices: List<Pair<Double, Double>>): Boolean {
        val geographicVertices = vertices.map { it.first to MapCameraState.mercatorYToLat(it.second) }
        for (index in geographicVertices.indices) {
            val previous = geographicVertices[(index - 1 + geographicVertices.size) % geographicVertices.size]
            val current = geographicVertices[index]
            val next = geographicVertices[(index + 1) % geographicVertices.size]
            val firstDx = current.first - previous.first
            val firstDy = current.second - previous.second
            val secondDx = next.first - current.first
            val secondDy = next.second - current.second
            val crossProduct = firstDx * secondDy - firstDy * secondDx
            val scale = abs(firstDx * secondDy) + abs(firstDy * secondDx)
            if (abs(crossProduct) > 1e-12 * scale) return true
        }
        return false
    }

    private fun ringSelfIntersects(vertices: List<Pair<Double, Double>>): Boolean {
        for (first in vertices.indices) {
            for (second in first + 1 until vertices.size) {
                if (second == first + 1 || (first == 0 && second == vertices.lastIndex)) continue
                if (
                    segmentsIntersect(
                        vertices[first],
                        vertices[(first + 1) % vertices.size],
                        vertices[second],
                        vertices[(second + 1) % vertices.size],
                    )
                ) {
                    return true
                }
            }
        }
        return false
    }

    private fun segmentsIntersect(
        firstStart: Pair<Double, Double>,
        firstEnd: Pair<Double, Double>,
        secondStart: Pair<Double, Double>,
        secondEnd: Pair<Double, Double>,
    ): Boolean {
        if (
            maxOf(firstStart.first, firstEnd.first) < minOf(secondStart.first, secondEnd.first) ||
                maxOf(secondStart.first, secondEnd.first) < minOf(firstStart.first, firstEnd.first) ||
                maxOf(firstStart.second, firstEnd.second) < minOf(secondStart.second, secondEnd.second) ||
                maxOf(secondStart.second, secondEnd.second) < minOf(firstStart.second, firstEnd.second)
        ) return false

        fun orientation(
            start: Pair<Double, Double>,
            end: Pair<Double, Double>,
            point: Pair<Double, Double>,
        ) = (end.first - start.first) * (point.second - start.second) -
            (end.second - start.second) * (point.first - start.first)

        val firstStartOrientation = orientation(firstStart, firstEnd, secondStart)
        val firstEndOrientation = orientation(firstStart, firstEnd, secondEnd)
        val secondStartOrientation = orientation(secondStart, secondEnd, firstStart)
        val secondEndOrientation = orientation(secondStart, secondEnd, firstEnd)
        return firstStartOrientation * firstEndOrientation <= 0.0 &&
            secondStartOrientation * secondEndOrientation <= 0.0
    }

    private fun containsPoint(ring: List<Pair<Double, Double>>, point: Pair<Double, Double>): Boolean {
        var inside = false
        for (index in ring.indices) {
            val start = ring[index]
            val end = ring[(index + 1) % ring.size]
            if ((start.second > point.second) != (end.second > point.second)) {
                val intersectionX = start.first +
                    (point.second - start.second) / (end.second - start.second) * (end.first - start.first)
                if (intersectionX > point.first) inside = !inside
            }
        }
        return inside
    }

    private fun boundariesIntersect(
        first: List<Pair<Double, Double>>,
        second: List<Pair<Double, Double>>,
    ): Boolean {
        for (firstIndex in first.indices) {
            val firstStart = first[firstIndex]
            val firstEnd = first[(firstIndex + 1) % first.size]
            for (secondIndex in second.indices) {
                val secondStart = second[secondIndex]
                val secondEnd = second[(secondIndex + 1) % second.size]
                if (segmentsIntersect(firstStart, firstEnd, secondStart, secondEnd)) return true
            }
        }
        return false
    }

    private fun projectedRing(ring: List<GeoPoint>, bounds: GeoBounds): List<Pair<Double, Double>>? {
        // Use the same minimal circular interval as the frame for every shell/hole vertex.
        // Rolling a ring independently can invent a closing edge for a whole-world winding.
        val vertices = ring.map { point ->
            val lon = Geodesic.normalizeLonHalfOpen(point.lon)
            val eastward = ((lon - bounds.west) % 360.0 + 360.0) % 360.0
            eastward to MapCameraState.latToMercatorY(point.lat)
        }.let { if (it.first() == it.last()) it.dropLast(1) else it }
        if (vertices.size < 3) return null
        // No edge may cross the interval's omitted seam or have an ambiguous 180° direction.
        if (vertices.indices.any { index ->
                abs(vertices[index].first - vertices[(index + 1) % vertices.size].first) >= 180.0
            }
        ) return null
        return vertices
    }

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
    // fit already applies the shared viewport constraint and checks projected visibility.
    moveTo(frame.center, frame.zoom)
    return frame
}
