package io.tripventory.shared.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class SightScoreTest {
    private val score = SightScore(1000, 900, 800, 700, 600, "Editorial fixture", "catalogue:test")

    @Test
    fun exactWeightedTotalAndDimensions() {
        assertEquals(85000, score.totalTenThousandths)
        assertEquals(60000, score.orderedValue(SightScoreDimension.EXPERIENCE))
        assertEquals(100000, score.personalTotalTenThousandths(listOf(100, 0, 0, 0, 0)))
        assertFailsWith<IllegalArgumentException> { score.copy(wow = 1001) }
        assertFailsWith<IllegalArgumentException> { score.personalTotalTenThousandths(listOf(1, 2)) }
        assertEquals(0, score.copy(wow = 0).wow)
    }

    @Test
    fun pilotNeverContributesToTravelProfile() {
        assertNull(TravelScoreProfile.from(mapOf("canonical" to score)).strongest)
        val profile = TravelScoreProfile.from(mapOf("canonical" to score.copy(status = SightScoreStatus.REVIEWED)))
        assertEquals(listOf(1000, 900, 800, 700, 600), profile.averageHundredths)
        assertEquals(SightScoreDimension.WOW, profile.strongest)
    }
}
