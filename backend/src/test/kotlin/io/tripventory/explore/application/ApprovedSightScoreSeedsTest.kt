package io.tripventory.explore.application

import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.sights.application.CuratedSightCatalogLoader
import org.junit.jupiter.api.Test
import org.springframework.core.io.ClassPathResource
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFails

class ApprovedSightScoreSeedsTest {
    @Test
    fun `owner approval does not collapse research scopes into matching UNESCO aliases`() {
        val entries = ApprovedSightScoreSeeds.entries.associateBy { it.researchId }
        assertEquals(321, entries.size)
        assertEquals(171, entries.values.count { it.binding != null })
        listOf("angkor-wat", "menga-dolmen", "ha-long-bay", "colosseum").forEach {
            assertNull(entries.getValue(it).binding)
            assertTrue(it in ApprovedSightScoreSeeds.initialEditorialPreviewScores)
        }
        assertEquals(147, entries.values.count { it.binding?.sourceCode == UnescoCatalogLoader.SOURCE_CODE })
        assertTrue(entries.values.all { item ->
            listOf("WOW:", "Unique:", "Story:", "Vibe:", "Adventure:").all { it in item.score.rationale }
        })
        val acropolis = entries.getValue("acropolis").score
        assertEquals(905, acropolis.atmosphere)
        assertEquals(995, acropolis.significance)
        assertEquals(95, acropolis.displayedTenths())
        assertEquals("1645", entries.getValue("dholavira").binding?.externalId)
        val unesco = UnescoCatalogLoader()
        val targets = ApprovedSightScoreSeeds.publicationTargets(unesco.curatedLinks).associateBy { it.entry.researchId }
        val exactLinks = unesco.curatedLinks.associate { it.slug to it.unescoRef }
        val dual = entries.keys.intersect(exactLinks.keys).filter { entries.getValue(it).binding != null }
        assertEquals(29, dual.size)
        for (id in dual) {
            val ref = exactLinks.getValue(id)
            val target = targets.getValue(id)
            assertEquals(UnescoCatalogLoader.SOURCE_CODE, target.binding.sourceCode, id)
            assertEquals(ref, target.binding.externalId, id)
            assertEquals(UnescoCatalogLoader.entityId(ref), target.binding.expectedId, id)
            assertEquals(CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:$id"), target.reconciledId, id)
        }
        assertNull(targets.getValue("dholavira").reconciledId)
        assertEquals("TRIPVENTORY_CURATED_SIGHT", entries.getValue("matterhorn").binding?.sourceCode)
    }

    @Test
    fun `publishing the same canonical attraction under both formats is rejected`() {
        val target = ApprovedSightScoreSeeds.entries.single { it.researchId == "acropolis" }
        val curated = target.copy(binding = ApprovedSightScoreSeeds.Binding(
            "TRIPVENTORY_CURATED_SIGHT", "acropolis",
            CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:acropolis"),
        ))
        assertFails { ApprovedSightScoreSeeds.publicationTargets(UnescoCatalogLoader().curatedLinks, listOf(target, curated)) }
    }

    @Test
    fun `every Central European candidate is scored including cross-border properties`() {
        val scope = setOf("AUT", "CHE", "CZE", "DEU", "HUN", "LIE", "POL", "SVK", "SVN")
        val central = ClassPathResource("catalogue/candidate-preview.tsv").inputStream
            .bufferedReader(Charsets.UTF_8).use { it.readLines() }.drop(1)
            .map { it.split('\t') }
            .filter { row -> row[2].split('|').any { it in scope } }
        val scoredIds = ApprovedSightScoreSeeds.entries.mapTo(hashSetOf()) { it.researchId }
        val missing = central.map { it[0] }.filterNot { it in scoredIds }
        assertTrue(central.any { it[2].split('|').size > 1 && "POL" in it[2].split('|') })
        assertEquals(emptyList(), missing, "Central European candidates without a score")
    }

    @Test
    fun `source keys preserve preview IDs without duplicated aliases`() {
        val header = "place_key\tpreview_id_override\tdecision\twow\tuniqueness\tsignificance\tatmosphere\texperience\tsource\trationale"
        val suffix = "\tverified\t900\t900\t900\t900\t900\thttps://example.invalid\tfixture"
        val rows = ApprovedSightScoreSeeds.parse(listOf(header,
            "unesco:404\tacropolis" + suffix,
            "unesco:1013\t" + suffix,
            "candidate:ha-long-bay\t" + suffix,
            "curated:matterhorn\t" + suffix,
        ))
        assertEquals(listOf("acropolis", "unesco-1013", "ha-long-bay", "matterhorn"), rows.map { it.researchId })
        assertEquals("404", rows[0].binding?.externalId)
        assertEquals("1013", rows[1].binding?.externalId)
        assertNull(rows[2].binding)
        assertFails { ApprovedSightScoreSeeds.parse(listOf(header, "curated:cat-ba-island\tha-long-bay" + suffix)) }
        assertFails { ApprovedSightScoreSeeds.parse(listOf(header, "unesco:404\tunesco-404" + suffix)) }
        assertFails { ApprovedSightScoreSeeds.parse(listOf(header, "candidate:bad\t" + suffix.replaceFirst("900", "1001"))) }
    }
}
