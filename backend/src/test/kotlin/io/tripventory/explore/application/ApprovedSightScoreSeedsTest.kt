package io.tripventory.explore.application

import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.sights.application.CuratedSightCatalogLoader
import org.junit.jupiter.api.Test
import org.springframework.core.io.ClassPathResource
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ApprovedSightScoreSeedsTest {
    @Test
    fun `official subjects retain unique identities and individual rating explanations`() {
        val entries = ApprovedSightScoreSeeds.entries
        val byResearchId = entries.associateBy { it.researchId }
        assertEquals(321, entries.size)
        assertEquals(entries.size, byResearchId.size)
        assertEquals(entries.size, entries.map { it.subjectId }.toSet().size)
        assertTrue(entries.all { item ->
            listOf("WOW:", "Unique:", "Story:", "Vibe:", "Adventure:").all { it in item.score.rationale }
        })
        val acropolis = byResearchId.getValue("acropolis")
        assertEquals("unesco:404", acropolis.subjectId)
        assertEquals(905, acropolis.score.atmosphere)
        assertEquals(995, acropolis.score.significance)
        assertEquals(95, acropolis.score.displayedTenths())
    }

    @Test
    fun `exact curated UNESCO mapping binds by official ref without absorbing a narrower attraction`() {
        val rows = ApprovedSightScoreSeeds.parse(listOf(seedHeader,
            "unesco:404\tacropolis" + scoreFixture,
            "unesco:1645\t" + scoreFixture,
            "sight:angkor-wat\t" + scoreFixture,
            "unesco:668\t" + scoreFixture,
        ))
        val entries = rows.associateBy { it.subjectId }
        val targets = ApprovedSightScoreSeeds.publicationTargets(UnescoCatalogLoader().curatedLinks, rows)
            .associateBy { it.entry.subjectId }
        val acropolis = targets.getValue("unesco:404")
        assertEquals(UnescoCatalogLoader.SOURCE_CODE, acropolis.binding.sourceCode)
        assertEquals("404", acropolis.binding.externalId)
        assertEquals(UnescoCatalogLoader.entityId("404"), acropolis.binding.expectedId)
        assertEquals(CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:acropolis"), acropolis.reconciledId)
        assertNull(targets.getValue("unesco:1645").reconciledId)
        assertNull(entries.getValue("sight:angkor-wat").binding)
        assertTrue("sight:angkor-wat" !in targets)
        assertEquals(
            CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:angkor-wat"),
            targets.getValue("unesco:668").reconciledId,
        )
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
    fun `reviewed geographic scope stays complete when a broad source is replaced by a specific attraction`() {
        val region = setOf("AUT", "CHE", "CZE", "DEU", "HUN", "LIE", "POL", "SVK", "SVN")
        val central = ClassPathResource("catalogue/candidate-preview.tsv").inputStream
            .bufferedReader(Charsets.UTF_8).use { it.readLines() }.drop(1)
            .map { it.split('\t') }
            .associate { it[0] to it[2].split('|').toSet() }
            .filterValues { countries -> countries.any { it in region } }
        val entries = ApprovedSightScoreSeeds.entries
        val bySubject = entries.associateBy { it.subjectId }
        val activeIds = entries.mapTo(hashSetOf()) { it.researchId }
        val audit = ClassPathResource("catalogue/official-sight-scope-audit.tsv")
        val replacement = if (audit.exists()) audit.inputStream.bufferedReader(Charsets.UTF_8)
            .use { parseScopeAudit(it.readLines()) } else emptyMap()

        for ((previousId, subject) in replacement) {
            assertTrue(previousId !in activeIds, "Old broad subject still rated: $previousId")
            val target = bySubject.getValue(subject)
            val point = OfficialSightPoints.bySubjectId[subject]
            val countries = if (target.binding == null) {
                checkNotNull(point) { "Independent replacement for $previousId has no explicit visitor pin" }.countries.toSet()
            } else {
                central[target.researchId].orEmpty()
            }
            central[previousId]?.let { previousCountries ->
                assertTrue(previousCountries.any { it in countries }, "$subject does not preserve scope of $previousId")
            }
        }
        assertTrue(central.size >= 172, "The original regional coverage must not shrink")
        assertTrue(central.values.count { "POL" in it } >= 19, "Polish and Polish cross-border inputs must not disappear")
        assertEquals(emptyList(), central.keys.filter { it !in activeIds && it !in replacement }.sorted(),
            "Central European inputs without a direct score or reviewed replacement")
    }

    @Test
    fun `scope audit rejects ambiguous retired and replacement identities`() {
        val header = "previous_research_id\tsubject_id"
        val row = "unesco-246\tsight:old-faithful"
        assertEquals(mapOf("unesco-246" to "sight:old-faithful"), parseScopeAudit(listOf(header, row)))
        assertFails { parseScopeAudit(listOf(header, row, "unesco-246\tsight:tunnel-view")) }
        assertFails { parseScopeAudit(listOf(header, row, "some-other-area\tsight:old-faithful")) }
        assertFails { parseScopeAudit(listOf(header, "old-area\tcandidate:new-spot")) }
    }

    private fun parseScopeAudit(lines: List<String>): Map<String, String> {
        require(lines.firstOrNull() == "previous_research_id\tsubject_id")
        val entries = lines.drop(1).map { line ->
            val cells = line.split('\t')
            require(cells.size == 2 && auditResearchId.matches(cells[0]) && auditSubjectId.matches(cells[1]))
            cells[0] to cells[1]
        }
        require(entries.map { it.first }.distinct().size == entries.size)
        require(entries.map { it.second }.distinct().size == entries.size)
        return entries.toMap()
    }

    private companion object {
        const val seedHeader = "place_key\tpreview_id_override\tdecision\twow\tuniqueness\tsignificance\tatmosphere\texperience\tsource\trationale"
        const val scoreFixture = "\tverified\t900\t900\t900\t900\t900\thttps://example.invalid\tfixture"
        val auditResearchId = Regex("[a-z0-9]+(?:-[a-z0-9]+)*")
        val auditSubjectId = Regex("(?:unesco:[1-9][0-9]*|(?:curated|sight):[a-z0-9]+(?:-[a-z0-9]+)*)")
    }

    @Test
    fun `source keys preserve preview IDs without duplicated aliases`() {
        val rows = ApprovedSightScoreSeeds.parse(listOf(seedHeader,
            "unesco:404\tacropolis" + scoreFixture,
            "unesco:1013\t" + scoreFixture,
            "candidate:ha-long-bay\t" + scoreFixture,
            "curated:matterhorn\t" + scoreFixture,
        ))
        assertEquals(listOf("acropolis", "unesco-1013", "ha-long-bay", "matterhorn"), rows.map { it.researchId })
        assertEquals("404", rows[0].binding?.externalId)
        assertEquals("1013", rows[1].binding?.externalId)
        assertNull(rows[2].binding)
        assertFails { ApprovedSightScoreSeeds.parse(listOf(seedHeader, "curated:cat-ba-island\tha-long-bay" + scoreFixture)) }
        assertFails { ApprovedSightScoreSeeds.parse(listOf(seedHeader, "unesco:404\tunesco-404" + scoreFixture)) }
        assertFails { ApprovedSightScoreSeeds.parse(listOf(seedHeader, "candidate:bad\t" + scoreFixture.replaceFirst("900", "1001"))) }
    }
}
