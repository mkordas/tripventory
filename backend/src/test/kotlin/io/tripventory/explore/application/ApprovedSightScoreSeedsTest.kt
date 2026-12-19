package io.tripventory.explore.application

import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.sights.application.CuratedSightCatalogLoader
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFails

class ApprovedSightScoreSeedsTest {
    @Test
    fun `owner approval does not collapse research scopes into matching UNESCO aliases`() {
        val entries = ApprovedSightScoreSeeds.entries.associateBy { it.researchId }
        assertEquals(158, entries.size)
        assertEquals(127, entries.values.count { it.binding != null })
        listOf("angkor-wat", "menga-dolmen", "ha-long-bay", "colosseum").forEach {
            assertNull(entries.getValue(it).binding)
            assertTrue(it in ApprovedSightScoreSeeds.ownerScores)
        }
        assertEquals(117, entries.values.count { it.binding?.sourceCode == UnescoCatalogLoader.SOURCE_CODE })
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
        assertEquals(24, dual.size)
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
    fun `curated binding must explicitly name the same subject and score limits hold`() {
        val header = "id\tbinding\tdecision\twow\tuniqueness\tsignificance\tatmosphere\texperience\tsource\trationale"
        assertFails { ApprovedSightScoreSeeds.parse(listOf(header,
            "ha-long-bay\tcurated:cat-ba-island\twrong scope\t900\t900\t900\t900\t900\thttps://example.invalid\tfiction")) }
        assertFails { ApprovedSightScoreSeeds.parse(listOf(header,
            "x\tcurated:x\tdeliberate\t1001\t900\t900\t900\t900\thttps://example.invalid\tfiction")) }
    }
}
