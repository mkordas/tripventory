package io.tripventory.compose

import io.tripventory.shared.domain.StatisticsCoverage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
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
    fun `short flight times use minutes without zero hours`() {
        val expected = mapOf("de" to "50 Min.", "en" to "50m", "es" to "50 min", "fr" to "50 min",
            "it" to "50 min", "pl" to "50 min", "pt" to "50 min")
        UiLanguages.supported.forEach { locale ->
            assertEquals(expected.getValue(locale.code), airTime(UiStrings(locale), 50), locale.code)
        }
        val en = UiStrings(UiLanguages.fromTag("en"))
        assertEquals("0m", airTime(en, 0))
        assertEquals("1h 0m", airTime(en, 60))
        assertEquals("Timed flights: 1h 40m avg.", averageAirTimeCaption(en, 100, 2, StatisticsCoverage.fromInputs(1, 1)))
    }

    @Test
    fun `missing-input counts read naturally for one and many flights`() {
        val missingKeys = listOf(UiTextWorld.OVERVIEW_STATS_MISSING_AIRPORTS, UiTextWorld.OVERVIEW_STATS_MISSING_TIMES)
        UiLanguages.supported.forEach { locale ->
            val strings = UiStrings(locale)
            for (count in listOf(1, 3)) {
                val coverage = StatisticsCoverage.fromInputs(1, count)
                missingKeys.forEach { key ->
                    val caption = statisticMissingCaption(strings, coverage, key)
                    assertTrue(caption.orEmpty().endsWith(": " + strings.integer(count.toLong())), "${locale.code}: $caption")
                }
            }
        }
        val polish = UiStrings(UiLanguages.fromTag("pl"))
        val oneMissing = StatisticsCoverage.fromInputs(1, 1)
        assertEquals(
            "Loty bez podanych godzin: 1",
            statisticMissingCaption(polish, oneMissing, UiTextWorld.OVERVIEW_STATS_MISSING_TIMES)
        )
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
    fun `partial distances never round a lower bound upward`() {
        val strings = UiStrings(UiLanguages.fromTag("en"))
        val partial = StatisticsCoverage.fromInputs(1, 1)
        assertEquals("At least 1,234 km", honestDistanceValue(strings, 1234.8, partial))
        assertEquals("1,235 km", honestDistanceValue(strings, 1234.8, StatisticsCoverage.COMPLETE))
        assertEquals(
            "At least " + strings.text(UiTextWorld.OVERVIEW_STAT_TIMES_VALUE, "0.12"),
            honestEarthCircuitsValue(strings, 0.129, partial)
        )
    }

    @Test
    fun `average duration uses the known timed flights denominator and labels partial coverage`() {
        val strings = UiStrings(UiLanguages.fromTag("en"))
        assertEquals(airTime(strings, 125), averageAirTimeCaption(strings, 250, 2, StatisticsCoverage.COMPLETE))
        assertEquals(
            "Timed flights: 2h 5m avg.",
            averageAirTimeCaption(strings, 125, 2, StatisticsCoverage.fromInputs(1, 1))
        )
        assertEquals("Timed flights: 1h 40m avg.", averageAirTimeCaption(strings, 100, 3, StatisticsCoverage.fromInputs(1, 2)))
        assertEquals("At least 1h 40m", honestStatisticValue(strings, StatisticsCoverage.fromInputs(1, 2), airTime(strings, 100)))
        assertNull(averageAirTimeCaption(strings, 0, 2, StatisticsCoverage.fromInputs(0, 2)))
        assertNull(averageAirTimeCaption(strings, 100, 3, StatisticsCoverage.fromInputs(1, 1)))
        assertNull(averageAirTimeCaption(strings, 100, 3, StatisticsCoverage.fromInputs(2, 0)))
        assertNull(averageAirTimeCaption(strings, 0, 0, StatisticsCoverage.COMPLETE))
        val expected = mapOf(
            "de" to "Flüge mit Zeiten: {0} im Schnitt", "en" to "Timed flights: {0} avg.",
            "es" to "Vuelos con horas: {0} de media", "fr" to "Vols avec horaires : {0} en moyenne",
            "it" to "Voli con orari: {0} in media", "pl" to "Loty z godzinami: śr. {0}",
            "pt" to "Voos com horários: média de {0}",
        )
        UiLanguages.supported.forEach { locale ->
            val localized = UiStrings(locale)
            assertEquals(expected.getValue(locale.code).replace("{0}", airTime(localized,100)),
                averageAirTimeCaption(localized,100,3,StatisticsCoverage.fromInputs(1,2)),locale.code)
        }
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
