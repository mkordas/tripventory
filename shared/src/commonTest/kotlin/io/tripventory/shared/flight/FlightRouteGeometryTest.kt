package io.tripventory.shared.flight

import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.GeoCoordinate
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FlightRouteGeometryTest {
    private val krk = GeoCoordinate(50.0777, 19.7848)
    private val fra = GeoCoordinate(50.0379, 8.5622)
    private val nrt = GeoCoordinate(35.7647, 140.3864)
    private val lax = GeoCoordinate(33.9416, -118.4085)
    private val akl = GeoCoordinate(-37.0082, 174.7850)
    private val hnl = GeoCoordinate(21.3187, -157.9225)

    @Test
    fun greatCircleKeepsExactEndpointsAndBoundedSteps() {
        val points = FlightRouteGeometry.greatCircle(krk, lax, maxStepDegrees = 2.0)
        assertEquals(krk, points.first())
        assertEquals(lax, points.last())
        points.zipWithNext().forEach { (a, b) ->
            val stepDegrees = FlightDistanceCalculator.greatCircleKm(a, b) / 111.2
            assertTrue(stepDegrees <= 2.05, "step $stepDegrees")
        }
    }

    @Test
    fun shortHopStillGetsEnoughPointsForASmoothArc() {
        assertTrue(FlightRouteGeometry.greatCircle(krk, fra).size > FlightRouteGeometry.MIN_STEPS)
        val nearby = GeoCoordinate(50.1, 19.9)
        assertEquals(FlightRouteGeometry.MIN_STEPS + 1, FlightRouteGeometry.greatCircle(krk, nearby).size)
    }

    @Test
    fun pathLengthEqualsTheDirectDistance() {
        val points = FlightRouteGeometry.greatCircle(krk, nrt)
        val length = points.zipWithNext().sumOf { (a, b) -> FlightDistanceCalculator.greatCircleKm(a, b) }
        assertEquals(FlightDistanceCalculator.greatCircleKm(krk, nrt), length, 1.0)
    }

    @Test
    fun routeOverThePoleBendsNorthOfBothAirports() {
        val points = FlightRouteGeometry.greatCircle(krk, lax)
        assertTrue(points.maxOf { it.latitude } > 60.0, "a Europe to California great circle climbs far north")
    }

    @Test
    fun degenerateAndAntipodalInputs() {
        assertEquals(listOf(krk), FlightRouteGeometry.greatCircle(krk, krk))
        val a = GeoCoordinate(10.0, 20.0)
        val b = GeoCoordinate(-10.0, -160.0)
        assertEquals(listOf(a, b), FlightRouteGeometry.greatCircle(a, b))
    }

    @Test
    fun shortRouteIsOneSegment() {
        assertEquals(1, FlightRouteGeometry.segments(krk, fra).size)
    }

    @Test
    fun antimeridianCrossingIsSplitWithoutAWorldWideLine() {
        listOf(nrt to lax, lax to nrt, akl to hnl, hnl to akl).forEach { (from, to) ->
            val segments = FlightRouteGeometry.segments(from, to)
            assertEquals(2, segments.size, "$from -> $to must be cut once")
            segments.forEach { segment ->
                assertTrue(segment.size >= 2)
                segment.zipWithNext().forEach { (a, b) -> assertTrue(abs(a.longitude - b.longitude) < 180.0) }
                assertTrue(segment.all { it.longitude in -180.0..180.0 })
            }
            val (first, second) = segments
            val exit = first.last()
            val entry = second.first()
            assertEquals(abs(exit.longitude), 180.0)
            assertEquals(-exit.longitude, entry.longitude)
            assertEquals(exit.latitude, entry.latitude, 1e-9)
            assertEquals(from, first.first())
            assertEquals(to, second.last())
        }
    }

    @Test
    fun builderStylesCountsAndExclusions() {
        val coords = mapOf("KRK" to krk, "FRA" to fra, "LAX" to lax)
        val map = FlightRouteMapBuilder.build(
            listOf(
                FlightRouteInput("COMPLETED", "KRK", "FRA"),
                FlightRouteInput("COMPLETED", "FRA", "KRK"),
                FlightRouteInput("PLANNED", "KRK", "LAX"),
                FlightRouteInput("UNCONFIRMED", "FRA", "LAX"),
                FlightRouteInput("CANCELLED", "KRK", "LAX"),
                FlightRouteInput("COMPLETED", "KRK", "XXX"),
                FlightRouteInput("COMPLETED", "KRK", "KRK")
            )
        ) { coords[it] }
        assertEquals(listOf(FlightRouteStyle.UNCONFIRMED, FlightRouteStyle.PLANNED, FlightRouteStyle.COMPLETED), map.routes.map { it.style })
        assertEquals(2, map.routes.single { it.style == FlightRouteStyle.COMPLETED }.flightCount)
        assertEquals(1, map.unplottableFlights)
        assertEquals(setOf("KRK", "FRA", "LAX"), map.airports.keys)
    }

    @Test
    fun divertedFlightIsDrawnToItsActualDestination() {
        val coords = mapOf("KRK" to krk, "FRA" to fra, "LAX" to lax)
        val map = FlightRouteMapBuilder.build(listOf(FlightRouteInput("DIVERTED", "KRK", "LAX", actualDestinationIata = "FRA"))) { coords[it] }
        val route = map.routes.single()
        assertEquals(setOf("KRK", "FRA"), setOf(route.originIata, route.destinationIata))
        assertEquals(FlightRouteStyle.COMPLETED, route.style)
    }

    @Test
    fun noFlightsMeansAnEmptyMap() {
        val map = FlightRouteMapBuilder.build(emptyList()) { null }
        assertTrue(map.routes.isEmpty() && map.airports.isEmpty())
    }

    @Test
    fun aYearKeepsOnlyFlightsThatDepartedInThatYear() {
        val coords = mapOf("KRK" to krk, "FRA" to fra, "LAX" to lax)
        val flights = listOf(
            FlightRouteInput("COMPLETED", "KRK", "FRA", departureYear = 2024),
            FlightRouteInput("COMPLETED", "FRA", "LAX", departureYear = 2025),
            FlightRouteInput("PLANNED", "KRK", "LAX", departureYear = 2025),
            FlightRouteInput("COMPLETED", "LAX", "KRK", departureYear = null)
        )
        fun pairs(year: Int?) = FlightRouteMapBuilder.build(flights, year = year) { coords[it] }.routes.map { setOf(it.originIata, it.destinationIata) }.toSet()
        assertEquals(setOf(setOf("KRK", "FRA")), pairs(2024))
        assertEquals(setOf(setOf("FRA", "LAX"), setOf("KRK", "LAX")), pairs(2025))
        assertEquals(emptySet(), pairs(2023))
        assertEquals(3, pairs(null).size) // all years draws everything, including a flight whose year is unknown
        val airports2024 = FlightRouteMapBuilder.build(flights, year = 2024) { coords[it] }.airports.keys
        assertEquals(setOf("KRK", "FRA"), airports2024)
    }

    @Test
    fun throughAYearKeepsEveryDatedFlightUpToItCumulatively() {
        val coords = mapOf("KRK" to krk, "FRA" to fra, "LAX" to lax)
        val flights = listOf(
            FlightRouteInput("COMPLETED", "KRK", "FRA", departureYear = 2024),
            FlightRouteInput("COMPLETED", "FRA", "LAX", departureYear = 2025),
            FlightRouteInput("COMPLETED", "LAX", "KRK", departureYear = null)
        )
        fun pairs(through: Int) = FlightRouteMapBuilder.build(flights, throughYear = through) { coords[it] }.routes.map { setOf(it.originIata, it.destinationIata) }.toSet()
        assertEquals(emptySet(), pairs(2023))
        assertEquals(setOf(setOf("KRK", "FRA")), pairs(2024))
        // 2025 keeps 2024's route too; the undated flight belongs to all time only.
        assertEquals(setOf(setOf("KRK", "FRA"), setOf("FRA", "LAX")), pairs(2025))
        assertEquals(setOf(setOf("KRK", "FRA"), setOf("FRA", "LAX")), pairs(2099))
    }

    @Test
    fun theYearOfAFlightIsTheYearOfItsLocalDeparture() {
        assertEquals(2027, FlightYear.ofLocal("2027-06-15T06:35"))
        assertEquals(2025, FlightYear.ofLocal("2025-12-31T23:59"))
        assertEquals(null, FlightYear.ofLocal("soon"))
        assertEquals(null, FlightYear.ofLocal("20"))
    }

    @Test
    fun aDayRangeDrawsOnlyFlightsWhoseWholeDepartureSpanFits() {
        val day = { month: Int, dayOfMonth: Int -> kotlinx.datetime.LocalDate(2023, month, dayOfMonth) }
        val flights = listOf(
            FlightRouteInput("COMPLETED", "KRK", "FRA", departureDate = day(3, 4)),
            FlightRouteInput("COMPLETED", "KRK", "NRT", departureDate = day(1, 1), departureSpanEnd = day(12, 31)),
            FlightRouteInput("COMPLETED", "KRK", "LAX")
        )
        val coords = mapOf("KRK" to krk, "FRA" to fra, "NRT" to nrt, "LAX" to lax)
        val map = FlightRouteMapBuilder.build(flights, departureWithin = day(3, 1)..day(3, 31)) { coords[it] }
        assertEquals(setOf("KRK", "FRA"), map.airports.keys)
    }
}
