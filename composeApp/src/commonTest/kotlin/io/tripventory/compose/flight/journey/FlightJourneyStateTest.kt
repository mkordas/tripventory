package io.tripventory.compose.flight.journey

import androidx.compose.ui.graphics.Color
import io.tripventory.compose.DeviceLocationError
import io.tripventory.compose.explore.canReacquire
import io.tripventory.shared.api.FlightTrackPointDto
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.shared.flight.journey.FlightJourneyPhase
import io.tripventory.shared.flight.journey.PositionSource
import io.tripventory.shared.marginalia.DistanceUnit
import io.tripventory.shared.api.FlightJourneyDto
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.api.FlightJourneyAirportDto
import io.tripventory.shared.api.FlightJourneyPositionDto
import io.tripventory.shared.api.FlightJourneyProgressDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FlightJourneyStateTest {
    @Test
    fun `journey header describes replay without changing the historical phase`() {
        for (phase in FlightJourneyPhase.entries) {
            assertEquals(phaseLabelKey(phase), journeyHeaderLabelKey(phase, isReplaying = false))
            assertEquals(UiTextFlightJourney.REPLAY, journeyHeaderLabelKey(phase, isReplaying = true))
        }
    }

    @Test
    fun `historical solar layer never substitutes the current flight evaluation instant`() {
        val evaluated = "2026-12-23T12:00:00Z"
        val recorded = "2020-05-01T10:00:00Z"
        val expected = kotlin.time.Instant.parse(recorded).toEpochMilliseconds()
        assertEquals(expected, journeySolarEpochMillis(true, recorded, evaluated, 3600))
        assertEquals(null, journeySolarEpochMillis(true, null, evaluated, 3600))
        assertEquals(null, journeySolarEpochMillis(true, "invalid", evaluated, 3600))
        assertEquals(kotlin.time.Instant.parse(evaluated).toEpochMilliseconds() + 60_000,
            journeySolarEpochMillis(false, null, evaluated, 60))
        assertEquals(null, journeySolarEpochMillis(false, null, "invalid", 60))
    }

    @Test
    fun `scheduled direct distance never uses the diverted destination or recorded track length`() {
        val journey = FlightJourneyDto(
            flightId = "test", status = "DIVERTED", positionSource = "RECORDED_TRAJECTORY", phase = "DIVERTED",
            origin = FlightJourneyAirportDto("AAA", "Start", latitude = 0.0, longitude = 0.0),
            destination = FlightJourneyAirportDto("BBB", "Scheduled", latitude = 0.0, longitude = 10.0),
            actualDestination = FlightJourneyAirportDto("CCC", "Diverted", latitude = 0.0, longitude = 20.0),
            evaluatedAtUtc = "2026-12-22T12:00:00Z",
            progress = FlightJourneyProgressDto(totalDistanceKm = 2500.0, distanceBasis = "RECORDED_TRACK"),
        )
        assertEquals(1111.95, checkNotNull(plannedJourneyDistanceKm(journey)), 0.02)
        assertEquals(2500.0, journey.progress.totalDistanceKm)
        assertEquals(null, plannedJourneyDistanceKm(journey.copy(destination = null)))
        assertEquals(null, plannedJourneyDistanceKm(journey.copy(origin = null)))
        assertEquals(null, plannedJourneyDistanceKm(journey.copy(destination = journey.destination?.copy(latitude = 91.0))))
    }

    @Test
    fun `fit includes northern arc and recorded detour across the date line`() {
        val planned = listOf(GeoCoordinate(45.0, 170.0), GeoCoordinate(56.0, -180.0), GeoCoordinate(45.0, -165.0))
        val bounds = checkNotNull(journeyBounds(planned, listOf(GeoCoordinate(42.0, 160.0))))
        assertTrue(bounds.crossesAntimeridian)
        assertTrue(bounds.contains(56.0, -180.0))
        assertTrue(bounds.contains(42.0, 160.0))
        assertFalse(bounds.contains(45.0, 0.0))
        assertEquals(null, journeyBounds(emptyList(), emptyList()))
    }

    @Test
    fun `retry signal loss but never request revoked permissions automatically`() {
        assertTrue(canReacquire(null))
        assertTrue(canReacquire(DeviceLocationError.GPS_PROVIDER_UNAVAILABLE))
        assertFalse(canReacquire(DeviceLocationError.LOCATION_PERMISSION_REVOKED))
        assertFalse(canReacquire(DeviceLocationError.PRECISE_LOCATION_REQUIRED))
        assertFalse(canReacquire(DeviceLocationError.GPS_DISABLED))
    }

    @Test
    fun `offline estimate advances without claiming landing or moving observed data`() {
        val snapshot = FlightJourneyDto(
            flightId = "test", status = "PLANNED", positionSource = "ESTIMATED", phase = "SCHEDULED",
            origin = FlightJourneyAirportDto("AAA", "Start", latitude = 0.0, longitude = 0.0),
            destination = FlightJourneyAirportDto("BBB", "End", latitude = 0.0, longitude = 20.0),
            scheduledDepartureUtc = "2026-12-22T10:00:00Z", scheduledArrivalUtc = "2026-12-22T12:00:00Z",
            evaluatedAtUtc = "2026-12-22T10:00:00Z", currentPosition = FlightJourneyPositionDto(0.0, 0.0),
            progress = FlightJourneyProgressDto(distanceBasis = "SCHEDULE_ESTIMATE")
        )
        val prepared = checkNotNull(snapshot.copy(
            providerCode = "AERODATABOX", isSynthetic = false, positionSource = "LIVE_OBSERVED",
            currentPosition = FlightJourneyPositionDto(1.0, 2.0, altitudeMeters = 10500)
        ).offlineSnapshot())
        assertEquals("ESTIMATED", prepared.positionSource)
        assertEquals(null, prepared.providerCode)
        assertEquals(null, prepared.currentPosition?.altitudeMeters)
        assertTrue(prepared.flownTrack.isEmpty())
        assertEquals(null, snapshot.copy(status = "CANCELLED").offlineSnapshot())
        val recorded = snapshot.copy(
            providerCode = "WINGBITS", archiveState = "SAVED", status = "COMPLETED",
            flownTrack = listOf(
                FlightTrackPointDto("2026-12-22T10:00:00Z", 0.0, 0.0),
                FlightTrackPointDto("2026-12-22T12:00:00Z", 0.0, 20.0)
            )
        )
        assertEquals(recorded, recorded.offlineSnapshot())
        assertEquals(null, recorded.copy(archiveState = "SESSION").offlineSnapshot())
        assertEquals(null, recorded.copy(isSynthetic = true).offlineSnapshot())
        assertEquals(null, recorded.copy(status = "CANCELLED").offlineSnapshot())
        assertEquals(null, recorded.copy(providerCode = "OTHER").offlineSnapshot())
        val halfway = snapshot.advanceEstimate(3600)
        assertEquals(0.5, halfway.progress.progressFraction)
        assertEquals(10.0, checkNotNull(halfway.currentPosition).longitude, 0.001)
        assertEquals("UNKNOWN", snapshot.advanceEstimate(7200).phase)
        val observed = snapshot.copy(positionSource = "LIVE_OBSERVED")
        assertEquals(observed, observed.advanceEstimate(3600))
    }

    @Test
    fun `prepared estimate restores confirmed personal arrival not the ETA`() {
        val journey = FlightJourneyDto(
            flightId = "test", flightNumber = "ZZ123", status = "PLANNED", positionSource = "ESTIMATED",
            phase = "UNKNOWN",
            origin = FlightJourneyAirportDto("AAA", "Start", latitude = 0.0, longitude = 0.0),
            destination = FlightJourneyAirportDto("BBB", "End", latitude = 0.0, longitude = 20.0),
            scheduledDepartureUtc = "2026-12-31T18:10:00Z", scheduledArrivalUtc = "2026-12-31T20:25:00Z",
            revisedArrivalUtc = "2026-12-31T20:24:00Z",
            evaluatedAtUtc = "2027-01-01T10:00:00Z",
            progress = FlightJourneyProgressDto(distanceBasis = "SCHEDULE_ESTIMATE"),
        )
        val saved = io.tripventory.shared.domain.SavedFlightOption(
            id = "test", flightNumber = "ZZ123", routeLabel = "AAA–BBB", status = "COMPLETED",
            departureZone = "Europe/Madrid", arrivalZone = "Europe/Madrid",
            actualDepartureLocal = "2026-12-31T19:29", actualDepartureOffset = "+01:00",
            actualArrivalLocal = "2026-12-31T21:17", actualArrivalOffset = "+01:00",
            originIata = "AAA", destinationIata = "BBB", scheduledDestinationIata = "BBB",
            scheduledDepartureInstant = "2026-12-31T18:10:00Z", scheduledArrivalInstant = "2026-12-31T20:25:00Z",
        )
        val restored = journey.withSavedActualTimes(saved).advanceEstimate(0)
        assertEquals("2026-12-31T20:17:00Z", restored.actualArrivalUtc)
        assertEquals("2026-12-31T18:29:00Z", restored.actualDepartureUtc)
        assertEquals("LANDED", restored.phase)
        assertEquals("ESTIMATED", restored.positionSource)
        assertTrue(restored.flownTrack.isEmpty())
        assertEquals(null, journey.withSavedActualTimes(saved.copy(actualArrivalOffset = null)).actualArrivalUtc)
        assertEquals(journey, journey.withSavedActualTimes(saved.copy(id = "different")))
        assertEquals(journey, journey.withSavedActualTimes(saved.copy(scheduledDepartureInstant = "2026-12-30T18:10:00Z")))
        assertEquals(journey, journey.withSavedActualTimes(saved.copy(status = "CANCELLED")))
        assertEquals(journey, journey.withSavedActualTimes(saved.copy(actualDestinationIata = "CCC")))
        assertEquals(null, journey.withSavedActualTimes(saved.copy(actualArrivalLocal = "2027-01-02T21:17")).actualArrivalUtc)
        assertEquals(null, journey.withSavedActualTimes(saved.copy(actualArrivalLocal = "2026-12-31T18:17")).actualArrivalUtc)
        assertEquals("UNKNOWN", journey.advanceEstimate(1).phase)
    }

    @Test
    fun `prepared flight follows revised and actual time instead of original schedule`() {
        val flight = FlightJourneyDto(
            flightId = "test", status = "PLANNED", positionSource = "ESTIMATED", phase = "SCHEDULED",
            scheduledDepartureUtc = "2026-12-22T10:00:00Z", scheduledArrivalUtc = "2026-12-22T12:00:00Z",
            revisedDepartureUtc = "2026-12-22T11:00:00Z", revisedArrivalUtc = "2026-12-22T13:00:00Z",
            evaluatedAtUtc = "2026-12-22T10:00:00Z", progress = FlightJourneyProgressDto(distanceBasis = "SCHEDULE_ESTIMATE"),
        )
        fun at(value: String) = kotlin.time.Instant.parse("2026-12-22T" + value + ":00Z")
        assertFalse(flight.isActivePreparedEstimate(at("10:30")))
        assertTrue(flight.isActivePreparedEstimate(at("12:30")))
        assertFalse(flight.isActivePreparedEstimate(at("13:00")))
        val actual = flight.copy(actualDepartureUtc = "2026-12-22T11:30:00Z")
        assertFalse(actual.isActivePreparedEstimate(at("11:15")))
        assertTrue(actual.isActivePreparedEstimate(at("11:30")))
        assertFalse(actual.copy(status = "COMPLETED").isActivePreparedEstimate(at("12:00")))
        assertFalse(actual.copy(actualArrivalUtc = "2026-12-22T12:00:00Z").isActivePreparedEstimate(at("12:00")))
    }

    @Test
    fun `offline preparation rejects stale flight identity but accepts new telemetry`() {
        val requested = FlightJourneyDto(
            flightId = "test", flightNumber = "LO123", status = "PLANNED", positionSource = "ESTIMATED", phase = "SCHEDULED",
            origin = FlightJourneyAirportDto("AAA", "Start", latitude = 0.0, longitude = 0.0),
            destination = FlightJourneyAirportDto("BBB", "End", latitude = 0.0, longitude = 20.0),
            scheduledDepartureUtc = "2026-12-22T10:00:00Z", scheduledArrivalUtc = "2026-12-22T12:00:00Z",
            evaluatedAtUtc = "2026-12-22T10:00:00Z", progress = FlightJourneyProgressDto(distanceBasis = "SCHEDULE_ESTIMATE"),
        )
        assertTrue(requested.isCurrentPreparationTarget(requested.copy(
            archiveState = "LINKED", currentPosition = FlightJourneyPositionDto(0.0, 10.0),
            origin = requested.origin?.copy(name = "Localized start"),
        )))
        assertFalse(requested.isCurrentPreparationTarget(requested.copy(scheduledArrivalUtc = "2026-12-22T13:00:00Z")))
        assertFalse(requested.isCurrentPreparationTarget(requested.copy(destination = requested.destination?.copy(longitude = 30.0))))
        assertFalse(requested.isCurrentPreparationTarget(requested.copy(status = "CANCELLED")))
        assertFalse(requested.isCurrentPreparationTarget(null))
        val landed = requested.copy(status = "COMPLETED", actualArrivalUtc = "2026-12-22T12:00:00Z")
        assertFalse(landed.isCurrentPreparationTarget(landed.copy(actualArrivalUtc = "2026-12-22T12:30:00Z")))
    }

    @Test
    fun `live position expires on the clock or a failed refresh without changing replay provenance`() {
        assertEquals(PositionSource.LIVE_OBSERVED, presentedPositionSource(PositionSource.LIVE_OBSERVED, 300, false))
        assertEquals(PositionSource.LAST_KNOWN, presentedPositionSource(PositionSource.LIVE_OBSERVED, 301, false))
        assertEquals(PositionSource.LAST_KNOWN, presentedPositionSource(PositionSource.LIVE_OBSERVED, 20, true))
        assertEquals(PositionSource.LAST_KNOWN, presentedPositionSource(PositionSource.LIVE_OBSERVED, null, false))
        assertEquals(PositionSource.RECORDED_TRAJECTORY, presentedPositionSource(PositionSource.RECORDED_TRAJECTORY, 301, true))
    }

    @Test
    fun `camera mode switches from follow or fit route to free explore on user gesture`() {
        assertEquals(JourneyCameraMode.FREE_EXPLORE, cameraModeAfterUserGesture(JourneyCameraMode.FOLLOW_AIRCRAFT))
        assertEquals(JourneyCameraMode.FREE_EXPLORE, cameraModeAfterUserGesture(JourneyCameraMode.FREE_EXPLORE))
        assertEquals(JourneyCameraMode.FREE_EXPLORE, cameraModeAfterUserGesture(JourneyCameraMode.FIT_ROUTE))
    }

    @Test
    fun `reconciledJourneyDistances guarantees Flown plus Remaining equals Total`() {
        val (flown, rem) = reconciledJourneyDistances(554.4, 692.4, 1247.0, DistanceUnit.KILOMETERS)
        assertEquals(554.0, checkNotNull(flown), 1e-6)
        assertEquals(693.0, checkNotNull(rem), 1e-6)
        assertEquals(1247.0, flown + rem, 1e-6)
    }

    @Test
    fun `unit formatting converts distance, speed, and altitude accurately`() {
        assertEquals("1\u2009234 km", formatJourneyDistance(1234.4, DistanceUnit.KILOMETERS))
        assertEquals("767 mi", formatJourneyDistance(1234.4, DistanceUnit.MILES))
        assertEquals("842 km/h", formatJourneySpeed(842, DistanceUnit.KILOMETERS))
        assertEquals("523 mph", formatJourneySpeed(842, DistanceUnit.MILES))
        assertEquals("10\u2009970 m", formatJourneyAltitude(10970, DistanceUnit.KILOMETERS))
        assertEquals("35\u2009991 ft", formatJourneyAltitude(10970, DistanceUnit.MILES))
    }

    @Test
    fun `only LIVE_OBSERVED uses green success accent per DESIGN_SYSTEM`() {
        val brand = Color(0xFF879CF3)
        val live = presentPositionSource(PositionSource.LIVE_OBSERVED, brand, Color.DarkGray, Color.LightGray)
        assertTrue(live.isLiveObserved)
        assertEquals(UiTextFlightJourney.LIVE_NOTE, live.noteKey)
        assertEquals(TripventorySemanticColors.success, live.accent)

        val estimated = presentPositionSource(PositionSource.ESTIMATED, brand, Color.DarkGray, Color.LightGray)
        assertFalse(estimated.isLiveObserved)
        assertEquals(brand, estimated.accent)

        val lastKnown = presentPositionSource(PositionSource.LAST_KNOWN, brand, Color.DarkGray, Color.LightGray)
        assertTrue(lastKnown.isWarning)
        assertEquals(TripventorySemanticColors.warning, lastKnown.accent)

        val synthetic = presentPositionSource(PositionSource.LIVE_OBSERVED, brand, Color.DarkGray, Color.LightGray, isSynthetic = true)
        assertFalse(synthetic.isLiveObserved)
        assertEquals(UiTextFlightJourney.SOURCE_DEMO, synthetic.labelKey)
        assertEquals(brand, synthetic.accent)
    }

    @Test
    fun `formatJourneyClockTime converts UTC instants to airport local timezone`() {
        assertEquals("08:00", formatJourneyClockTime("2025-06-15T06:00:00Z", "Europe/Warsaw"))
        assertEquals("10:30", formatJourneyClockTime("2025-06-15T08:30:00Z", "Europe/Paris"))
        assertEquals("06:00 UTC", formatJourneyClockTime("2025-06-15T06:00:00Z", null))
    }

    @Test
    fun `offlineSnapshot preserves revised and actual departure times for delayed flights`() {
        val delayed = FlightJourneyDto(
            flightId = "d1", status = "PLANNED", positionSource = "ESTIMATED", phase = "DELAYED",
            origin = FlightJourneyAirportDto("KRK", "Krakow", latitude = 50.07, longitude = 19.78),
            destination = FlightJourneyAirportDto("CDG", "Paris", latitude = 49.00, longitude = 2.55),
            scheduledDepartureUtc = "2026-12-22T10:00:00Z", scheduledArrivalUtc = "2026-12-22T12:00:00Z",
            revisedDepartureUtc = "2026-12-22T11:00:00Z", revisedArrivalUtc = "2026-12-22T13:00:00Z",
            actualDepartureUtc = "2026-12-22T11:05:00Z",
            evaluatedAtUtc = "2026-12-22T11:10:00Z",
            progress = FlightJourneyProgressDto(distanceBasis = "SCHEDULE_ESTIMATE")
        )
        val snap = checkNotNull(delayed.offlineSnapshot())
        assertEquals("2026-12-22T11:00:00Z", snap.revisedDepartureUtc)
        assertEquals("2026-12-22T13:00:00Z", snap.revisedArrivalUtc)
        assertEquals("2026-12-22T11:05:00Z", snap.actualDepartureUtc)
    }

    @Test
    fun `advanceEstimate creates position when initial ESTIMATED DTO has null currentPosition`() {
        val noPos = FlightJourneyDto(
            flightId = "p1", status = "PLANNED", positionSource = "ESTIMATED", phase = "SCHEDULED",
            origin = FlightJourneyAirportDto("AAA", "Start", latitude = 0.0, longitude = 0.0),
            destination = FlightJourneyAirportDto("BBB", "End", latitude = 0.0, longitude = 20.0),
            scheduledDepartureUtc = "2026-12-22T10:00:00Z", scheduledArrivalUtc = "2026-12-22T12:00:00Z",
            evaluatedAtUtc = "2026-12-22T10:00:00Z", currentPosition = null,
            progress = FlightJourneyProgressDto(distanceBasis = "SCHEDULE_ESTIMATE")
        )
        val advanced = noPos.advanceEstimate(3600)
        assertEquals(10.0, checkNotNull(advanced.currentPosition).longitude, 0.01)
    }

    @Test
    fun `replay progress advances monotonically and clamps at 1`() {
        val next = advanceReplayProgress(0.2, elapsedMs = 1000L, speedMultiplier = 6, baseDurationSeconds = 60.0)
        assertEquals(0.3, next, 1e-6)
        assertEquals(1.0, advanceReplayProgress(0.95, elapsedMs = 10_000L, speedMultiplier = 16))
    }
}
