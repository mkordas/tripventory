package io.tripventory.shared.experience

import io.tripventory.shared.api.DetourWorthiness
import io.tripventory.shared.api.DurationRangeDto
import io.tripventory.shared.api.ExperienceFactorCode
import io.tripventory.shared.api.ExperienceFactorDto
import io.tripventory.shared.api.ExperienceGuideDto
import io.tripventory.shared.api.ExperienceReliability
import io.tripventory.shared.api.FactorPolarity
import io.tripventory.shared.api.FactorSeverity
import io.tripventory.shared.api.MonthRangeDto
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.api.SightScoreStatus
import io.tripventory.shared.api.VisitTimeOfDay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import io.tripventory.shared.api.EstimatedExperienceProfileDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import io.tripventory.shared.api.FactorFactState

class ExperienceDomainTest {
    @Serializable
    private data class LegacyDuration(val minMinutes: Int, val maxMinutes: Int) {
        init { require(minMinutes in 1..1440 && maxMinutes in minMinutes..1440) }
    }

    @Serializable
    private data class LegacyVariant(val variantId: String, val typicalDuration: LegacyDuration? = null)

    @Serializable
    private data class LegacyGuide(val attractionId: String, val typicalDuration: LegacyDuration? = null,
        val verifiedOn: String? = null, val variants: List<LegacyVariant> = emptyList())

    @Test
    fun longDurationAndEstimatesNeverBreakLegacyDecoderOrBecomeVerifiedAdvice() {
        val json = Json { ignoreUnknownKeys = true }
        val duration = DurationRangeDto(1440, 2880)
        val variant = io.tripventory.shared.api.ExperienceVariantDto("long-variant",
            io.tripventory.shared.api.ExperienceVariantKind.EXTENDED_ROUTE, verifiedOn = "2026-12-21", multiDayDuration = duration)
        val long = ExperienceGuideDto(attractionId = "long", multiDayDuration = duration, verifiedOn = "2026-12-21", variants = listOf(variant))
        assertFailsWith<IllegalArgumentException> { long.copy(typicalDuration = duration, multiDayDuration = null) }
        assertFailsWith<IllegalArgumentException> { long.copy(typicalDuration = DurationRangeDto(60, 120)) }
        assertFailsWith<IllegalArgumentException> { long.copy(multiDayDuration = DurationRangeDto(60, 120)) }
        assertFailsWith<IllegalArgumentException> { variant.copy(typicalDuration = duration, multiDayDuration = null) }
        assertFailsWith<IllegalArgumentException> { variant.copy(typicalDuration = DurationRangeDto(60, 120)) }
        val estimate = ExperienceGuideDto(attractionId = "estimate", estimatedProfile = EstimatedExperienceProfileDto(
            bestMonths = listOf(MonthRangeDto(4, 5)), duration = duration, detourWorthiness = DetourWorthiness.WORLD_JOURNEY))
        val legacy = json.decodeFromString(LegacyGuide.serializer(), json.encodeToString(ExperienceGuideDto.serializer(), long))
        assertNull(legacy.typicalDuration)
        assertEquals("2026-12-21", legacy.verifiedOn)
        assertEquals("long-variant", legacy.variants.single().variantId)
        assertNull(legacy.variants.single().typicalDuration)
        assertEquals(ConstraintFit.MAY_EXCEED, long.durationFit(1440))
        val oldEstimate = json.decodeFromString(LegacyGuide.serializer(), json.encodeToString(ExperienceGuideDto.serializer(), estimate))
        assertNull(oldEstimate.verifiedOn)
        assertNull(oldEstimate.typicalDuration)
        assertTrue(estimate.hasFreshContent)
        assertFalse(estimate.hasVerifiedContent)
        assertNull(estimate.toCompactSummary())
        assertEquals(ConstraintFit.UNKNOWN, estimate.durationFit(1440))
    }

    @Test
    fun parsesSingleMultipleAndWrapAroundMonthRanges() {
        val ranges = MonthWindow.parseRanges("11-2, 5")
        assertEquals(listOf(MonthRangeDto(11, 2), MonthRangeDto(5, 5)), ranges)
        val mask = MonthWindow.toBitmask(ranges)
        assertTrue(MonthWindow.containsMonth(mask, 11))
        assertTrue(MonthWindow.containsMonth(mask, 12))
        assertTrue(MonthWindow.containsMonth(mask, 1))
        assertTrue(MonthWindow.containsMonth(mask, 2))
        assertTrue(MonthWindow.containsMonth(mask, 5))
        assertFalse(MonthWindow.containsMonth(mask, 3))
        assertFalse(MonthWindow.containsMonth(mask, 10))
        assertEquals(emptyList(), MonthWindow.parseRanges("  "))
    }

    @Test
    fun rejectsInvalidOrOverlappingMonthRanges() {
        assertFailsWith<IllegalArgumentException> { MonthWindow.parseRanges("0-3") }
        assertFailsWith<IllegalArgumentException> { MonthWindow.parseRanges("1-13") }
        assertFailsWith<IllegalArgumentException> { MonthWindow.parseRanges("4-6,6-8") }
        assertFailsWith<IllegalArgumentException> { MonthWindow.parseRanges("11-2,1-3") }
        assertFailsWith<IllegalArgumentException> { MonthWindow.parseRanges("apr-may") }
        assertFailsWith<IllegalArgumentException> { DurationRangeDto(0, 60) }
        assertFailsWith<IllegalArgumentException> { DurationRangeDto(120, 60) }
        assertFailsWith<IllegalArgumentException> { DurationRangeDto(60, 20161) }
    }

    @Test
    fun assessesSeasonalTimingWithoutGuessingUnknowns() {
        val best = MonthWindow.toBitmask(MonthWindow.parseRanges("4-5,9-10"))
        val avoid = MonthWindow.toBitmask(MonthWindow.parseRanges("7-8"))
        assertEquals(SeasonTimingVerdict.PEAK_WINDOW, MonthWindow.assessVisitMonths(best, avoid, setOf(4)))
        assertEquals(SeasonTimingVerdict.AVOID_WINDOW, MonthWindow.assessVisitMonths(best, avoid, setOf(8)))
        assertEquals(SeasonTimingVerdict.MIXED_CAUTION, MonthWindow.assessVisitMonths(best, avoid, setOf(5, 7)))
        assertEquals(SeasonTimingVerdict.NEUTRAL, MonthWindow.assessVisitMonths(best, avoid, setOf(1)))
        assertEquals(SeasonTimingVerdict.UNKNOWN, MonthWindow.assessVisitMonths(0, 0, setOf(4)))
        assertEquals(SeasonTimingVerdict.UNKNOWN, MonthWindow.assessVisitMonths(best, avoid, emptySet()))
    }

    @Test
    fun compactSummaryAndFreshFactorOrderingRespectStaleness() {
        val guide = ExperienceGuideDto(
            attractionId = "a1",
            bestMonths = listOf(MonthRangeDto(4, 5)),
            avoidMonths = listOf(MonthRangeDto(7, 8)),
            bestTimeOfDay = VisitTimeOfDay.OPENING,
            typicalDuration = DurationRangeDto(75, 120),
            reliability = ExperienceReliability.CONSISTENT,
            detourWorthiness = DetourWorthiness.WORLD_JOURNEY,
            verifiedOn = "2026-12-21",
            factors = listOf(
                ExperienceFactorDto(
                    code = ExperienceFactorCode.WHEELCHAIR_MOBILITY,
                    polarity = FactorPolarity.ENHANCES,
                    severity = FactorSeverity.MODERATE,
                    verifiedOn = "2026-12-21",
                ),
                ExperienceFactorDto(
                    code = ExperienceFactorCode.CROWD_PRESSURE,
                    polarity = FactorPolarity.DIMINISHES,
                    severity = FactorSeverity.HIGH,
                    verifiedOn = "2026-12-21",
                ),
                ExperienceFactorDto(
                    code = ExperienceFactorCode.RENOVATION_CLOSURE,
                    polarity = FactorPolarity.DIMINISHES,
                    severity = FactorSeverity.CRITICAL,
                    verifiedOn = "2024-01-01",
                    stale = true,
                ),
                ExperienceFactorDto(
                    code = ExperienceFactorCode.RESERVATION_DEMAND,
                    polarity = FactorPolarity.CONDITION,
                    severity = FactorSeverity.CRITICAL,
                    verifiedOn = "2026-12-21",
                ),
            ),
        )
        assertTrue(guide.hasFreshContent)
        val ordered = guide.freshFactors()
        assertEquals(
            listOf(
                ExperienceFactorCode.RESERVATION_DEMAND,
                ExperienceFactorCode.CROWD_PRESSURE,
                ExperienceFactorCode.WHEELCHAIR_MOBILITY,
            ),
            ordered.map { it.code },
        )
        val summary = assertNotNull(guide.toCompactSummary())
        assertTrue(MonthWindow.containsMonth(summary.bestMonthsMask, 4))
        assertTrue(MonthWindow.containsMonth(summary.avoidMonthsMask, 8))
        assertEquals(true, summary.highCrowdRisk)
        assertNull(summary.advanceBookingRequired)
        assertNull(summary.stepFreeAccessible)
        assertEquals(DetourWorthiness.WORLD_JOURNEY, summary.detourWorthiness)

        val staleOnly = ExperienceGuideDto(
            attractionId = "a2",
            bestMonths = listOf(MonthRangeDto(1, 2)),
            stale = true,
            factors = listOf(
                ExperienceFactorDto(
                    code = ExperienceFactorCode.CROWD_PRESSURE,
                    polarity = FactorPolarity.DIMINISHES,
                    severity = FactorSeverity.HIGH,
                    verifiedOn = "2022-01-01",
                    stale = true,
                ),
            ),
        )
        assertFalse(staleOnly.hasFreshContent)
        assertNull(staleOnly.toCompactSummary())
    }

    @Test
    fun unknownAndExplicitNegativeAreNotEquivalent() {
        val guide = ExperienceGuideDto(attractionId = "a", bestMonths = listOf(MonthRangeDto(1, 2)))
        assertNull(guide.toCompactSummary()?.highCrowdRisk)
        assertNull(guide.toCompactSummary()?.advanceBookingRequired)
        val factor = ExperienceFactorDto(ExperienceFactorCode.ADVANCE_BOOKING_REQUIRED, FactorPolarity.CONDITION,
            FactorSeverity.LOW, verifiedOn = "2026-12-21", factState = FactorFactState.ABSENT)
        assertEquals(false, guide.copy(factors = listOf(factor)).toCompactSummary()?.advanceBookingRequired)
        assertNull(guide.copy(factors = listOf(factor.copy(stale = true))).toCompactSummary()?.advanceBookingRequired)
        assertEquals(SeasonTimingVerdict.PEAK_WINDOW, guide.optimizeVisit(1).timing)
        assertEquals(SeasonTimingVerdict.NEUTRAL, guide.optimizeVisit(3).timing)
        assertTrue(assertNotNull(guide.toCompactSummary()).isPeakIn(2))
        assertFalse(assertNotNull(guide.toCompactSummary()).isPeakIn(3))
    }

    @Test
    fun explicitAbsentOrInapplicableFactorsNeverAppearAsAdvisories() {
        val template = ExperienceFactorDto(ExperienceFactorCode.PHOTO_PROHIBITED, FactorPolarity.DIMINISHES,
            FactorSeverity.HIGH, verifiedOn = "2026-12-21", factState = FactorFactState.PRESENT)
        val guide = ExperienceGuideDto(attractionId = "a", factors = listOf(
            template.copy(factState = FactorFactState.ABSENT),
            template.copy(code = ExperienceFactorCode.DRONE_PROHIBITED, factState = FactorFactState.NOT_APPLICABLE),
            template.copy(code = ExperienceFactorCode.TRIPOD_PROHIBITED),
        ))
        val expected = listOf(ExperienceFactorCode.TRIPOD_PROHIBITED)
        assertEquals(expected, guide.optimizeVisit(4).keyConditions.map { it.code })
        assertEquals(expected, ExperienceFitEvaluator.evaluate(TravelerInterestPreset.SPECTACLE_FIRST, null, guide).advisories.map { it.code })
        assertEquals(expected, ExperienceFitEvaluator.evaluateCombined(setOf(TravelerInterestPreset.SPECTACLE_FIRST), null, guide).advisories.map { it.code })
    }

    @Test
    fun budgetAndTimeFitUseVerifiedRangesOnly() {
        val guide = ExperienceGuideDto(attractionId = "a", typicalDuration = DurationRangeDto(60, 120))
        assertEquals(ConstraintFit.MAY_EXCEED, guide.durationFit(90))
        assertEquals(ConstraintFit.EXCEEDS, guide.durationFit(30))
        assertEquals(ConstraintFit.UNKNOWN, guide.admissionFit(40, "EUR"))
        val price = ExperienceFactorDto(ExperienceFactorCode.ADMISSION_PRICE, FactorPolarity.CONDITION,
            FactorSeverity.LOW, verifiedOn = "2026-12-21",
            measurement = io.tripventory.shared.api.ExperienceMeasurementDto(
                io.tripventory.shared.api.ExperienceMeasureUnit.CURRENCY_MINOR, 1800, 2400, "EUR", 2))
        val priced = guide.copy(factors = listOf(price))
        assertEquals(ConstraintFit.MAY_EXCEED, priced.admissionFit(20, "EUR"))
        assertEquals(ConstraintFit.UNKNOWN, priced.admissionFit(20, "USD"))
        assertEquals(ConstraintFit.WITHIN, priced.admissionFit(24, "EUR"))
        val staleGuide = priced.copy(stale = true, factors = listOf(price.copy(stale = true)))
        assertEquals(ConstraintFit.UNKNOWN, staleGuide.durationFit(180))
        assertEquals(ConstraintFit.UNKNOWN, staleGuide.admissionFit(30, "EUR"))
        val guideOnlyStale = priced.copy(stale = true)
        assertEquals(ConstraintFit.UNKNOWN, guideOnlyStale.admissionFit(30, "EUR"))
        val freeEntry = guide.copy(factors = listOf(
            ExperienceFactorDto(ExperienceFactorCode.FREE_ENTRY, FactorPolarity.ENHANCES, FactorSeverity.LOW,
                verifiedOn = "2026-12-21", factState = FactorFactState.PRESENT)))
        assertEquals(ConstraintFit.WITHIN, freeEntry.admissionFit(0, "EUR"))
        assertEquals(ConstraintFit.EXCEEDS, priced.admissionFit(0, "EUR"))
    }

    @Test
    fun personalFitReweightsWithoutMutatingOfficialScore() {
        val score = SightScore(990, 990, 1000, 780, 740, "Giza", "catalogue:test", SightScoreStatus.REVIEWED, "0.4")
        val guide = ExperienceGuideDto(
            attractionId = "giza",
            verifiedOn = "2026-12-21",
            factors = listOf(
                ExperienceFactorDto(
                    code = ExperienceFactorCode.COMMERCIALIZATION_TOUTS,
                    polarity = FactorPolarity.DIMINISHES,
                    severity = FactorSeverity.HIGH,
                    verifiedOn = "2026-12-21",
                ),
                ExperienceFactorDto(
                    code = ExperienceFactorCode.PHOTO_DRONE_POLICY,
                    polarity = FactorPolarity.CONDITION,
                    severity = FactorSeverity.MODERATE,
                    verifiedOn = "2026-12-21",
                ),
            ),
        )
        val spectacle = ExperienceFitEvaluator.evaluate(TravelerInterestPreset.SPECTACLE_FIRST, score, guide)
        val calm = ExperienceFitEvaluator.evaluate(TravelerInterestPreset.CALM_ATMOSPHERE, score, guide)
        assertTrue(checkNotNull(spectacle.personalScoreTenths) > checkNotNull(calm.personalScoreTenths))
        assertEquals(listOf(ExperienceFactorCode.COMMERCIALIZATION_TOUTS), calm.advisories.map { it.code })
        val combined = ExperienceFitEvaluator.evaluateCombined(TravelerInterestPreset.entries.toSet(), score, guide)
        assertNotNull(combined.personalScoreTenths)
        assertEquals(93550, score.totalTenThousandths)
    }
}
