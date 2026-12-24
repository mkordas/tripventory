package io.tripventory.compose

import io.tripventory.shared.domain.StatisticsCoverage
import kotlin.test.Test
import kotlin.test.assertEquals

class CopyZeroStateUiFormattingTest {
    private val english = UiStrings(UiLanguages.fromTag("en"))

    @Test
    fun `overview percentages avoid false precision`() {
        assertEquals("0%", honestPercentValue(english, 0.0, StatisticsCoverage.COMPLETE))
        assertEquals("<1%", honestPercentValue(english, 0.4, StatisticsCoverage.COMPLETE))
        assertEquals("<1%", honestPercentValue(english, 0.99, StatisticsCoverage.COMPLETE))
        assertEquals("1.0%", honestPercentValue(english, 1.0, StatisticsCoverage.COMPLETE))
        assertEquals("12.3%", honestPercentValue(english, 12.34, StatisticsCoverage.COMPLETE))
    }

    @Test
    fun `unknown road distance is honest in every locale`() {
        val zeroSummaries = mapOf(
            "en" to "Countries: 3 · Distance unavailable",
            "pl" to "Kraje: 3 · dystans nieznany",
            "de" to "Länder: 3 · Entfernung unbekannt",
            "es" to "Países: 3 · distancia desconocida",
            "fr" to "Pays : 3 · distance inconnue",
            "it" to "Paesi: 3 · distanza sconosciuta",
            "pt" to "Países: 3 · distância desconhecida",
        )
        assertEquals(UiLanguages.supported.map { it.code }.toSet(), zeroSummaries.keys)
        UiLanguages.supported.forEach { language ->
            assertEquals(zeroSummaries.getValue(language.code),
                roadTripTravelStatsSummary(3, null, UiStrings(language)), language.code)
        }
        assertEquals("Countries: 1 · Distance unavailable", roadTripTravelStatsSummary(1, null, english))
        assertEquals("Countries: 0 · Distance unavailable", roadTripTravelStatsSummary(0, null, english))
        assertEquals("Countries: 1 · 12 km", roadTripTravelStatsSummary(1, 12.0, english))
        assertEquals("Most used", english.text(UiTextWorld.ROAD_HL_MODE))
        assertEquals("Countries: 3 · 12 km", roadTripTravelStatsSummary(3, 12.0, english))
        assertEquals("Countries: 3 · 0 km", roadTripTravelStatsSummary(3, 0.0, english))
        assertEquals("Countries: 3 · 12 km (measured portion)", roadTripTravelStatsSummary(3, 12.0, english, partial = true))
    }

    @Test
    fun `web recording is a notice and makes import primary`() {
        assertEquals(
            RoadTripWebRecordingUiState(showMobileOnlyNotice = true, importActionPrimary = true),
            roadTripWebRecordingUiState(gpsAvailable = false)
        )
        assertEquals(
            RoadTripWebRecordingUiState(showMobileOnlyNotice = false, importActionPrimary = false),
            roadTripWebRecordingUiState(gpsAvailable = true)
        )
        assertEquals("Record trips in the mobile app", english.text(UiTextWorld.GPS_MOBILE_ONLY))
    }
}
