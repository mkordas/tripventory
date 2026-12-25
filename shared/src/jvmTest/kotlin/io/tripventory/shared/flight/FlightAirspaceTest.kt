package io.tripventory.shared.flight

import io.tripventory.shared.domain.FlightDistanceCalculator.greatCircleKm
import io.tripventory.shared.domain.GeoCoordinate
import java.io.File
import kotlin.math.abs
import kotlin.test.*
import kotlinx.datetime.LocalDate

class FlightAirspaceTest {
    private val files = File("../composeApp/src/commonMain/composeResources/files/catalogue")
    private val model = FlightAirspace.parse(
        files.resolve("flight-airspace.tsv").readText(), files.resolve("flight-operators.tsv").readText(),
        files.resolve("flight-restrictions.tsv").readText()
    )
    private val airports = mapOf(
        "WAW" to GeoCoordinate(52.17, 20.97), "HND" to GeoCoordinate(35.55, 139.78),
        "HEL" to GeoCoordinate(60.32, 24.96), "LHR" to GeoCoordinate(51.47, -0.45),
        "PEK" to GeoCoordinate(40.08, 116.6), "JFK" to GeoCoordinate(40.64, -73.78),
        "DEL" to GeoCoordinate(28.56, 77.1), "ICN" to GeoCoordinate(37.46, 126.44),
        "FRA" to GeoCoordinate(50.04, 8.56), "CDG" to GeoCoordinate(49.01, 2.55),
        "PVG" to GeoCoordinate(31.14, 121.8), "IST" to GeoCoordinate(41.27, 28.75),
        "DXB" to GeoCoordinate(25.25, 55.36), "SVO" to GeoCoordinate(55.97, 37.41),
        "VVO" to GeoCoordinate(43.4, 132.15), "AKL" to GeoCoordinate(-37.0, 174.79),
        "SCL" to GeoCoordinate(-33.39, -70.79), "ZRH" to GeoCoordinate(47.45, 8.56),
        "TBS" to GeoCoordinate(41.67, 44.95), "BKK" to GeoCoordinate(13.69, 100.75)
    )

    private fun flight(a: String, b: String, code: String?) =
        FlightRouteInput("COMPLETED", a, b, departureDate = LocalDate(2024, 1, 1), operatorCode = code)

    private fun routes(vararg flights: FlightRouteInput) =
        FlightRouteMapBuilder.build(flights.toList(), airspace = model, coordinateOf = airports::get).routes

    @Test fun datedPoliciesAndAggregation() {
        val direct = FlightRouteGeometry.segments(airports.getValue("LHR"), airports.getValue("PEK"))
        val ba = flight("LHR", "PEK", "BA")
        val results = routes(
            ba, flight("PEK", "LHR", "baw").copy(departureDate = LocalDate(2022, 2, 25)),
            ba.copy(departureDate = LocalDate(2022, 2, 24)), ba.copy(departureDate = null),
            ba.copy(operatorCode = "CA"), ba.copy(operatorCode = null), ba.copy(operatorCode = "??")
        )
        assertEquals(2, results.size)
        assertEquals(5, results.single { it.segments == direct }.flightCount)
        assertEquals(2, results.single { it.segments != direct }.flightCount)
        val old = flight("WAW", "TBS", "LO").copy(departureDate = LocalDate(2022, 2, 23))
        assertEquals(FlightRouteGeometry.segments(airports.getValue("WAW"), airports.getValue("TBS")), routes(old).single().segments)
    }

    @Test fun bothSidesOfRussiaAndAntimeridian() {
        fun checkRoute(a: String, b: String, code: String, expectedKm: Double): List<GeoCoordinate> {
            val segments = routes(flight(a, b, code)).single().segments
            val points = segments.flatten()
            assertEquals(airports[a], points.first())
            assertEquals(airports[b], points.last())
            assertEquals(expectedKm, points.zipWithNext(::greatCircleKm).sum(), 2.0)
            for (piece in segments) assertTrue(piece.zipWithNext().all { (x,y) -> abs(x.longitude - y.longitude) <= 180 })
            assertEquals(points.asReversed(), routes(flight(b, a, code)).single().segments.flatten())
            return points
        }
        assertTrue(checkRoute("HEL", "HND", "AY", 10830.0).any { it.latitude > 85 })
        assertTrue(checkRoute("WAW", "HND", "LO", 10425.0).none { it.latitude > 53 })
        checkRoute("JFK", "HND", "AA", 10960.0)
        checkRoute("WAW", "BKK", "LO", 8637.0)
        checkRoute("WAW", "TBS", "LO", 2457.0)
        checkRoute("LHR", "DEL", "BA", 6885.0)
        checkRoute("HEL", "DEL", "AY", 6612.0)
        checkRoute("CDG", "PVG", "AF", 10172.0)
        checkRoute("FRA", "ICN", "LH", 9754.0)
    }

    @Test fun unaffectedRoutes() {
        for (input in listOf(
            flight("IST", "HND", "TK"), flight("DXB", "HND", "EK"), flight("SVO", "VVO", "SU"),
            flight("AKL", "SCL", "AA"), flight("LHR", "ZRH", "LX"), flight("WAW", "TBS", null)
        )) {
            val direct = FlightRouteGeometry.segments(airports.getValue(input.originIata), airports.getValue(input.destinationIata))
            assertEquals(direct, routes(input).single().segments)
        }
    }

    @Test fun datedRegionalRestrictionsAreCarrierSpecific() {
        fun areas(code: String?, day: String) = model.profile(
            flight("LHR", "PEK", code).copy(departureDate = LocalDate.parse(day))
        ).active

        assertTrue("SA" in areas("QR", "2021-01-04"))
        assertFalse("SA" in areas("QR", "2021-01-05"))
        val coarse = flight("LHR", "PEK", "QR").copy(departureDate = LocalDate(2021, 1, 1), departureSpanEnd = LocalDate(2021, 12, 31))
        assertFalse("SA" in model.profile(coarse).active)
        assertTrue("SA" in model.profile(coarse).uncertain)
        assertTrue("UA" in areas("LO", "2027-02-01"))
        assertFalse("SA" in areas("EK", "2021-01-04"))
        assertFalse("BY" in areas("LO", "2021-06-04"))
        assertTrue("BY" in areas("LO", "2021-06-05"))
        assertFalse("UA" in areas(null, "2022-02-23"))
        assertTrue("UA" in areas(null, "2022-02-24"))
        assertTrue("NE" in areas(null, "2023-08-10"))
        assertFalse("NE" in areas(null, "2023-09-04"))
        assertTrue("IR" in areas("AA", "2024-06-15"))
        assertFalse("IR" in areas("LH", "2024-06-15"))
        assertTrue("IR" in areas("LH", "2025-06-15"))
        assertFalse("IR" in areas("LH", "2025-08-01"))
        assertTrue("IQ" in areas("LH", "2026-12-01"))
        assertFalse("IQ" in areas("AA", "2026-12-01"))
        assertFalse("AF" in areas("LH", "2026-12-01"))
        assertFalse("RU" in areas("CA", "2026-12-01"))
    }

    @Test fun temporaryClosureChangesOnlyTheImpactedDates() {
        val west = GeoCoordinate(16.0, -2.0)
        val east = GeoCoordinate(16.0, 20.0)
        fun route(date: String) = model.predict(west, east, model.profile(
            flight("LHR", "PEK", null).copy(departureDate = LocalDate.parse(date))
        ))
        assertNull(route("2023-08-06"))
        assertNotNull(route("2023-08-10"))
        assertNull(route("2023-09-04"))
    }

    @Test fun avoidOnlyWhenJustified() {
        val a = GeoCoordinate(0.0, -20.0)
        val b = GeoCoordinate(0.0, 20.0)
        val cap = Airspace(GeoCoordinate(0.0, 0.0), 300.0, 500.0)
        fun path(space: Airspace) = sphericalDetour(a, b, listOf(space), emptyList())
        val curve = assertNotNull(path(cap))
        assertTrue(curve.all { greatCircleKm(it, cap.centre) >= 499.99 })
        assertNull(path(cap.copy(centre = a)))
        assertNull(path(cap.copy(centre = GeoCoordinate(3.0, 0.0))))
        assertNull(path(cap.copy(coreKm = 1.0)))
        assertNull(sphericalDetour(a, b, listOf(cap), listOf(cap.copy(radiusKm = 550.0))))
    }
}
