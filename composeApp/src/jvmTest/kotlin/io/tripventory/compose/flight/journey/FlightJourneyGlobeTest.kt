package io.tripventory.compose.flight.journey

import io.tripventory.compose.globe.GlobeMarkerKind
import io.tripventory.compose.globe.GlobeRouteKind
import io.tripventory.compose.globe.GlobeVector
import io.tripventory.shared.api.FlightJourneyAirportDto
import io.tripventory.shared.api.FlightJourneyDto
import io.tripventory.shared.api.FlightJourneyProgressDto
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.flight.journey.FlightJourneyEngine
import io.tripventory.shared.flight.journey.PositionSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FlightJourneyGlobeTest {
    private val krakow = FlightJourneyAirportDto("KRK", "Kraków", latitude = 50.0777, longitude = 19.7848)
    private val paris = FlightJourneyAirportDto("CDG", "Paris", latitude = 49.0097, longitude = 2.5479)
    private val lyon = FlightJourneyAirportDto("LYS", "Lyon", latitude = 45.7256, longitude = 5.0811)
    private val west = listOf(GeoCoordinate(50.07, 19.78), GeoCoordinate(50.2, 17.0))
    private val east = listOf(GeoCoordinate(50.1, 11.0), GeoCoordinate(49.8, 9.0))

    private fun journey(actual: FlightJourneyAirportDto? = null, origin: FlightJourneyAirportDto? = krakow, type: String? = "A21N") = FlightJourneyDto(
        flightId = "f", status = "COMPLETED", positionSource = "RECORDED_TRAJECTORY", phase = "LANDED", origin = origin, destination = paris,
        actualDestination = actual, progress = FlightJourneyProgressDto(distanceTraveledKm = 0.0, distanceRemainingKm = 0.0, totalDistanceKm = 0.0, progressFraction = 0.5, distanceBasis = "GREAT_CIRCLE"), aircraftTypeCode = type, evaluatedAtUtc = "2025-06-15T09:00:00Z",
    )

    private fun input(
        journey: FlightJourneyDto = journey(), source: PositionSource = PositionSource.RECORDED_TRAJECTORY, synthetic: Boolean = false,
        at: GeoCoordinate? = east.last(), heading: Double? = 262.0, segments: List<List<GeoCoordinate>> = listOf(west, east), inGap: Boolean = false,
        sun: Long? = null,
    ) = JourneyGlobeInput(journey, source, synthetic, at, heading, segments, inGap, sun, replaying = true)

    @Test
    fun onlyObservedPositionsLookObserved() {
        assertEquals(GlobeRouteKind.RECORDED, journeyFlownKind(PositionSource.RECORDED_TRAJECTORY, false))
        assertEquals(GlobeRouteKind.RECORDED, journeyFlownKind(PositionSource.LAST_KNOWN, false))
        assertEquals(GlobeRouteKind.LIVE, journeyFlownKind(PositionSource.LIVE_OBSERVED, false))
        assertEquals(GlobeRouteKind.ESTIMATED, journeyFlownKind(PositionSource.ESTIMATED, false))
        assertEquals(GlobeRouteKind.ESTIMATED, journeyFlownKind(PositionSource.ESTIMATED_HISTORICAL_ROUTE, false))
        for (source in PositionSource.entries) assertEquals(GlobeRouteKind.ESTIMATED, journeyFlownKind(source, true), "Synthetic $source")
        assertFalse(journeyGlobeScene(input(source = PositionSource.LIVE_OBSERVED, synthetic = true)).aircraft!!.live)
    }

    @Test
    fun missingTelemetryIsItsOwnLine() {
        val scene = journeyGlobeScene(input())
        val gap = scene.routes.single { it.kind == GlobeRouteKind.MISSING_TELEMETRY }
        assertEquals(listOf(GlobeVector.of(west.last()), GlobeVector.of(east.first())), gap.points)
        assertEquals(2, scene.routes.count { it.kind == GlobeRouteKind.RECORDED })
        val inside = journeyGlobeScene(input(at = null, inGap = true))
        assertNull(inside.aircraft, "No aircraft is drawn where nobody observed one.")
        assertTrue(inside.routes.none { it.kind == GlobeRouteKind.REMAINING })
    }

    @Test
    fun diversionKeepsTheAbandonedPlanApart() {
        val scene = journeyGlobeScene(input(journey(actual = lyon)))
        assertEquals(1, scene.routes.count { it.kind == GlobeRouteKind.ORIGINAL_PLAN })
        assertEquals(listOf("KRK", "LYS", "CDG"), scene.markers.map { it.label })
        assertEquals(GlobeMarkerKind.ABANDONED, scene.markers.last().kind)
        val rest = scene.routes.single { it.kind == GlobeRouteKind.REMAINING }.points
        assertTrue(GlobeVector.angle(rest.last(), GlobeVector.of(lyon.latitude, lyon.longitude)) < 1e-6)
        assertTrue(journeyGlobeScene(input()).routes.none { it.kind == GlobeRouteKind.ORIGINAL_PLAN })
    }

    @Test
    fun incompleteJourneysStillDraw() {
        val planned = journeyGlobeScene(input(source = PositionSource.UNAVAILABLE, at = null, heading = null, segments = emptyList()))
        assertNull(planned.aircraft)
        assertEquals(listOf(GlobeRouteKind.REMAINING), planned.routes.map { it.kind })
        val unknown = journeyGlobeScene(input(journey(origin = null), at = null, segments = emptyList()))
        assertTrue(unknown.routes.isEmpty())
        assertEquals(1, unknown.markers.size)
        val broken = krakow.copy(latitude = 200.0)
        assertEquals(1, journeyGlobeScene(input(journey(origin = broken), at = null, segments = emptyList())).markers.size)
    }

    @Test
    fun aircraftUsesReportedFactsAndTheSharedTypeCode() {
        val reported = assertNotNull(journeyGlobeScene(input()).aircraft)
        assertEquals(262.0, reported.headingDegrees)
        assertNull(reported.actor, "Until the aircraft is ready it is a plain silhouette.")
        val actor = io.tripventory.compose.globe.GlobeFrames.actor("A320", "easyjet")
        assertEquals(actor, journeyGlobeScene(input(), actor = actor).aircraft?.actor)
        val silent = assertNotNull(journeyGlobeScene(input(journey(type = null), heading = null)).aircraft)
        assertNull(silent.actor)
        assertEquals(259.0, silent.headingDegrees, 6.0, "Without a reported heading the nose points along the route.")
    }

    @Test
    fun illuminationUsesTheDepictedInstant() {
        assertNull(journeyGlobeScene(input()).subsolarPoint, "An unknown instant claims nothing about the Sun.")
        val instant = 1_749_978_000_000L
        assertEquals(GlobeVector.of(FlightJourneyEngine.subsolarPoint(instant)), journeyGlobeScene(input(sun = instant)).subsolarPoint)
    }

    @Test
    fun aPastFlightIsLitAsItWasThen() {
        fun at(iso: String) = kotlin.time.Instant.parse(iso).toEpochMilliseconds()
        val flown = journey().copy(scheduledDepartureUtc = "2025-06-15T06:00:00Z", scheduledArrivalUtc = "2025-06-15T08:00:00Z")
        assertEquals(at("2025-06-15T08:00:00Z"), journeyGlobeInstant(flown, null, null, 0), "Not the day the page was opened.")
        assertNull(journeyGlobeInstant(flown, null, 0.5, 0), "No trustworthy replay instant for an estimated route.")
        assertEquals(at("2025-06-15T06:20:00Z"), journeyGlobeInstant(flown, "2025-06-15T06:20:00Z", 0.5, 0), "A recorded time wins.")
        assertNull(journeyGlobeInstant(journey(), null, 0.5, 0), "A date-only flight has no time of day.")
        val airborne = flown.copy(phase = "CRUISING", positionSource = "LIVE_OBSERVED")
        assertEquals(at("2025-06-15T09:01:00Z"), journeyGlobeInstant(airborne, null, null, 60))
        assertNull(journeyGlobeInstant(airborne.copy(evaluatedAtUtc = "?"), null, null, 0))
    }

    @Test
    fun globeOnlyCamerasHaveAFlatEquivalent() {
        assertEquals(JourneyCameraMode.FOLLOW_AIRCRAFT, JourneyCameraMode.CHASE_AIRCRAFT.onFlatMap())
        assertEquals(JourneyCameraMode.FIT_ROUTE, JourneyCameraMode.CINEMATIC.onFlatMap())
        assertEquals(JourneyCameraMode.FIT_ROUTE, JourneyCameraMode.OVERVIEW.onFlatMap())
        assertEquals(JourneyCameraMode.FREE_EXPLORE, JourneyCameraMode.FREE_EXPLORE.onFlatMap())
    }

    @Test
    fun liveFixDoesNotTurnAnEstimatedRouteIntoTelemetry() {
        val path = journeyDisplayedPath(emptyList(), west + east, emptySet(),
            PositionSource.LIVE_OBSERVED, false, false, null, 0.5)
        assertEquals(PositionSource.ESTIMATED, path.source)
        val scene = journeyGlobeScene(input(source = PositionSource.LIVE_OBSERVED, segments = path.segments)
            .let { JourneyGlobeInput(it.journey, it.source, false, it.aircraftPosition, it.aircraftHeading,
                it.flownSegments, false, null, flownSource = path.source, replaying = true) })
        assertTrue(scene.aircraft!!.live)
        assertTrue(scene.routes.any { it.kind == GlobeRouteKind.ESTIMATED })
        assertTrue(scene.routes.none { it.kind == GlobeRouteKind.LIVE || it.kind == GlobeRouteKind.RECORDED })
    }

    @Test
    fun missingTelemetryAtExactReplayBoundaryNeverConnectsObservedSegments() {
        val track = west + east
        val frame = io.tripventory.shared.flight.journey.ReplayFrame(
            position = east.first(), headingDegrees = 90.0, progressFraction = 0.5,
            distanceTraveledKm = 100.0, distanceRemainingKm = 100.0,
            fromRecordedTrack = true, segmentIndex = 1,
        )
        val path = journeyDisplayedPath(track, track, setOf(2), PositionSource.RECORDED_TRAJECTORY,
            false, true, frame, 0.5)
        assertEquals(listOf(west, listOf(east.first())), path.segments)
        val scene = journeyGlobeScene(input(segments = path.segments))
        assertEquals(1, scene.routes.count { it.kind == GlobeRouteKind.RECORDED })
        assertEquals(1, scene.routes.count { it.kind == GlobeRouteKind.MISSING_TELEMETRY })
    }

    @Test
    fun landedIncompleteTrackNeverSuggestsThatRemainingLegIsStillToFly() {
        val scene = journeyGlobeScene(JourneyGlobeInput(journey(), PositionSource.RECORDED_TRAJECTORY,
            false, west.last(), 90.0, listOf(west), false, null))
        assertTrue(scene.routes.none { it.kind == GlobeRouteKind.REMAINING })
    }

    @Test
    fun replayFallbackWithCurrentLiveStateIsStillEstimated() {
        val route = west + east
        val frame = FlightJourneyEngine.prepareReplay(emptyList(), route)(0.5)
        assertNotNull(frame)
        val path = journeyDisplayedPath(emptyList(), route, emptySet(), PositionSource.LIVE_OBSERVED,
            false, true, frame, 0.5)
        assertEquals(PositionSource.ESTIMATED_HISTORICAL_ROUTE, path.source)
        assertTrue(GlobeVector.angle(GlobeVector.of(frame.position), GlobeVector.of(path.segments.single().last())) < 1e-6)
    }

    @Test
    fun observedTrackSurvivesUnavailableOrEstimatedCurrentFix() {
        for (source in listOf(PositionSource.UNAVAILABLE, PositionSource.ESTIMATED)) {
            val path = journeyDisplayedPath(west, west + east, emptySet(), source, false, false, null, 0.5)
            assertEquals(PositionSource.RECORDED_TRAJECTORY, path.source)
            assertEquals(listOf(west), path.segments)
        }
        val cancelled = journeyDisplayedPath(west, west + east, emptySet(), PositionSource.UNAVAILABLE,
            false, false, null, 0.5, cancelled = true)
        assertTrue(cancelled.segments.isEmpty())
    }

    @Test
    fun cancelledAndCompletedDiversionNeverClaimRemainingFlight() {
        assertFalse(journeyCanShowRemaining(journey().copy(status = "CANCELLED", phase = "CANCELLED"), true, false))
        assertFalse(journeyCanShowRemaining(journey(actual = lyon).copy(phase = "DIVERTED"), false, false))
        assertTrue(journeyCanShowRemaining(journey(actual = lyon).copy(status = "PLANNED", phase = "DIVERTED",
            positionSource = "LIVE_OBSERVED"), false, false))
    }
}
