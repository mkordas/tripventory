package io.tripventory.compose.explore

import io.tripventory.compose.UiTextAviation
import io.tripventory.compose.UiTextWorld
import io.tripventory.shared.api.SightScoreDimension
import kotlin.test.Test
import kotlin.test.assertEquals

class AirportScoreLabelsTest {
    @Test
    fun `airport axes never reuse the attraction Story or Adventure labels`() {
        assertEquals(
            listOf(
                UiTextWorld.SIGHT_SCORE_WOW, UiTextWorld.SIGHT_SCORE_UNIQUE, UiTextAviation.AIRPORT_SCORE_DISCOVER,
                UiTextWorld.SIGHT_SCORE_ATMOSPHERE, UiTextAviation.AIRPORT_SCORE_COMFORT
            ),
            SightScoreDimension.entries.map { it.airportLabelKey() }
        )
        assertEquals(UiTextAviation.AIRPORT_SCORE_DISCOVER_HELP, SightScoreDimension.SIGNIFICANCE.airportHelpKey())
        assertEquals(UiTextAviation.AIRPORT_SCORE_COMFORT_HELP, SightScoreDimension.EXPERIENCE.airportHelpKey())
    }
}
