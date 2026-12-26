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
        "KBP" to GeoCoordinate(50.34, 30.89),
        "TCE" to GeoCoordinate(45.0625, 28.7143), "BAY" to GeoCoordinate(47.6584, 23.4700),
        "SUJ" to GeoCoordinate(47.7033, 22.8857), "OTP" to GeoCoordinate(44.5711, 26.0850),
        "SCV" to GeoCoordinate(47.6875, 26.3541), "RZE" to GeoCoordinate(50.1100, 22.0190),
        "KSC" to GeoCoordinate(48.6631, 21.2411), "LUZ" to GeoCoordinate(51.2402, 22.7135),
        "SIN" to GeoCoordinate(1.3644, 103.9915), "VIE" to GeoCoordinate(48.1103, 16.5697),
        "VNO" to GeoCoordinate(54.63, 25.29), "RMO" to GeoCoordinate(46.93, 28.93),
        "KHI" to GeoCoordinate(24.91, 67.16), "LHE" to GeoCoordinate(31.52, 74.4),
        "KUL" to GeoCoordinate(2.745, 101.71),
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
        fun checkRoute(a: String, b: String, code: String, expectedKm: Double, symmetric: Boolean = true): List<GeoCoordinate> {
            val segments = routes(flight(a, b, code)).single().segments
            val points = segments.flatten()
            assertEquals(airports[a], points.first())
            assertEquals(airports[b], points.last())
            assertEquals(expectedKm, points.zipWithNext(::greatCircleKm).sum(), 2.0)
            for (piece in segments) assertTrue(piece.zipWithNext().all { (x,y) -> abs(x.longitude - y.longitude) <= 180 })
            if (symmetric) assertEquals(points.asReversed(), routes(flight(b, a, code)).single().segments.flatten())
            return points
        }
        assertTrue(checkRoute("HND", "HEL", "AY", 10830.0, symmetric = false).any { it.latitude > 85 })
        assertTrue(checkRoute("WAW", "HND", "LO", 10419.5).none { it.latitude > 53 })
        checkRoute("JFK", "HND", "AA", 10960.0)
        checkRoute("WAW", "BKK", "LO", 8631.9)
        checkRoute("WAW", "TBS", "LO", 2452.2)
        checkRoute("LHR", "DEL", "BA", 6885.0)
        checkRoute("HEL", "DEL", "AY", 6614.7)
        checkRoute("CDG", "PVG", "AF", 10172.0)
        checkRoute("FRA", "ICN", "LH", 9754.0)
    }

    @Test fun prevailingWindsOnlyBreakCloseCorridorChoices() {
        for ((airport, code) in listOf("HEL" to "AY", "LHR" to "BA")) {
            val east = flight(airport, "HND", code)
            val west = flight("HND", airport, code)
            val pair = routes(east, west, east)
            assertEquals(2, pair.size)
            val outbound = pair.single { it.flightCount == 2 }.segments.flatten()
            val inbound = pair.single { it.flightCount == 1 }.segments.flatten()
            assertTrue(outbound.any { it.longitude in 35.0..55.0 && it.latitude < 45 })
            assertTrue(inbound.any { it.latitude > 85 })
            assertEquals(pair.toSet(), routes(west, east, east).toSet())
            val old = LocalDate(2021, 3, 1)
            assertEquals(2, routes(east.copy(departureDate = old), west.copy(departureDate = old)).single().flightCount)
        }
        val warsaw = routes(flight("WAW", "HND", "LO"), flight("HND", "WAW", "LOT")).single()
        assertEquals(2, warsaw.flightCount)
        assertTrue(warsaw.segments.flatten().none { it.latitude > 53 })
    }

    @Test fun nearbyAirportsAndLongDetoursStayOutsideRestrictedEnvelopes() {
        for (input in listOf(
            flight("HEL", "TBS", "AY"), flight("HEL", "BKK", "AY"), flight("HEL", "DXB", "AY"),
            flight("VNO", "DEL", "LO"), flight("VNO", "HND", "LO"), flight("RMO", "LHR", "BA")
        )) {
            val dated = input.copy(departureDate = LocalDate(2025, 5, 10))
            val path = routes(dated).single().segments.flatten()
            val direct = greatCircleKm(path.first(), path.last())
            assertTrue(path.zipWithNext(::greatCircleKm).sum() <= direct * 1.5)
            assertClear(dated, path)
        }
    }

    private fun assertClear(input: FlightRouteInput, path: List<GeoCoordinate>) {
        val policy = model.profile(input)
        files.resolve("flight-airspace.tsv").readLines().drop(1).forEach { line ->
            val row = line.split('\t')
            if (row[0] in policy.active || row[0] in policy.guard) {
                val centre = GeoCoordinate(row[2].toDouble(), row[3].toDouble())
                assertTrue(path.all { greatCircleKm(it, centre) >= row[5].toDouble() - 0.01 }, "$input enters ${row[1]}")
            }
        }
    }

    @Test fun bilateralClosuresChangeOnlyAffectedOperatorsOnTheirRespectiveDates() {
        fun check(input: FlightRouteInput, region: String, day: Int) {
            val before = input.copy(departureDate = LocalDate(2025, 4, day - 1))
            val after = input.copy(departureDate = LocalDate(2025, 4, day))
            assertFalse(region in model.profile(before).active)
            assertTrue(region in model.profile(after).active)
            for (code in listOf("CA", null)) assertFalse(region in model.profile(after.copy(operatorCode = code)).active)
            val path = routes(after).single().segments.flatten()
            assertNotEquals(routes(before).single().segments.flatten(), path)
            assertClear(after, path)
        }
        check(flight("LHR", "DEL", "AIC"), "PK", 24)
        check(flight("KHI", "BKK", "PK"), "IN", 30)
        check(flight("LHE", "KUL", "PIA"), "IN", 30)
    }

    @Test fun unknownOperatorCannotCancelAnAllCarrierClosure() {
        for (code in listOf("TR", "TGW", null, "??", "SQ")) {
            for ((a, b) in listOf("SIN" to "VIE", "VIE" to "SIN", "WAW" to "TBS")) {
                val input = flight(a, b, code).copy(departureDate = LocalDate(2025, 7, 12))
                val path = routes(input).single().segments.flatten()
                assertEquals(airports[a], path.first())
                assertEquals(airports[b], path.last())
                assertClear(input, path)
            }
        }
    }

    @Test fun nationalClosureIncludesCoastalCrossingsAndBlocksImpossibleEstimates() {
        val coastal = flight("IST", "HND", "TK")
        assertClear(coastal, routes(coastal).single().segments.flatten())
        val kyiv = flight("WAW", "KBP", null)
        val kyivMap = FlightRouteMapBuilder.build(listOf(kyiv), airspace = model, coordinateOf = airports::get)
        assertTrue(kyivMap.routes.isEmpty())
        assertEquals(1, kyivMap.airspaceOmittedFlights)
        assertEquals(0, kyivMap.unplottableFlights)
        assertFalse(kyivMap.airspaceUnavailable)
        assertEquals(1, routes(kyiv.copy(departureDate = LocalDate(2022, 2, 23))).size)
        for (origin in listOf("TCE", "BAY", "SUJ", "SCV", "RZE", "KSC", "LUZ", "RMO")) {
            val domestic = FlightRouteMapBuilder.build(listOf(flight(origin, "OTP", null)), airspace = model, coordinateOf = airports::get)
            assertEquals(1, domestic.routes.size, "$origin -> OTP must stay drawable outside UA envelope")
            assertEquals(0, domestic.airspaceOmittedFlights, "$origin -> OTP must not be omitted")
            assertClear(flight(origin, "OTP", null), domestic.routes.single().segments.flatten())
        }
        val coarse2022 = flight("WAW", "TBS", null).copy(departureDate = LocalDate(2022, 1, 1), departureSpanEnd = LocalDate(2022, 12, 31))
        assertFalse("UA" in model.profile(coarse2022).active)
        assertTrue("UA" in model.profile(coarse2022).uncertain)
    }

    @Test fun unavailableAirspaceModelWithholdsRoutesWithoutFakingEmptyOrMissingCoords() {
        val withheld = FlightRouteMapBuilder.build(
            listOf(flight("WAW", "TBS", null)), airspace = null, airspaceUnavailable = true, coordinateOf = airports::get
        )
        assertTrue(withheld.routes.isEmpty())
        assertTrue(withheld.airspaceUnavailable)
        assertEquals(0, withheld.airspaceOmittedFlights)
        assertEquals(0, withheld.unplottableFlights)

        val empty = FlightRouteMapBuilder.build(
            emptyList(), airspace = null, airspaceUnavailable = true, coordinateOf = airports::get
        )
        assertTrue(empty.routes.isEmpty())
        assertFalse(empty.airspaceUnavailable)
    }

    @Test fun antipodalCrossesAirspaceChecksOnlyEndpoints() {
        val farCap = listOf(Airspace(GeoCoordinate(50.0, 30.0), 0.0, 300.0))
        assertFalse(crossesAirspace(GeoCoordinate(0.0, 0.0), GeoCoordinate(0.0, 180.0), farCap))
        val nearCap = listOf(Airspace(GeoCoordinate(0.0, 0.0), 0.0, 100.0))
        assertTrue(crossesAirspace(GeoCoordinate(0.0, 0.0), GeoCoordinate(0.0, 180.0), nearCap))
    }

    @Test fun unaffectedRoutes() {
        for (input in listOf(
            flight("DXB", "HND", "EK"), flight("SVO", "VVO", "SU"),
            flight("AKL", "SCL", "AA"), flight("LHR", "ZRH", "LX")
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
        val wider = cap.copy(radiusKm = 550.0)
        assertNull(sphericalDetour(a, b, emptyList(), listOf(wider)))
        val guarded = assertNotNull(sphericalDetour(a, b, listOf(cap), listOf(wider)))
        assertTrue(guarded.all { greatCircleKm(it, cap.centre) >= 549.99 })
        assertEquals(curve, sphericalDetour(a, b, listOf(cap), listOf(cap.copy(centre = a))))

        // When an uncertain area blocks an endpoint (making the retry fail), wind fallback
        // still applies against confirmed obstacles instead of inconsistently vetoing itself.
        val hel = airports.getValue("HEL")
        val hnd = airports.getValue("HND")
        val ru = model.profile(flight("HEL", "HND", "AY"))
        val ayWind = model.profile(flight("HEL", "HND", "AY"), hel, hnd, false).wind
        val ruWithUncertainEndpoint = model.predict(
            hel, hnd, ru.copy(uncertain = setOf("BY"), wind = ayWind)
        )
        val ruOnly = model.predict(hel, hnd, ru.copy(wind = ayWind))
        assertNotNull(ruWithUncertainEndpoint)
        assertEquals(ruOnly, ruWithUncertainEndpoint)
    }
}
