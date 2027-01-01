package io.tripventory.compose.explore.map

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.tripventory.shared.explore.GeoBounds
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sinh
import kotlin.math.tan

/** Keyboard camera actions supported by [ExploreMap]. */
enum class MapKeyboardAction {
    PAN_UP,
    PAN_DOWN,
    PAN_LEFT,
    PAN_RIGHT,
    ZOOM_IN,
    ZOOM_OUT,
}

/**
 * Shared Web-Mercator camera state for [ExploreMap] (`EXPLORE_ARCHITECTURE.md#map-surface`).
 *
 * Always north-up with zero tilt, continuous horizontal world wrap across ±180°, and zoom
 * clamped to `[MIN_ZOOM, MAX_ZOOM]` (`1.0..18.0`).
 */
@Stable
class MapCameraState(
    center: GeoPoint = DEFAULT_CENTER,
    zoom: Double = DEFAULT_ZOOM,
    private val preventRepeatedWorld: Boolean = false,
) {
    var center: GeoPoint by mutableStateOf(clampCenter(center))
        private set

    var zoom: Double by mutableDoubleStateOf(clampZoom(zoom))
        private set

    var viewportSize: IntSize by mutableStateOf(IntSize.Zero)
        private set

    var density: Float by mutableFloatStateOf(1f)
        private set

    /** True while another basemap hides the offline atlas completely, so the atlas need not read its detailed tiles. */
    var covered: Boolean by mutableStateOf(false)
        internal set

    /** Embedded overview maps must never display more than one horizontal world. */
    val minimumZoom: Double
        get() = if (preventRepeatedWorld && viewportSize.width > 0) {
            max(MIN_ZOOM, log2(viewportSize.width / (TILE_SIZE_DP * density.coerceAtLeast(0.5f)))).coerceAtMost(MAX_ZOOM)
        } else MIN_ZOOM

    private fun clampCameraZoom(value: Double): Double = clampZoom(value).coerceAtLeast(minimumZoom)

    /** Floor integer zoom bucket in `[1, 18]` matching Web-Mercator tile/cluster zoom levels. */
    val integerZoom: Int
        get() = floor(zoom).toInt().coerceIn(MIN_ZOOM.toInt(), MAX_ZOOM.toInt())

    /** Full Web-Mercator world width/height in screen pixels at the current [zoom] and [density]. */
    val worldSizePx: Double
        get() = TILE_SIZE_DP * density.coerceAtLeast(0.5f).toDouble() * 2.0.pow(zoom)

    /** Center of the viewport in local pixel coordinates. */
    val viewportCenter: Offset
        get() = Offset(viewportSize.width * 0.5f, viewportSize.height * 0.5f)

    /** Updates the measured viewport dimensions and display density. */
    fun updateViewport(size: IntSize, density: Float = this.density) {
        val wasAtOverviewZoom = preventRepeatedWorld && abs(zoom - minimumZoom) < 1e-6
        if (size.width >= 0 && size.height >= 0) {
            viewportSize = size
        }
        if (density.isFinite() && density > 0f) {
            this.density = density
        }
        // A wider viewport may require a higher minimum zoom to avoid repeated land without markers.
        zoom = if (wasAtOverviewZoom) minimumZoom else clampCameraZoom(zoom)
        // Re-apply vertical clamp if the viewport height changed.
        if (viewportSize.height > 0) {
            center = clampCenterForViewport(center, zoom)
        }
    }

    /**
     * Projects [p] into viewport pixel coordinates using the shortest horizontal wrap relative
     * to the current [center].
     */
    fun project(p: GeoPoint): Offset = projectAt(
        p, worldSizePx, lonToMercatorX(center.lon), latToMercatorY(center.lat),
        viewportSize.width * 0.5, viewportSize.height * 0.5
    )

    /** Captures the current camera once for a synchronous batch of point projections. */
    internal fun projector(): (GeoPoint) -> Offset {
        val world = worldSizePx
        val cx = lonToMercatorX(center.lon)
        val cy = latToMercatorY(center.lat)
        val viewport = viewportSize
        val halfWidth = viewport.width * 0.5
        val halfHeight = viewport.height * 0.5
        return { point -> projectAt(point, world, cx, cy, halfWidth, halfHeight) }
    }

    private fun projectAt(
        point: GeoPoint,
        world: Double,
        cx: Double,
        cy: Double,
        halfWidth: Double,
        halfHeight: Double,
    ): Offset {
        val px = lonToMercatorX(Geodesic.normalizeLon(point.lon))
        val py = latToMercatorY(point.lat)
        var dx = px - cx
        if (dx > 0.5) dx -= 1.0
        else if (dx < -0.5) dx += 1.0
        return Offset((halfWidth + dx * world).toFloat(), (halfHeight + (py - cy) * world).toFloat())
    }

    /**
     * Projects [p] onto a specific horizontal world copy (`0` = primary copy, `-1` = west copy,
     * `+1` = east copy) relative to the current camera.
     */
    fun projectWorldCopy(p: GeoPoint, copyOffset: Int): Offset {
        val base = project(p)
        if (copyOffset == 0) return base
        return Offset(base.x + (copyOffset * worldSizePx).toFloat(), base.y)
    }

    /** Unprojects viewport pixel offset [o] back to WGS-84 `(lat, lon)` with normalized longitude. */
    fun unproject(o: Offset): GeoPoint {
        val world = worldSizePx
        val cy = latToMercatorY(center.lat)
        val dx = (o.x.toDouble() - viewportSize.width * 0.5) / world
        val dy = (o.y.toDouble() - viewportSize.height * 0.5) / world
        val lon = Geodesic.normalizeLon(center.lon + dx * 360.0)
        val lat = mercatorYToLat(cy + dy)
        return GeoPoint(lat, lon)
    }

    /**
     * Geographic bounding box currently visible in the viewport.
     *
     * Crosses the antimeridian (`west > east`) naturally when the viewport straddles ±180°.
     */
    val visibleBounds: GeoBounds
        get() {
            val w = viewportSize.width
            val h = viewportSize.height
            if (w <= 0 || h <= 0) return GeoBounds.WORLD
            val world = worldSizePx
            val cy = latToMercatorY(center.lat)
            val halfH = (h * 0.5) / world
            val north = mercatorYToLat((cy - halfH).coerceAtLeast(0.0))
            val south = mercatorYToLat((cy + halfH).coerceAtMost(1.0))

            val lonSpan = (w.toDouble() / world) * 360.0
            return if (lonSpan >= 360.0 - 1e-6) {
                GeoBounds(south = south, west = -180.0, north = north, east = 180.0)
            } else {
                val west = Geodesic.normalizeLon(center.lon - lonSpan * 0.5)
                val east = Geodesic.normalizeLon(center.lon + lonSpan * 0.5)
                GeoBounds(south = south, west = west, north = north, east = east)
            }
        }

    /** Immediately moves the camera to [center] and [zoom], clamping to valid bounds. */
    fun moveTo(center: GeoPoint, zoom: Double = this.zoom) {
        val nextZoom = clampCameraZoom(zoom)
        this.zoom = nextZoom
        this.center = clampCenterForViewport(center, nextZoom)
    }

    /**
     * Smoothly animates the camera to [center] and [zoom] along the shortest horizontal path
     * across the antimeridian. When [durationMs] <= 0, jumps immediately.
     */
    suspend fun animateTo(
        center: GeoPoint,
        zoom: Double = this.zoom,
        durationMs: Int = DEFAULT_ANIMATION_MS,
    ) {
        val targetZoom = clampCameraZoom(zoom)
        val targetCenter = clampCenterForViewport(center, targetZoom)
        if (durationMs <= 0) {
            this.zoom = targetZoom
            this.center = targetCenter
            return
        }
        val startZoom = this.zoom
        val startLat = this.center.lat
        val startLon = this.center.lon
        val deltaLon = shortestLongitudeDelta(startLon, targetCenter.lon)
        val startMy = latToMercatorY(startLat)
        val targetMy = latToMercatorY(targetCenter.lat)

        animate(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = tween(durationMillis = durationMs, easing = FastOutSlowInEasing),
        ) { t, _ ->
            val f = t.toDouble()
            val curZoom = clampCameraZoom(startZoom + (targetZoom - startZoom) * f)
            val curLon = Geodesic.normalizeLon(startLon + deltaLon * f)
            val curLat = mercatorYToLat(startMy + (targetMy - startMy) * f)
            this.zoom = curZoom
            this.center = clampCenterForViewport(GeoPoint(curLat, curLon), curZoom)
        }
    }

    /**
     * Pans the camera by a screen-space drag delta [deltaPx] (dragging right shifts the map right,
     * moving the camera center west; dragging down moves the camera center north).
     */
    fun panBy(deltaPx: Offset) {
        if (deltaPx == Offset.Zero) return
        val world = worldSizePx
        val cy = latToMercatorY(center.lat)
        val newLon = Geodesic.normalizeLon(center.lon - (deltaPx.x.toDouble() / world) * 360.0)
        val newMy = cy - (deltaPx.y.toDouble() / world)
        val newLat = mercatorYToLat(newMy)
        center = clampCenterForViewport(GeoPoint(newLat, newLon), zoom)
    }

    /**
     * Scales zoom by [zoomFactor] around [focalPoint], keeping the geographic coordinate under
     * [focalPoint] pinned to the same screen position.
     */
    fun zoomBy(zoomFactor: Double, focalPoint: Offset = viewportCenter): Boolean {
        if (!zoomFactor.isFinite() || zoomFactor <= 0.0) return false
        return zoomTo(zoom + log2(zoomFactor), focalPoint)
    }

    /**
     * Sets zoom to [targetZoom] (clamped to `1.0..18.0`) while anchoring [focalPoint].
     * Returns `true` when the camera zoom actually changed.
     */
    fun zoomTo(targetZoom: Double, focalPoint: Offset = viewportCenter): Boolean {
        val nextZoom = clampCameraZoom(targetZoom)
        if (abs(nextZoom - zoom) < 1e-9) return false
        val w = viewportSize.width
        val h = viewportSize.height
        if (w <= 0 || h <= 0) {
            zoom = nextZoom
            return true
        }
        val anchor = unproject(focalPoint)
        val nextWorld = TILE_SIZE_DP * density.coerceAtLeast(0.5f).toDouble() * 2.0.pow(nextZoom)
        val dxNorm = (focalPoint.x.toDouble() - w * 0.5) / nextWorld
        val dyNorm = (focalPoint.y.toDouble() - h * 0.5) / nextWorld
        val newLon = Geodesic.normalizeLon(anchor.lon - dxNorm * 360.0)
        val newMy = latToMercatorY(anchor.lat) - dyNorm
        val newLat = mercatorYToLat(newMy)
        zoom = nextZoom
        center = clampCenterForViewport(GeoPoint(newLat, newLon), nextZoom)
        return true
    }

    /**
     * Fits [bounds] into the viewport with [padding] on every edge. Handles antimeridian-crossing
     * bounds (`west > east`) seamlessly by computing the shortest eastward span.
     */
    fun fit(bounds: GeoBounds, padding: Dp = 24.dp) {
        val south = bounds.south.coerceIn(-Geodesic.MAX_MERCATOR_LAT, Geodesic.MAX_MERCATOR_LAT)
        val north = bounds.north.coerceIn(-Geodesic.MAX_MERCATOR_LAT, Geodesic.MAX_MERCATOR_LAT)
        val minLat = min(south, north)
        val maxLat = max(south, north)

        val lonSpan = if (bounds.west <= bounds.east) {
            (bounds.east - bounds.west).coerceIn(0.0, 360.0)
        } else {
            ((180.0 - bounds.west) + (bounds.east + 180.0)).coerceIn(0.0, 360.0)
        }
        val centerLon = Geodesic.normalizeLon(bounds.west + lonSpan * 0.5)

        val northY = latToMercatorY(maxLat)
        val southY = latToMercatorY(minLat)
        val ySpan = abs(southY - northY)
        val centerLat = mercatorYToLat((northY + southY) * 0.5)

        val w = viewportSize.width
        val h = viewportSize.height
        if (w <= 0 || h <= 0) {
            moveTo(GeoPoint(centerLat, centerLon), zoom)
            return
        }

        val padPx = (padding.value.coerceAtLeast(0f) * density.coerceAtLeast(0.5f)).toDouble()
        val availW = (w.toDouble() - 2.0 * padPx).coerceAtLeast(1.0)
        val availH = (h.toDouble() - 2.0 * padPx).coerceAtLeast(1.0)
        val baseWorldPx = TILE_SIZE_DP * density.coerceAtLeast(0.5f).toDouble()

        val targetZoom = if (lonSpan < 1e-6 && ySpan < 1e-6) {
            clampZoom(max(zoom, SINGLE_POINT_FIT_ZOOM))
        } else {
            val zoomX = if (lonSpan > 1e-9) log2((availW / baseWorldPx) * (360.0 / lonSpan)) else MAX_ZOOM
            val zoomY = if (ySpan > 1e-9) log2((availH / baseWorldPx) / ySpan) else MAX_ZOOM
            clampZoom(min(zoomX, zoomY))
        }
        moveTo(GeoPoint(centerLat, centerLon), targetZoom)
    }

    /** Applies a mouse/trackpad scroll wheel delta (`< 0` zooms in, `> 0` zooms out) around [pointer]. */
    fun applyWheelScroll(scrollDeltaY: Float, pointer: Offset = viewportCenter): Boolean {
        if (!scrollDeltaY.isFinite() || scrollDeltaY == 0f) return false
        val clampedDelta = scrollDeltaY.coerceIn(-3f, 3f).toDouble()
        val zoomDelta = -clampedDelta * WHEEL_ZOOM_STEP
        return zoomTo(zoom + zoomDelta, pointer)
    }

    /** Applies a keyboard pan or zoom action. Returns `true` when the camera moved or zoomed. */
    fun applyKeyboardAction(action: MapKeyboardAction): Boolean {
        val panStepX = max(viewportSize.width * KEYBOARD_PAN_FRACTION, MIN_KEYBOARD_PAN_PX)
        val panStepY = max(viewportSize.height * KEYBOARD_PAN_FRACTION, MIN_KEYBOARD_PAN_PX)
        return when (action) {
            MapKeyboardAction.PAN_UP -> {
                val before = center
                panBy(Offset(0f, panStepY))
                center != before
            }
            MapKeyboardAction.PAN_DOWN -> {
                val before = center
                panBy(Offset(0f, -panStepY))
                center != before
            }
            MapKeyboardAction.PAN_LEFT -> {
                val before = center
                panBy(Offset(panStepX, 0f))
                center != before
            }
            MapKeyboardAction.PAN_RIGHT -> {
                val before = center
                panBy(Offset(-panStepX, 0f))
                center != before
            }
            MapKeyboardAction.ZOOM_IN -> zoomTo(zoom + KEYBOARD_ZOOM_STEP, viewportCenter)
            MapKeyboardAction.ZOOM_OUT -> zoomTo(zoom - KEYBOARD_ZOOM_STEP, viewportCenter)
        }
    }

    private fun clampCenterForViewport(point: GeoPoint, targetZoom: Double): GeoPoint =
        clampCenterForViewport(point, targetZoom, viewportSize.height, density)

    companion object {
        const val MIN_ZOOM: Double = 1.0
        const val MAX_ZOOM: Double = 18.0
        const val DEFAULT_ZOOM: Double = 2.0
        const val TILE_SIZE_DP: Double = 256.0
        const val DEFAULT_ANIMATION_MS: Int = 260
        internal const val SINGLE_POINT_FIT_ZOOM: Double = 14.0
        private const val WHEEL_ZOOM_STEP: Double = 0.35
        private const val KEYBOARD_ZOOM_STEP: Double = 1.0
        private const val KEYBOARD_PAN_FRACTION: Float = 0.2f
        private const val MIN_KEYBOARD_PAN_PX: Float = 48f

        val DEFAULT_CENTER: GeoPoint = GeoPoint(20.0, 0.0)

        fun clampZoom(zoom: Double): Double =
            if (zoom.isFinite()) zoom.coerceIn(MIN_ZOOM, MAX_ZOOM) else DEFAULT_ZOOM

        fun clampCenter(point: GeoPoint): GeoPoint {
            val lat = if (point.lat.isFinite()) {
                point.lat.coerceIn(-Geodesic.MAX_MERCATOR_LAT, Geodesic.MAX_MERCATOR_LAT)
            } else {
                0.0
            }
            val lon = if (point.lon.isFinite()) Geodesic.normalizeLon(point.lon) else 0.0
            return GeoPoint(lat, lon)
        }

        /** Pure camera constraint shared with sight framing; does not change camera state. */
        internal fun clampCenterForViewport(
            point: GeoPoint,
            targetZoom: Double,
            viewportHeightPx: Int,
            density: Float,
        ): GeoPoint {
            val clamped = clampCenter(point)
            val h = viewportHeightPx
            if (h <= 0) return clamped
            val world = TILE_SIZE_DP * density.coerceAtLeast(0.5f).toDouble() * 2.0.pow(targetZoom)
            val halfH = (h * 0.5) / world
            val my = latToMercatorY(clamped.lat)
            val clampedMy = if (halfH >= 0.5) {
                0.5
            } else {
                my.coerceIn(halfH, 1.0 - halfH)
            }
            // Do not introduce round-trip projection drift when the input is already in bounds.
            return if (clampedMy == my) clamped else GeoPoint(mercatorYToLat(clampedMy), clamped.lon)
        }

        /** Shortest signed longitude delta in `[-180.0, 180.0]` from [fromLon] to [toLon]. */
        fun shortestLongitudeDelta(fromLon: Double, toLon: Double): Double {
            var delta = Geodesic.normalizeLon(toLon) - Geodesic.normalizeLon(fromLon)
            if (delta > 180.0) delta -= 360.0
            else if (delta < -180.0) delta += 360.0
            return delta
        }

        /** Normalized Web-Mercator X in `[0.0, 1.0]` for [lon] in `[-180.0, 180.0]`. */
        fun lonToMercatorX(lon: Double): Double = (lon + 180.0) / 360.0

        /** Normalized Web-Mercator Y in `[0.0, 1.0]` for [lat] clamped to `±MAX_MERCATOR_LAT`. */
        fun latToMercatorY(lat: Double): Double {
            val clamped = lat.coerceIn(-Geodesic.MAX_MERCATOR_LAT, Geodesic.MAX_MERCATOR_LAT)
            val rad = clamped * (PI / 180.0)
            return ((1.0 - ln(tan(rad) + 1.0 / cos(rad)) / PI) * 0.5).coerceIn(0.0, 1.0)
        }

        /** Inverse Web-Mercator Y `[0.0, 1.0]` back to latitude in degrees. */
        fun mercatorYToLat(my: Double): Double {
            val clamped = my.coerceIn(0.0, 1.0)
            val n = PI * (1.0 - 2.0 * clamped)
            return atan(sinh(n)) * (180.0 / PI)
        }
    }
}

/**
 * Coordinates `onSettled(visibleBounds, integerZoom)` delivery so that:
 * - Panning frames during a gesture never fire per-frame queries.
 * - Crossing an integer zoom boundary fires `onSettled` once for the new integer zoom.
 * - Ending a gesture (drag, fling, pinch, double-tap, two-finger tap, wheel, keyboard) fires
 *   `onSettled` once if the camera moved since the last settle.
 */
internal class MapSettleTracker {
    private var initialized: Boolean = false
    private var lastSettledBounds: GeoBounds? = null
    private var lastSettledZoom: Int = Int.MIN_VALUE

    /**
     * Called on camera changes while an interactive gesture is in progress.
     * Fires [onSettled] only when [integerZoom] changes.
     */
    fun onInteractionFrame(
        bounds: GeoBounds,
        integerZoom: Int,
        onSettled: (GeoBounds, Int) -> Unit,
    ) {
        if (!initialized) {
            initialized = true
            lastSettledBounds = bounds
            lastSettledZoom = integerZoom
            return
        }
        if (integerZoom != lastSettledZoom) {
            lastSettledBounds = bounds
            lastSettledZoom = integerZoom
            onSettled(bounds, integerZoom)
        }
    }

    /**
     * Called once when a gesture or discrete camera action finishes.
     * Fires [onSettled] at most once if the viewport or integer zoom differs from the last settle.
     */
    fun onGestureEnd(
        bounds: GeoBounds,
        integerZoom: Int,
        onSettled: (GeoBounds, Int) -> Unit,
    ) {
        if (initialized && bounds == lastSettledBounds && integerZoom == lastSettledZoom) {
            return
        }
        initialized = true
        lastSettledBounds = bounds
        lastSettledZoom = integerZoom
        onSettled(bounds, integerZoom)
    }

    /** Records the initial laid-out viewport without firing a redundant settle on idle mount. */
    fun seedInitial(bounds: GeoBounds, integerZoom: Int) {
        if (!initialized) {
            initialized = true
            lastSettledBounds = bounds
            lastSettledZoom = integerZoom
        }
    }
}

@Composable
fun rememberMapCameraState(
    center: GeoPoint = MapCameraState.DEFAULT_CENTER,
    zoom: Double = MapCameraState.DEFAULT_ZOOM,
): MapCameraState = remember { MapCameraState(center = center, zoom = zoom) }
