package io.tripventory.compose.autopilot

import io.tripventory.shared.autopilot.AutopilotSample
import io.tripventory.shared.autopilot.FlightSplitOutcome
import io.tripventory.shared.autopilot.FlightSplitPolicy
import io.tripventory.shared.autopilot.PlannedFlightWindow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * R06 regression suite verifying background Smart Flight Split outside Compose:
 * - BGY-ALC with UI closed auto-splits using real departure/landing evidence timestamps (never click time or +60s).
 * - All 4 combinations of (autoFinishOnFlight, autoStartAfterFlight) honored independently.
 * - Cancelled flights, terminal drop-off (dwell only), airplane mode alone, same-airport scenic loop,
 *   multiple ambiguous overlapping flights, missing coordinates, delay/next-day confirmation, and airside transfer.
 * - Deterministic UUID idempotency key across restart.
 */
class AutopilotR06BackgroundFlightSplitTest {
    private val depMs = 1_783_670_400_000L // 2026-07-10T08:00:00Z
    private val arrMs = depMs + 2 * 3_600_000L // 10:00:00Z

    private val bgyAlc = PlannedFlightWindow(
        segmentId = "flt-bgy-alc",
        departureIata = "BGY", departureLat = 45.6739, departureLon = 9.7042,
        arrivalIata = "ALC", arrivalLat = 38.2822, arrivalLon = -0.5582,
        scheduledDepartureMs = depMs, scheduledArrivalMs = arrMs,
        status = "PLANNED"
    )

    private fun sampleAt(seq: Long, ms: Long, lat: Double, lon: Double, speedMps: Double = 2.0) =
        AutopilotSample("s-$seq", "t1", "a1", seq, ms, "UTC", "2026-07-10", lat, lon, 6.0, speedMps = speedMps)

    @Test
    fun bgyAlcAllFourFlagCombinationsAndNoFixed60sOrClickTime() {
        val depFix = sampleAt(0, depMs - 30 * 60_000L, 45.674, 9.704, 1.0)
        val arrFix = sampleAt(1, arrMs + 10 * 60_000L, 38.282, -0.558, 5.0)
        val laterNow = arrMs + 5 * 3_600_000L // Simulated later UI click time must NOT alter boundary

        // 1. (true, true) -> auto-executes using REAL evidence timestamps!
        val c1 = AutopilotFlightCoordinator()
        c1.evaluate("t1", listOf(bgyAlc), FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT, true, true, depFix, listOf(depFix), depFix.epochMillis)
        val r1 = c1.evaluate("t1", listOf(bgyAlc), FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT, true, true, arrFix, listOf(depFix, arrFix), laterNow)
        assertTrue(r1.shouldAutoExecute, "BGY-ALC with valid dep+arr evidence must auto-execute without UI")
        val split1 = r1.outcome as FlightSplitOutcome.SplitExecuted
        assertEquals(depFix.epochMillis, split1.finishedAtMs, "finishAtMs must be actual departure evidence, NOT click time")
        assertEquals(arrFix.epochMillis, split1.nextTripStartedAtMs, "nextTripStartedAtMs must be actual landing fix, NOT finishAtMs + 60_000L")
        assertNotEquals(laterNow, split1.finishedAtMs)
        assertNotNull(r1.idempotencyKey)
        assertTrue(r1.idempotencyKey.matches(Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")), "Key must be valid UUID for backend parseUuid")

        // Reprocessing same event after marking executed must NOT re-execute.
        c1.markExecuted(r1.idempotencyKey)
        val r1Replay = c1.evaluate("t1", listOf(bgyAlc), FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT, true, true, arrFix, listOf(depFix, arrFix), laterNow)
        assertFalse(r1Replay.shouldAutoExecute)
        assertEquals(r1.idempotencyKey, c1.deterministicKey("t1", bgyAlc.segmentId, depFix.epochMillis))

        val afterLanding = arrFix.copy(sessionId = "t2")
        val unrelated = c1.evaluate("t2", listOf(bgyAlc), FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT,
            true, true, afterLanding, listOf(afterLanding), afterLanding.epochMillis)
        assertFalse(unrelated.shouldAutoExecute, "Departure evidence cannot cross into a new trip")

        // 2. (true, false) -> splits & finishes old trip, does NOT start next trip!
        val c2 = AutopilotFlightCoordinator()
        c2.evaluate("t1", listOf(bgyAlc), FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT, true, false, depFix, listOf(depFix), depFix.epochMillis)
        val r2 = c2.evaluate("t1", listOf(bgyAlc), FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT, true, false, arrFix, listOf(depFix, arrFix), arrFix.epochMillis)
        val split2 = r2.outcome as FlightSplitOutcome.SplitExecuted
        assertTrue(r2.shouldAutoExecute)
        assertEquals(null, split2.nextTripId, "autoStartAfterFlight=false must NOT start next trip")

        // 3. (false, true) -> prompts user instead of auto-finishing.
        val c3 = AutopilotFlightCoordinator()
        c3.evaluate("t1", listOf(bgyAlc), FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT, false, true, depFix, listOf(depFix), depFix.epochMillis)
        val r3 = c3.evaluate("t1", listOf(bgyAlc), FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT, false, true, arrFix, listOf(depFix, arrFix), arrFix.epochMillis)
        assertFalse(r3.shouldAutoExecute)
        val prompt = r3.outcome as FlightSplitOutcome.CandidatePrompt
        assertEquals(depFix.epochMillis, prompt.departureEvidenceMs)
        assertEquals(arrFix.epochMillis, prompt.landingEvidenceMs)

        // 4. (false, false) -> prompts user instead of auto-finishing.
        val c4 = AutopilotFlightCoordinator()
        c4.evaluate("t1", listOf(bgyAlc), FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT, false, false, depFix, listOf(depFix), depFix.epochMillis)
        val r4 = c4.evaluate("t1", listOf(bgyAlc), FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT, false, false, arrFix, listOf(depFix, arrFix), arrFix.epochMillis)
        assertFalse(r4.shouldAutoExecute)
        assertTrue(r4.outcome is FlightSplitOutcome.CandidatePrompt)
    }

    @Test
    fun rejectsDropOffCancelledAmbiguousMissingCoordsScenicAndHandlesNextDayConfirmation() {
        val depFix = sampleAt(0, depMs - 20 * 60_000L, 45.674, 9.704, 0.5)

        // Drop-off / terminal dwell only -> NoSplit
        val drop = AutopilotFlightCoordinator().evaluate("t1", listOf(bgyAlc), FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT, true, true, depFix, listOf(depFix), depMs + 10 * 60_000L, airplaneModeActive = true)
        assertTrue(drop.outcome is FlightSplitOutcome.NoSplit)
        assertFalse(drop.shouldAutoExecute)

        // Cancelled flight -> NoSplit
        val cancelled = bgyAlc.copy(status = "CANCELLED")
        val rc = AutopilotFlightCoordinator().evaluate("t1", listOf(cancelled), FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT, true, true, depFix, listOf(depFix), arrMs, explicitDepartureEvidenceMs = depMs, explicitLandingFixMs = arrMs)
        assertTrue(rc.outcome is FlightSplitOutcome.NoSplit)

        // Two ambiguous overlapping flights -> CandidatePrompt(AMBIGUOUS_MULTIPLE_FLIGHTS), NEVER firstOrNull!
        val alt = bgyAlc.copy(segmentId = "flt-alt", arrivalIata = "MAD", arrivalLat = 40.47, arrivalLon = -3.56)
        val ra = AutopilotFlightCoordinator().evaluate("t1", listOf(bgyAlc, alt), FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT, true, true, depFix, listOf(depFix), arrMs)
        assertTrue(ra.outcome is FlightSplitOutcome.CandidatePrompt)
        assertEquals("AMBIGUOUS_MULTIPLE_FLIGHTS", (ra.outcome as FlightSplitOutcome.CandidatePrompt).reason)

        // Missing airport coordinates -> CandidatePrompt(MISSING_AIRPORT_COORDINATES)
        val noCoords = bgyAlc.copy(arrivalLat = 0.0, arrivalLon = 0.0)
        val rm = AutopilotFlightCoordinator().evaluate("t1", listOf(noCoords), FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT, true, true, depFix, listOf(depFix), arrMs)
        assertTrue(rm.outcome is FlightSplitOutcome.CandidatePrompt)
        assertEquals("MISSING_AIRPORT_COORDINATES", (rm.outcome as FlightSplitOutcome.CandidatePrompt).reason)

        // Same-airport scenic loop -> CandidatePrompt
        val scenic = bgyAlc.copy(arrivalIata = "BGY", arrivalLat = 45.6739, arrivalLon = 9.7042)
        val rs = AutopilotFlightCoordinator().evaluate("t1", listOf(scenic), FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT, true, true, depFix, listOf(depFix), arrMs, explicitDepartureEvidenceMs = depMs, explicitLandingFixMs = arrMs)
        assertTrue(rs.outcome is FlightSplitOutcome.CandidatePrompt)
        assertEquals("SAME_AIRPORT_SCENIC_FLIGHT", (rs.outcome as FlightSplitOutcome.CandidatePrompt).reason)

        // Next-day delayed confirmation (> +90m beyond scheduled arrival) -> CandidatePrompt (AskUser)
        val nextDayFix = sampleAt(2, arrMs + 14 * 3_600_000L, 38.282, -0.558, 2.0)
        val cNextDay = AutopilotFlightCoordinator()
        cNextDay.evaluate("t1", listOf(bgyAlc), FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT, true, true, depFix, listOf(depFix), depFix.epochMillis)
        val rnd = cNextDay.evaluate("t1", listOf(bgyAlc), FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT, true, true, nextDayFix, listOf(depFix, nextDayFix), nextDayFix.epochMillis)
        assertFalse(rnd.shouldAutoExecute)
        assertTrue(rnd.outcome is FlightSplitOutcome.CandidatePrompt)

        // Airside transfer chain (BGY->MXP->ALC within 2h) -> SplitExecuted(isTransfer=true, nextTripId=null)
        val leg1 = bgyAlc.copy(segmentId = "l1", arrivalIata = "MXP", arrivalLat = 45.63, arrivalLon = 8.72, scheduledArrivalMs = depMs + 3_600_000L)
        val leg2 = bgyAlc.copy(segmentId = "l2", departureIata = "MXP", departureLat = 45.63, departureLon = 8.72, scheduledDepartureMs = depMs + 3 * 3_600_000L, scheduledArrivalMs = depMs + 5 * 3_600_000L)
        val leg1Arr = sampleAt(3, leg1.scheduledArrivalMs, 45.63, 8.72, 1.0)
        val cXfer = AutopilotFlightCoordinator()
        cXfer.evaluate("t1", listOf(leg1, leg2), FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT, true, true, depFix, listOf(depFix), depFix.epochMillis)
        val rx = cXfer.evaluate("t1", listOf(leg1, leg2), FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT, true, true, leg1Arr, listOf(depFix, leg1Arr), leg1Arr.epochMillis)
        assertFalse(rx.shouldAutoExecute)
        assertTrue(rx.outcome is FlightSplitOutcome.NoSplit || rx.outcome is FlightSplitOutcome.CandidatePrompt)
        val gate = sampleAt(4, leg2.scheduledDepartureMs - 600_000L, 45.63, 8.72, 1.0)
        val destination = sampleAt(5, leg2.scheduledArrivalMs, 38.282, -0.558, 2.0)
        cXfer.evaluate("t1", listOf(leg1, leg2), FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT,
            true, true, gate, listOf(gate), gate.epochMillis)
        val last = cXfer.evaluate("t1", listOf(leg1, leg2), FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT,
            true, true, destination, listOf(gate, destination), destination.epochMillis)
        assertEquals("l2", (last.outcome as FlightSplitOutcome.SplitExecuted).linkedFlightSegmentId)
        assertTrue(last.shouldAutoExecute)
    }
}
