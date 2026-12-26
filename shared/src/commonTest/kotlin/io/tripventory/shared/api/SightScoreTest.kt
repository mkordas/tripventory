package io.tripventory.shared.api

import io.tripventory.shared.resources.AttributedCatalogueText
import io.tripventory.shared.resources.TranslationMethod
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class SightScoreTest {
    private val score = SightScore(1000, 900, 800, 700, 600, "Editorial fixture", "catalogue:test")

    @Test
    fun offlineExplanationUsesDisplayLanguageAndKeepsSourceOnFallback() {
        val reviewed = score.copy(status = SightScoreStatus.REVIEWED)
        assertNull(reviewed.explanationFor("en"))
        assertEquals(score.rationale, score.explanationFor("pl")?.text)
        val copy = mapOf(
            "en" to AttributedCatalogueText("Public", "en"),
            "pl" to AttributedCatalogueText("Opis", "pl", method = TranslationMethod.HUMAN),
            "de" to AttributedCatalogueText("Text", "de", method = TranslationMethod.GOOGLE),
        )
        val published = PublishedSightScore(reviewed.copy(publicExplanations = copy), 1, 1, 1, "2026-12-26")
        val snapshot = ExploreMetadata(1, publishedScore = published)
        val cached = Json.decodeFromString(ExploreMetadata.serializer(), snapshot.encoded())
        assertEquals(snapshot, cached)
        val restored = requireNotNull(cached.publishedScore).score
        assertEquals(copy["pl"], restored.explanationFor("pl-PL"))
        assertEquals(copy["de"], restored.explanationFor("de_AT"))
        assertEquals(copy["en"], restored.explanationFor("fr"))
        assertEquals(reviewed, restored.copy(publicExplanations = emptyMap()))
    }

    @Test
    fun supportedMethodologyLabels() {
        assertEquals("0.4", SightScoreMethodology.DEFAULT)
        assertEquals("0.3", score.methodology)
        assertEquals(setOf("0.3", "0.4"), SightScoreMethodology.SUPPORTED)
        assertEquals("0.3", score.copy(methodology = "0.3").methodology)
        assertFailsWith<IllegalArgumentException> { score.copy(methodology = "0.2") }
    }

    @Test
    fun omittedLegacyMethodologyAndExplicitCurrentMethodologyRoundTrip() {
        val legacy = """{"wow":1000,"uniqueness":900,"significance":800,"atmosphere":700,"experience":600,"rationale":"Editorial fixture","source":"catalogue:test","status":"REVIEWED"}"""
        val cached = Json.decodeFromString(SightScore.serializer(), legacy)
        assertEquals("0.3", cached.methodology)
        val current = cached.copy(methodology = SightScoreMethodology.DEFAULT)
        val encoded = Json.encodeToString(SightScore.serializer(), current)
        assertEquals("0.4", Json.decodeFromString(SightScore.serializer(), encoded).methodology)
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

    @Test
    fun intrinsicAndRealisticViewsMatchRatingGuideFormula() {
        // Giza recalibrated: 990 / 990 / 1000 / 780 / 740
        val giza = SightScore(990, 990, 1000, 780, 740, "Giza fixture", "catalogue:test", SightScoreStatus.REVIEWED, "0.4")
        assertEquals(74450, giza.intrinsicNumerator)
        assertEquals(19100, giza.realisticNumerator)
        assertEquals(99267, giza.intrinsicTenThousandths)
        assertEquals(76400, giza.realisticTenThousandths)
        assertEquals(99, giza.displayedIntrinsicTenths)
        assertEquals(76, giza.displayedRealisticTenths)
        assertEquals(22867, giza.realityGapTenThousandths)
        assertEquals(true, giza.hasMaterialRealityGap)

        // Balanced high-quality place: no material gap (< 1.2 points)
        val balanced = SightScore(900, 880, 860, 840, 820, "Balanced", "catalogue:test", SightScoreStatus.REVIEWED, "0.4")
        assertEquals(false, balanced.hasMaterialRealityGap)

        // Boundary check: exact 0 and 1000
        val zero = SightScore(0, 0, 0, 0, 0, "Zero", "catalogue:test")
        assertEquals(0, zero.displayedIntrinsicTenths)
        assertEquals(0, zero.displayedRealisticTenths)
        assertEquals(false, zero.hasMaterialRealityGap)
        val max = SightScore(1000, 1000, 1000, 1000, 1000, "Max", "catalogue:test")
        assertEquals(100, max.displayedIntrinsicTenths)
        assertEquals(100, max.displayedRealisticTenths)
        assertEquals(0, max.realityGapTenThousandths)
    }
}
