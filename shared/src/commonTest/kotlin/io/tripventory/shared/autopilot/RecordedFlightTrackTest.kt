package io.tripventory.shared.autopilot

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecordedFlightTrackTest {
    private fun fix(i: Int, speed: Double = 240.0) = AutopilotSample(
        "fix-$i", "trip", "account", i.toLong(), i * 10_000L, "UTC", "1970-01-01",
        0.0, i * 0.02, 5.0, altitudeMeters = 9200.0, speedMps = speed
    )

    private fun classify(samples: List<AutopilotSample>) = TransportClassifier().segment(
        "trip", samples, samples.associate { it.sampleId to GeoContextHint(activeFlightMatchId = "flight") }
    )

    @Test
    fun onlyAirborneSamplesBelongToFlight() {
        val samples = listOf(fix(0, 10.0).copy(altitudeMeters = 50.0), fix(1), fix(2), fix(3))
        val segments = classify(samples)
        assertNull(segments.first().linkedFlightId)
        val track = recordedFlightTracks(segments, AutopilotPublicProjection.build("", segments, samples, emptyList())).single()
        assertEquals("flight", track.flightId)
        assertEquals(listOf(1L, 2L, 3L), track.fixes.map { it.sequenceNo })
        assertTrue(track.distanceMeters in 4400.0..4500.0)
        assertEquals(9200.0, track.peakAltitudeMeters)
        assertEquals(864.0, track.peakSpeedKmh)
    }

    @Test
    fun privateAndMissingFixesNeverCreateAnAirportChord() {
        val samples = (0..7).map { fix(it) }.map {
            if (it.sequenceNo >= 5) it.copy(epochMillis = it.epochMillis + 600_000L) else it
        }
        val segments = classify(samples)
        val mask = segments.first().copy(id = "hidden", isPrivate = true,
            startSequenceNo = 2L, endSequenceNo = 2L, startEpochMillis = 20_000L, endEpochMillis = 20_000L)
        val all = segments + mask
        val trace = recordedFlightTracks(all, AutopilotPublicProjection.build("", all, samples, emptyList())).single()
        assertEquals(listOf(2, 2, 3), trace.runs.map { it.samples.size })
        assertTrue(trace.fixes.none { it.sequenceNo == 2L })
        assertTrue(trace.distanceMeters in 8800.0..9000.0)
        val endpoints = listOf(samples.first(), samples.last())
        assertTrue(recordedFlightTracks(all, AutopilotPublicProjection.build("", all, endpoints, emptyList())).isEmpty())
    }

    @Test
    fun aChangeOfFlightAndAnImpossibleJumpBothBreakTheLine() {
        val samples = (0..5).map { fix(it) }.map {
            if (it.sequenceNo >= 4) it.copy(longitude = it.longitude + 40.0) else it
        }
        val segments = TransportClassifier().segment("trip", samples, samples.associate {
            it.sampleId to GeoContextHint(activeFlightMatchId = if (it.sequenceNo < 2) "a" else "b")
        })
        val tracks = recordedFlightTracks(segments, AutopilotPublicProjection.build("", segments, samples, emptyList()))
        assertEquals(listOf("a", "b"), tracks.map { it.flightId })
        assertEquals(listOf(1, 2), tracks.map { it.runs.size })
        assertTrue(tracks.sumOf { it.distanceMeters } in 6600.0..6800.0)
    }

    @Test
    fun zeroOneTwoAndManyPointsHandleContinuityHonestly() {
        assertTrue(recordedFlightTracks(emptyList(), AutopilotPublicProjection.build("", emptyList(), emptyList(), emptyList())).isEmpty())
        val one = listOf(fix(0))
        val oneSegs = classify(one)
        assertTrue(recordedFlightTracks(oneSegs, AutopilotPublicProjection.build("", oneSegs, one, emptyList())).isEmpty())
        val two = listOf(fix(0), fix(1))
        val twoSegs = classify(two)
        val twoTrack = recordedFlightTracks(twoSegs, AutopilotPublicProjection.build("", twoSegs, two, emptyList())).single()
        assertEquals(1, twoTrack.runs.size)
        assertEquals(2, twoTrack.fixes.size)
    }

    @Test
    fun missingGroundSpeedNeverDefaultsToZeroAndRespectsThousandKmBoundary() {
        val depMs = 1_750_000_000_000L
        val arrMs = depMs + 2L * 3_600_000L
        val detector = LandingDetector()
        // BGY -> ALC (~1,180 km, >= 1,000 km)
        val bgyAlc = PlannedFlightWindow("bgy-alc", "BGY", 45.6739, 9.7042, "ALC", 38.2822, -0.5582, depMs, arrMs)
        assertTrue(bgyAlc.routeDistanceKm >= 1_000.0)
        val missingSpeed = detector.evaluate(bgyAlc, depMs - 1_800_000L, false, null, arrMs, 38.2822, -0.5582, null, arrMs + 60_000L)
        assertTrue(missingSpeed is LandingDecision.AskUser && missingSpeed.reason == "MISSING_GROUND_SPEED")
        val withSpeed = detector.evaluate(bgyAlc, depMs - 1_800_000L, false, null, arrMs, 38.2822, -0.5582, 12.0, arrMs + 60_000L)
        assertTrue(withSpeed is LandingDecision.AnnounceAfterDelay)

        // KRK -> BGY (~855 km, < 1,000 km) always asks
        val krkBgy = PlannedFlightWindow("krk-bgy", "KRK", 50.0777, 19.7848, "BGY", 45.6739, 9.7042, depMs, arrMs)
        assertTrue(krkBgy.routeDistanceKm < 1_000.0)
        val krkDecision = detector.evaluate(krkBgy, depMs - 1_800_000L, false, null, arrMs, 45.6739, 9.7042, 10.0, arrMs + 60_000L)
        assertTrue(krkDecision is LandingDecision.AskUser && krkDecision.reason == "SHORT_ROUTE_OR_HELICOPTER")

        // Exact 999 km vs 1000 km vs 1001 km latitude delta (1 deg lat ~ 111.195 km)
        fun flightKm(km: Double) = PlannedFlightWindow("f-$km", "AAA", 0.0, 0.0, "BBB", km / 111.1949266, 0.0, depMs, arrMs)
        assertTrue(flightKm(999.0).isShortOrHelicopter)
        assertTrue(!flightKm(1000.05).isShortOrHelicopter)
        assertTrue(detector.evaluate(flightKm(999.0), depMs - 600_000L, false, null, arrMs, 999.0 / 111.1949266, 0.0, 5.0, arrMs) is LandingDecision.AskUser)
        assertTrue(detector.evaluate(flightKm(1001.0), depMs - 600_000L, false, null, arrMs, 1001.0 / 111.1949266, 0.0, 5.0, arrMs) is LandingDecision.AnnounceAfterDelay)
    }

    @Test
    fun allFinishStartCombinationsAndSingleJourneyNeverOpenDuplicateSessions() {
        val depMs = 1_750_000_000_000L
        val arrMs = depMs + 2L * 3_600_000L
        val flight = PlannedFlightWindow("bgy-alc", "BGY", 45.6739, 9.7042, "ALC", 38.2822, -0.5582, depMs, arrMs)
        val engine = SmartFlightSplitEngine()

        // autoFinish=false + autoStart=true MUST NOT auto-execute or open a second active trip
        val ff = engine.evaluateSplit("t1", FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT, false, false, flight, false, false, false, depMs, arrMs)
        val ft = engine.evaluateSplit("t1", FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT, false, true, flight, false, false, false, depMs, arrMs)
        val tf = engine.evaluateSplit("t1", FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT, true, false, flight, false, false, false, depMs, arrMs)
        val tt = engine.evaluateSplit("t1", FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT, true, true, flight, false, false, false, depMs, arrMs)
        assertTrue(ff is FlightSplitOutcome.CandidatePrompt)
        assertTrue(ft is FlightSplitOutcome.CandidatePrompt)
        assertTrue(tf is FlightSplitOutcome.SplitExecuted && tf.nextTripId == null)
        assertTrue(tt is FlightSplitOutcome.SplitExecuted && tt.nextTripId == "t1:after:bgy-alc")

        // SINGLE_JOURNEY_UNTIL_RETURN finishes leg link without spawning a second active session
        val single = engine.evaluateSplit("t1", FlightSplitPolicy.SINGLE_JOURNEY_UNTIL_RETURN, true, true, flight, false, false, false, depMs, arrMs)
        assertTrue(single is FlightSplitOutcome.SplitExecuted && single.nextTripId == null)
    }

    @Test
    fun antimeridianFlightSamplesStayContinuousInProjection() {
        val samples = listOf(
            AutopilotSample("w1", "trip", "acc", 0L, 1_000L, "UTC", "2026-07-01", 35.0, 179.96, 8.0, altitudeMeters = 10_000.0, speedMps = 240.0),
            AutopilotSample("w2", "trip", "acc", 1L, 11_000L, "UTC", "2026-07-01", 35.0, 179.985, 8.0, altitudeMeters = 10_000.0, speedMps = 240.0),
            AutopilotSample("w3", "trip", "acc", 2L, 21_000L, "UTC", "2026-07-01", 35.0, -179.99, 8.0, altitudeMeters = 10_000.0, speedMps = 240.0),
            AutopilotSample("w4", "trip", "acc", 3L, 31_000L, "UTC", "2026-07-01", 35.0, -179.965, 8.0, altitudeMeters = 10_000.0, speedMps = 240.0)
        )
        val segs = classify(samples)
        val track = recordedFlightTracks(segs, AutopilotPublicProjection.build("", segs, samples, emptyList())).single()
        assertEquals(4, track.fixes.size)
        // Driving/walking stats never count airborne segment distance
        val records = LiveTripScoringEngine().computeRecords(segs, emptyList())
        assertEquals(0.0, records.totalCarKm)
    }

    @Test
    fun watchCompanionRejectsDisconnectedExpiredWrongSessionAndDuplicateCommands() {
        val sm = AutopilotStateMachine(sessionId = "s1", accountId = "a1")
        sm.arm(1_000L)
        val watch = WatchCompanionSession(activeSessionId = "s1")
        val valid = WatchCommandEnvelope("cmd-1", "s1", WatchCommandKind.PAUSE_RECORDING, 1_500L, 5_000L, "sig-ok")
        assertTrue(watch.applyCommand(valid, 2_000L, connected = false, sm) is WatchCommandResult.RejectedDisconnected)
        assertTrue(watch.applyCommand(valid.copy(commandId = "cmd-exp", expiresAtEpochMillis = 1_800L), 2_000L, connected = true, sm) is WatchCommandResult.RejectedExpired)
        assertTrue(watch.applyCommand(valid.copy(commandId = "cmd-wrong", sessionId = "other"), 2_000L, connected = true, sm) is WatchCommandResult.RejectedWrongSession)
        assertTrue(watch.applyCommand(valid.copy(commandId = "cmd-nosig", signatureTag = ""), 2_000L, connected = true, sm) is WatchCommandResult.RejectedBadSignature)
        assertTrue(watch.applyCommand(valid, 2_000L, connected = true, sm) is WatchCommandResult.Applied)
        assertTrue(watch.applyCommand(valid, 2_100L, connected = true, sm) is WatchCommandResult.IgnoredDuplicate)
    }
}
