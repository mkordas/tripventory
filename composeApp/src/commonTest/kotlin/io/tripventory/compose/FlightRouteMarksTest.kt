package io.tripventory.compose

import io.tripventory.shared.domain.GeoCoordinate
import kotlin.test.*

class FlightRouteMarksTest {
    @Test
    fun crossingsFollowTheShortArc() {
        val warsaw = GeoCoordinate(52.17, 20.97)
        val newYork = GeoCoordinate(40.64, -73.78)
        assertEquals(listOf("long", "meridian"), routeMarks(warsaw, newYork, 6850.0, null, 12))
        assertEquals(listOf("dateline", "equator").sorted(), routeMarks(
            GeoCoordinate(10.0, 170.0), GeoCoordinate(-10.0, -170.0), null, null, null,
        ).sorted())
        assertEquals(listOf("arctic"), routeMarks(
            GeoCoordinate(60.0, 10.0), GeoCoordinate(60.0, 130.0), null, null, null,
        ))
        assertEquals(listOf("antarctic"), routeMarks(
            GeoCoordinate(-60.0, 10.0), GeoCoordinate(-60.0, 130.0), null, null, null,
        ))
        assertEquals(listOf("equator", "cancer", "capricorn"), routeMarks(
            GeoCoordinate(35.0, 10.0), GeoCoordinate(-35.0, 10.0), null, null, null,
        ))
    }

    @Test
    fun crossingsIncludeBoundaryAirportsAsInThePlannedBriefing() {
        val boundary = GeoCoordinate(0.0, 180.0)
        val nearby = GeoCoordinate(2.0, -170.0)
        for ((a, b) in listOf(boundary to nearby, nearby to boundary)) {
            assertEquals(listOf("equator", "dateline"), routeMarks(a, b, null, null, null))
        }
    }

    @Test
    fun onlyApplicableBadgesAreIncluded() {
        assertTrue(routeMarks(null, null, null, null, null).isEmpty())
        assertEquals(listOf("hop", "low", "night"), routeMarks(null, null, 249.9, -1, 23))
        assertEquals(listOf("short", "early"), routeMarks(null, null, 250.0, 0, 5))
        assertEquals(listOf("ultra", "high"), routeMarks(null, null, 12000.0, 2000, 7))
        assertTrue(routeMarks(GeoCoordinate(0.0, 0.0), GeoCoordinate(0.0, 180.0), 1500.0, null, null).isEmpty())
    }

    @Test
    fun airframesUseExactIataOrIcaoCodes() {
        val models = mapOf("744" to "jumbo", "A388" to "super", " b789 " to "dream", "77W" to "triple",
            "A35K" to "mask", "B38M" to "split", "32N" to "neo", "AT76" to "atr", "DH4" to "dash",
            "E295" to "ejets", "BCS3" to "maple")
        for ((code, mark) in models) assertEquals(mark, aircraftMark(code))
        for (code in listOf(null, "A320", "738", "320", "unknown", "78")) assertNull(aircraftMark(code))
    }

    @Test
    fun calendarEventsFollowLocalDatesAndActualCorrections() {
        val planned = io.tripventory.shared.domain.SavedFlightOption(
            id = "test", flightNumber = "TV101", routeLabel = "KRK → FRA", status = "PLANNED",
            departureZone = "Europe/Warsaw", arrivalZone = "Europe/Berlin",
            scheduledDepartureLocal = "2024-12-31T22:00", scheduledArrivalLocal = "2025-01-01T00:00",
        )
        assertEquals(listOf("newyear", "midnight"), segmentMarks(planned, emptyList(), false))
        val flown = planned.copy(status = "COMPLETED", actualDepartureLocal = "2024-12-31T22:05", actualArrivalLocal = "2024-12-31T23:59")
        assertTrue(segmentMarks(flown, emptyList(), false).isEmpty())
        val historical = planned.copy(status = "COMPLETED", dateOnly = true, timePrecision = "DATE_ONLY",
            scheduledDepartureLocal = "2024-02-29", scheduledArrivalLocal = "2024-03-01")
        assertEquals(listOf("leap"), segmentMarks(historical, emptyList(), false))
        assertTrue(segmentMarks(historical.copy(timePrecision = "MONTH"), emptyList(), false).isEmpty())
        assertEquals(listOf("runway", "surface", "approach", "leap", "yesterday"), segmentMarks(
            planned.copy(scheduledDepartureLocal = "2024-02-29T01:00", scheduledArrivalLocal = "2024-02-28T22:00"),
            listOf("SHORT_RUNWAY", "UNUSUAL_SURFACE", "SPECIAL_APPROACH"), true,
        ))
    }
}
