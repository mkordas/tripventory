package io.tripventory.shared.domain.motion

import io.tripventory.shared.api.AirportRunwayDto
import io.tripventory.shared.api.AirportRunwayEndDto
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MotionRunwayComparisonTest {
    private val syntheticRunway = MotionRunwayMeasure(
        airportId = "SYN-AP-A",
        runwayId = "rwy-09-27",
        sourceEdition = "synthetic-1",
        lengthMeters = 3_700.0,
        verification = MotionVerificationStatus.SYNTHETIC_FIXTURE,
    )

    private val syntheticDistance = MotionDistanceMeasure(
        routeId = "SYN-RT-1",
        originAirportId = "SYN-AP-A",
        destinationAirportId = "SYN-AP-B",
        sourceEdition = "synthetic-1",
        distanceMeters = 400.0,
        kind = MotionDistanceKind.ENDPOINT_GREAT_CIRCLE,
        verification = MotionVerificationStatus.SYNTHETIC_FIXTURE,
        duration = MotionDurationMeasure(seconds = 95L, basis = MotionTimeBasis.ACTUAL_AIRBORNE),
    )

    private fun baseInput(
        runway: MotionRunwayMeasure = syntheticRunway,
        distance: MotionDistanceMeasure = syntheticDistance,
        superlative: MotionSuperlativeClaim = MotionSuperlativeClaim.NONE,
        claimScope: MotionClaimScope = MotionClaimScope.SYNTHETIC_EXAMPLE,
        reviewedGlobalScope: Boolean = false,
        scopeId: String? = null,
        asOfDate: String? = null,
        claimsActiveRouteFromRunwayOnly: Boolean = false,
    ) = MotionRunwayComparisonInput(
        comparisonId = "cmp-syn-01",
        runway = runway,
        distance = distance,
        superlative = superlative,
        claimScope = claimScope,
        reviewedGlobalScope = reviewedGlobalScope,
        scopeId = scopeId,
        asOfDate = asOfDate,
        claimsActiveRouteFromRunwayOnly = claimsActiveRouteFromRunwayOnly,
    )

    @Test
    fun synthetic3700mVs400mYieldsExactRatio9Point25() {
        val outcome = MotionRunwayComparisonEngine.compare(baseInput())
        val valid = assertIs<MotionRunwayComparisonOutcome.Valid>(outcome)
        assertEquals(9.25, valid.comparison.exactRatio)
        assertEquals(400.0 / 3_700.0, valid.comparison.inverseRatio)
        assertFalse(valid.comparison.superlativeAllowed)
        assertEquals("motion.compare.runwayStrip", valid.comparison.runwayLabelKey)
        assertEquals("motion.compare.endpointDistance", valid.comparison.distanceLabelKey)
        assertEquals("motion.compare.timeActual", valid.comparison.timeBasisLabelKey)
    }

    @Test
    fun ratioIsDerivedBeforeDisplayRounding() {
        val outcome = MotionRunwayComparisonEngine.compare(baseInput())
        val valid = assertIs<MotionRunwayComparisonOutcome.Valid>(outcome)
        // Rounding miles to 1 decimal first would yield 2.3 / 0.2 = 11.50 instead of 9.25.
        val roundedRunwayMi = 2.3
        val roundedDistanceMi = 0.2
        assertTrue(abs((roundedRunwayMi / roundedDistanceMi) - valid.comparison.exactRatio) > 2.0)
        assertEquals("9.25×", MotionRunwayComparisonEngine.formatRatio(valid.comparison.exactRatio, "en", decimals = 2))

        val tight = assertIs<MotionRunwayComparisonOutcome.Valid>(
            MotionRunwayComparisonEngine.compare(
                baseInput(
                    runway = syntheticRunway.copy(lengthMeters = 3_700.4),
                    distance = syntheticDistance.copy(distanceMeters = 400.2),
                ),
            ),
        )
        assertEquals(3_700.4 / 400.2, tight.comparison.exactRatio)
        assertEquals("9.2464×", MotionRunwayComparisonEngine.formatRatio(tight.comparison.exactRatio, "en", decimals = 4))
    }

    @Test
    fun convertsMetersToAllSupportedUnitsExactly() {
        assertEquals(3_700.0, MotionRunwayComparisonEngine.convert(3_700.0, MotionLengthUnit.METERS))
        assertEquals(3.7, MotionRunwayComparisonEngine.convert(3_700.0, MotionLengthUnit.KILOMETERS))
        assertTrue(abs(MotionRunwayComparisonEngine.convert(3_700.0, MotionLengthUnit.FEET) - (3_700.0 / 0.3048)) < 1e-9)
        assertTrue(abs(MotionRunwayComparisonEngine.convert(3_700.0, MotionLengthUnit.STATUTE_MILES) - (3_700.0 / 1_609.344)) < 1e-9)
        assertTrue(abs(MotionRunwayComparisonEngine.convert(3_700.0, MotionLengthUnit.NAUTICAL_MILES) - (3_700.0 / 1_852.0)) < 1e-9)
    }

    @Test
    fun rejectsInvalidDenominatorsAndRunwayMeasurements() {
        listOf(0.0, -400.0, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY).forEach { bad ->
            val invalid = assertIs<MotionRunwayComparisonOutcome.Invalid>(
                MotionRunwayComparisonEngine.compare(baseInput(distance = syntheticDistance.copy(distanceMeters = bad))),
            )
            assertTrue(invalid.errors.any { it.code == MotionRunwayComparisonErrorCode.INVALID_DENOMINATOR }, "expected INVALID_DENOMINATOR for $bad")
        }

        listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY).forEach { bad ->
            val invalid = assertIs<MotionRunwayComparisonOutcome.Invalid>(
                MotionRunwayComparisonEngine.compare(baseInput(runway = syntheticRunway.copy(lengthMeters = bad))),
            )
            assertTrue(invalid.errors.any { it.code == MotionRunwayComparisonErrorCode.INVALID_MEASUREMENT }, "expected INVALID_MEASUREMENT for $bad")
        }
    }

    @Test
    fun distinguishesStripEndpointAndObservedTrackKinds() {
        val wrongRunway = assertIs<MotionRunwayComparisonOutcome.Invalid>(
            MotionRunwayComparisonEngine.compare(baseInput(runway = syntheticRunway.copy(kind = MotionDistanceKind.ENDPOINT_GREAT_CIRCLE))),
        )
        assertTrue(wrongRunway.errors.any { it.code == MotionRunwayComparisonErrorCode.INVALID_DISTANCE_KIND })

        val wrongDistance = assertIs<MotionRunwayComparisonOutcome.Invalid>(
            MotionRunwayComparisonEngine.compare(baseInput(distance = syntheticDistance.copy(kind = MotionDistanceKind.RUNWAY_STRIP_LENGTH))),
        )
        assertTrue(wrongDistance.errors.any { it.code == MotionRunwayComparisonErrorCode.INVALID_DISTANCE_KIND })

        val track = assertIs<MotionRunwayComparisonOutcome.Valid>(
            MotionRunwayComparisonEngine.compare(
                baseInput(
                    distance = syntheticDistance.copy(
                        kind = MotionDistanceKind.OBSERVED_TRACK_LENGTH,
                        duration = MotionDurationMeasure(seconds = 180L, basis = MotionTimeBasis.SCHEDULED_BLOCK),
                    ),
                ),
            ),
        )
        assertEquals("motion.compare.observedTrack", track.comparison.distanceLabelKey)
        assertEquals("motion.compare.timeScheduled", track.comparison.timeBasisLabelKey)
    }

    @Test
    fun bridgesValidatedAirportRunwayDtoAndDropsMissingLength() {
        val dto = AirportRunwayDto(
            runwayId = "rwy-10-28",
            sourceEdition = "synthetic-2",
            lengthMeters = 3_700.0,
            le = AirportRunwayEndDto(designator = "10"),
            he = AirportRunwayEndDto(designator = "28"),
        )
        val built = assertNotNull(MotionRunwayComparisonEngine.fromRunway(dto, "SYN-AP-A", MotionVerificationStatus.SYNTHETIC_FIXTURE))
        assertEquals(3_700.0, built.lengthMeters)
        assertEquals(MotionDistanceKind.RUNWAY_STRIP_LENGTH, built.kind)

        assertNull(MotionRunwayComparisonEngine.fromRunway(dto.copy(lengthMeters = null), "SYN-AP-A", MotionVerificationStatus.SYNTHETIC_FIXTURE))
        assertNull(MotionRunwayComparisonEngine.fromRunway(dto.copy(lengthMeters = 0.0), "SYN-AP-A", MotionVerificationStatus.SYNTHETIC_FIXTURE))
    }

    @Test
    fun forbidsUnverifiedIdentitiesAndActiveRouteInferenceFromRunway() {
        val unverified = assertIs<MotionRunwayComparisonOutcome.Invalid>(
            MotionRunwayComparisonEngine.compare(
                baseInput(
                    runway = syntheticRunway.copy(verification = MotionVerificationStatus.UNVERIFIED),
                    distance = syntheticDistance.copy(verification = MotionVerificationStatus.UNVERIFIED),
                    claimsActiveRouteFromRunwayOnly = true,
                ),
            ),
        )
        val codes = unverified.errors.map { it.code }.toSet()
        assertTrue(MotionRunwayComparisonErrorCode.UNVERIFIED_IDENTITY in codes)
        assertTrue(MotionRunwayComparisonErrorCode.ACTIVE_ROUTE_INFERRED_FROM_RUNWAY in codes)
    }

    @Test
    fun forbidsUnsupportedSuperlativesAndAllowsReviewedVerifiedClaims() {
        val verifiedRunway = syntheticRunway.copy(verification = MotionVerificationStatus.VERIFIED)
        val verifiedDistance = syntheticDistance.copy(verification = MotionVerificationStatus.VERIFIED)

        // Synthetic fixture cannot claim shortest/longest.
        val syntheticSuperlative = assertIs<MotionRunwayComparisonOutcome.Invalid>(
            MotionRunwayComparisonEngine.compare(
                baseInput(
                    superlative = MotionSuperlativeClaim.SHORTEST,
                    claimScope = MotionClaimScope.REVIEWED_GLOBAL,
                    reviewedGlobalScope = true,
                    asOfDate = "2026-12-29",
                ),
            ),
        )
        assertTrue(syntheticSuperlative.errors.any { it.code == MotionRunwayComparisonErrorCode.UNSUPPORTED_SUPERLATIVE })

        // Global superlative without reviewedGlobalScope fails.
        val unreviewedGlobal = assertIs<MotionRunwayComparisonOutcome.Invalid>(
            MotionRunwayComparisonEngine.compare(
                baseInput(
                    runway = verifiedRunway,
                    distance = verifiedDistance,
                    superlative = MotionSuperlativeClaim.SHORTEST,
                    claimScope = MotionClaimScope.REVIEWED_GLOBAL,
                    reviewedGlobalScope = false,
                    asOfDate = "2026-12-29",
                ),
            ),
        )
        assertTrue(unreviewedGlobal.errors.any { it.code == MotionRunwayComparisonErrorCode.UNSUPPORTED_SUPERLATIVE })

        // Impossible calendar date fails.
        val badDate = assertIs<MotionRunwayComparisonOutcome.Invalid>(
            MotionRunwayComparisonEngine.compare(
                baseInput(
                    runway = verifiedRunway,
                    distance = verifiedDistance,
                    superlative = MotionSuperlativeClaim.SHORTEST,
                    claimScope = MotionClaimScope.REVIEWED_GLOBAL,
                    reviewedGlobalScope = true,
                    asOfDate = "2026-02-30",
                ),
            ),
        )
        assertTrue(badDate.errors.any { it.code == MotionRunwayComparisonErrorCode.INVALID_DATE })

        // Scoped dataset without scopeId fails.
        val missingScope = assertIs<MotionRunwayComparisonOutcome.Invalid>(
            MotionRunwayComparisonEngine.compare(
                baseInput(
                    runway = verifiedRunway,
                    distance = verifiedDistance,
                    superlative = MotionSuperlativeClaim.LONGEST,
                    claimScope = MotionClaimScope.SCOPED_DATASET,
                    scopeId = null,
                    asOfDate = "2026-12-29",
                ),
            ),
        )
        assertTrue(missingScope.errors.any { it.code == MotionRunwayComparisonErrorCode.UNSUPPORTED_SUPERLATIVE })

        // Verified global with review attestation and valid date passes.
        val validGlobal = assertIs<MotionRunwayComparisonOutcome.Valid>(
            MotionRunwayComparisonEngine.compare(
                baseInput(
                    runway = verifiedRunway,
                    distance = verifiedDistance,
                    superlative = MotionSuperlativeClaim.SHORTEST,
                    claimScope = MotionClaimScope.REVIEWED_GLOBAL,
                    reviewedGlobalScope = true,
                    asOfDate = "2026-12-29",
                ),
            ),
        )
        assertTrue(validGlobal.comparison.superlativeAllowed)

        // Verified scoped dataset with explicit scopeId passes.
        val validScoped = assertIs<MotionRunwayComparisonOutcome.Valid>(
            MotionRunwayComparisonEngine.compare(
                baseInput(
                    runway = verifiedRunway,
                    distance = verifiedDistance,
                    superlative = MotionSuperlativeClaim.LONGEST,
                    claimScope = MotionClaimScope.SCOPED_DATASET,
                    scopeId = "eu-island-hops",
                    asOfDate = "2026-12-29",
                ),
            ),
        )
        assertTrue(validScoped.comparison.superlativeAllowed)
    }

    @Test
    fun validatesAndFormatsActualScheduledAndUnknownDurations() {
        assertEquals("1:35", MotionRunwayComparisonEngine.formatDuration(MotionDurationMeasure(95L, MotionTimeBasis.ACTUAL_AIRBORNE)))
        assertEquals("1:01:05", MotionRunwayComparisonEngine.formatDuration(MotionDurationMeasure(3_665L, MotionTimeBasis.SCHEDULED_BLOCK)))
        assertNull(MotionRunwayComparisonEngine.formatDuration(MotionDurationMeasure(null, MotionTimeBasis.UNKNOWN)))

        val badUnknown = assertIs<MotionRunwayComparisonOutcome.Invalid>(
            MotionRunwayComparisonEngine.compare(
                baseInput(distance = syntheticDistance.copy(duration = MotionDurationMeasure(10L, MotionTimeBasis.UNKNOWN))),
            ),
        )
        assertTrue(badUnknown.errors.any { it.code == MotionRunwayComparisonErrorCode.INVALID_DURATION })

        val badActual = assertIs<MotionRunwayComparisonOutcome.Invalid>(
            MotionRunwayComparisonEngine.compare(
                baseInput(distance = syntheticDistance.copy(duration = MotionDurationMeasure(0L, MotionTimeBasis.ACTUAL_AIRBORNE))),
            ),
        )
        assertTrue(badActual.errors.any { it.code == MotionRunwayComparisonErrorCode.INVALID_DURATION })
    }

    @Test
    fun ranksWithStandardCompetitionTiesAndRejectsMixedKinds() {
        val entries = listOf(
            MotionRankedDistanceEntry("rt-d", 1_200.0, MotionDistanceKind.ENDPOINT_GREAT_CIRCLE, MotionTimeBasis.ACTUAL_AIRBORNE, MotionVerificationStatus.SYNTHETIC_FIXTURE, "syn-1"),
            MotionRankedDistanceEntry("rt-b", 600.0, MotionDistanceKind.ENDPOINT_GREAT_CIRCLE, MotionTimeBasis.ACTUAL_AIRBORNE, MotionVerificationStatus.SYNTHETIC_FIXTURE, "syn-1"),
            MotionRankedDistanceEntry("rt-c", 600.0, MotionDistanceKind.ENDPOINT_GREAT_CIRCLE, MotionTimeBasis.SCHEDULED_BLOCK, MotionVerificationStatus.SYNTHETIC_FIXTURE, "syn-1"),
            MotionRankedDistanceEntry("rt-a", 400.0, MotionDistanceKind.ENDPOINT_GREAT_CIRCLE, MotionTimeBasis.ACTUAL_AIRBORNE, MotionVerificationStatus.SYNTHETIC_FIXTURE, "syn-1"),
        )
        val ranked = assertIs<MotionRankingOutcome.Valid>(MotionRunwayComparisonEngine.rank(entries, MotionRankOrder.ASCENDING))
        assertEquals(listOf("rt-a", "rt-b", "rt-c", "rt-d"), ranked.items.map { it.entry.id })
        assertEquals(listOf(1, 2, 2, 4), ranked.items.map { it.rank })
        assertEquals(listOf(false, true, true, false), ranked.items.map { it.isTied })
        assertEquals(listOf(null, "tie-r2", "tie-r2", null), ranked.items.map { it.tieGroupId })
        assertEquals(listOf(null, "motion.compare.tie", "motion.compare.tie", null), ranked.items.map { it.tieLabelKey })
        assertEquals(listOf(1, 2, 2, 1), ranked.items.map { it.tieGroupSize })

        val descending = assertIs<MotionRankingOutcome.Valid>(MotionRunwayComparisonEngine.rank(entries, MotionRankOrder.DESCENDING))
        assertEquals(listOf(1, 2, 2, 4), descending.items.map { it.rank })
        assertEquals(listOf("rt-d", "rt-b", "rt-c", "rt-a"), descending.items.map { it.entry.id })

        val mixed = assertIs<MotionRankingOutcome.Invalid>(
            MotionRunwayComparisonEngine.rank(
                listOf(
                    entries[0],
                    entries[1].copy(kind = MotionDistanceKind.OBSERVED_TRACK_LENGTH),
                ),
            ),
        )
        assertTrue(mixed.errors.any { it.code == MotionRunwayComparisonErrorCode.MIXED_DISTANCE_KINDS })

        val empty = assertIs<MotionRankingOutcome.Invalid>(MotionRunwayComparisonEngine.rank(emptyList()))
        assertTrue(empty.errors.any { it.code == MotionRunwayComparisonErrorCode.EMPTY_RANKING })
    }

    @Test
    fun formatsNumbersAndRatiosAcrossSevenLocales() {
        assertEquals("9.25×", MotionRunwayComparisonEngine.formatRatio(9.25, "en"))
        assertEquals("9,25×", MotionRunwayComparisonEngine.formatRatio(9.25, "pl"))
        assertEquals("9,25×", MotionRunwayComparisonEngine.formatRatio(9.25, "de"))
        assertEquals("9,25×", MotionRunwayComparisonEngine.formatRatio(9.25, "es"))
        assertEquals("9,25×", MotionRunwayComparisonEngine.formatRatio(9.25, "fr"))
        assertEquals("9,25×", MotionRunwayComparisonEngine.formatRatio(9.25, "it"))
        assertEquals("9,25×", MotionRunwayComparisonEngine.formatRatio(9.25, "pt"))

        assertEquals("3,700\u00a0m", MotionRunwayComparisonEngine.formatLength(3_700.0, MotionLengthUnit.METERS, "en"))
        assertEquals("3700\u00a0m", MotionRunwayComparisonEngine.formatLength(3_700.0, MotionLengthUnit.METERS, "pl"))
        assertEquals("3.700\u00a0m", MotionRunwayComparisonEngine.formatLength(3_700.0, MotionLengthUnit.METERS, "de"))
        assertEquals("3700\u00a0m", MotionRunwayComparisonEngine.formatLength(3_700.0, MotionLengthUnit.METERS, "es"))
        assertEquals("3\u202f700\u00a0m", MotionRunwayComparisonEngine.formatLength(3_700.0, MotionLengthUnit.METERS, "fr"))
        assertEquals("3.700\u00a0m", MotionRunwayComparisonEngine.formatLength(3_700.0, MotionLengthUnit.METERS, "it"))
        assertEquals("3.700\u00a0m", MotionRunwayComparisonEngine.formatLength(3_700.0, MotionLengthUnit.METERS, "pt"))

        assertEquals("12,139\u00a0ft", MotionRunwayComparisonEngine.formatLength(3_700.0, MotionLengthUnit.FEET, "en"))
        assertEquals("12\u00a0139\u00a0ft", MotionRunwayComparisonEngine.formatLength(3_700.0, MotionLengthUnit.FEET, "pl"))
        assertEquals("3.70\u00a0km", MotionRunwayComparisonEngine.formatLength(3_700.0, MotionLengthUnit.KILOMETERS, "en"))
        assertEquals("2.00\u00a0NM", MotionRunwayComparisonEngine.formatLength(3_700.0, MotionLengthUnit.NAUTICAL_MILES, "en"))
        assertEquals("2.30\u00a0mi", MotionRunwayComparisonEngine.formatLength(3_700.0, MotionLengthUnit.STATUTE_MILES, "en"))
    }
}
