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
            "en" to "3 countries · Distance unknown",
            "pl" to "Kraje: 3 · dystans nieznany",
            "de" to "3 Länder · Entfernung unbekannt",
            "es" to "3 países · distancia desconocida",
            "fr" to "3 pays · distance inconnue",
            "it" to "3 paesi · distanza sconosciuta",
            "pt" to "3 países · distância desconhecida",
        )
        assertEquals(UiLanguages.supported.map { it.code }.toSet(), zeroSummaries.keys)
        UiLanguages.supported.forEach { language ->
            assertEquals(zeroSummaries.getValue(language.code),
                roadTripTravelStatsSummary(3, null, UiStrings(language)), language.code)
        }
        assertEquals("3 countries · 12 km", roadTripTravelStatsSummary(3, 12.0, english))
        assertEquals("3 countries · 0 km", roadTripTravelStatsSummary(3, 0.0, english))
        assertEquals("3 countries · 12 km (measured portion)", roadTripTravelStatsSummary(3, 12.0, english, partial = true))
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
