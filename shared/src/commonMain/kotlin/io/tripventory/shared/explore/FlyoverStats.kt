package io.tripventory.shared.explore

import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.flight.FlightRouteInput
import io.tripventory.shared.flight.FlightRouteMapBuilder
import kotlinx.coroutines.yield
import kotlin.math.PI

/** Only this aggregate leaves the calculation. Neither a flown track nor evidence of a visit. */
data class FlyoverEstimate(val places: Int?, val incomplete: Boolean)

object FlyoverStats {
    /** Inclusive radius around the finite spherical arc, including its endpoint caps. */
    const val HALF_WIDTH_KM = 25

    /**
     * Use the route map's undirected pair grouping and great-circle endpoints, without airspace
     * predictions. The index measures the exact minor arc, never a line through map pixels or
     * interpolated samples. Run on a background dispatcher, yielding between scans on Wasm.
     */
    suspend fun estimate(
        index: ExploreIndex,
        flights: List<FlightRouteInput>,
        throughYear: Int?,
        coordinateOf: (String) -> GeoCoordinate?,
    ): FlyoverEstimate {
        var incomplete = false
        val eligible = buildList {
            for (flight in flights) {
                if (flight.status != "COMPLETED" && flight.status != "DIVERTED") continue
                if (throughYear != null) {
                    val year = flight.departureYear
                    if (year == null) {
                        incomplete = true
                        continue
                    }
                    if (year > throughYear) continue
                }
                // A scheduled arrival is not evidence of where a diverted flight landed.
                val to = flight.actualDestinationIata ?: flight.destinationIata.takeUnless { flight.status == "DIVERTED" }
                if (to.isNullOrBlank() || flight.originIata.isBlank() ||
                    flight.originIata.trim().equals(to.trim(), ignoreCase = true)
                ) {
                    incomplete = true
                    continue
                }
                add(flight.copy(destinationIata = to))
            }
        }
        val map = FlightRouteMapBuilder.build(eligible, coordinateOf = coordinateOf)
        if (map.unplottableFlights > 0) incomplete = true
        val ids = mutableSetOf<String>()
        var measured = false
        for (route in map.routes) {
            yield()
            val from = map.airports.getValue(route.originIata).point()
            val to = map.airports.getValue(route.destinationIata).point()
            val length = Geodesic.distanceMeters(from, to)
            // Exclude coincident fixes and the same ambiguous antipodal band as FlightRouteGeometry.
            if (length <= 1e-6 || PI - length / Geodesic.EARTH_RADIUS_M < 1e-6) {
                incomplete = true
                continue
            }
            measured = true
            for (hit in index.along(listOf(from, to), HALF_WIDTH_KM * 1000.0)) ids.add(hit.placeId)
        }
        return FlyoverEstimate(ids.size.takeIf { measured || !incomplete }, incomplete)
    }

    private fun GeoCoordinate.point() = GeoPoint(latitude, longitude)
}
