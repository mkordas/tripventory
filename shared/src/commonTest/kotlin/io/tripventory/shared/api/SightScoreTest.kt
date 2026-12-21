package io.tripventory.shared.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class SightScoreTest {
    private val score = SightScore(1000, 900, 800, 700, 600, "Editorial fixture", "catalogue:test")

    @Test
    fun supportedMethodologyLabels() {
        assertEquals("0.3", SightScoreMethodology.DEFAULT)
        assertEquals(setOf("0.3", "0.4"), SightScoreMethodology.SUPPORTED)
        score.copy(methodology = "0.4")
        assertFailsWith<IllegalArgumentException> { score.copy(methodology = "0.2") }
    }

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

    @Test
    fun travelProfileUsesExactAveragesForDisplayAndStrength() {
        val a = score.copy(wow = 995, uniqueness = 995, status = SightScoreStatus.REVIEWED)
        val b = a.copy(wow = 994)
        val profile = TravelScoreProfile.from(mapOf("a" to a, "b" to b))

        assertEquals(99, profile.displayedTenths(SightScoreDimension.WOW))
        assertEquals(100, profile.displayedTenths(SightScoreDimension.UNIQUENESS))
        assertEquals(SightScoreDimension.UNIQUENESS, profile.strongest)
    }

    @Test
    fun roundingNeverControlsRankingOrThreshold() {
        fun uniform(value: Int) = SightScore(value, value, value, value, value, "Fixture", "test", SightScoreStatus.REVIEWED)
        val a = uniform(991)
        val b = uniform(994)
        assertEquals(99, a.displayedTenths())
        assertEquals(99, b.displayedTenths())
        assertEquals(100, uniform(995).displayedTenths())
        assertEquals(0, uniform(0).displayedTenths())
        assertEquals(100, uniform(1000).displayedTenths())
        assertEquals(99400, b.totalTenThousandths)
        val ranked = SightRanking.reviewed(mapOf("b" to a, "c" to b, "a" to b, "pilot" to score))
        assertEquals(listOf("a", "c", "b"), ranked.map { it.id })
        assertEquals(listOf(1, 1, 3), ranked.map { it.rank })
        assertEquals(listOf(1, 2, 3), ranked.map { it.ordinal })
        assertNull(SightRanking.prefix(ranked, 10))
        assertNull(TravelScoreProfile.from(mapOf("a" to a)).strongest)
    }

    @Test
    fun personalWeightsNormalizeExactlyAndNeverChangeOfficialTotal() {
        assertEquals(listOf(30, 25, 20, 15, 10), PersonalSightWeights.normalize(List(5) { 0 }))
        assertEquals(listOf(34, 33, 33, 0, 0), PersonalSightWeights.normalize(listOf(1, 1, 1, 0, 0)))
        val weights = PersonalSightWeights.normalize(listOf(90, 2, 17, 100, 8))
        assertEquals(100, weights.sum())
        assertEquals(score.totalTenThousandths, score.personalTotalTenThousandths(PersonalSightWeights.defaults))
    }
}
