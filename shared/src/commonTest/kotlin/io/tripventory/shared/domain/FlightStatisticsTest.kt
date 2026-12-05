package io.tripventory.shared.domain

import io.tripventory.shared.api.FlightDistanceMethodologyDto
import io.tripventory.shared.api.FlightPeriodStatisticsDto
import io.tripventory.shared.api.FlightStatisticsDto
import kotlin.math.PI
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FlightStatisticsTest {
    private val krk = GeoCoordinate(50.0777, 19.7848)
    private val fra = GeoCoordinate(50.0379, 8.5622)
    private val cdg = GeoCoordinate(49.0097, 2.5479)
    private val jfk = GeoCoordinate(40.6413, -73.7781)
    private val lhr = GeoCoordinate(51.4700, -0.4543)
    private val syd = GeoCoordinate(-33.9461, 151.1772)
    private val lax = GeoCoordinate(33.9425, -118.4081)

    @Test
    fun `known airport pairs produce accurate great-circle estimates including antimeridian routes`() {
        val krkFra = FlightDistanceCalculator.greatCircleKm(krk, fra)
        assertTrue(krkFra in 795.0..805.0, "Expected KRK-FRA ~799 km, got $krkFra")

        val jfkLhr = FlightDistanceCalculator.greatCircleKm(jfk, lhr)
        assertTrue(jfkLhr in 5525.0..5560.0, "Expected JFK-LHR ~5540 km, got $jfkLhr")

        // Antimeridian crossing (Sydney to Los Angeles)
        val sydLax = FlightDistanceCalculator.greatCircleKm(syd, lax)
        assertTrue(sydLax in 12040.0..12080.0, "Expected SYD-LAX ~12061 km, got $sydLax")

        // Antipodal and polar bounds
        val equatorAntipodes = FlightDistanceCalculator.greatCircleKm(GeoCoordinate(0.0, 0.0), GeoCoordinate(0.0, 180.0))
        val halfCircumference = PI * FlightDistanceCalculator.MEAN_EARTH_RADIUS_KM
        assertTrue(abs(equatorAntipodes - halfCircumference) < 0.001)

        val poles = FlightDistanceCalculator.greatCircleKm(GeoCoordinate(90.0, 0.0), GeoCoordinate(-90.0, 0.0))
        assertTrue(abs(poles - halfCircumference) < 0.001)

        assertEquals(0.0, FlightDistanceCalculator.greatCircleKm(krk, krk))
    }

    @Test
    fun `invalid or incomplete coordinates are rejected safely`() {
        assertFailsWith<IllegalArgumentException> { GeoCoordinate(90.0001, 0.0) }
        assertFailsWith<IllegalArgumentException> { GeoCoordinate(-90.0001, 0.0) }
        assertFailsWith<IllegalArgumentException> { GeoCoordinate(0.0, 180.0001) }
        assertFailsWith<IllegalArgumentException> { GeoCoordinate(0.0, -180.0001) }
        assertFailsWith<IllegalArgumentException> { GeoCoordinate(Double.NaN, 0.0) }
        assertFailsWith<IllegalArgumentException> { GeoCoordinate(0.0, Double.POSITIVE_INFINITY) }
        assertFailsWith<IllegalArgumentException> { GeoCoordinate(Double.NEGATIVE_INFINITY, 0.0) }

        assertNull(GeoCoordinate.fromNullable(null, 10.0))
        assertNull(GeoCoordinate.fromNullable(10.0, null))
        assertNull(GeoCoordinate.fromNullable(Double.NaN, 10.0))
        assertNull(GeoCoordinate.fromNullable(95.0, 10.0))
        assertNull(GeoCoordinate.fromNullable(10.0, -190.0))
        assertNull(FlightDistanceCalculator.tryGreatCircleKm(50.0, 19.0, null, 8.5))
        assertNull(FlightDistanceCalculator.tryGreatCircleKm(50.0, Double.NaN, 50.0, 8.5))
    }

    @Test
    fun `great-circle distance satisfies metric invariants across seeded random coordinate triples`() {
        val random = Random(20261204L)
        val maxDistance = PI * FlightDistanceCalculator.MEAN_EARTH_RADIUS_KM
        repeat(250) {
            val a = GeoCoordinate(random.nextDouble(-90.0, 90.0), random.nextDouble(-180.0, 180.0))
            val b = GeoCoordinate(random.nextDouble(-90.0, 90.0), random.nextDouble(-180.0, 180.0))
            val c = GeoCoordinate(random.nextDouble(-90.0, 90.0), random.nextDouble(-180.0, 180.0))

            val ab = FlightDistanceCalculator.greatCircleKm(a, b)
            val ba = FlightDistanceCalculator.greatCircleKm(b, a)
            val bc = FlightDistanceCalculator.greatCircleKm(b, c)
            val ac = FlightDistanceCalculator.greatCircleKm(a, c)

            assertTrue(ab.isFinite() && ab >= 0.0 && ab <= maxDistance + 1e-6)
            assertTrue(abs(ab - ba) < 1e-9, "Symmetry violated: $ab vs $ba")
            assertTrue(ac <= ab + bc + 1e-6, "Triangle inequality violated: $ac > $ab + $bc")
        }
    }

    @Test
    fun `lifecycle eligibility separates flown planned unconfirmed and excluded cancelled segments`() {
        val krkFra = FlightDistanceCalculator.greatCircleKm(krk, fra)
        val krkCdg = FlightDistanceCalculator.greatCircleKm(krk, cdg)
        val fraCdg = FlightDistanceCalculator.greatCircleKm(fra, cdg)

        val segments = listOf(
            // Current year completed on scheduled route
            FlightSegmentSnapshot("f-completed-2026", FlightLifecycleStatus.COMPLETED, 2026, "apt-krk", krk, "apt-fra", fra),
            // Current year diverted from FRA to CDG: actual distance KRK->CDG used, scheduled KRK->FRA preserved for audit
            FlightSegmentSnapshot("f-diverted-2026", FlightLifecycleStatus.DIVERTED, 2026, "apt-krk", krk, "apt-fra", fra, "apt-cdg", cdg),
            // Current year planned: kept out of flown distance
            FlightSegmentSnapshot("f-planned-2026", FlightLifecycleStatus.PLANNED, 2026, "apt-fra", fra, "apt-cdg", cdg),
            // Current year unconfirmed (CSV import): kept out of flown distance
            FlightSegmentSnapshot("f-unconfirmed-2026", FlightLifecycleStatus.UNCONFIRMED, 2026, "apt-krk", krk, "apt-fra", fra),
            // Current year cancelled: excluded from every distance total
            FlightSegmentSnapshot("f-cancelled-2026", FlightLifecycleStatus.CANCELLED, 2026, "apt-jfk", jfk, "apt-lhr", lhr),
            // Previous year completed: counted in allTime only
            FlightSegmentSnapshot("f-completed-2025", FlightLifecycleStatus.COMPLETED, 2025, "apt-fra", fra, "apt-cdg", cdg)
        )

        val divertedEval = FlightStatisticsAggregator.evaluateSegment(segments[1])
        assertEquals(FlightRouteDistanceBasis.DIVERTED_ACTUAL_ROUTE, divertedEval.routeBasis)
        assertEquals(krkCdg, divertedEval.distanceKm!!, 1e-6)
        assertEquals(krkFra, divertedEval.scheduledDistanceKm!!, 1e-6)

        val summary = FlightStatisticsAggregator.aggregate(segments, referenceYear = 2026, timeZoneId = "Europe/Warsaw")
        assertEquals(2026, summary.referenceYear)
        assertEquals("Europe/Warsaw", summary.timeZoneId)
        assertFalse(summary.methodology.isActualFlownGpsDistance)
        assertEquals(FlightDistanceCalculator.METHODOLOGY_CODE, summary.methodology.methodCode)

        // Current year
        assertEquals(2, summary.currentYear.completedFlightCount)
        assertEquals(1, summary.currentYear.completedOnScheduledRouteCount)
        assertEquals(1, summary.currentYear.divertedFlightCount)
        assertEquals(1, summary.currentYear.plannedFlightCount)
        assertEquals(1, summary.currentYear.unconfirmedFlightCount)
        assertEquals(1, summary.currentYear.cancelledFlightCount)
        assertEquals(krkFra + krkCdg, summary.currentYear.flownDistanceKm, 1e-6)
        assertEquals(fraCdg, summary.currentYear.plannedDistanceKm, 1e-6)
        assertEquals(krkFra, summary.currentYear.unconfirmedDistanceKm, 1e-6)
        assertFalse(summary.currentYear.isPartialFlownDistance)

        // All time
        assertEquals(3, summary.allTime.completedFlightCount)
        assertEquals(2, summary.allTime.completedOnScheduledRouteCount)
        assertEquals(1, summary.allTime.divertedFlightCount)
        assertEquals(krkFra + krkCdg + fraCdg, summary.allTime.flownDistanceKm, 1e-6)
        assertEquals(fraCdg, summary.allTime.plannedDistanceKm, 1e-6)
        assertEquals(krkFra, summary.allTime.unconfirmedDistanceKm, 1e-6)
    }

    @Test
    fun `multi-leg itineraries sum distinct segments without double counting and deduplicate repeated activity ids`() {
        val leg1 = FlightSegmentSnapshot("leg-1", FlightLifecycleStatus.COMPLETED, 2026, "apt-krk", krk, "apt-fra", fra)
        val leg2 = FlightSegmentSnapshot("leg-2", FlightLifecycleStatus.COMPLETED, 2026, "apt-fra", fra, "apt-cdg", cdg)
        val duplicateLeg1 = leg1.copy()

        val summary = FlightStatisticsAggregator.aggregate(listOf(leg1, leg2, duplicateLeg1), 2026, "UTC")

        assertEquals(2, summary.currentYear.completedFlightCount)
        assertEquals(2, summary.allTime.completedFlightCount)
        val expected = FlightDistanceCalculator.greatCircleKm(krk, fra) + FlightDistanceCalculator.greatCircleKm(fra, cdg)
        assertEquals(expected, summary.currentYear.flownDistanceKm, 1e-6)
    }

    @Test
    fun `missing airport or diverted actual coordinates mark statistics as partial without silently substituting scheduled distance`() {
        val missingDest = FlightSegmentSnapshot("f-missing", FlightLifecycleStatus.COMPLETED, 2026, "apt-krk", krk, "apt-no-coords", null)
        val divertedMissingActual = FlightSegmentSnapshot(
            activityId = "f-diverted-no-coords",
            status = FlightLifecycleStatus.DIVERTED,
            effectiveYear = 2026,
            originAirportId = "apt-krk",
            originCoordinates = krk,
            scheduledDestinationAirportId = "apt-fra",
            scheduledDestinationCoordinates = fra,
            actualDestinationAirportId = "apt-divert-no-coords",
            actualDestinationCoordinates = null
        )
        val valid = FlightSegmentSnapshot("f-valid", FlightLifecycleStatus.COMPLETED, 2026, "apt-krk", krk, "apt-fra", fra)

        val divertedEval = FlightStatisticsAggregator.evaluateSegment(divertedMissingActual)
        assertEquals(FlightRouteDistanceBasis.DIVERTED_MISSING_ACTUAL_COORDINATES, divertedEval.routeBasis)
        assertNull(divertedEval.distanceKm)
        assertEquals(FlightDistanceCalculator.greatCircleKm(krk, fra), divertedEval.scheduledDistanceKm!!, 1e-6)

        val summary = FlightStatisticsAggregator.aggregate(listOf(missingDest, divertedMissingActual, valid), 2026, "UTC")
        assertEquals(3, summary.currentYear.completedFlightCount)
        assertEquals(1, summary.currentYear.flownSegmentsWithDistance)
        assertEquals(2, summary.currentYear.flownSegmentsMissingCoordinates)
        assertTrue(summary.currentYear.isPartialFlownDistance)
        assertEquals(FlightDistanceCalculator.greatCircleKm(krk, fra), summary.currentYear.flownDistanceKm, 1e-6)
    }

    @Test
    fun `statistics ui reducer distinguishes loading empty partial and preserves cached data on refresh error`() {
        val emptyStats = sampleDto(completed = 0, flownKm = 0.0, missing = 0)
        val readyStats = sampleDto(completed = 2, flownKm = 1600.0, missing = 0)
        val partialStats = sampleDto(completed = 2, flownKm = 800.0, missing = 1)

        var state = FlightStatisticsUiState()
        state = FlightStatisticsReducer.reduce(state, FlightStatisticsEvent.LoadStarted)
        assertEquals(FlightStatisticsDisplayState.LOADING, state.displayState)

        state = FlightStatisticsReducer.reduce(state, FlightStatisticsEvent.LoadFailed("Network unavailable"))
        assertEquals(FlightStatisticsDisplayState.ERROR_NO_CACHE, state.displayState)
        assertNull(state.statistics)

        state = FlightStatisticsReducer.reduce(state, FlightStatisticsEvent.LoadSucceeded(emptyStats))
        assertEquals(FlightStatisticsDisplayState.EMPTY, state.displayState)

        state = FlightStatisticsReducer.reduce(state, FlightStatisticsEvent.LoadSucceeded(readyStats))
        assertEquals(FlightStatisticsDisplayState.READY, state.displayState)

        // Transient refresh failure preserves cached stats rather than showing 0 km
        state = FlightStatisticsReducer.reduce(state, FlightStatisticsEvent.LoadFailed("Temporary timeout"))
        assertEquals(FlightStatisticsDisplayState.READY_WITH_REFRESH_ERROR, state.displayState)
        assertEquals(1600.0, state.statistics!!.allTime.flownDistanceKm, 1e-6)

        state = FlightStatisticsReducer.reduce(state, FlightStatisticsEvent.LoadSucceeded(partialStats))
        assertEquals(FlightStatisticsDisplayState.PARTIAL, state.displayState)

        state = FlightStatisticsReducer.reduce(state, FlightStatisticsEvent.LoadFailed("Refresh error"))
        assertEquals(FlightStatisticsDisplayState.PARTIAL_WITH_REFRESH_ERROR, state.displayState)

        state = FlightStatisticsReducer.reduce(state, FlightStatisticsEvent.AccountReset)
        assertEquals(FlightStatisticsDisplayState.LOADING, state.displayState)
        assertNull(state.statistics)
    }

    @Test
    fun `monthly flight activity always emits 12 months including empty months and tracks available years`() {
        val krk = GeoCoordinate(50.0777, 19.7848)
        val fra = GeoCoordinate(50.0379, 8.5622)
        val cdg = GeoCoordinate(49.0097, 2.5479)

        val segments = listOf(
            FlightSegmentSnapshot(
                activityId = "f-jan-1",
                status = FlightLifecycleStatus.COMPLETED,
                effectiveYear = 2026,
                effectiveMonth = 1,
                originAirportId = "krk",
                originCoordinates = krk,
                scheduledDestinationAirportId = "fra",
                scheduledDestinationCoordinates = fra
            ),
            FlightSegmentSnapshot(
                activityId = "f-jan-2",
                status = FlightLifecycleStatus.DIVERTED,
                effectiveYear = 2026,
                effectiveMonth = 1,
                originAirportId = "krk",
                originCoordinates = krk,
                scheduledDestinationAirportId = "fra",
                scheduledDestinationCoordinates = fra,
                actualDestinationAirportId = "cdg",
                actualDestinationCoordinates = cdg
            ),
            FlightSegmentSnapshot(
                activityId = "f-jun-planned",
                status = FlightLifecycleStatus.PLANNED,
                effectiveYear = 2026,
                effectiveMonth = 6,
                originAirportId = "krk",
                originCoordinates = krk,
                scheduledDestinationAirportId = "fra",
                scheduledDestinationCoordinates = fra
            ),
            FlightSegmentSnapshot(
                activityId = "f-dec-partial",
                status = FlightLifecycleStatus.COMPLETED,
                effectiveYear = 2026,
                effectiveMonth = 12,
                originAirportId = "krk",
                originCoordinates = krk,
                scheduledDestinationAirportId = "unknown",
                scheduledDestinationCoordinates = null
            ),
            FlightSegmentSnapshot(
                activityId = "f-prev-year",
                status = FlightLifecycleStatus.COMPLETED,
                effectiveYear = 2024,
                effectiveMonth = 8,
                originAirportId = "krk",
                originCoordinates = krk,
                scheduledDestinationAirportId = "fra",
                scheduledDestinationCoordinates = fra
            )
        )

        val summary = FlightStatisticsAggregator.aggregate(
            segments = segments,
            referenceYear = 2026,
            timeZoneId = "Europe/Warsaw"
        )

        assertEquals((1..12).toList(), summary.monthlyActivity.map { it.month })
        assertEquals(listOf(2026, 2024), summary.availableYears)

        val jan = summary.monthlyActivity[0]
        assertEquals(2, jan.completedFlightCount)
        assertEquals(1, jan.divertedFlightCount)
        assertEquals(
            FlightDistanceCalculator.greatCircleKm(krk, fra) + FlightDistanceCalculator.greatCircleKm(krk, cdg),
            jan.flownDistanceKm,
            1e-6
        )

        val feb = summary.monthlyActivity[1]
        assertEquals(0, feb.completedFlightCount)
        assertEquals(0.0, feb.flownDistanceKm, 1e-6)

        val jun = summary.monthlyActivity[5]
        assertEquals(0, jun.completedFlightCount)
        assertEquals(1, jun.plannedFlightCount)
        assertEquals(0.0, jun.flownDistanceKm, 1e-6)

        val dec = summary.monthlyActivity[11]
        assertEquals(1, dec.completedFlightCount)
        assertEquals(1, dec.flownSegmentsMissingCoordinates)
        assertEquals(true, dec.isPartialFlownDistance)
    }

    private fun sampleDto(completed: Int, flownKm: Double, missing: Int): FlightStatisticsDto {
        val period = FlightPeriodStatisticsDto(
            completedFlightCount = completed,
            completedOnScheduledRouteCount = completed,
            divertedFlightCount = 0,
            plannedFlightCount = 0,
            unconfirmedFlightCount = 0,
            cancelledFlightCount = 0,
            flownDistanceKm = flownKm,
            plannedDistanceKm = 0.0,
            unconfirmedDistanceKm = 0.0,
            flownSegmentsWithDistance = (completed - missing).coerceAtLeast(0),
            flownSegmentsMissingCoordinates = missing,
            plannedSegmentsWithDistance = 0,
            plannedSegmentsMissingCoordinates = 0,
            unconfirmedSegmentsWithDistance = 0,
            unconfirmedSegmentsMissingCoordinates = 0,
            partialFlownDistance = missing > 0
        )
        return FlightStatisticsDto(
            referenceYear = 2026,
            timeZoneId = "UTC",
            currentYear = period,
            allTime = period,
            methodology = FlightDistanceMethodologyDto(
                methodCode = FlightDistanceCalculator.METHODOLOGY_CODE,
                earthRadiusKm = FlightDistanceCalculator.MEAN_EARTH_RADIUS_KM,
                unit = "km",
                actualFlownGpsDistance = false,
                coordinateSource = FlightDistanceCalculator.COORDINATE_SOURCE_CODE,
                yearAttributionPolicy = FlightDistanceCalculator.YEAR_ATTRIBUTION_POLICY_CODE,
                divertedRoutePolicy = FlightDistanceCalculator.DIVERTED_ROUTE_POLICY_CODE
            )
        )
    }
}
