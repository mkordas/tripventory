package io.tripventory.explore.application

import io.tripventory.shared.api.ExploreMetadata
import io.tripventory.shared.api.PublishedSightScore
import io.tripventory.shared.api.SightRanking
import io.tripventory.shared.resources.CatalogueTranslationPack
import io.tripventory.shared.resources.CatalogueTranslationPolicy
import io.tripventory.shared.resources.TranslationMethod
import io.tripventory.shared.resources.TranslationStateRow
import org.junit.jupiter.api.Test
import java.security.MessageDigest
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PublicScoreExplanationsTest {
    @Test
    fun `approved public fields survive snapshot encoding without changing source or order`() {
        val seeds = ApprovedSightScoreSeeds.entries
        val published = seeds.filter { it.score.publicExplanations.isNotEmpty() }
        assertEquals(setOf("curated:upper-antelope-canyon", "curated:jungfraujoch"), published.map { it.subjectId }.toSet())
        for (entry in published) {
            val score = ApprovedSightScoreSeeds.initialEditorialPreviewScores.getValue(entry.researchId)
            val snapshot = ExploreMetadata(1, publishedScore = PublishedSightScore(score, 1, 1, 1, entry.reviewedOn))
            val encoded = snapshot.encoded()
            assertTrue(encoded.contains(entry.score.source))
            for (locale in listOf("en", "pl")) {
                val text = requireNotNull(score.explanationFor(locale))
                assertEquals(locale, text.locale)
                assertFalse(text.text == score.rationale || "https://" in text.text)
                assertTrue(encoded.contains(text.text))
            }
        }
        val scores = seeds.associate { it.subjectId to it.score }
        val original = scores.mapValues { it.value.copy(publicExplanations = emptyMap()) }
        assertEquals(SightRanking.reviewed(original).map { it.id to it.rank }, SightRanking.reviewed(scores).map { it.id to it.rank })
    }

    @Test
    fun `airport and attraction fields share guarded automatic and editorial selection`() {
        fun hash(value: String) = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
        val key = "explanation.airport.TEST"
        val policy = CatalogueTranslationPolicy("test", listOf("en"), listOf("explanation."), true)
        val state = TranslationStateRow(
            key, "pl", hash("Public"), TranslationMethod.GOOGLE, "2026-12-26", hash("Opis"),
            cacheId = "e6143a7b8e352b7eed36799ed7906cc4b359346ace91ce6e0e22de1eb123c24f",
        )
        fun resolve(row: TranslationStateRow?, polish: String? = null, source: String = "Public") =
            PublicScoreExplanations.resolve(key, source, polish, CatalogueTranslationPack(
                mapOf("en" to mapOf(key to "Public"), "pl" to mapOf(key to "Opis")),
                row?.let { mapOf((key to "pl") to it) }.orEmpty(), policy,
            ))
        assertTrue(resolve(state, source = "").isEmpty())
        assertEquals(setOf("en"), resolve(null).keys)
        assertEquals(setOf("en"), resolve(state.copy(sourceSha256 = hash("Earlier"))).keys)
        assertEquals(setOf("en"), resolve(state.copy(targetSha256 = hash("Edited"))).keys)
        assertEquals(setOf("en"), resolve(state.copy(cacheId = hash("old context"))).keys)
        val automatic = resolve(state).getValue("pl")
        assertTrue(automatic.isGoogleTranslated)
        assertEquals("Public", automatic.forSurface(false, "Public").text)
        assertEquals("Redakcja", resolve(state, "Redakcja").getValue("pl").text)
        assertEquals(TranslationMethod.HUMAN, resolve(state.copy(method = TranslationMethod.HUMAN), "Redakcja").getValue("pl").method)
    }
}
