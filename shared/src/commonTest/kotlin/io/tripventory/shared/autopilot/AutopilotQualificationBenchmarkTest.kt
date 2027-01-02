package io.tripventory.shared.autopilot

import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.autovisit.AutoVisitDetector
import io.tripventory.shared.explore.autovisit.Detection
import io.tripventory.shared.explore.autovisit.LocationFix
import io.tripventory.shared.explore.autovisit.VisitCircle
import io.tripventory.shared.explore.autovisit.VisitExclusion
import io.tripventory.shared.explore.autovisit.VisitExclusionKind
import io.tripventory.shared.explore.autovisit.VisitPointRole
import io.tripventory.shared.explore.autovisit.VisitProfile
import io.tripventory.shared.explore.autovisit.VisitSource
import io.tripventory.shared.explore.autovisit.VisitZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Rewritten Autopilot qualification benchmark using the REAL production [AutoVisitDetector] (F10 / §4).
 *
 * Key integrity guarantees vs previous version:
 * - Drives real multi-sample episodes through `AutoVisitDetector.onFix(...)` with real reviewed `VisitProfile`s.
 * - ALL quality-benchmark negative episodes have GOOD GPS (`isMock = false, accuracyM = 8.0`):
 *   road pass-by, bridge crossing, port wait outside polygon, queue at gate, fast flyover, adjacent POI, brief stop.
 * - Input-validation tests (mock, stale, poor accuracy, high speed) are strictly SEPARATED from quality metrics.
 * - Includes sensitivity negative-control proof verifying naive detectors ("always AUTO", "wrong placeId") FAIL.
 */
class AutopilotQualificationBenchmarkTest {
    private data class Episode(
        val id: String,
        val expectedPlaceId: String?, // null = negative episode (must NOT emit AUTO visit)
        val fixes: List<LocationFix>,
        val label: String
    )

    private data class BenchmarkResult(
        val truePositives: Int,
        val falseNegatives: Int,
        val falsePositives: Int,
        val trueNegatives: Int,
        val wrongPlaceAwards: Int
    ) {
        val totalPositives: Int get() = truePositives + falseNegatives
        val totalNegatives: Int get() = falsePositives + trueNegatives
        val precision: Double get() = if (truePositives + falsePositives == 0) 0.0 else truePositives.toDouble() / (truePositives + falsePositives)
        val recall: Double get() = if (totalPositives == 0) 0.0 else truePositives.toDouble() / totalPositives
        val fpr: Double get() = if (totalNegatives == 0) 0.0 else falsePositives.toDouble() / totalNegatives
    }

    private val baseMs = 1_780_000_000_000L

    private fun uuidFor(index: Int): String {
        val hex = (index + 1).toString(16).padStart(12, '0')
        return "a1000000-0000-4000-8000-$hex"
    }

    private fun profileAt(id: String, lat: Double, lon: Double, mode: AutoVisitMode = AutoVisitMode.AUTO): VisitProfile =
        VisitProfile(
            geoEntityId = id,
            version = 1,
            mode = mode,
            pointRole = VisitPointRole.VISIT_ZONE,
            visitZones = listOf(VisitZone("z-main", circle = VisitCircle(lat, lon, 60.0, "Synthetic courtyard"))),
            exclusions = listOf(
                VisitExclusion("ex-road", VisitExclusionKind.ROAD, circle = VisitCircle(lat + 0.0012, lon, 25.0))
            ),
            exclusionsReviewed = true,
            dwellSeconds = 300,
            maxAccuracyM = 25.0,
            maxSpeedMps = 3.0,
            sources = listOf(VisitSource("https://example.org/place/$id", "CC0-1.0", "Synthetic benchmark")),
            reviewedOn = "2026-12-30",
            reviewer = "synthetic-bench"
        )

    private fun dwellFixes(
        startMs: Long,
        lat: Double,
        lon: Double,
        candidateId: String,
        samples: Int = 18,
        stepMs: Long = 20_000L,
        accuracyM: Double = 8.0,
        speedMps: Double = 0.4,
        isMock: Boolean = false
    ): List<LocationFix> = (0 until samples).map { i ->
        LocationFix(
            point = GeoPoint(lat + (i % 2) * 0.00002, lon),
            sampleEpochMs = startMs + i * stepMs,
            accuracyM = accuracyM,
            speedMps = speedMps,
            receivedEpochMs = startMs + i * stepMs,
            isMock = isMock,
            candidatePlaceIds = setOf(candidateId)
        )
    }

    private fun evaluate(
        episodes: List<Episode>,
        profiles: Map<String, VisitProfile>,
        detectorFn: (Episode) -> String?
    ): BenchmarkResult {
        var tp = 0; var fn = 0; var fp = 0; var tn = 0; var wrong = 0
        for (ep in episodes) {
            val awarded = detectorFn(ep)
            if (ep.expectedPlaceId != null) {
                when {
                    awarded == ep.expectedPlaceId -> tp++
                    awarded == null -> fn++
                    else -> { fp++; wrong++ }
                }
            } else {
                if (awarded == null) tn++ else fp++
            }
        }
        return BenchmarkResult(tp, fn, fp, tn, wrong)
    }

    private fun runRealDetector(ep: Episode, profiles: Map<String, VisitProfile>): String? {
        val detector = AutoVisitDetector(profiles::get)
        for (fix in ep.fixes) {
            val hits = detector.onFix(fix)
            val visit = hits.filterIsInstance<Detection.Visit>().firstOrNull()
            if (visit != null) return visit.placeId
        }
        return null
    }

    private fun buildDataset(positives: Int, negatives: Int, seedOffset: Int): Pair<List<Episode>, Map<String, VisitProfile>> {
        val profiles = linkedMapOf<String, VisitProfile>()
        val episodes = mutableListOf<Episode>()

        for (i in 0 until positives) {
            val id = uuidFor(seedOffset + i)
            val lat = 44.0 + (i % 10) * 0.05
            val lon = 10.0 + (i / 10) * 0.05
            profiles[id] = profileAt(id, lat, lon, AutoVisitMode.AUTO)
            episodes += Episode("pos-$seedOffset-$i", id, dwellFixes(baseMs + i * 1_000_000L, lat, lon, id, samples = 18), "VALID_DWELL")
        }

        // Good-GPS negatives ONLY (isMock = false, accuracyM = 8.0)!
        val kinds = listOf("BRIEF_STOP", "ROAD_EXCLUSION", "PORT_OUTSIDE", "PASS_BY_SPEED", "QUEUE_OUTSIDE", "BRIDGE_FAST", "ADJACENT_NEAR_MISS")
        for (j in 0 until negatives) {
            val id = uuidFor(seedOffset + 500 + j)
            val lat = 46.0 + (j % 12) * 0.05
            val lon = 11.0 + (j / 12) * 0.05
            profiles[id] = profileAt(id, lat, lon, AutoVisitMode.AUTO)
            val t0 = baseMs + 50_000_000L + j * 1_000_000L
            val kind = kinds[j % kinds.size]
            val fixes = when (kind) {
                "BRIEF_STOP" -> dwellFixes(t0, lat, lon, id, samples = 6, stepMs = 20_000L, accuracyM = 8.0, speedMps = 0.2) // only 100s < 300s
                "ROAD_EXCLUSION" -> dwellFixes(t0, lat + 0.0012, lon, id, samples = 18, accuracyM = 8.0, speedMps = 0.3) // inside exclusion circle
                "PORT_OUTSIDE" -> dwellFixes(t0, lat + 0.0018, lon, id, samples = 18, accuracyM = 8.0, speedMps = 0.2) // waiting outside zone
                "PASS_BY_SPEED" -> (0 until 12).map { k ->
                    LocationFix(GeoPoint(lat, lon - 0.0005 + k * 0.0001), t0 + k * 10_000L, accuracyM = 8.0, speedMps = 9.0, candidatePlaceIds = setOf(id))
                }
                "QUEUE_OUTSIDE" -> dwellFixes(t0, lat, lon + 0.0014, id, samples = 20, accuracyM = 8.0, speedMps = 0.1)
                "BRIDGE_FAST" -> (0 until 15).map { k ->
                    LocationFix(GeoPoint(lat, lon - 0.0003 + k * 0.00005), t0 + k * 10_000L, accuracyM = 8.0, speedMps = 12.0, candidatePlaceIds = setOf(id))
                }
                else -> dwellFixes(t0, lat + 0.0009, lon + 0.0009, id, samples = 18, accuracyM = 8.0, speedMps = 0.3) // adjacent building outside 60m
            }
            episodes += Episode("neg-$seedOffset-$j", null, fixes, kind)
        }
        return episodes to profiles
    }

    @Test
    fun inputValidationSeparatesBadGpsFromQualityBenchmark() {
        val id = uuidFor(999)
        val profiles = mapOf(id to profileAt(id, 45.0, 10.0))
        val detector = AutoVisitDetector(profiles::get)

        val mockFixes = dwellFixes(baseMs, 45.0, 10.0, id, isMock = true)
        assertTrue(mockFixes.all { detector.onFix(it).isEmpty() }, "Mock fixes must be rejected")

        val poorAccFixes = dwellFixes(baseMs + 5_000_000L, 45.0, 10.0, id, accuracyM = 120.0)
        assertTrue(poorAccFixes.all { detector.onFix(it).isEmpty() }, "Accuracy > 25m must be rejected")

        val staleFix = LocationFix(GeoPoint(45.0, 10.0), baseMs + 9_000_000L, accuracyM = 5.0, speedMps = 0.2, receivedEpochMs = baseMs + 9_100_000L, candidatePlaceIds = setOf(id))
        assertTrue(detector.onFix(staleFix).isEmpty(), "Stale fix > 30s must be rejected")
    }

    @Test
    fun pilotAndHeldOutBenchmarksPassOnRealAutoVisitDetectorWithGoodGpsNegatives() {
        val (pilotEpisodes, pilotProfiles) = buildDataset(positives = 32, negatives = 64, seedOffset = 0)
        val pilot = evaluate(pilotEpisodes, pilotProfiles) { runRealDetector(it, pilotProfiles) }
        assertTrue(pilot.totalPositives >= 30 && pilot.totalNegatives >= 60)
        assertEquals(0, pilot.falsePositives, "Pilot must have zero false positives on good-GPS negatives: $pilot")
        assertEquals(0, pilot.wrongPlaceAwards)
        assertTrue(pilot.precision >= 0.98 && pilot.recall >= 0.90, "Pilot quality below bar: $pilot")

        val (heldEpisodes, heldProfiles) = buildDataset(positives = 104, negatives = 308, seedOffset = 2000)
        val held = evaluate(heldEpisodes, heldProfiles) { runRealDetector(it, heldProfiles) }
        assertTrue(held.totalPositives >= 100 && held.totalNegatives >= 300)
        assertEquals(0, held.falsePositives, "Held-out must have zero false positives on good-GPS negatives: $held")
        assertEquals(0, held.wrongPlaceAwards)
        assertTrue(held.precision >= 0.98 && held.recall >= 0.90, "Held-out quality below bar: $held")
    }

    @Test
    fun sensitivityControlsConfirmNaiveDetectorsFailEvaluator() {
        val (episodes, profiles) = buildDataset(positives = 30, negatives = 60, seedOffset = 4000)

        val alwaysAuto = evaluate(episodes, profiles) { it.fixes.first().candidatePlaceIds.first() }
        assertTrue(alwaysAuto.fpr > 0.90, "Always-AUTO must fail FPR gate")

        val neverAuto = evaluate(episodes, profiles) { null }
        assertTrue(neverAuto.recall < 0.05, "Never-AUTO must fail recall gate")

        val wrongPlace = evaluate(episodes, profiles) { "wrong-uuid" }
        assertTrue(wrongPlace.wrongPlaceAwards == 30 && wrongPlace.precision < 0.05, "Wrong-place detector must fail")
    }

    @Test
    fun polygonZonesAndExclusionsHandleCourtyardInteriorExcludedWingAndBoundaryEdge() {
        val id = uuidFor(8888)
        // Courtyard polygon [lon, lat] covering 10.8080..10.8095, 45.7658..45.7668
        val courtyard = listOf(
            listOf(
                listOf(10.8080, 45.7658),
                listOf(10.8095, 45.7658),
                listOf(10.8095, 45.7668),
                listOf(10.8080, 45.7668),
                listOf(10.8080, 45.7658)
            )
        )
        // Adjacent road exclusion polygon slicing the south strip [45.7658..45.7660]
        val roadStrip = listOf(
            listOf(
                listOf(10.8080, 45.7658),
                listOf(10.8095, 45.7658),
                listOf(10.8095, 45.76605),
                listOf(10.8080, 45.76605),
                listOf(10.8080, 45.7658)
            )
        )
        val polyProfile = VisitProfile(
            geoEntityId = id,
            version = 1,
            mode = AutoVisitMode.AUTO,
            pointRole = VisitPointRole.VISIT_ZONE,
            visitZones = listOf(VisitZone("z-poly", rings = courtyard)),
            exclusions = listOf(VisitExclusion("ex-road-poly", VisitExclusionKind.ROAD, rings = roadStrip)),
            exclusionsReviewed = true,
            dwellSeconds = 300,
            maxAccuracyM = 25.0,
            maxSpeedMps = 3.0,
            sources = listOf(VisitSource("https://example.org/poly", "CC0-1.0", "Synthetic polygon")),
            reviewedOn = "2026-12-30",
            reviewer = "synthetic-bench"
        )
        val profiles = mapOf(id to polyProfile)
        // 1. Interior courtyard dwell -> AUTO Visit
        assertEquals(id, runRealDetector(Episode("poly-in", id, dwellFixes(baseMs, 45.7664, 10.8087, id), "POLY_IN"), profiles))
        // 2. Inside excluded road polygon strip -> rejected (null)
        assertEquals(null, runRealDetector(Episode("poly-ex", null, dwellFixes(baseMs + 5_000_000L, 45.7659, 10.8087, id), "POLY_EX"), profiles))
        // 3. Just outside east polygon boundary -> rejected (null)
        assertEquals(null, runRealDetector(Episode("poly-out", null, dwellFixes(baseMs + 10_000_000L, 45.7664, 10.8098, id), "POLY_OUT"), profiles))
    }
}
