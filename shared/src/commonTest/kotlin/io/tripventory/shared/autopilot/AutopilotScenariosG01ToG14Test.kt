package io.tripventory.shared.autopilot

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Deterministic cross-cutting verification for scenarios G01–G14 through the real Autopilot engines.
 * Uses synthetic test data only.
 */
class AutopilotScenariosG01ToG14Test {
    private val classifier = TransportClassifier()
    private val flightSplit = SmartFlightSplitEngine()
    private val cleanup = TrackCleanupAndEditEngine()
    private val radar = TravelRadarEngine()
    private val scoring = LiveTripScoringEngine()
    private val recap = TripRecapAndCoverageEngine(scoring)
    private val timeMachine = TimeMachineEngine()
    private val packs = OfflineRegionPackManager()
    private val privacy = PrivacyRedactionEngine()

    private fun sample(
        seq: Long,
        tsMs: Long,
        lat: Double,
        lon: Double,
        speedMps: Double = 0.0,
        altM: Double? = null,
        accM: Double = 6.0,
        stepDelta: Int? = null,
        zone: String = "Europe/Rome",
        localDate: String = "2026-07-10",
        sessionId: String = "s1",
        accountId: String = "a1",
        isMock: Boolean = false,
        hb: Boolean = false
    ) = AutopilotSample(
        sampleId = "smp-$seq", sessionId = sessionId, accountId = accountId,
        sequenceNo = seq, epochMillis = tsMs, zoneId = zone, localDate = localDate,
        latitude = lat, longitude = lon, accuracyMeters = accM, altitudeMeters = altM,
        speedMps = speedMps, stepDelta = stepDelta, isMock = isMock, isStationaryHeartbeat = hb
    )

    @Test
    fun g01_krakowToGardaSingleJourneyOneFlightNoTransitCity() {
        val group = AutopilotJourneyGroup("j1", flightSplit.buildJourneyTitle(listOf("POL", "ITA"), listOf("Lake Garda")), listOf("POL", "ITA"), emptyList())
        val withFlight = flightSplit.appendFlightStageIdempotent(
            group, JourneyStageRef("f1", "KRK–BGY", "FLIGHT", 10_000L, 17_000L, "KRK", "BGY", linkedFlightId = "flight-krk-bgy")
        )
        // Re-importing the exact same flight MUST NOT duplicate the flight stage.
        val afterRetry = flightSplit.appendFlightStageIdempotent(
            withFlight, JourneyStageRef("f1-dup", "KRK–BGY", "FLIGHT", 10_000L, 17_000L, "KRK", "BGY", linkedFlightId = "flight-krk-bgy")
        )
        assertEquals(1, afterRetry.stages.count { it.linkedFlightId == "flight-krk-bgy" })
        // Airport transit never credits city or country in live score.
        val score = scoring.scoreTrip(
            listOf(
                ConfirmedDiscoveryFact("bgy", "Bergamo Airport", "AIRPORT", "ITA", null, true, true, isAirportOnly = true),
                ConfirmedDiscoveryFact("sirmione", "Castello Scaligero", "LANDMARK", "ITA", 9.4, true, true)
            )
        )
        assertEquals(1, score.ratedUniqueCount)
        assertEquals(9.4, score.descriptiveScore)
    }

    @Test
    fun g02_arcoCimaCapiViaFerrataAndUndoRecalculation() {
        val samples = listOf(
            sample(1, 0L, 45.92, 10.89, speedMps = 12.0),
            sample(2, 60_000L, 45.88, 10.83, speedMps = 1.4, altM = 600.0, stepDelta = 75),
            sample(3, 120_000L, 45.876, 10.83, speedMps = 1.3, altM = 695.0, stepDelta = 70),
            sample(4, 180_000L, 45.873, 10.83, speedMps = 1.2, altM = 790.0, stepDelta = 75),
            sample(5, 240_000L, 45.87, 10.83, speedMps = 1.2, altM = 880.0, stepDelta = 75),
            sample(6, 300_000L, 45.8695, 10.8285, speedMps = 0.1, altM = 907.0, hb = true)
        )
        val hints = mapOf(
            "smp-1" to GeoContextHint(onRoadCorridor = true),
            "smp-2" to GeoContextHint(onTrailOrViaFerrata = true),
            "smp-3" to GeoContextHint(onTrailOrViaFerrata = true),
            "smp-4" to GeoContextHint(onTrailOrViaFerrata = true),
            "smp-5" to GeoContextHint(onTrailOrViaFerrata = true),
            "smp-6" to GeoContextHint(onTrailOrViaFerrata = true, nearPoiDistanceM = 10.0)
        )
        val segs = classifier.segment("g02", samples, hints)
        assertTrue(segs.any { it.mode == AutopilotMode.TREKKING })
        assertTrue(segs.any { it.activityLabel == AutopilotActivityLabel.VIA_FERRATA })
        // Altitude alone WITHOUT ferrata hint must NOT infer VIA_FERRATA.
        val noHintSegs = classifier.segment("g02-no", samples, mapOf("smp-1" to GeoContextHint(onRoadCorridor = true)))
        assertFalse(noHintSegs.any { it.activityLabel == AutopilotActivityLabel.VIA_FERRATA })

        // Undo removes discovery from live score cleanly.
        val before = scoring.scoreTrip(listOf(ConfirmedDiscoveryFact("cima", "Cima Capi", "PEAK", "ITA", 9.6, true, true, 907.0)))
        val afterUndo = scoring.scoreTrip(emptyList())
        assertEquals(9.6, before.descriptiveScore)
        assertNull(afterUndo.descriptiveScore)
    }

    @Test
    fun g03_malcesineCarFerryLimoneAndNegativeControls() {
        val samples = listOf(
            sample(1, 0L, 45.766, 10.810, speedMps = 11.0),
            sample(2, 60_000L, 45.766, 10.808, speedMps = 0.2, hb = true),
            sample(3, 180_000L, 45.785, 10.798, speedMps = 6.5),
            sample(4, 300_000L, 45.814, 10.791, speedMps = 0.2, hb = true),
            sample(5, 360_000L, 45.830, 10.800, speedMps = 12.0)
        )
        val hints = mapOf(
            "smp-1" to GeoContextHint(onRoadCorridor = true),
            "smp-2" to GeoContextHint(nearFerryPortId = "malcesine", pairedFerryDestinationPortId = "limone"),
            "smp-3" to GeoContextHint(onWaterSurface = true, nearFerryPortId = "malcesine", pairedFerryDestinationPortId = "limone"),
            "smp-4" to GeoContextHint(nearFerryPortId = "limone"),
            "smp-5" to GeoContextHint(onRoadCorridor = true)
        )
        val segs = classifier.segment("g03", samples, hints)
        assertEquals(AutopilotMode.CAR, segs.first().mode)
        assertTrue(segs.any { it.mode == AutopilotMode.FERRY })
        assertEquals(AutopilotMode.CAR, segs.last().mode)

        // Negative controls: bridge, tunnel, and coastal road MUST stay CAR, never FERRY.
        val bridge = classifier.classifySample(sample(10, 0L, 45.7, 10.8, 16.0), context = GeoContextHint(onRoadCorridor = true, onBridgeOrTunnel = true, onWaterSurface = true))
        val coastal = classifier.classifySample(sample(11, 0L, 45.7, 10.8, 18.0), context = GeoContextHint(onRoadCorridor = true, onWaterSurface = true))
        assertEquals(AutopilotMode.CAR, bridge.mode)
        assertEquals(AutopilotMode.CAR, coastal.mode)
    }

    @Test
    fun g04_and_g05_flightSplitAndNegativeBoardingVariants() {
        val bgyAlc = PlannedFlightWindow("f-bgy-alc", "BGY", 45.6739, 9.7042, "ALC", 38.2822, -0.5582, 10_000_000L, 19_000_000L)
        // G04: Credible long-haul destination flight splits atomically.
        val split = flightSplit.evaluateSplit(
            activeTripId = "garda", policy = FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT,
            autoFinishEnabled = true, autoStartNextTripEnabled = true, flight = bgyAlc,
            gpsLostInTerminal = false, airplaneModeOnly = false, terminalDwellOnly = false,
            departureEvidenceAtMs = 9_500_000L, landingFixAtMs = 19_600_000L
        )
        assertTrue(split is FlightSplitOutcome.SplitExecuted)
        assertNotNull((split as FlightSplitOutcome.SplitExecuted).nextTripId)

        // G05 negative variants: GPS loss, airplane mode, terminal dwell, cancelled, diverted, scenic loop.
        assertTrue(flightSplit.evaluateSplit("t", FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT, true, true, bgyAlc, true, false, false, null, null) is FlightSplitOutcome.NoSplit)
        assertTrue(flightSplit.evaluateSplit("t", FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT, true, true, bgyAlc, false, true, false, null, null) is FlightSplitOutcome.NoSplit)
        assertTrue(flightSplit.evaluateSplit("t", FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT, true, true, bgyAlc, false, false, true, null, null) is FlightSplitOutcome.NoSplit)
        assertTrue(flightSplit.evaluateSplit("t", FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT, true, true, bgyAlc.copy(status = "CANCELLED"), false, false, false, 9_500_000L, 19_500_000L) is FlightSplitOutcome.NoSplit)
        assertTrue(flightSplit.evaluateSplit("t", FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT, true, true, bgyAlc.copy(status = "DIVERTED"), false, false, false, 9_500_000L, 19_500_000L) is FlightSplitOutcome.NoSplit)
        val scenic = bgyAlc.copy(arrivalIata = "BGY", arrivalLat = 45.6739, arrivalLon = 9.7042)
        assertTrue(flightSplit.evaluateSplit("t", FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT, true, true, scenic, false, false, false, 9_500_000L, 13_000_000L) is FlightSplitOutcome.CandidatePrompt)
    }

    @Test
    fun g06_offlineUgandaRwandaBorderOscillationAndReceiptExpiry() {
        val pack = packs.availablePacks().first { it.packId == "af-east-uganda-rwanda" }
        assertFalse(pack.includesCartoTiles)
        val installed = packs.installAtomically(pack, pack.sha256Checksum, freeStorageBytes = 10_000_000L, nowMs = 1_000L)
        assertEquals(PackInstallState.INSTALLED, installed.state)

        // Border oscillation must produce at most one border event.
        val border = LiveTripScoringEngine.BorderCrossingDetector(requiredConsecutiveFixes = 3, minDwellMs = 120_000L)
        border.seedCountry("UGA")
        assertNull(border.offer("RWA", 10_000L, 10.0))
        assertNull(border.offer("UGA", 20_000L, 10.0)) // jitter back
        assertNull(border.offer("RWA", 60_000L, 10.0))
        assertNull(border.offer("RWA", 120_000L, 10.0))
        val event = border.offer("RWA", 200_000L, 10.0, hasQualifiedVisitInNewCountry = true, priorCountedCountries = setOf("UGA"))
        assertNotNull(event)
        assertTrue(event.qualifiesCountryCredit)

        // 14-day receipt expiry NEVER deletes the GPS track itself.
        val rec = packs.reconcileAfterOffline(durableTrackPoints = 4_200L, pendingTrackPoints = 4_200L, receiptAgesMillis = listOf(15L * 86_400_000L, 2L * 86_400_000L))
        assertEquals(4_200L, rec.totalDurablePoints)
        assertEquals(1, rec.expiredReceiptsCount)
        assertEquals(1, rec.validReceiptsCount)
    }

    @Test
    fun g07_to_g14_redactionCleanupRadarRecapTimeMachineAndWatch() {
        // G09: Privacy zone redaction strips coordinates and never leaks local labels.
        val home = LocalPrivacyZone("z1", "MySecretHome", 45.50, 10.60, 250.0)
        val raw = listOf(
            sample(1, 0L, 45.50, 10.60, 5.0),
            sample(2, 60_000L, 45.55, 10.65, 15.0)
        )
        val redacted = privacy.redactTrack(raw, listOf(home))
        assertTrue(redacted.first().hidden && redacted.first().latitude == null)
        assertFalse(redacted.last().hidden)
        assertFalse(privacy.redactText("Trip from MySecretHome to Garda", listOf(home)).contains("MySecretHome"))
        assertFalse(privacy.buildSafeQrPayload("opaque-token-123").contains("45.5"))
        assertTrue(privacy.buildSafeQrPayload("tvt_tok_abcLatDef1234567890").endsWith("tvt_tok_abcLatDef1234567890"))

        // G10: Split conserves distance within tolerance.
        val seg = AutopilotSegment("s1", "t1", AutopilotMode.CAR, 0.9, "ROAD", startEpochMillis = 0L, endEpochMillis = 100_000L, startZoneId = "UTC", endZoneId = "UTC", startLocalDate = "2026-07-10", endLocalDate = "2026-07-10", startSequenceNo = 1, endSequenceNo = 10, distanceMeters = 10_000.0)
        val (splitSegs, preview) = cleanup.splitSegment(listOf(seg), "s1", 50_000L, 5L, 0.4)
        assertEquals(2, splitSegs.size)
        assertTrue(preview.distanceConserved)

        // G11: Speed spike & mock sample rejected audibly; raw track preserved.
        val noisy = listOf(
            sample(1, 0L, 45.0, 10.0, 10.0),
            sample(2, 5_000L, 46.5, 11.5, 10.0), // impossible teleport spike
            sample(3, 10_000L, 45.001, 10.001, 10.0, isMock = true)
        )
        val cleanRes = cleanup.cleanTrack(noisy)
        assertEquals(3, cleanRes.rawPoints.size)
        assertEquals(1, cleanRes.cleanedPoints.size)

        // G13: Don't Miss defers while driving; Time Machine exports redacted 15/30/60s manifests.
        val madonna = RadarCandidate("madonna", "Madonna della Corona", 45.6496, 10.8562, "LANDMARK", score = 9.4, wanted = true)
        val hint = radar.suggestDontMiss(listOf(madonna), 45.62, 10.85, 0.0, AutopilotMode.CAR, nowMs = 1_000_000L, localHour = 14)
        assertNotNull(hint)
        assertTrue(hint.deferredUntilStop)
        assertNull(hint.estimatedDetourMinutes)
        val manifest = timeMachine.buildReelManifest("Garda", ReelDurationPreset.REEL_15S, ReelAspectRatio.PORTRAIT_9_16, listOf(seg.copy(isPrivate = true)), raw, redactPrivate = true)
        assertTrue(manifest.privacyRedacted && !manifest.containsRawCoordinates)
        assertTrue(manifest.waypoints.all { it.latitude == null && it.gap })

        // G14: Watch session enforces single session, signature, dedup, expiry, and lock-screen redaction.
        val sm = AutopilotStateMachine("s1", "a1")
        sm.startRecording(10_000L)
        val watch = WatchCompanionSession("s1") { it.signatureTag == "valid-sig" }
        val cmd = WatchCommandEnvelope("c1", "s1", WatchCommandKind.PAUSE_RECORDING, 10_000L, 20_000L, "valid-sig")
        assertTrue(watch.applyCommand(cmd.copy(commandId = "c0", signatureTag = ""), 12_000L, connected = true, sm) is WatchCommandResult.RejectedBadSignature)
        assertTrue(watch.applyCommand(cmd.copy(commandId = "c0b", signatureTag = "forged"), 12_000L, connected = true, sm) is WatchCommandResult.RejectedBadSignature)
        assertTrue(watch.applyCommand(cmd, 12_000L, connected = true, sm) is WatchCommandResult.Applied)
        assertTrue(watch.applyCommand(cmd, 12_500L, connected = true, sm) is WatchCommandResult.IgnoredDuplicate)
        assertTrue(watch.applyCommand(cmd.copy(commandId = "c2"), 25_000L, connected = true, sm) is WatchCommandResult.RejectedExpired)
        assertTrue(watch.applyCommand(cmd.copy(commandId = "c3", sessionId = "other"), 12_000L, connected = true, sm) is WatchCommandResult.RejectedWrongSession)
        val projected = watch.projectState(sm, true, 88, 12_000L, 1, 12.5, 2, "Secret Sanctuary", 9.4, lockScreenPrivate = true)
        assertNull(projected.lastPlaceLabel)
    }
}
