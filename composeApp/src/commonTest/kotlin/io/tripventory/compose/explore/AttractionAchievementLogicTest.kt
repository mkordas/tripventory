package io.tripventory.compose.explore

import io.tripventory.shared.api.AchievementConfirmationDto
import io.tripventory.shared.api.AchievementObservationDto
import io.tripventory.shared.api.AttractionAchievementDto
import io.tripventory.shared.api.EntityRefDto
import io.tripventory.shared.api.ExperienceFactorCode
import io.tripventory.shared.api.ExperienceFactorDto
import io.tripventory.shared.api.ExperienceGuideDto
import io.tripventory.shared.api.FactorPolarity
import io.tripventory.shared.api.FactorSeverity
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AttractionAchievementLogicTest {
    private val today = LocalDate(2026, 12, 10)

    @Test fun blankFieldsStayUnknown() {
        assertEquals(AchievementObservationDto(), buildObservation("", " ", null, today))
    }

    @Test fun validValuesAreKept() {
        assertEquals(
            AchievementObservationDto("2019-08-03", "che", 4300),
            buildObservation(" 2019-08-03 ", "4300", "che", today),
        )
        assertEquals(-86, buildObservation("", "-86", null, today)?.observedElevationMeters)
    }

    @Test fun invalidValuesAreRejectedNotGuessed() {
        assertNull(buildObservation("2019-02-30", "", null, today))
        assertNull(buildObservation("2026-12-11", "", null, today))
        assertNull(buildObservation("", "high", null, today))
        assertNull(buildObservation("", "9001", null, today))
        assertNull(buildObservation("", "-501", null, today))
        assertEquals("2026-12-10", buildObservation("2026-12-10", "", null, today)?.observedOn)
    }

    @Test fun progressCountsOnlyConfirmedAndIgnoresVisits() {
        val items = listOf(
            AttractionAchievementDto("a", "A", "c", confirmation = AchievementConfirmationDto("1")),
            AttractionAchievementDto("b", "B", "c"),
        )
        assertEquals(AchievementProgress(1, 2), achievementProgress(items))
        assertEquals(AchievementProgress(0, 0), achievementProgress(emptyList()))
    }

    @Test fun archivedConfirmationsRemainOutsidePublishedChecklistProgress() {
        val old = AttractionAchievementDto("old", "Old", "Original criterion",
            confirmation = AchievementConfirmationDto("1"), archived = true, countsTowardProgress = false)
        val current = AttractionAchievementDto("new", "New", "New criterion",
            confirmation = AchievementConfirmationDto("2"))
        assertEquals(AchievementProgress(1, 1), achievementProgress(listOf(old, current)))
        assertEquals(AchievementProgress(0, 0), achievementProgress(listOf(old.copy(countsTowardProgress = true))))
    }

    @Test fun summaryListsOnlyWhatWasRecorded() {
        val territories = listOf(EntityRefDto("che", "TERRITORIAL_UNIT", "Switzerland"))
        assertNull(observationSummary(AchievementObservationDto(), territories, "0 m"))
        assertEquals(
            "2019-08-03 · Switzerland · 4300 m",
            observationSummary(AchievementObservationDto("2019-08-03", "che", 4300), territories, "4300 m"),
        )
        assertEquals("2019-08-03", observationSummary(AchievementObservationDto("2019-08-03", "unknown", null), territories, ""))
    }

    @Test fun prepHintMatchesHighAndCriticalNonEnhancingPrepFactorsOnly() {
        assertNull(achievementPrepFactor(null))
        assertNull(achievementPrepFactor(ExperienceGuideDto("unseeded")))

        val staleGuide = ExperienceGuideDto(
            attractionId = "a",
            stale = true,
            factors = listOf(
                ExperienceFactorDto(
                    code = ExperienceFactorCode.RESERVATION_DEMAND,
                    polarity = FactorPolarity.DIMINISHES,
                    severity = FactorSeverity.CRITICAL,
                    verifiedOn = "2025-01-01",
                    stale = true,
                ),
            ),
        )
        assertNull(achievementPrepFactor(staleGuide))

        val enhancesOnly = ExperienceGuideDto(
            attractionId = "a",
            factors = listOf(
                ExperienceFactorDto(
                    code = ExperienceFactorCode.GUIDE_POLICY,
                    polarity = FactorPolarity.ENHANCES,
                    severity = FactorSeverity.CRITICAL,
                    verifiedOn = "2026-12-21",
                ),
                ExperienceFactorDto(
                    code = ExperienceFactorCode.PHYSICAL_DEMAND,
                    polarity = FactorPolarity.CONDITION,
                    severity = FactorSeverity.MODERATE,
                    verifiedOn = "2026-12-21",
                ),
                ExperienceFactorDto(
                    code = ExperienceFactorCode.CLOUD_RISK,
                    polarity = FactorPolarity.DIMINISHES,
                    severity = FactorSeverity.HIGH,
                    verifiedOn = "2026-12-21",
                ),
            ),
        )
        assertNull(achievementPrepFactor(enhancesOnly))

        val qualifyingCodes = listOf(
            ExperienceFactorCode.RESERVATION_DEMAND,
            ExperienceFactorCode.TIME_LIMIT_INSIDE,
            ExperienceFactorCode.PHYSICAL_DEMAND,
            ExperienceFactorCode.ALTITUDE_EXPOSURE,
            ExperienceFactorCode.GUIDE_POLICY,
            ExperienceFactorCode.GUIDE_REQUIRED,
            ExperienceFactorCode.RENOVATION_CLOSURE,
        )
        qualifyingCodes.forEach { code ->
            val highGuide = ExperienceGuideDto(
                attractionId = "a",
                factors = listOf(ExperienceFactorDto(code, FactorPolarity.CONDITION, FactorSeverity.HIGH, verifiedOn = "2026-12-21")),
            )
            assertEquals(code, achievementPrepFactor(highGuide)?.code)

            val criticalGuide = ExperienceGuideDto(
                attractionId = "a",
                factors = listOf(ExperienceFactorDto(code, FactorPolarity.DIMINISHES, FactorSeverity.CRITICAL, verifiedOn = "2026-12-21")),
            )
            assertEquals(code, achievementPrepFactor(criticalGuide)?.code)
        }
    }

    @Test fun colosseumAndSkocjanFixturesTriggerExpectedPrepFactor() {
        val colosseum = ExperienceGuideDto(
            attractionId = "a1a0a188-efdc-6a1d-2abe-b9980c45fb1c",
            factors = listOf(
                ExperienceFactorDto(ExperienceFactorCode.TIME_LIMIT_INSIDE, FactorPolarity.DIMINISHES, FactorSeverity.MODERATE, verifiedOn = "2026-12-21"),
                ExperienceFactorDto(ExperienceFactorCode.RESERVATION_DEMAND, FactorPolarity.CONDITION, FactorSeverity.HIGH, verifiedOn = "2026-12-21"),
                ExperienceFactorDto(ExperienceFactorCode.VALUE_FOR_MONEY, FactorPolarity.ENHANCES, FactorSeverity.MODERATE, verifiedOn = "2026-12-21"),
            ),
        )
        assertEquals(ExperienceFactorCode.RESERVATION_DEMAND, achievementPrepFactor(colosseum)?.code)

        val skocjan = ExperienceGuideDto(
            attractionId = "f1b367c8-b64e-36ad-daa2-088da0a4e92c",
            factors = listOf(
                ExperienceFactorDto(ExperienceFactorCode.FIXED_ROUTE, FactorPolarity.DIMINISHES, FactorSeverity.MODERATE, verifiedOn = "2026-12-21"),
                ExperienceFactorDto(ExperienceFactorCode.GUIDE_REQUIRED, FactorPolarity.CONDITION, FactorSeverity.HIGH, verifiedOn = "2026-12-21"),
                ExperienceFactorDto(ExperienceFactorCode.PHOTO_RESTRICTED, FactorPolarity.DIMINISHES, FactorSeverity.HIGH, verifiedOn = "2026-12-21"),
                ExperienceFactorDto(ExperienceFactorCode.PHYSICAL_DEMAND, FactorPolarity.CONDITION, FactorSeverity.MODERATE, verifiedOn = "2026-12-21"),
            ),
        )
        assertEquals(ExperienceFactorCode.GUIDE_REQUIRED, achievementPrepFactor(skocjan)?.code)
    }
}
