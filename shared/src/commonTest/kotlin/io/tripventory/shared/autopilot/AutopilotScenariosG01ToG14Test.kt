package io.tripventory.shared.autopilot

import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.autovisit.AutoVisitDetector
import io.tripventory.shared.explore.autovisit.Detection
import io.tripventory.shared.explore.autovisit.LocationFix
import io.tripventory.shared.explore.autovisit.VisitCircle
import io.tripventory.shared.explore.autovisit.VisitPointRole
import io.tripventory.shared.explore.autovisit.VisitProfile
import io.tripventory.shared.explore.autovisit.VisitSource
import io.tripventory.shared.explore.autovisit.VisitZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 14 individually runnable acceptance scenario tests (G01–G14, §4).
 * Zero merged methods. G03 drives raw coordinates through [LocalGeoContextResolver] with zero pre-labeled hints.
 */
class AutopilotScenariosG01ToG14Test {
    private val baseMs = 1_783_670_400_000L // 2026-07-10T08:00:00Z
    private val classifier = TransportClassifier()
    private val cleanup = TrackCleanupAndEditEngine()
    private val scoring = LiveTripScoringEngine()
    private val radar = TravelRadarEngine()
    private val recap = TripRecapAndCoverageEngine(scoring)
    private val flightSplit = SmartFlightSplitEngine()
    private val timeMachine = TimeMachineEngine()
    private val privacy = PrivacyRedactionEngine()

    private fun s(id: String, seq: Long, sec: Long, lat: Double, lon: Double, speedMps: Double = 10.0, acc: Double = 6.0, alt: Double? = null) =
        AutopilotSample(id, "trip-g", "acct-g", seq, baseMs + sec * 1000L, "UTC", "2026-07-10", lat, lon, acc, alt, speedMps)

    @Test
    fun g01_defaultOffAndIndependentConsents() {
        val matrix = AutopilotConsentMatrix()
        assertFalse(matrix.anyActive)
        assertFalse(matrix.permitsAutoVisitReceipt())
        assertFalse(matrix.permitsExactTrackSync())
        val fgOnly = matrix.copy(foregroundAutoVisits = true)
        assertTrue(fgOnly.permitsAutoVisitReceipt())
        assertFalse(fgOnly.permitsExactTrackSync())
    }

    @Test
    fun g02_outlierSmoothingAndTunnelGapHandling() {
        val samples = listOf(
            s("a1", 0, 0, 45.5800, 10.7100, 12.0),
            s("a2", 1, 10, 45.5808, 10.7105, 12.0),
            s("glitch", 2, 12, 45.5860, 10.7180, 180.0, acc = 200.0), // bad spike rejected
            s("a3", 3, 95, 45.5850, 10.7120, 12.0) // gap > 60s recorded as tunnel gap
        )
        val result = cleanup.cleanTrack(samples)
        assertTrue(result.rejectedCount >= 1)
        assertTrue(result.tunnelGaps.isNotEmpty())
    }

    @Test
    fun g03_rawCoordinatesClassifyGardaFerryVsBridgeVsCoastalRoadWithoutHints() {
        val resolver = LocalGeoContextResolver()
        // 1. Exact G03 passenger ferry route: Malcesine -> Limone (raw coordinates, zero hints).
        val malcesineLimone = listOf(
            s("ml-c1", 0, 0, 45.7550, 10.8120, 12.0),
            s("ml-p1", 1, 60, 45.7647, 10.8085, 0.2),
            s("ml-f1", 2, 180, 45.7890, 10.8010, 6.0),
            s("ml-p2", 3, 300, 45.8142, 10.7938, 0.2),
            s("ml-w1", 4, 360, 45.8160, 10.7920, 1.4)
        )
        val mlHints = malcesineLimone.associate { it.sampleId to resolver.resolve(it, malcesineLimone) }
        val mlSegs = classifier.segment("trip-g03-ml", malcesineLimone, mlHints)
        assertTrue(mlSegs.any { it.mode == AutopilotMode.FERRY }, "Expected FERRY on Malcesine–Limone: $mlSegs")

        // 2. Real car ferry route: Gardesana coastal road -> Torri port -> ferry -> Toscolano port -> road.
        val raw = listOf(
            s("c1", 0, 0, 45.5850, 10.7150, 14.0),
            s("c2", 1, 30, 45.5950, 10.7145, 14.0),
            s("p1", 2, 60, 45.6095, 10.6865, 0.2),
            s("f1", 3, 150, 45.6200, 10.6600, 6.5),
            s("f2", 4, 240, 45.6300, 10.6350, 6.5),
            s("p2", 5, 320, 45.6378, 10.6130, 0.2),
            s("c3", 6, 370, 45.6450, 10.6100, 12.0)
        )
        val hints = raw.associate { it.sampleId to resolver.resolve(it, raw) }
        val segs = classifier.segment("trip-g03", raw, hints)
        assertTrue(segs.any { it.mode == AutopilotMode.FERRY }, "Expected FERRY from raw Garda car-ferry coords: $segs")
        assertTrue(segs.any { it.mode == AutopilotMode.CAR }, "Expected CAR from Gardesana coastal road: $segs")

        // 3. Oresund Bridge negative corridor must NOT classify as FERRY.
        val bridgeSamples = listOf(
            s("b1", 0, 0, 55.6000, 12.6900, 25.0),
            s("b2", 1, 30, 55.5900, 12.7500, 25.0)
        )
        val bridgeHints = bridgeSamples.associate { it.sampleId to resolver.resolve(it, bridgeSamples) }
        assertFalse(classifier.segment("bridge", bridgeSamples, bridgeHints).any { it.mode == AutopilotMode.FERRY })
    }

    @Test
    fun g04_autoVisitRespectsDwellAndDeduplicatesRepeatFixes() {
        val id = "b1000000-0000-4000-8000-000000000001"
        val profile = VisitProfile(
            geoEntityId = id, version = 1, mode = AutoVisitMode.AUTO, pointRole = VisitPointRole.VISIT_ZONE,
            visitZones = listOf(VisitZone("z1", circle = VisitCircle(45.6095, 10.6865, 60.0, "Synthetic courtyard"))),
            exclusionsReviewed = true, dwellSeconds = 300, maxAccuracyM = 25.0, maxSpeedMps = 3.0,
            sources = listOf(VisitSource("https://example.org/g04", "CC0-1.0", "Synthetic")), reviewedOn = "2026-12-30", reviewer = "test"
        )
        val detector = AutoVisitDetector(mapOf(id to profile)::get)
        var visitCount = 0
        repeat(24) { i ->
            val hits = detector.onFix(LocationFix(GeoPoint(45.6095, 10.6865), baseMs + i * 20_000L, 6.0, 0.3, candidatePlaceIds = setOf(id)))
            visitCount += hits.count { it is Detection.Visit }
        }
        assertEquals(1, visitCount, "Single dwell must emit exactly one automatic visit receipt")
    }

    @Test
    fun g05_flightSplitRejectsGpsLossAndSplitsConfirmedBgyAlc() {
        val flight = PlannedFlightWindow("flt-1", "BGY", 45.67, 9.70, "ALC", 38.28, -0.56, baseMs, baseMs + 7_200_000L, "COMPLETED")
        assertTrue(flightSplit.evaluateSplit("t1", FlightSplitPolicy.ASK_WHEN_AMBIGUOUS, false, false, flight, gpsLostInTerminal = true, airplaneModeOnly = false, terminalDwellOnly = false, departureEvidenceAtMs = null, landingFixAtMs = null) is FlightSplitOutcome.NoSplit)
        val split = flightSplit.evaluateSplit("t1", FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT, true, true, flight, gpsLostInTerminal = false, airplaneModeOnly = false, terminalDwellOnly = false, departureEvidenceAtMs = baseMs, landingFixAtMs = baseMs + 7_200_000L)
        assertTrue(split is FlightSplitOutcome.SplitExecuted || split is FlightSplitOutcome.CandidatePrompt)
    }

    @Test
    fun g06_offlineReconciliationPreservesTrackPast14DayReceiptExpiry() {
        val mgr = OfflineRegionPackManager()
        val rec = mgr.reconcileAfterOffline(durableTrackPoints = 1_500L, pendingTrackPoints = 300L, receiptAgesMillis = listOf(2L * 86_400_000L, 16L * 86_400_000L))
        assertEquals(1_500L, rec.totalDurablePoints)
        assertEquals(1, rec.validReceiptsCount)
        assertEquals(1, rec.expiredReceiptsCount)
        assertNotNull(rec.receiptExpiryNotice)
    }

    @Test
    fun g07_travelRadarFiltersUnvisitedWithinReach() {
        val candidates = listOf(
            RadarCandidate("p1", "Close Gem", 45.60, 10.69, "VIEWPOINT", score = 9.2, visited = false),
            RadarCandidate("p2", "Already Seen", 45.60, 10.69, "CASTLE", score = 9.5, visited = true),
            RadarCandidate("p3", "Too Far", 48.85, 2.29, "MONUMENT", score = 9.9, visited = false)
        )
        val hits = radar.filter(candidates, 45.60, 10.69, AutopilotMode.CAR, baseMs, RadarFilter(maxDistanceKm = 15.0, visitedFilter = "UNVISITED"))
        assertEquals(listOf("p1"), hits.map { it.first.geoEntityId })
    }

    @Test
    fun g08_segmentSplitMergeAndUndoConserveDistance() {
        val orig = listOf(
            AutopilotSegment("s1", "t1", AutopilotMode.CAR, 0.9, "ROAD", "v1", FactProvenance.OBSERVED, null, 0L, 10_000L, "UTC", "UTC", "2026-07-10", "2026-07-10", 0, 10, 5_000.0)
        )
        val history = TrackEditHistory()
        history.push(TrackEditSnapshot(orig, "Trip", baseMs))
        val (split, _) = cleanup.splitSegment(orig, "s1", 5_000L, 5L, 0.4)
        assertEquals(2, split.size)
        assertEquals(5_000.0, split.sumOf { it.distanceMeters }, 0.01)
        val (merged, _) = cleanup.mergeAdjacent(split, split[0].id, split[1].id)
        assertEquals(1, merged.size)
        assertEquals(5_000.0, merged.sumOf { it.distanceMeters }, 0.01)
        val undone = history.undo(TrackEditSnapshot(merged, "Trip", baseMs + 1000L))
        assertEquals(1, undone?.segments?.size)
    }

    @Test
    fun g09_privacyZoneAndRedactionStripSensitiveTokens() {
        val zone = LocalPrivacyZone("home", "Home", 45.50, 10.50, 200.0)
        assertTrue(zone.contains(45.5005, 10.5005))
        assertFalse(zone.contains(45.6000, 10.6000))
        val safeQr = privacy.buildSafeQrPayload("SYNTH_TOKEN_1234567890_ABCDEFGH")
        assertTrue(safeQr.contains("SYNTH_TOKEN_1234567890_ABCDEFGH"))
        assertFalse(safeQr.contains("45.50"))
        assertTrue(runCatching { privacy.buildSafeQrPayload("https://tripventory.app/?lat=45.50&lon=10.50") }.isFailure)
    }

    @Test
    fun g10_offlinePackChecksumVerificationAndRollback() {
        val mgr = OfflineRegionPackManager()
        val pack = mgr.availablePacks().first()
        val ok = mgr.installBundledPack(pack.packId, freeStorageBytes = 50_000_000L, nowMs = baseMs)
        assertEquals(PackInstallState.INSTALLED, ok.state)
        val bad = mgr.installAtomically(pack, actualChecksum = "deadbeef", freeStorageBytes = 50_000_000L, nowMs = baseMs + 1000L)
        assertEquals(PackInstallState.CORRUPT_ROLLED_BACK, bad.state)
        assertTrue(mgr.remove(pack.packId))
        assertFalse(mgr.isInstalled(pack.packId))
    }

    @Test
    fun g11_liveScoringExcludesAirportsAndTransitAndDistinguishesNullScore() {
        val facts = listOf(
            ConfirmedDiscoveryFact("a", "Sirmione", "TOWN", "IT", 9.0, true, true),
            ConfirmedDiscoveryFact("b", "Unrated Cave", "NATURE", "IT", null, true, true),
            ConfirmedDiscoveryFact("c", "Airport", "AIRPORT", "IT", 5.0, true, true, isAirportOnly = true),
            ConfirmedDiscoveryFact("d", "Transit Stop", "TRAIN", "IT", 5.0, true, true, isTransitOnly = true)
        )
        val summary = scoring.scoreTrip(facts)
        assertEquals(1, summary.ratedUniqueCount)
        assertEquals(1, summary.unratedUniqueCount)
        assertEquals(9.0, summary.descriptiveScore)
    }

    @Test
    fun gardaVisitsBelongOnlyToTheirOwnDay() {
        val visits = listOf("Sirmione", "Lazise", "Cima Capi", "Arco", "Madonna", "Limone").mapIndexed { i, name ->
            ConfirmedDiscoveryFact("p$i", name, "SIGHT", "ITA", 8.0 + (i % 2), true, true,
                localDate = "2026-12-${28 + i / 2}")
        }
        val days = recap.buildDays(emptyList(), visits.reversed(), emptyList())
        assertEquals(listOf("2026-12-28", "2026-12-29", "2026-12-30"), days.map { it.localDate })
        assertEquals(listOf("Lazise", "Arco", "Limone"), days.map { it.bestDiscoveryName })
        assertTrue(days.all { it.newDiscoveriesCount == 2 && it.exceptional9PlusCount == 1 })
    }

    @Test
    fun ferryAcrossSpringDstIncludesIntermediateDayAndExcludesFinalMidnight() {
        val start = kotlin.time.Instant.parse("2026-03-27T23:00:00Z").toEpochMilliseconds()
        val end = kotlin.time.Instant.parse("2026-03-30T22:00:00Z").toEpochMilliseconds()
        val ferry = AutopilotSegment("ferry", "trip", AutopilotMode.FERRY, 1.0, "GPS",
            startEpochMillis = start, endEpochMillis = end,
            startZoneId = "Europe/Rome", endZoneId = "Europe/Rome",
            startLocalDate = "2026-03-28", endLocalDate = "2026-03-31",
            startSequenceNo = 0, endSequenceNo = 10, distanceMeters = 71_000.0)
        val days = recap.buildDays(listOf(ferry), emptyList(), emptyList())
        assertEquals(listOf("2026-03-28", "2026-03-29", "2026-03-30"), days.map { it.localDate })
        assertEquals(listOf(24.0, 23.0, 24.0), days.map { it.totalDistanceKm })
        assertEquals(71L * 60L, days.sumOf { it.movingTimeMinutes })
    }

    @Test
    fun midnightDoesNotDuplicateDistanceOrDiscoveries() {
        val segment = AutopilotSegment("night", "trip", AutopilotMode.CAR, 1.0, "GPS",
            startEpochMillis = 85_800_000L, endEpochMillis = 87_000_000L,
            startZoneId = "UTC", endZoneId = "UTC", startLocalDate = "1970-01-01", endLocalDate = "1970-01-02",
            startSequenceNo = 0, endSequenceNo = 20, distanceMeters = 12_000.0)
        val a = ConfirmedDiscoveryFact("a", "Arco", "CASTLE", "ITA", 8.4, true, true, localDate = "1970-01-01")
        val b = a.copy(geoEntityId = "b", name = "Limone", localDate = "1970-01-02", score = 9.8)
        val days = recap.dailyDates(listOf(segment), listOf(a, b)).map {
            recap.buildDailyRecap(it, listOf(segment), listOf(a, b))
        }
        assertEquals(listOf(6.0, 6.0), days.map { it.totalDistanceKm })
        assertEquals(listOf(10L, 10L), days.map { it.movingTimeMinutes })
        assertEquals(listOf("Arco", "Limone"), days.map { it.bestDiscoveryName })
        val fixes = listOf(0.0, 0.03, 0.04).mapIndexed { i, lon ->
            s("fix$i", i.toLong(), 0, 0.0, lon, alt = if (i == 0) 0.0 else 20.0).copy(
                sessionId = "trip", epochMillis = 85_800_000L + i * 600_000L,
                localDate = if (i == 0) "1970-01-01" else "1970-01-02")
        }
        val measured = recap.buildDays(listOf(segment.copy(endSequenceNo = 2, elevationGainMeters = 20.0)), emptyList(), fixes)
        assertEquals(listOf(9.0, 3.0), measured.map { it.totalDistanceKm })
        assertEquals(listOf(20.0, 0.0), measured.map { it.filteredElevationGainM })
    }

    @Test
    fun g12_dailyRecapAndHonestCoverageDenominator() {
        val segs = listOf(
            AutopilotSegment("s1", "t1", AutopilotMode.WALK, 0.9, "WALK", "v1", FactProvenance.OBSERVED, null, 0L, 600_000L, "UTC", "UTC", "2026-07-10", "2026-07-10", 0, 5, 1_500.0)
        )
        val day = recap.buildDailyRecap("2026-07-10", segs, listOf(ConfirmedDiscoveryFact("p1", "Castle", "CASTLE", "IT", 9.2, true, true)))
        assertEquals(1.5, day.walkingDistanceKm, 0.01)
        val covUnknown = recap.buildCoverage("Unknown", emptyList(), denominatorReliable = false, "src", "v1", "criteria")
        assertNull(covUnknown.coveragePercent)
    }

    @Test
    fun g13_timeMachineReplayScrubAndPrivateGap() {
        val segs = listOf(
            AutopilotSegment("pub", "t1", AutopilotMode.CAR, 0.9, "ROAD", "v1", FactProvenance.OBSERVED, null, baseMs, baseMs + 60_000L, "UTC", "UTC", "2026-07-10", "2026-07-10", 0, 5, 2_000.0, isPrivate = false),
            AutopilotSegment("prv", "t1", AutopilotMode.CAR, 0.9, "ROAD", "v1", FactProvenance.OBSERVED, null, baseMs + 60_000L, baseMs + 120_000L, "UTC", "UTC", "2026-07-10", "2026-07-10", 6, 10, 1_000.0, isPrivate = true)
        )
        val samples = listOf(
            s("p0", 0, 0, 45.58, 10.71),
            s("p1", 5, 60, 45.59, 10.72),
            s("p2", 8, 90, 45.60, 10.73),
            s("p3", 10, 120, 45.61, 10.74)
        )
        val frame = timeMachine.frameAt(0.25, segs, samples)
        assertFalse(frame.inPrivateGap)
        val privateFrame = timeMachine.frameAt(0.75, segs, samples)
        assertTrue(privateFrame.inPrivateGap)
        assertNull(privateFrame.latitude)
    }

    @Test
    fun g14_watchCompanionRejectsExpiredAndUnsignedCommands() {
        val sm = AutopilotStateMachine("t1", "acct-g")
        sm.startRecording(baseMs)
        val watch = WatchCompanionSession("t1")
        val expired = WatchCommandEnvelope("c1", "t1", WatchCommandKind.PAUSE_RECORDING, baseMs - 10_000L, baseMs - 1_000L, "sig-valid")
        assertTrue(watch.applyCommand(expired, baseMs, connected = true, sm) is WatchCommandResult.RejectedExpired)
        val unsigned = WatchCommandEnvelope("c2", "t1", WatchCommandKind.PAUSE_RECORDING, baseMs, baseMs + 30_000L, "")
        assertTrue(watch.applyCommand(unsigned, baseMs, connected = true, sm) is WatchCommandResult.RejectedBadSignature)
    }
}
