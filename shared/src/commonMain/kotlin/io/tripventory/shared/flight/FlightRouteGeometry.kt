package io.tripventory.shared.flight

import io.tripventory.shared.domain.GeoCoordinate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Great-circle geometry for the flight route map. Pure and offline; the renderer only projects the points.
 * The line is the shortest path between two airports. It is a drawing aid, not the flown track, and says nothing about
 * what lies beneath it: an overflown country is never a visit (domain rule 6).
 */
object FlightRouteGeometry {
    const val MIN_STEPS = 24

    /** Points of the great circle from [origin] to [destination], at most [maxStepDegrees] apart, endpoints exact. */
    fun greatCircle(origin: GeoCoordinate, destination: GeoCoordinate, maxStepDegrees: Double = 2.0, minSteps: Int = MIN_STEPS): List<GeoCoordinate> {
        require(maxStepDegrees > 0.0) { "Step must be positive" }
        val a = unit(origin)
        val b = unit(destination)
        val angle = acos(min(1.0, max(-1.0, a[0] * b[0] + a[1] * b[1] + a[2] * b[2])))
        if (angle < 1e-9) return listOf(origin)
        // Antipodal airports have no unique great circle; a straight line between them is as good as any.
        if (PI - angle < 1e-6) return listOf(origin, destination)
        // Even a short hop gets enough points to render as a smooth arc rather than a two-point chord.
        val steps = max(minSteps, ceil(angle * 180.0 / PI / maxStepDegrees).toInt())
        val sinAngle = sin(angle)
        return (0..steps).map { i ->
            when (i) {
                0 -> origin
                steps -> destination
                else -> {
                    val f = i.toDouble() / steps
                    val wa = sin((1 - f) * angle) / sinAngle
                    val wb = sin(f * angle) / sinAngle
                    val x = wa * a[0] + wb * b[0]
                    val y = wa * a[1] + wb * b[1]
                    val z = wa * a[2] + wb * b[2]
                    GeoCoordinate(radiansToDegrees(atan2(z, sqrt(x * x + y * y))), radiansToDegrees(atan2(y, x)))
                }
            }
        }
    }

    /**
     * The same path cut wherever it crosses the antimeridian (longitude ±180), so a flat map never draws a line across the
     * whole world. Each piece stays inside [-180, 180]; neighbouring pieces meet at the crossing latitude on both edges.
     */
    fun segments(origin: GeoCoordinate, destination: GeoCoordinate, maxStepDegrees: Double = 2.0): List<List<GeoCoordinate>> {
        return split(greatCircle(origin, destination, maxStepDegrees))
    }

    internal fun split(points: List<GeoCoordinate>): List<List<GeoCoordinate>> {
        val result = mutableListOf<MutableList<GeoCoordinate>>()
        var current = mutableListOf(points.first())
        for (i in 1 until points.size) {
            val previous = points[i - 1]
            val next = points[i]
            if (abs(next.longitude - previous.longitude) > 180.0) {
                val eastward = previous.longitude > 0.0 // +170 -> -170 means moving east across +180
                val unwrapped = if (eastward) next.longitude + 360.0 else next.longitude - 360.0
                val edge = if (eastward) 180.0 else -180.0
                val t = if (unwrapped == previous.longitude) 0.0 else (edge - previous.longitude) / (unwrapped - previous.longitude)
                val latitude = previous.latitude + t * (next.latitude - previous.latitude)
                current.add(GeoCoordinate(latitude, edge))
                result.add(current)
                current = mutableListOf(GeoCoordinate(latitude, -edge))
            }
            current.add(next)
        }
        result.add(current)
        return result
    }

    private fun radiansToDegrees(radians: Double): Double = radians * 180.0 / PI

    private fun unit(c: GeoCoordinate): DoubleArray {
        val lat = c.latitude * PI / 180.0
        val lon = c.longitude * PI / 180.0
        return doubleArrayOf(cos(lat) * cos(lon), cos(lat) * sin(lon), sin(lat))
    }

}

/** How a route is drawn: completed solid, planned dashed, unconfirmed dotted. Cancelled flights are not drawn. */
enum class FlightRouteStyle { UNCONFIRMED, PLANNED, COMPLETED } // draw order: later entries are drawn on top

/** A flight reduced to what the map needs. For a diverted flight the line goes to [actualDestinationIata] when known. */
data class FlightRouteInput(
    val status: String,
    val originIata: String,
    val destinationIata: String,
    val actualDestinationIata: String? = null,
    /** Calendar year of the departure (see [FlightYear]); null when unknown, which only a map of all years still draws. */
    val departureYear: Int? = null,
    val departureDate: kotlinx.datetime.LocalDate? = null,
    val operatorCode: String? = null,
    val departureSpanEnd: kotlinx.datetime.LocalDate? = null
)

data class FlightRoute(
    val originIata: String,
    val destinationIata: String,
    val style: FlightRouteStyle,
    val flightCount: Int,
    val segments: List<List<GeoCoordinate>>
)

data class FlightRouteMap(
    val routes: List<FlightRoute>,
    /** Endpoints of the drawn routes; these are labels for the lines, never a record of visits. */
    val airports: Map<String, GeoCoordinate>,
    /** Flights that would be drawn but have an airport without coordinates. */
    val unplottableFlights: Int,
    /** Human-readable airport labels by IATA code, used by route popups; a missing entry falls back to the code. */
    val airportLabels: Map<String, String> = emptyMap(),
    /** Flights omitted because no route estimate clears a closed-airspace envelope. */
    val airspaceOmittedFlights: Int = 0,
    /** True when drawable flights exist but the offline airspace model failed to load. */
    val airspaceUnavailable: Boolean = false
)

/** Estimates of one drawing, worked out once per pair of airports and policy. Every surface that draws flights shares this rule. */
internal class FlightRoutePredictions(private val airspace: FlightAirspace?) {
    private val known = mutableMapOf<Triple<String, String, FlightAirspace.Profile>, List<GeoCoordinate>?>()

    /** Runs from the alphabetically first airport. Null allows a direct line; an empty path means that no route may be drawn. */
    fun canonicalPath(flight: FlightRouteInput, origin: String, destination: String, from: GeoCoordinate, to: GeoCoordinate): List<GeoCoordinate>? {
        val model = airspace ?: return null
        val reversed = origin > destination
        val profile = model.profile(flight, from, to, reversed)
        val key = if (reversed) Triple(destination, origin, profile) else Triple(origin, destination, profile)
        if (key !in known) known[key] = if (reversed) model.predict(to, from, profile) else model.predict(from, to, profile)
        return known[key]
    }
}

object FlightRouteMapBuilder {
    /**
     * Builds the map of [flights]; with a [year], only flights that departed in that calendar year are drawn or counted; with
     * [throughYear] (the Overview Era scrubber), only flights that departed in that year or earlier (an undated one belongs to all time).
     * When [airspaceUnavailable] is true, drawable flights are withheld instead of falling back across closed airspace.
     */
    fun build(
        flights: List<FlightRouteInput>,
        labelOf: (String) -> String? = { null },
        year: Int? = null,
        throughYear: Int? = null,
        airspace: FlightAirspace? = null,
        airspaceUnavailable: Boolean = false,
        /** Overview month or custom range: the whole recorded departure span must lie inside these local days. */
        departureWithin: ClosedRange<kotlinx.datetime.LocalDate>? = null,
        coordinateOf: (String) -> GeoCoordinate?
    ): FlightRouteMap {
        data class Key(val a: String, val b: String, val style: FlightRouteStyle)
        val predictions = FlightRoutePredictions(airspace)
        val routes = linkedMapOf<Pair<Key, List<GeoCoordinate>?>, FlightRoute>()
        var unplottable = 0
        var airspaceOmitted = 0
        var withheld = 0
        for (flight in flights) {
            if (year != null && flight.departureYear != year) continue
            if (throughYear != null && (flight.departureYear ?: continue) > throughYear) continue
            if (departureWithin != null) {
                val start = flight.departureDate ?: continue
                if (start < departureWithin.start || (flight.departureSpanEnd ?: start) > departureWithin.endInclusive) continue
            }
            val style = when (flight.status) {
                "COMPLETED", "DIVERTED" -> FlightRouteStyle.COMPLETED
                "PLANNED" -> FlightRouteStyle.PLANNED
                "UNCONFIRMED" -> FlightRouteStyle.UNCONFIRMED
                else -> continue
            }
            val origin = flight.originIata.trim().uppercase()
            val destination = (if (flight.status == "DIVERTED") flight.actualDestinationIata ?: flight.destinationIata else flight.destinationIata)
                .trim().uppercase()
            if (origin == destination) continue
            val from = coordinateOf(origin)
            val to = coordinateOf(destination)
            if (from == null || to == null) {
                unplottable++
                continue
            }
            if (airspaceUnavailable) {
                withheld++
                continue
            }
            // Predict once per policy and pair. Merge identical paths even across eras and operators.
            val key = Key(minOf(origin, destination), maxOf(origin, destination), style)
            val path = predictions.canonicalPath(flight, origin, destination, from, to)
            // Null allows a direct estimate. An empty path means no drawable route.
            if (path != null && path.isEmpty()) {
                airspaceOmitted++
                continue
            }
            val id = key to path
            val old = routes[id]
            routes[id] = if (old != null) old.copy(flightCount = old.flightCount + 1) else {
                val segments = if (path == null) FlightRouteGeometry.segments(from, to)
                    else FlightRouteGeometry.split(if (origin == key.a) path else path.asReversed())
                FlightRoute(origin, destination, style, 1, segments)
            }
        }
        val sorted = routes.values.sortedWith(compareBy({ it.style }, { it.originIata }, { it.destinationIata }))
        val airports = sorted.flatMap { listOf(it.originIata, it.destinationIata) }.distinct().associateWith { coordinateOf(it)!! }
        val labels = airports.keys.mapNotNull { iata -> labelOf(iata)?.let { iata to it } }.toMap()
        return FlightRouteMap(
            sorted, airports, unplottable, labels,
            airspaceOmittedFlights = airspaceOmitted,
            airspaceUnavailable = withheld > 0
        )
    }
}
