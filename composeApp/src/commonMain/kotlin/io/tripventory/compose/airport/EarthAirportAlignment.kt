package io.tripventory.compose.airport

import io.tripventory.compose.explore.map.MapCameraState
import io.tripventory.shared.airport.RunwayCameraTransform
import io.tripventory.shared.airport.RunwayEndIdentity
import io.tripventory.shared.airport.RunwayReplayOverlay
import io.tripventory.shared.airport.RunwayScreenPoint
import io.tripventory.shared.api.AirportRunwayDto
import io.tripventory.shared.earth.EarthImageryDescriptor
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Projects runway and replay geometry onto the shared [MapCameraState] Web-Mercator camera so
 * overlays and Earth imagery tiles share one exact coordinate transform without refitting.
 */
internal class CameraRunwayTransform(private val camera: MapCameraState) : RunwayCameraTransform {
    override fun project(point: GeoPoint): RunwayScreenPoint {
        val offset = camera.project(point)
        return RunwayScreenPoint(offset.x.toDouble(), offset.y.toDouble())
    }

    /** Ground scale in screen pixels per meter at the current camera centre latitude. */
    fun pixelsPerMeter(): Double {
        val cosLat = cos(camera.center.lat * PI / 180.0).coerceAtLeast(1e-6)
        val metersPerWorld = 2.0 * PI * Geodesic.EARTH_RADIUS_M * cosLat
        return camera.worldSizePx / metersPerWorld
    }

    /** Longest round metric scale bar that fits within [maxPixels]. */
    fun scaleMeters(maxPixels: Double): Int {
        val ppm = pixelsPerMeter()
        if (!ppm.isFinite() || ppm <= 0.0) return SCALE_STEPS.first()
        return SCALE_STEPS.lastOrNull { it * ppm <= maxPixels } ?: SCALE_STEPS.first()
    }

    companion object {
        private val SCALE_STEPS = listOf(50, 100, 200, 500, 1000, 2000, 5000)
    }
}

/**
 * Computes an antimeridian-safe Web-Mercator camera target fitting every drawable runway endpoint
 * inside `[paddingPx, widthPx - paddingPx] x [paddingPx, heightPx - paddingPx]`.
 */
internal fun fitRunwayCamera(
    runways: List<AirportRunwayDto>,
    widthPx: Int,
    heightPx: Int,
    density: Float,
    paddingPx: Double,
    maxZoom: Double = MapCameraState.MAX_ZOOM,
): Pair<GeoPoint, Double>? {
    if (widthPx <= 0 || heightPx <= 0 || !density.isFinite() || density <= 0f) return null
    val availW = widthPx - 2.0 * paddingPx
    val availH = heightPx - 2.0 * paddingPx
    if (availW <= 0.0 || availH <= 0.0) return null

    val points = runways.flatMap { listOf(it.le, it.he) }.mapNotNull { end ->
        val lat = end.latitude ?: return@mapNotNull null
        val lon = end.longitude ?: return@mapNotNull null
        GeoPoint(lat, lon).takeIf { it.isValid && abs(it.lat) <= Geodesic.MAX_MERCATOR_LAT }
    }
    if (points.isEmpty()) return null

    val originLon = points.first().lon
    val relLons = points.map { Geodesic.normalizeLon(it.lon - originLon) }
    val minRelLon = relLons.min()
    val maxRelLon = relLons.max()
    val lonSpan = (maxRelLon - minRelLon).coerceAtLeast(1e-4)
    val centerLon = Geodesic.normalizeLon(originLon + (minRelLon + maxRelLon) * 0.5)

    val ys = points.map { MapCameraState.latToMercatorY(it.lat) }
    val minY = ys.min()
    val maxY = ys.max()
    val ySpan = (maxY - minY).coerceAtLeast(1e-7)
    val centerLat = MapCameraState.mercatorYToLat((minY + maxY) * 0.5)

    val baseWorldPx = MapCameraState.TILE_SIZE_DP * density.coerceAtLeast(0.5f).toDouble()
    val zoomX = log2((availW / baseWorldPx) * (360.0 / lonSpan))
    val zoomY = log2((availH / baseWorldPx) / ySpan)
    val clampedMax = maxZoom.coerceIn(MapCameraState.MIN_ZOOM, MapCameraState.MAX_ZOOM)
    val zoom = min(zoomX, zoomY).coerceIn(MapCameraState.MIN_ZOOM, clampedMax)
    return GeoPoint(centerLat, centerLon) to zoom
}

/** An independent surveyed ground control point for a runway end. */
internal data class RunwayControlPoint(
    val runwayId: String,
    val identity: RunwayEndIdentity,
    val point: GeoPoint,
    val source: String,
)

/** Geodesic residual between a published runway endpoint and its independent control point. */
internal data class RunwayEndpointResidual(
    val runwayId: String,
    val identity: RunwayEndIdentity,
    val designator: String?,
    val residualMeters: Double,
    val controlSource: String,
)

/**
 * Alignment check of runway endpoints against independent control points for the active imagery.
 * Overlays are suppressed whenever [maxResidualMeters] exceeds [uncertaintyLimitMeters].
 */
internal data class RunwayAlignmentReport(
    val residuals: List<RunwayEndpointResidual>,
    val maxResidualMeters: Double,
    val rmsResidualMeters: Double,
    val uncertaintyLimitMeters: Double,
    val suppressOverlay: Boolean,
) {
    companion object {
        fun aligned(uncertaintyLimitMeters: Double): RunwayAlignmentReport = RunwayAlignmentReport(
            residuals = emptyList(),
            maxResidualMeters = 0.0,
            rmsResidualMeters = 0.0,
            uncertaintyLimitMeters = uncertaintyLimitMeters,
            suppressOverlay = false,
        )
    }
}

private const val DEFAULT_SOURCE_UNCERTAINTY_METERS = 15.0
private const val PIXEL_UNCERTAINTY_FACTOR = 5.0
private const val METERS_PER_DEGREE_LAT = Geodesic.EARTH_RADIUS_M * PI / 180.0

/**
 * Documented positional uncertainty budget in meters for the active imagery source(s), combining
 * published runway endpoint tolerance with 5x native imagery ground sample distance.
 */
internal fun documentedSourceUncertaintyMeters(descriptors: Collection<EarthImageryDescriptor>): Double {
    if (descriptors.isEmpty()) return DEFAULT_SOURCE_UNCERTAINTY_METERS
    return descriptors.maxOf { descriptor ->
        max(DEFAULT_SOURCE_UNCERTAINTY_METERS, descriptor.nativeMetersPerPixel * PIXEL_UNCERTAINTY_FACTOR)
    }
}

/**
 * Compares published runway endpoints against independent control points and suppresses the overlay
 * when any measured residual exceeds [uncertaintyLimitMeters].
 */
internal fun evaluateRunwayAlignment(
    runways: List<AirportRunwayDto>,
    controlPoints: List<RunwayControlPoint>,
    uncertaintyLimitMeters: Double,
): RunwayAlignmentReport {
    val limit = uncertaintyLimitMeters.coerceAtLeast(0.0)
    if (runways.isEmpty() || controlPoints.isEmpty()) return RunwayAlignmentReport.aligned(limit)
    val byId = runways.associateBy { it.runwayId }
    val residuals = controlPoints.mapNotNull { control ->
        if (!control.point.isValid) return@mapNotNull null
        val runway = byId[control.runwayId] ?: return@mapNotNull null
        val end = if (control.identity == RunwayEndIdentity.LE) runway.le else runway.he
        val lat = end.latitude ?: return@mapNotNull null
        val lon = end.longitude ?: return@mapNotNull null
        val endpoint = GeoPoint(lat, lon)
        if (!endpoint.isValid) return@mapNotNull null
        RunwayEndpointResidual(
            runwayId = runway.runwayId,
            identity = control.identity,
            designator = end.designator?.takeIf { it.isNotBlank() },
            residualMeters = Geodesic.distanceMeters(endpoint, control.point),
            controlSource = control.source,
        )
    }
    if (residuals.isEmpty()) return RunwayAlignmentReport.aligned(limit)
    val maxResidual = residuals.maxOf { it.residualMeters }
    val rmsResidual = sqrt(residuals.sumOf { it.residualMeters * it.residualMeters } / residuals.size)
    return RunwayAlignmentReport(
        residuals = residuals,
        maxResidualMeters = maxResidual,
        rmsResidualMeters = rmsResidual,
        uncertaintyLimitMeters = limit,
        suppressOverlay = maxResidual > limit,
    )
}

/**
 * Synthesizes shifted control points for local synthetic misalignment verification, exercising the
 * exact same geodesic residual and suppression path as real control points.
 */
internal fun syntheticOffsetControlPoints(
    runways: List<AirportRunwayDto>,
    offsetMeters: Double,
): List<RunwayControlPoint> {
    if (!offsetMeters.isFinite() || offsetMeters <= 0.0) return emptyList()
    val deltaLat = offsetMeters / METERS_PER_DEGREE_LAT
    return runways.flatMap { runway ->
        listOf(RunwayEndIdentity.LE to runway.le, RunwayEndIdentity.HE to runway.he).mapNotNull { (id, end) ->
            val lat = end.latitude ?: return@mapNotNull null
            val lon = end.longitude ?: return@mapNotNull null
            val shiftedLat = (lat + deltaLat).coerceIn(-Geodesic.MAX_MERCATOR_LAT, Geodesic.MAX_MERCATOR_LAT)
            RunwayControlPoint(runway.runwayId, id, GeoPoint(shiftedLat, lon), "synthetic-control-point")
        }
    }
}

/** Screen-space projection of [RunwayReplayOverlay] with track gaps strictly preserved. */
internal data class ProjectedReplayOverlay(
    val segments: List<List<RunwayScreenPoint>>,
    val isolatedPoints: List<RunwayScreenPoint>,
    val gapSplitCount: Int,
    val isStale: Boolean,
)

/**
 * Projects each contiguous [RunwayReplayOverlay] segment independently onto [camera] so timestamp
 * or coordinate gaps are never bridged across segments.
 */
internal fun projectReplayOverlay(
    overlay: RunwayReplayOverlay,
    camera: RunwayCameraTransform,
): ProjectedReplayOverlay {
    val segments = overlay.segments.mapNotNull { segment ->
        val projected = segment.samples.map { camera.project(it.point) }
        projected.takeIf { it.size >= 2 }
    }
    val isolated = overlay.isolatedSamples.map { camera.project(it.point) }
    return ProjectedReplayOverlay(
        segments = segments,
        isolatedPoints = isolated,
        gapSplitCount = overlay.gapSplitCount,
        isStale = overlay.isStale,
    )
}
