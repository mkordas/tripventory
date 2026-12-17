package io.tripventory.compose.explore

import io.tripventory.shared.api.AchievementConfirmationDto
import io.tripventory.shared.api.AchievementObservationDto
import io.tripventory.shared.api.AttractionAchievementDto
import io.tripventory.shared.api.EntityRefDto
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
}
