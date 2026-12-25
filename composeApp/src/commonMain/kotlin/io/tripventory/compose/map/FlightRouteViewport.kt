package io.tripventory.compose.map

import io.tripventory.shared.domain.GeoCoordinate
import kotlin.math.min

/** Zoom and translation that frame a set of points inside a viewport, for the single-flight map. */
internal data class FlightRouteViewport(val zoom: Float, val translateX: Float, val translateY: Float) {
    companion object {
        private const val MAX_ZOOM = 40f
        private const val FILL = 0.62f

        /** The world is drawn [viewportWidth] wide and [viewportWidth] / aspect tall before zoom. */
        fun fit(points: List<GeoCoordinate>, viewportWidth: Float, viewportHeight: Float): FlightRouteViewport {
            return fitProjected(points.map { WorldMapProjection.project(it.longitude, it.latitude) }, viewportWidth, viewportHeight)
        }

        /** Same framing for points already projected to normalized map coordinates (may lie past 0..1 for a route over the antimeridian). */
        fun fitProjected(projected: List<Pair<Float, Float>>, viewportWidth: Float, viewportHeight: Float, maxZoom: Float = MAX_ZOOM): FlightRouteViewport {
            if (projected.isEmpty() || viewportWidth <= 0f || viewportHeight <= 0f) return FlightRouteViewport(1f, 0f, 0f)
            val baseW = viewportWidth
            val baseH = viewportWidth / WorldMapProjection.ASPECT_RATIO
            val minX = projected.minOf { it.first } * baseW
            val maxX = projected.maxOf { it.first } * baseW
            val minY = projected.minOf { it.second } * baseH
            val maxY = projected.maxOf { it.second } * baseH
            // A neighbourhood can span less than one pixel on the unzoomed world.
            // A zero-width axis imposes no constraint. The caller's zoom cap still bounds a lone point.
            fun axisZoom(size: Float, span: Float): Float = if (span > 0f) size * FILL / span else maxZoom
            val zoom = min(axisZoom(viewportWidth, maxX - minX), axisZoom(viewportHeight, maxY - minY))
                .coerceIn(1f, maxZoom)
            val centerX = (minX + maxX) / 2f
            val centerY = (minY + maxY) / 2f
            return FlightRouteViewport(zoom, viewportWidth / 2f - centerX * zoom, viewportHeight / 2f - centerY * zoom)
        }
    }
}

/** Keep the point in the centre of the unobstructed area fixed while zooming. */
internal fun FlightRouteViewport.adjusted(
    factor: Float, pan: androidx.compose.ui.geometry.Offset, width: Float, height: Float, safeHeight: Float,
): FlightRouteViewport {
    val next = (zoom * factor).coerceIn(1f, 80f)
    fun axis(old: Float, centre: Float, delta: Float, extent: Float, window: Float): Float {
        val translated = centre + (old - centre) * (next / zoom) + delta
        // At world scale a letterboxed axis stays centred.
        return if (extent <= window) (window - extent) / 2 else translated.coerceIn(window - extent, 0f)
    }
    return FlightRouteViewport(next,
        axis(translateX, width / 2, pan.x, width * next, width),
        axis(translateY, safeHeight / 2, pan.y, width * next / WorldMapProjection.ASPECT_RATIO, height))
}
