package io.tripventory.compose.explore.map

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.tripventory.shared.explore.GeoBounds
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import kotlin.math.abs
import kotlin.math.log2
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
            val zoom = MapCameraState.SINGLE_POINT_FIT_ZOOM.coerceAtMost(maxZoom)
            return EarthSightFrame(
                center = contentCenter(
                    geometricCenter = geometry.point.normalized(),
                    zoom = zoom,
                    viewportWidthPx = viewportWidthPx,
                    viewportHeightPx = viewportHeightPx,
                    renderDensity = renderDensity,
                    leftPx = leftPx,
                    topPx = topPx,
                    rightPx = rightPx,
                    bottomPx = bottomPx,
                    paddingPx = paddingPx,
                ),
                zoom = zoom,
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
        if (targetZoom < MapCameraState.MIN_ZOOM) return null
        val zoom = targetZoom.coerceAtMost(maxZoom)
        return EarthSightFrame(
            center = contentCenter(
                geometricCenter = GeoPoint(centerLat, centerLon),
                zoom = zoom,
                viewportWidthPx = viewportWidthPx,
                viewportHeightPx = viewportHeightPx,
                renderDensity = renderDensity,
                leftPx = leftPx,
                topPx = topPx,
                rightPx = rightPx,
                bottomPx = bottomPx,
                paddingPx = paddingPx,
            ),
            zoom = zoom,
        )
    }

    private fun contentCenter(
        geometricCenter: GeoPoint,
        zoom: Double,
        viewportWidthPx: Int,
        viewportHeightPx: Int,
        renderDensity: Double,
        leftPx: Double,
        topPx: Double,
        rightPx: Double,
        bottomPx: Double,
        paddingPx: Double,
    ): GeoPoint {
        val worldPx = MapCameraState.TILE_SIZE_DP * renderDensity * 2.0.pow(zoom)
        val desiredCenterX = (leftPx + paddingPx + (viewportWidthPx - rightPx - paddingPx)) * 0.5
        val desiredCenterY = (topPx + paddingPx + (viewportHeightPx - bottomPx - paddingPx)) * 0.5
        val centerXOffsetPx = desiredCenterX - viewportWidthPx * 0.5
        val centerYOffsetPx = desiredCenterY - viewportHeightPx * 0.5
        val cameraMercatorY = MapCameraState.latToMercatorY(geometricCenter.lat) - centerYOffsetPx / worldPx
        val lonShiftDegrees = centerXOffsetPx / worldPx * 360.0
        return GeoPoint(
            lat = MapCameraState.mercatorYToLat(cameraMercatorY),
            lon = Geodesic.normalizeLon(geometricCenter.lon - lonShiftDegrees),
        )
    }

    private val EarthSightSafeInsets.isValid: Boolean
        get() = listOf(left, top, right, bottom).all { it.value.isFinite() && it.value >= 0f }

    private fun isValidBounds(bounds: GeoBounds): Boolean {
        if (!bounds.south.isFinite() || !bounds.north.isFinite()) return false
        if (!bounds.west.isFinite() || !bounds.east.isFinite()) return false
        if (bounds.south < -90.0 || bounds.north > 90.0 || bounds.south > bounds.north) return false
        if (bounds.west < -180.0 || bounds.west > 180.0 || bounds.east < -180.0 || bounds.east > 180.0) return false
        if (bounds.south == bounds.north || bounds.west == bounds.east) return false
        return if (bounds.west <= bounds.east) {
            bounds.east - bounds.west <= 360.0
        } else {
            longitudeSpan(bounds) > 0.0
        }
    }

    private fun isValidPolygon(rings: List<List<GeoPoint>>): Boolean =
        rings.isNotEmpty() && rings.all { ring -> ring.size >= 3 && ring.all { it.isValid } } &&
            hasValidPolygonTopology(rings)

    private fun hasValidPolygonTopology(rings: List<List<GeoPoint>>): Boolean {
        val projectedRings = projectedRings(rings)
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

    private fun projectedRing(ring: List<GeoPoint>): List<Pair<Double, Double>> {
        return projectedRingWithStart(ring, Geodesic.normalizeLon(ring.first().lon))
    }

    private fun projectedRingWithStart(ring: List<GeoPoint>, startLon: Double): List<Pair<Double, Double>> {
        val longitudes = unwrappedLongitudes(ring, startLon)
        val latitudes = ring.map { MapCameraState.latToMercatorY(it.lat) }
        val vertices = longitudes.indices.map { index -> longitudes[index] to latitudes[index] }
        return if (vertices.size > 1 && vertices.first() == vertices.last()) vertices.dropLast(1) else vertices
    }

    private fun projectedRings(rings: List<List<GeoPoint>>): List<List<Pair<Double, Double>>> {
        val outer = projectedRing(rings.first())
        val remaining = rings.drop(1).map { ring ->
            val holeStart = Geodesic.normalizeLon(ring.first().lon)
            val anchor = outer.minByOrNull { vertex ->
                abs(MapCameraState.shortestLongitudeDelta(vertex.first, holeStart))
            } ?: return emptyList()
            projectedRingWithStart(ring, anchor.first)
        }
        return listOf(outer) + remaining
    }

    private fun unwrappedLongitudes(ring: List<GeoPoint>, startLon: Double): List<Double> {
        var previous = startLon + MapCameraState.shortestLongitudeDelta(
            startLon,
            Geodesic.normalizeLon(ring.first().lon),
        )
        val result = mutableListOf(previous)
        for (index in 1 until ring.size) {
            previous += MapCameraState.shortestLongitudeDelta(previous, ring[index].lon)
            result += previous
        }
        return result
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
    val previousCenter = center
    val previousZoom = zoom
    moveTo(frame.center, frame.zoom)
    if (center != frame.center || zoom != frame.zoom) {
        moveTo(previousCenter, previousZoom)
        return null
    }
    return frame
}
