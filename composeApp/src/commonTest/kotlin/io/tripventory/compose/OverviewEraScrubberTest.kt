package io.tripventory.compose

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OverviewEraScrubberTest {
    @Test
    fun stopsAreTheDatedYearsOldestFirstThenAllTime() {
        val stops = EraStops.of(listOf(2021, 2019, 2021), figureYears = listOf(2019))
        assertEquals(listOf(2019, 2021), stops.years)
        assertEquals(2, stops.allTimeIndex)
        assertEquals(2019, stops.throughAt(0))
        assertEquals(2021, stops.throughAt(1))
        assertNull(stops.throughAt(stops.allTimeIndex))
    }

    @Test
    fun theOverviewYearsJoinTheLogbookErasAndStandInWhenItIsUnavailable() {
        assertEquals(listOf(2018, 2020), EraStops.of(emptyList(), figureYears = listOf(2020, 2018)).years)
        assertEquals(listOf(2019, 2020), EraStops.of(listOf(2019), figureYears = listOf(2020)).years)
        assertEquals(emptyList(), EraStops.of(emptyList(), emptyList()).years)
    }

    @Test
    fun aPositionIsFoundForEveryThroughYearAndAnUnknownOneFallsBackToAllTime() {
        val stops = EraStops(listOf(2019, 2021))
        assertEquals(0, stops.indexOf(2019))
        assertEquals(1, stops.indexOf(2021))
        assertEquals(2, stops.indexOf(null))
        assertEquals(2, stops.indexOf(2020))
    }
}
