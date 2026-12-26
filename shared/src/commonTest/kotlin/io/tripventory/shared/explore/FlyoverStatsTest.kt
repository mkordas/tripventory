package io.tripventory.shared.explore

import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.flight.FlightRouteInput
import kotlinx.coroutines.test.runTest
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals

class FlyoverStatsTest {
    private val east = FlightRouteInput("COMPLETED", "AAA", "BBB", departureYear = 2024)

    private fun place(id: String, lat: Double?, lon: Double?, vararg components: GeoPoint) =
        ExplorePlace(id, id, lat, lon, null, null, null, 1, emptyList(), emptyList(), null,
            components.size, components.toList(), AutoVisitMode.OFF)

    private suspend fun arc(a: GeoCoordinate, b: GeoCoordinate, vararg places: ExplorePlace) =
        FlyoverStats.estimate(ExploreIndex(places.toList()), listOf(east), null) { if (it == "AAA") a else b }

    @Test
    fun finiteEquatorialArcHasRoundEndCapsAndSubMetreBoundaryAccuracy() = runTest {
        val a = GeoCoordinate(0.0, 0.0)
        val b = GeoCoordinate(0.0, 155.0)
        // Analytic spherical distances on a meridian and on the equator beyond the origin.
        fun degrees(metres: Double) = metres * 180.0 / (PI * 6_371_008.8)
        for (metres in listOf(24_999.9, 25_000.1)) {
            val expected = if (metres < 25_000) 2 else 0
            assertEquals(FlyoverEstimate(expected, false), arc(a, b,
                place("cross", degrees(metres), 77.5), place("cap", 0.0, -degrees(metres)),
                place("opposite", 0.0, -100.0)))
        }
    }

    @Test
    fun shortestArcAcrossDateLineAndPoleIncludesTheApex() = runTest {
        assertEquals(1, arc(GeoCoordinate(0.0, 170.0), GeoCoordinate(0.0, -170.0),
            place("seam", 0.1, 180.0), place("wrong", 0.0, 0.0)).places)
        assertEquals(1, arc(GeoCoordinate(80.0, 0.0), GeoCoordinate(80.0, 180.0),
            place("pole", 90.0, 90.0), place("parallel", 80.0, 90.0)).places)
        assertEquals(1, arc(GeoCoordinate(0.0, 0.0), GeoCoordinate(0.0, 0.001),
            place("short", 0.2, 0.0), place("beyond", 0.0, 0.25)).places)
    }

    @Test
    fun missingCoincidentAndAmbiguousRoutesNeverProduceFabricatedZeroes() = runTest {
        val a = GeoCoordinate(0.0, 0.0)
        val near = place("near", 0.0, 0.0)
        for (b in listOf(a, GeoCoordinate(0.0, 180.0), GeoCoordinate(0.0, 179.99999))) {
            assertEquals(FlyoverEstimate(null, true), arc(a, b, near))
        }
        assertEquals(FlyoverEstimate(null, true), FlyoverStats.estimate(ExploreIndex(listOf(near)), listOf(east), null) { null })
    }

    @Test
    fun actualDiversionOnlyAndOneCountAcrossSerialComponentsAndReturnFlights() = runTest {
        val airports = mapOf("AAA" to GeoCoordinate(0.0, 0.0), "BBB" to GeoCoordinate(0.0, 10.0),
            "CCC" to GeoCoordinate(10.0, 0.0))
        val index = ExploreIndex(listOf(
            place("scheduled", 0.0, 5.0), place("actual", 5.0, 0.0),
            place("serial", null, null, GeoPoint(5.1, 0.0), GeoPoint(5.2, 0.0), GeoPoint(0.0, 2.0)),
            place("unmapped", null, null),
        ))
        val diversion = east.copy(status = "DIVERTED", actualDestinationIata = " ccc ")
        val inbound = FlightRouteInput("COMPLETED", "CCC", "AAA", departureYear = 2024)
        suspend fun count(flights: List<FlightRouteInput>, year: Int? = null) =
            FlyoverStats.estimate(index, flights, year, airports::get)
        val others = listOf("PLANNED", "CANCELLED", "UNCONFIRMED", "UNKNOWN").map { east.copy(status = it) }
        assertEquals(FlyoverEstimate(0, false), count(others))
        assertEquals(FlyoverEstimate(2, false), count(others + diversion))
        assertEquals(FlyoverEstimate(2, false), count(listOf(diversion, inbound, diversion), 2024))
        assertEquals(FlyoverEstimate(3, false), count(listOf(diversion, inbound, east)))
        assertEquals(FlyoverEstimate(0, false), count(listOf(east), 2023))
        assertEquals(FlyoverEstimate(2, true), count(listOf(diversion, east.copy(departureYear = null)), 2024))
        assertEquals(FlyoverEstimate(2, true), count(listOf(diversion, east.copy(status = "DIVERTED"))))
        assertEquals(FlyoverEstimate(2, false), count(listOf(east.copy(actualDestinationIata = "CCC"))))
    }
}
