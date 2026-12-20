package io.tripventory.compose

import io.tripventory.shared.domain.StatisticsCoverage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OverviewStatsHonestTextTest {
    @Test
    fun `unknown values never render zero in every shipped locale`() {
        UiLanguages.supported.forEach { locale ->
            val strings = UiStrings(locale)
            val distance = honestStatisticValue(strings, StatisticsCoverage.fromInputs(0, 1), "0 km")
            val time = honestStatisticValue(strings, StatisticsCoverage.fromInputs(0, 2), "0h 0m")

            assertFalse(distance.contains("0 km"), "${locale.code}: $distance")
            assertFalse(time.contains("0h 0m"), "${locale.code}: $time")
        }
    }

    @Test
    fun `partial values keep the lower bound and missing-input count in every shipped locale`() {
        UiLanguages.supported.forEach { locale ->
            val strings = UiStrings(locale)
            val value = honestStatisticValue(strings, StatisticsCoverage.fromInputs(1, 3), "12,400 km")
            val missing = statisticMissingCaption(
                strings,
                StatisticsCoverage.fromInputs(1, 3),
                UiTextWorld.OVERVIEW_STATS_MISSING_AIRPORTS
            )

            assertTrue(value.contains("12,400 km"), "${locale.code}: $value")
            assertTrue(missing.orEmpty().contains(strings.integer(3)), "${locale.code}: $missing")
        }
    }

    @Test
    fun `percent precision follows the available evidence`() {
        val strings = UiStrings(UiLanguages.fromTag("en"))

        assertEquals("0%", honestPercentValue(strings, 0.0, StatisticsCoverage.COMPLETE))
        assertEquals("<1%", honestPercentValue(strings, 0.4, StatisticsCoverage.COMPLETE))
        assertEquals(
            "At least 0.4%",
            honestPercentValue(strings, 0.49, StatisticsCoverage.fromInputs(1, 1))
        )
        assertEquals("Unknown", honestPercentValue(strings, 0.09, StatisticsCoverage.fromInputs(1, 1)))
        assertEquals("At least 12.3%", honestPercentValue(strings, 12.39, StatisticsCoverage.fromInputs(1, 1)))
        assertEquals(
            "Unknown",
            honestPercentValue(strings, 0.0, StatisticsCoverage.fromInputs(0, 1))
        )
    }

    @Test
    fun `the world template receives one percent suffix`() {
        val strings = UiStrings(UiLanguages.fromTag("en"))

        assertEquals("At least 0.4% of the world visited", strings.text(
            UiTextWorld.OVERVIEW_STATS_WORLD,
            honestPercentNumber(strings, 0.4, StatisticsCoverage.fromInputs(1, 1))
        ))
    }
}
