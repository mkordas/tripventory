package io.tripventory.shared.explore.autovisit

import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.ExploreIndex
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import io.tripventory.shared.explore.WantEpisode
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AutoVisitDetectorTest {
    private val autoId = "00000000-0000-0000-0000-000000000001"
    private val suggestId = "00000000-0000-0000-0000-000000000002"
    private val otherId = "00000000-0000-0000-0000-000000000003"
    private val center = GeoPoint(52.0, 21.0)

    @Test
    fun detectsTrueVisitWithJitter() {
        val detector = detector(autoProfile())
        assertEquals(emptyList(), detector.onFix(fix(0, 52.0, 21.0)))
        assertEquals(emptyList(), detector.onFix(fix(100_000, 52.00001, 21.00001)))
        assertEquals(emptyList(), detector.onFix(fix(200_000, 52.0, 21.00001)))

        val detections = detector.onFix(fix(300_000, 51.99999, 20.99999))

        val visit = detections.single() as Detection.Visit
        assertEquals(autoId, visit.placeId)
        assertEquals(1, visit.receipt.profileVersion)
        assertEquals(0L, visit.receipt.startedAtEpochMs)
        assertEquals(300_000L, visit.receipt.completedAtEpochMs)
        assertEquals(4, visit.receipt.insideFixCount)
    }

    @Test
    fun driveThroughDoesNotVisit() {
        val detector = detector(autoProfile())
        detector.onFix(fix(0))
        detector.onFix(fix(60_000))
        detector.onFix(fix(120_000))
        detector.onFix(fix(180_000, 53.0, 22.0))

        assertTrue(detector.onFix(fix(240_000)).isEmpty())
    }

    @Test
    fun highSpeedTransitResetsEvidence() {
        val detector = detector(autoProfile())
        detector.onFix(fix(0, speedMps = 0.0))
        detector.onFix(fix(150_000, speedMps = 0.0))
        detector.onFix(fix(151_000, 52.001, 21.0, speedMps = 30.0))
        detector.onFix(fix(300_000, speedMps = 0.0))

        assertTrue(detector.onFix(fix(450_000)).isEmpty())
    }

    @Test
    fun unknownSpeedMustBeMovementConsistent() {
        val detector = detector(autoProfile())
        detector.onFix(fix(0, speedMps = null))
        detector.onFix(fix(151_000, 52.01, 21.0, speedMps = null))
        detector.onFix(fix(300_000, speedMps = null))

        assertTrue(detector.onFix(fix(450_000, speedMps = null)).isEmpty())
    }

    @Test
    fun firstUnknownSpeedIsOnlyAMovementReference() {
        val detector = detector(autoProfile())

        assertTrue(detector.onFix(fix(0, speedMps = null)).isEmpty())
        assertTrue(detector.onFix(fix(100_000, speedMps = null)).isEmpty())
        assertTrue(detector.onFix(fix(200_000, speedMps = null)).isEmpty())
        assertTrue(detector.onFix(fix(300_000, speedMps = null)).isEmpty())
        assertTrue(detector.onFix(fix(400_000, speedMps = null)).single() is Detection.Visit)
    }

    @Test
    fun adjacentHotelExclusionBlocksContainment() {
        val profile = autoProfile(
            exclusions = listOf(
                VisitExclusion(
                    id = "hotel",
                    kind = VisitExclusionKind.HOTEL,
                    circle = VisitCircle(52.0, 21.0002, 20.0, "adjacent hotel"),
                ),
            ),
        )
        val detector = detector(profile)

        assertTrue(detector.onFix(fix(0)).isEmpty())
    }

    @Test
    fun mockFixResetsEvidence() {
        val detector = detector(autoProfile())
        detector.onFix(fix(0))
        detector.onFix(fix(150_000, isMock = true))
        detector.onFix(fix(300_000))

        assertTrue(detector.onFix(fix(450_000)).isEmpty())
    }

    @Test
    fun gapLongerThanTwoMinutesResetsCandidate() {
        val detector = detector(autoProfile())
        detector.onFix(fix(0))
        detector.onFix(fix(60_000))
        detector.onFix(fix(181_000))
        detector.onFix(fix(300_000))

        assertTrue(detector.onFix(fix(420_000)).isEmpty())
    }

    @Test
    fun duplicateAndOutOfOrderSamplesDoNotCount() {
        val detector = detector(autoProfile())
        detector.onFix(fix(0))
        detector.onFix(fix(0, 52.1, 21.1))
        detector.onFix(fix(-1_000))
        detector.onFix(fix(100_000))
        detector.onFix(fix(200_000))

        val detections = detector.onFix(fix(300_000))

        val visit = detections.single() as Detection.Visit
        assertEquals(4, visit.receipt.insideFixCount)
    }

    @Test
    fun incompatibleOverlapsOnlySuggest() {
        val profiles = mapOf(
            autoId to autoProfile(),
            otherId to autoProfile(otherId),
        )
        val detector = AutoVisitDetector(profiles::get)

        val detections = detector.onFix(fix(0, candidates = setOf(autoId, otherId))) +
            detector.onFix(fix(60_000, candidates = setOf(autoId, otherId)))

        assertEquals(
            listOf(Detection.Suggest(autoId), Detection.Suggest(otherId)),
            detections,
        )
    }

    @Test
    fun explicitlyCompatibleNestedPlacesCanBothVisit() {
        val profiles = mapOf(
            autoId to autoProfile(compatibleWith = listOf(otherId)),
            otherId to autoProfile(otherId, compatibleWith = listOf(autoId)),
        )
        val detector = AutoVisitDetector(profiles::get)
        val candidates = setOf(autoId, otherId)

        detector.onFix(fix(0, candidates = candidates))
        detector.onFix(fix(100_000, candidates = candidates))
        detector.onFix(fix(200_000, candidates = candidates))
        val detections = detector.onFix(fix(300_000, candidates = candidates))

        assertEquals(2, detections.count { it is Detection.Visit })
    }

    @Test
    fun suggestionWorksNearZoneBorder() {
        val detector = detector(suggestProfile())

        val detections = detector.onFix(fix(0, 52.0, 21.00025, candidates = setOf(suggestId))) +
            detector.onFix(fix(60_000, 52.0, 21.00025, candidates = setOf(suggestId)))

        assertEquals(listOf(Detection.Suggest(suggestId)), detections)
    }

    @Test
    fun expiredSuggestionWindowSlidesToTheLatestPair() {
        val detector = detector(suggestProfile())

        assertTrue(detector.onFix(fix(0, candidates = setOf(suggestId))).isEmpty())
        assertTrue(detector.onFix(fix(121_000, candidates = setOf(suggestId))).isEmpty())

        assertEquals(
            listOf(Detection.Suggest(suggestId)),
            detector.onFix(fix(181_000, candidates = setOf(suggestId))),
        )
    }

    @Test
    fun uncertainProfileOnlySuggests() {
        val profile = autoProfile().copy(pointRole = VisitPointRole.REPRESENTATIVE)
        val detector = detector(profile)

        val detections = detector.onFix(fix(0)) + detector.onFix(fix(60_000))

        assertEquals(listOf(Detection.Suggest(autoId)), detections)
    }

    @Test
    fun skipsBeenSuppressedAndOffPlaces() {
        val profiles = mapOf(
            autoId to autoProfile(),
            suggestId to suggestProfile(),
            otherId to VisitProfile(
                geoEntityId = otherId,
                version = 1,
                mode = AutoVisitMode.OFF,
                pointRole = VisitPointRole.VISIT_ZONE,
            ),
        )
        val state = ExploreState(footprintBeenIds = setOf(autoId))
        val detector = AutoVisitDetector(
            profiles = profiles::get,
            initialState = state,
            initialSuppressedPlaceIds = setOf(suggestId),
        )
        val candidates = setOf(autoId, suggestId, otherId)

        val detections = detector.onFix(fix(0, candidates = candidates)) +
            detector.onFix(fix(60_000, candidates = candidates))

        assertTrue(detections.isEmpty())
    }

    @Test
    fun consentResetAndRestartRequireFreshEvidence() {
        val detector = detector(autoProfile())
        detector.onFix(fix(0))
        detector.onFix(fix(100_000))
        detector.reset()
        assertTrue(detector.onFix(fix(300_000)).isEmpty())
        assertTrue(detector.onFix(fix(400_000)).isEmpty())
        assertTrue(detector.onFix(fix(500_000)).isEmpty())
        assertTrue(detector.onFix(fix(600_000)).single() is Detection.Visit)

        val restarted = detector(autoProfile())
        restarted.onFix(fix(900_000))
        restarted.onFix(fix(1_000_000))
        assertTrue(restarted.onFix(fix(1_100_000)).isEmpty())
    }

    @Test
    fun trimEnforcesRawSampleWindowWithoutAnotherFix() {
        val detector = detector(autoProfile())
        detector.onFix(fix(0, speedMps = 0.0))
        detector.trim(900_001)

        assertTrue(detector.onFix(fix(840_000, speedMps = null)).isEmpty())
        assertTrue(detector.onFix(fix(940_000, speedMps = null)).isEmpty())
        assertTrue(detector.onFix(fix(1_040_000, speedMps = null)).isEmpty())
        assertTrue(detector.onFix(fix(1_140_000, speedMps = null)).isEmpty())
        assertTrue(detector.onFix(fix(1_240_000, speedMps = null)).single() is Detection.Visit)
    }

    @Test
    fun liveContextUpdatesRemoveNewlySkippedCandidates() {
        val detector = detector(autoProfile())
        detector.onFix(fix(0))
        detector.onFix(fix(100_000))
        detector.onFix(fix(200_000))
        detector.updateContext(ExploreState(footprintBeenIds = setOf(autoId)), emptySet())

        assertTrue(detector.onFix(fix(300_000)).isEmpty())
    }

    @Test
    fun antimeridianZoneIsDetectedAndInvalidGeometryIsConservative() {
        val valid = detector(antimeridianProfile())
        val invalid = detector(
            antimeridianProfile().copy(
                visitZones = listOf(VisitZone("bad", rings = listOf(listOf(listOf(179.995, 52.0))))),
            ),
        )

        assertTrue(valid.onFix(fix(0, 52.005, -179.999)).isEmpty())
        assertTrue(valid.onFix(fix(100_000, 52.005, -179.999)).isEmpty())
        assertTrue(valid.onFix(fix(200_000, 52.005, -179.999)).isEmpty())
        assertTrue(valid.onFix(fix(300_000, 52.005, -179.999)).single() is Detection.Visit)
        assertTrue(invalid.onFix(fix(0, 52.005, -179.999)).isEmpty())
    }

    @Test
    fun plansNearestGeofenceAndBoundedRearmForSparseRegion() {
        val here = GeoPoint(52.0, 21.0)
        val far = GeoPoint(52.09, 21.0)
        val index = ExploreIndex(
            listOf(
                place(autoId, AutoVisitMode.AUTO, center),
                place(otherId, AutoVisitMode.AUTO, far),
            ),
        )
        val profiles = mapOf(
            autoId to autoProfile(radiusM = 500.0),
            otherId to autoProfile(otherId, radiusM = 500.0),
        )

        val plan = GeofencePlanner.plan(here, index, ExploreState(), 1, profiles::get)

        assertEquals(1, plan.geofences.size)
        assertEquals(autoId, plan.geofences.single().placeId)
        assertEquals(500.0, plan.geofences.single().radiusM)
        assertEquals(1_000.0, plan.rearm?.radiusM)
        assertTrue(plan.reservedSlot)
    }

    @Test
    fun noCandidatesStillReservesSlotWithoutWakeups() {
        val plan = GeofencePlanner.plan(center, ExploreIndex(emptyList()), ExploreState(), 1)

        assertTrue(plan.geofences.isEmpty())
        assertEquals(null, plan.rearm)
        assertTrue(plan.reservedSlot)
    }

    @Test
    fun receiptReportsTheWorstAccuracyAmongCountedFixes() {
        val detector = detector(autoProfile())
        val receipts = (0L..40L).flatMap { n ->
            detector.onFix(fix(1_000_000L + n * 10_000L, accuracyM = if (n == 3L) 17.5 else 5.0))
        }.filterIsInstance<Detection.Visit>()
        assertEquals(17.5, receipts.single().receipt.worstAccuracyM)
    }

    @Test
    fun backgroundPlanMayWaitForFarMovementWhenEverythingNearbyIsMonitored() {
        val here = GeoPoint(52.0, 21.0)
        val index = ExploreIndex(listOf(place(autoId, AutoVisitMode.AUTO, here)))
        val foreground = assertNotNull(GeofencePlanner.plan(here, index, ExploreState(), 2).rearm)
        val background = assertNotNull(
            GeofencePlanner.plan(here, index, ExploreState(), 2, maxRearmMovementM = GeofencePlanner.MAX_REARM_RADIUS_M).rearm,
        )
        assertTrue(foreground.radiusM < 2_000.0)
        assertEquals(GeofencePlanner.MAX_REARM_RADIUS_M, background.radiusM)
    }

    @Test
    fun closeOmittedCandidateUsesItsActualGapForRearm() {
        val here = GeoPoint(52.0, 21.0)
        val nearby = GeoPoint(52.0, 21.0057)
        val index = ExploreIndex(
            listOf(
                place(autoId, AutoVisitMode.AUTO, here),
                place(otherId, AutoVisitMode.AUTO, nearby),
            ),
        )

        val plan = GeofencePlanner.plan(here, index, ExploreState(), 1)

        assertEquals(autoId, plan.geofences.single().placeId)
        assertEquals(
            Geodesic.distanceMeters(here, nearby) - GeofencePlanner.MIN_GEOFENCE_RADIUS_M,
            assertNotNull(plan.rearm).radiusM,
        )
    }

    @Test
    fun plannerIncludesOpenWantsButSkipsBeenAndOff() {
        val here = GeoPoint(52.0, 21.0)
        val index = ExploreIndex(
            listOf(
                place(autoId, AutoVisitMode.AUTO, here),
                place(suggestId, AutoVisitMode.SUGGEST, GeoPoint(52.0, 21.001)),
                place(otherId, AutoVisitMode.OFF, GeoPoint(52.0, 21.002)),
            ),
        )
        val state = ExploreState(
            footprintBeenIds = setOf(autoId),
            wantEpisodesByPlace = mapOf(
                otherId to listOf(WantEpisode("want", otherId, LocalDate(2026, 1, 1))),
            ),
        )

        val plan = GeofencePlanner.plan(here, index, state, 2)

        assertEquals(setOf(suggestId, otherId), plan.geofences.map { it.placeId }.toSet())
    }

    private fun detector(profile: VisitProfile): AutoVisitDetector =
        AutoVisitDetector(mapOf(profile.geoEntityId to profile)::get)

    private fun autoProfile(
        id: String = autoId,
        radiusM: Double = 100.0,
        exclusions: List<VisitExclusion> = emptyList(),
        compatibleWith: List<String> = emptyList(),
    ) = VisitProfile(
        geoEntityId = id,
        version = 1,
        mode = AutoVisitMode.AUTO,
        pointRole = VisitPointRole.VISIT_ZONE,
        visitZones = listOf(
            VisitZone("zone", circle = VisitCircle(52.0, 21.0, radiusM, "reviewed whole-circle zone")),
        ),
        exclusions = exclusions,
        exclusionsReviewed = true,
        compatibleWith = compatibleWith,
        sources = listOf(VisitSource("https://example.test", "CC0", "Test")),
        reviewedOn = "2026-01-01",
        reviewer = "reviewer",
    )

    private fun suggestProfile() = VisitProfile(
        geoEntityId = suggestId,
        version = 1,
        mode = AutoVisitMode.SUGGEST,
        pointRole = VisitPointRole.ENTRANCE,
        suggestionZones = listOf(
            VisitZone("suggestion", circle = VisitCircle(52.0, 21.0, 30.0, "reviewed safe suggestion zone")),
        ),
        sources = listOf(VisitSource("https://example.test", "CC0", "Test")),
        reviewedOn = "2026-01-01",
        reviewer = "reviewer",
    )

    private fun antimeridianProfile() = VisitProfile(
        geoEntityId = autoId,
        version = 1,
        mode = AutoVisitMode.AUTO,
        pointRole = VisitPointRole.VISIT_ZONE,
        visitZones = listOf(
            VisitZone(
                "zone",
                rings = listOf(
                    listOf(
                        listOf(179.995, 52.0),
                        listOf(180.005, 52.0),
                        listOf(180.005, 52.01),
                        listOf(179.995, 52.01),
                        listOf(179.995, 52.0),
                    ),
                ),
            ),
        ),
        exclusionsReviewed = true,
        sources = listOf(VisitSource("https://example.test", "CC0", "Test")),
        reviewedOn = "2026-01-01",
        reviewer = "reviewer",
    )

    private fun fix(
        sampleEpochMs: Long,
        lat: Double = 52.0,
        lon: Double = 21.0,
        accuracyM: Double = 5.0,
        speedMps: Double? = 0.0,
        isMock: Boolean = false,
        candidates: Set<String> = setOf(autoId),
    ) = LocationFix(
        point = GeoPoint(lat, lon),
        sampleEpochMs = sampleEpochMs,
        accuracyM = accuracyM,
        speedMps = speedMps,
        receivedEpochMs = sampleEpochMs,
        isMock = isMock,
        candidatePlaceIds = candidates,
    )

    private fun place(id: String, mode: AutoVisitMode, point: GeoPoint) = ExplorePlace(
        id = id,
        name = id,
        lat = point.lat,
        lon = point.lon,
        categoryCode = null,
        unescoKind = null,
        rarity = null,
        prominence = 100,
        countryIso3 = emptyList(),
        setCodes = emptyList(),
        artKey = null,
        componentCount = 1,
        componentPoints = emptyList(),
        autoVisit = mode,
    )

    @Test
    fun `one uninterrupted occupancy emits once even when candidate hints disappear`() {
        val d = detector(suggestProfile())
        val ids = setOf(suggestId)
        assertTrue(d.onFix(fix(0, candidates = ids)).isEmpty())
        assertEquals(listOf(Detection.Suggest(suggestId)), d.onFix(fix(60_000, candidates = ids)))
        assertTrue(d.onFix(fix(120_000, candidates = emptySet())).isEmpty())
        assertTrue(d.onFix(fix(180_000, candidates = ids)).isEmpty())
        assertTrue(d.onFix(fix(240_000, candidates = ids)).isEmpty())
        // A valid fix wholly outside the zone re-arms, even after the host drops its hint.
        assertTrue(d.onFix(fix(300_000, lat = 52.002, candidates = emptySet())).isEmpty())
        assertTrue(d.onFix(fix(360_000, candidates = ids)).isEmpty())
        assertEquals(listOf(Detection.Suggest(suggestId)), d.onFix(fix(420_000, candidates = ids)))
        d.reset()
        assertTrue(d.onFix(fix(480_000, candidates = ids)).isEmpty())
        assertEquals(listOf(Detection.Suggest(suggestId)), d.onFix(fix(540_000, candidates = ids)))
    }

    @Test
    fun `late incompatible overlap suggests using the recent inside pair`() {
        val profiles = listOf(autoProfile(), autoProfile(otherId)).associateBy { it.geoEntityId }
        val d = AutoVisitDetector(profiles::get)
        assertTrue(d.onFix(fix(0)).isEmpty())
        assertTrue(d.onFix(fix(100_000)).isEmpty())
        val both = setOf(autoId, otherId)
        assertEquals(listOf(Detection.Suggest(autoId)), d.onFix(fix(150_000, candidates = both)))
        assertEquals(listOf(Detection.Suggest(otherId)), d.onFix(fix(210_000, candidates = both)))
        assertTrue(d.onFix(fix(270_000, candidates = both)).isEmpty())
    }
}
