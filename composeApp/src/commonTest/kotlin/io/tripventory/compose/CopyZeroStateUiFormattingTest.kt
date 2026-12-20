package io.tripventory.compose

import io.tripventory.shared.domain.StatisticsCoverage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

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
    fun `zero road distance is honest in every locale`() {
        UiLanguages.supported.forEach { language ->
            val strings = UiStrings(language)
            val summary = roadTripTravelStatsSummary(3, 0.0, strings)
            assertTrue(summary.isNotBlank(), "Expected a zero-distance summary for ${language.code}")
            assertFalse(summary.contains("known km"), "Expected no false known-distance copy for ${language.code}")
        }
        assertEquals("3 countries · Distance unknown", roadTripTravelStatsSummary(3, 0.0, english))
        assertEquals("3 countries · 12 known km", roadTripTravelStatsSummary(3, 12.0, english))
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
