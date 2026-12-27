package io.tripventory.shared.airport

import io.tripventory.shared.api.AirportRunwayDto
import io.tripventory.shared.api.AirportRunwayEndDto
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Screen-space point in the current camera's logical pixels. */
data class RunwayScreenPoint(val x: Double, val y: Double)

/**
 * Current camera transform. Markers and labels must use the same instance so they stay aligned
 * after pan, zoom or antimeridian wrap.
 */
fun interface RunwayCameraTransform {
    fun project(point: GeoPoint): RunwayScreenPoint
}

/** Physical end identity. Never a magnetic or painted designator treated as a true bearing. */
enum class RunwayEndIdentity { LE, HE }

enum class RunwayHeadingSource { TRUE_HEADING, GEODESIC_ENDPOINTS }

data class RunwayOverlayMarker(
    val identity: RunwayEndIdentity,
    val designator: String?,
    val geographic: GeoPoint,
    val position: RunwayScreenPoint,
    val label: RunwayScreenPoint
)

data class RunwayOverlayTick(
    val identity: RunwayEndIdentity,
    val geographic: GeoPoint,
    val from: RunwayScreenPoint,
    val to: RunwayScreenPoint
)

/**
 * Projected runway strip. [outline] is null when width is unknown, so the strip stays a centreline.
 * [centreline] is ordered from the selected end toward the opposite end.
 */
data class RunwayOverlayGeometry(
    val runwayId: String,
    val sourceEdition: String,
    val selected: RunwayEndIdentity,
    val headingDegrees: Double,
    val headingSource: RunwayHeadingSource,
    val start: GeoPoint,
    val end: GeoPoint,
    val centreline: List<RunwayScreenPoint>,
    val outline: List<RunwayScreenPoint>?,
    val thresholdTicks: List<RunwayOverlayTick>,
    val markers: List<RunwayOverlayMarker>
) {
    val widthKnown: Boolean get() = outline != null
}

/**
 * TV-1216: turn a validated paired runway row into camera-projected outlines and headings.
 * Missing coordinates stay missing; airport centroids are never substituted.
 */
object RunwayOverlay {
    private const val DEG_TO_RAD = PI / 180.0
    private const val RAD_TO_DEG = 180.0 / PI
    private val HELIPAD_DESIGNATOR = Regex("^H([\\d].*|[- ].+|[A-Z])?$", RegexOption.IGNORE_CASE)
    private val WATER_DESIGNATOR = Regex("^\\d{1,2}[LCR]?W$", RegexOption.IGNORE_CASE)

    fun project(
        runway: AirportRunwayDto,
        selected: RunwayEndIdentity,
        camera: RunwayCameraTransform
    ): RunwayOverlayGeometry? {
        if (!isDrawableLandRunway(runway)) return null
        val le = pointOf(runway.le) ?: return null
        val he = pointOf(runway.he) ?: return null
        val stripLength = Geodesic.distanceMeters(le, he)
        if (stripLength <= 1e-3) return null

        val start = if (selected == RunwayEndIdentity.LE) le else he
        val end = if (selected == RunwayEndIdentity.LE) he else le
        val selectedEnd = if (selected == RunwayEndIdentity.LE) runway.le else runway.he
        val heading = headingOf(selectedEnd, start, end)
        val headingSource = if (publishedHeading(selectedEnd) != null) {
            RunwayHeadingSource.TRUE_HEADING
        } else {
            RunwayHeadingSource.GEODESIC_ENDPOINTS
        }

        val startPx = camera.project(start)
        val endPx = camera.project(end)
        val width = runway.widthMeters?.takeIf { it.isFinite() && it > 0.0 }
        // Physical geometry is independent of the selected travel direction and published heading.
        val outline = width?.let { outlineOf(le, he, it, camera) }
        val ticks = listOfNotNull(
            tickOf(RunwayEndIdentity.LE, runway.le, le, he, stripLength, width, camera),
            tickOf(RunwayEndIdentity.HE, runway.he, he, le, stripLength, width, camera)
        )
        val markers = listOf(
            markerOf(RunwayEndIdentity.LE, runway.le, le, camera),
            markerOf(RunwayEndIdentity.HE, runway.he, he, camera)
        )
        return RunwayOverlayGeometry(
            runwayId = runway.runwayId,
            sourceEdition = runway.sourceEdition,
            selected = selected,
            headingDegrees = heading.degrees,
            headingSource = headingSource,
            start = start,
            end = end,
            centreline = listOf(startPx, endPx),
            outline = outline,
            thresholdTicks = ticks,
            markers = markers
        )
    }

    fun project(
        runway: AirportRunwayDto,
        selectedDesignator: String,
        camera: RunwayCameraTransform
    ): RunwayOverlayGeometry? {
        val identity = identityOf(runway, selectedDesignator) ?: return null
        return project(runway, identity, camera)
    }

    fun projectAll(
        runways: List<AirportRunwayDto>,
        selected: RunwayEndIdentity,
        camera: RunwayCameraTransform
    ): List<RunwayOverlayGeometry> = runways.mapNotNull { project(it, selected, camera) }

    fun identityOf(runway: AirportRunwayDto, designator: String): RunwayEndIdentity? {
        val wanted = designator.trim()
        if (wanted.isEmpty()) return null
        val le = runway.le.designator?.trim()
        val he = runway.he.designator?.trim()
        return when {
            le != null && le.equals(wanted, ignoreCase = true) -> RunwayEndIdentity.LE
            he != null && he.equals(wanted, ignoreCase = true) -> RunwayEndIdentity.HE
            else -> null
        }
    }

    internal fun destination(from: GeoPoint, bearingDegrees: Double, distanceMeters: Double): GeoPoint {
        if (!distanceMeters.isFinite() || abs(distanceMeters) < 1e-9) return from.normalized()
        val angular = distanceMeters / Geodesic.EARTH_RADIUS_M
        val bearing = wrapHeading(bearingDegrees) * DEG_TO_RAD
        val lat1 = from.lat * DEG_TO_RAD
        val lon1 = from.lon * DEG_TO_RAD
        val sinLat2 = sin(lat1) * cos(angular) + cos(lat1) * sin(angular) * cos(bearing)
        val lat2 = asin(sinLat2.coerceIn(-1.0, 1.0))
        val lon2 = lon1 + atan2(
            sin(bearing) * sin(angular) * cos(lat1),
            cos(angular) - sin(lat1) * sin(lat2)
        )
        return GeoPoint(lat2 * RAD_TO_DEG, Geodesic.normalizeLon(lon2 * RAD_TO_DEG))
    }

    private data class Heading(val degrees: Double)

    private fun headingOf(selectedEnd: AirportRunwayEndDto, start: GeoPoint, end: GeoPoint): Heading {
        val published = publishedHeading(selectedEnd)
        val degrees = if (published != null) wrapHeading(published) else Geodesic.initialBearingDegrees(start, end)
        return Heading(degrees)
    }

    private fun publishedHeading(end: AirportRunwayEndDto): Double? =
        end.trueHeadingDegrees?.takeIf { it.isFinite() && it >= 0.0 && it < 360.0 }

    /** Open land strips only. Water, helipads and closed rows stay undrawn even when a coordinate pair exists. */
    internal fun isDrawableLandRunway(runway: AirportRunwayDto): Boolean {
        if (runway.closed == true) return false
        val kind = runway.kind?.trim().orEmpty()
        if (kind.isNotEmpty() && !kind.equals(AirportRunwayDto.LAND_RUNWAY_KIND, ignoreCase = true)) return false
        if (isWaterSurface(runway.surface) || isHelipadSurface(runway.surface)) return false
        if (isHelipadDesignator(runway.le.designator) || isHelipadDesignator(runway.he.designator)) return false
        if (isWaterDesignator(runway.le.designator) || isWaterDesignator(runway.he.designator)) return false
        return true
    }

    private fun isWaterSurface(surface: String?): Boolean {
        val tokens = surfaceTokens(surface)
        return tokens.any { it == "WATER" || it == "WAT" }
    }

    private fun isHelipadSurface(surface: String?): Boolean {
        val tokens = surfaceTokens(surface)
        return tokens.any { it == "HELIPAD" || it == "HELI" }
    }

    private fun surfaceTokens(surface: String?): List<String> =
        surface?.uppercase()?.split(',', '/', ';', ' ', '-')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()

    private fun isHelipadDesignator(designator: String?): Boolean =
        designator?.trim()?.let(HELIPAD_DESIGNATOR::matches) == true

    private fun isWaterDesignator(designator: String?): Boolean =
        designator?.trim()?.let(WATER_DESIGNATOR::matches) == true

    private fun outlineOf(
        start: GeoPoint,
        end: GeoPoint,
        widthMeters: Double,
        camera: RunwayCameraTransform
    ): List<RunwayScreenPoint> {
        val half = widthMeters * 0.5
        val startBearing = Geodesic.initialBearingDegrees(start, end)
        val endBearing = wrapHeading(Geodesic.initialBearingDegrees(end, start) + 180.0)
        val corners = listOf(
            destination(start, wrapHeading(startBearing - 90.0), half),
            destination(end, wrapHeading(endBearing - 90.0), half),
            destination(end, wrapHeading(endBearing + 90.0), half),
            destination(start, wrapHeading(startBearing + 90.0), half)
        )
        return corners.map(camera::project)
    }

    private fun tickOf(
        identity: RunwayEndIdentity,
        end: AirportRunwayEndDto,
        physical: GeoPoint,
        opposite: GeoPoint,
        stripLength: Double,
        widthMeters: Double?,
        camera: RunwayCameraTransform
    ): RunwayOverlayTick? {
        // Missing (including sanitized corrupt input) is unknown, not a measured zero.
        val displaced = end.displacedThresholdMeters ?: return null
        if (!displaced.isFinite() || displaced < 0.0 || displaced >= stripLength) return null
        val axis = Geodesic.initialBearingDegrees(physical, opposite)
        val threshold = destination(physical, axis, displaced)
        val travel = Geodesic.initialBearingDegrees(threshold, opposite)
        val half = widthMeters?.let { it * 0.5 }
        val from = if (half != null) destination(threshold, wrapHeading(travel - 90.0), half) else threshold
        val to = if (half != null) destination(threshold, wrapHeading(travel + 90.0), half) else threshold
        return RunwayOverlayTick(
            identity = identity,
            geographic = threshold,
            from = camera.project(from),
            to = camera.project(to)
        )
    }

    private fun markerOf(
        identity: RunwayEndIdentity,
        end: AirportRunwayEndDto,
        geographic: GeoPoint,
        camera: RunwayCameraTransform
    ): RunwayOverlayMarker {
        val projected = camera.project(geographic)
        return RunwayOverlayMarker(
            identity = identity,
            designator = end.designator,
            geographic = geographic,
            position = projected,
            label = projected
        )
    }

    private fun pointOf(end: AirportRunwayEndDto): GeoPoint? {
        val lat = end.latitude ?: return null
        val lon = end.longitude ?: return null
        val point = GeoPoint(lat, lon)
        return if (point.isValid) point.normalized() else null
    }

    private fun wrapHeading(degrees: Double): Double {
        val wrapped = (degrees % 360.0 + 360.0) % 360.0
        return if (wrapped >= 360.0) 0.0 else wrapped
    }
}

internal fun RunwayScreenPoint.distanceTo(other: RunwayScreenPoint): Double = hypot(x - other.x, y - other.y)
