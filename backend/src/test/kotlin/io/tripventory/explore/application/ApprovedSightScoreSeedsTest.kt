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
        assertEquals(323, entries.size)
        listOf("jungfraujoch", "upper-antelope-canyon", "four-corners-monument", "jasna-chopok", "bernina-railway").forEach { slug ->
            val entry = byResearchId.getValue(slug)
            assertEquals("curated:$slug", entry.subjectId)
            assertEquals(slug, entry.binding?.externalId)
        }
        assertEquals(90_550, byResearchId.getValue("bernina-railway").score.totalTenThousandths)
        assertEquals(77_050, byResearchId.getValue("jasna-chopok").score.totalTenThousandths)
        val fourCorners = byResearchId.getValue("four-corners-monument")
        assertEquals(300, fourCorners.score.wow)
        assertEquals("2026-12-24", fourCorners.reviewedOn)
        assertEquals("TV-1034 rating guide v0.4 re-score", fourCorners.reviewReference)
        val priorities = io.tripventory.geography.infrastructure.jdbc.SightLinks.mapPriorities
        assertEquals(
            CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:jungfrau"),
            priorities[CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:jungfraujoch")],
        )
        assertFails {
            io.tripventory.geography.infrastructure.jdbc.SightLinks.parseMapPriorities(
                listOf("leader_slug\tbefore_slug", "alpha\talpha"),
            )
        }
        assertFails {
            io.tripventory.geography.infrastructure.jdbc.SightLinks.parseMapPriorities(
                listOf("leader_slug\tbefore_slug", "alpha\tbeta", "alpha\tgamma"),
            )
        }
        assertEquals(entries.size, byResearchId.size)
        assertEquals(entries.size, entries.map { it.subjectId }.toSet().size)
        assertTrue(entries.all { item ->
            val expectedReview = when (item.subjectId) {
                "curated:jasna-chopok" -> "2026-12-27" to "Jasná – Chopok rating guide v0.4 re-score"
                "curated:bernina-railway" -> "2026-12-29" to "Bernina Railway rating guide v0.4 review"
                else -> "2026-12-24" to "TV-1034 rating guide v0.4 re-score"
            }
            (item.reviewedOn to item.reviewReference) == expectedReview &&
                item.score.methodology == "0.4" &&
                item.score.rationale.isNotBlank() &&
                listOf("http", "v0.3", "Scale:", "Exclude ", "Fixed anchor:", "Intrinsic unchanged").none { it in item.score.rationale }
        })
        val acropolis = byResearchId.getValue("acropolis")
        assertEquals("unesco:404", acropolis.subjectId)
        assertEquals(820, acropolis.score.atmosphere)
        assertEquals(995, acropolis.score.significance)
        assertEquals(92_150, acropolis.score.totalTenThousandths)
        assertEquals(92, acropolis.score.displayedTenths())
    }

    @Test
    fun `reviewed unknown keeps precise visitor geometry without publishing a score`() {
        val subject = "sight:st-stanislaus-church-altos-de-chavon"
        assertTrue(subject in OfficialSightPoints.explicitlyUnscoredSubjects)
        assertTrue(ApprovedSightScoreSeeds.entries.none { it.subjectId == subject || it.researchId == "altos-de-chavon" })
        val point = OfficialSightPoints.bySubjectId.getValue(subject)
        assertEquals(18.42220, point.latitude)
        assertEquals(-68.89005, point.longitude)
        assertNull(point.canonicalIdentity)
        assertNull(point.score)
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
    fun `Fort George Citadel has an exact visitor score while the surrounding park does not`() {
        val subject = "sight:fort-george-citadel-brimstone-hill"
        val entries = ApprovedSightScoreSeeds.entries
        val links = UnescoCatalogLoader().curatedLinks
        assertNull(entries.single { it.subjectId == subject }.binding)
        assertTrue(entries.none { it.subjectId == "unesco:910" })
        assertTrue(ApprovedSightScoreSeeds.publicationTargets(links).none { it.binding.externalId == "910" })
        assertTrue(UnescoCatalogLoader.entityId("910") in OfficialSightScopeAudit.retiredCanonicalIds(links))
        val point = OfficialSightPoints.bySubjectId.getValue(subject)
        assertEquals("Fort George Citadel, Brimstone Hill", point.name)
        assertEquals(listOf("KNA"), point.countries)
        assertEquals(17.347667, point.latitude)
        assertEquals(-62.836267, point.longitude)
    }

    @Test
    fun `restored cohesive complexes use whole-site identities without orphaned sub-sight points`() {
        val entries = ApprovedSightScoreSeeds.entries.associateBy { it.subjectId }
        val retired = OfficialSightScopeAudit.retiredCanonicalIds(UnescoCatalogLoader().curatedLinks)
        val expected = mapOf(
            "unesco:949" to "sight:my-son-temple-b5",
            "unesco:483" to "sight:chichen-itza-kukulcan-temple",
            "unesco:414" to "sight:teotihuacan-pyramid-of-the-sun",
            "unesco:786" to "sight:schonbrunn-gloriette",
            "unesco:95" to "sight:dubrovnik-fort-lovrijenac",
            "unesco:18" to "sight:lalibela-biete-ghiorgis",
            "curated:fushimi-inari" to "sight:fushimi-inari-senbon-torii",
        )
        for ((wholeSite, oldSubSight) in expected) {
            assertTrue(wholeSite in entries, "Missing whole-site seed: $wholeSite")
            assertTrue(oldSubSight !in entries, "Stale sub-sight seed still present: $oldSubSight")
            assertTrue(oldSubSight !in OfficialSightPoints.bySubjectId, "Orphaned visitor point: $oldSubSight")
            if (wholeSite.startsWith("unesco:")) {
                assertTrue(UnescoCatalogLoader.entityId(wholeSite.substringAfter(':')) !in retired)
            }
        }
    }

    @Test
    fun `Plitvice Lakes National Park is the official subject without an orphaned Veliki Slap point`() {
        val entries = ApprovedSightScoreSeeds.entries
        val links = UnescoCatalogLoader().curatedLinks
        val park = entries.single { it.subjectId == "unesco:98" }
        assertEquals("plitvice-lakes", park.researchId)
        assertTrue(entries.none { it.subjectId == "sight:plitvice-veliki-slap" })
        assertTrue(UnescoCatalogLoader.entityId("98") !in OfficialSightScopeAudit.retiredCanonicalIds(links))
        val target = ApprovedSightScoreSeeds.publicationTargets(links).single { it.entry.subjectId == "unesco:98" }
        assertEquals(CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:plitvice-lakes"), target.reconciledId)
        assertTrue("sight:plitvice-veliki-slap" !in OfficialSightPoints.bySubjectId)
    }

    @Test
    fun `Petra is the official whole-site subject without an orphaned Treasury point`() {
        val entries = ApprovedSightScoreSeeds.entries
        val links = UnescoCatalogLoader().curatedLinks
        val petra = entries.single { it.subjectId == "unesco:326" }
        assertEquals("petra", petra.researchId)
        assertTrue(entries.none { it.subjectId == "sight:petra-al-khazneh" })
        assertTrue(UnescoCatalogLoader.entityId("326") !in OfficialSightScopeAudit.retiredCanonicalIds(links))
        val target = ApprovedSightScoreSeeds.publicationTargets(links).single { it.entry.subjectId == "unesco:326" }
        assertEquals(CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:petra"), target.reconciledId)
        assertTrue("sight:petra-al-khazneh" !in OfficialSightPoints.bySubjectId)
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
        val replacement = OfficialSightScopeAudit.rows.associateBy { it.previousResearchId }

        for ((previousId, change) in replacement) {
            val subject = change.subjectId
            assertTrue(previousId !in activeIds, "Old broad subject still rated: $previousId")
            val target = bySubject[subject]
            val point = OfficialSightPoints.bySubjectId[subject]
            if (target == null) {
                assertTrue(subject in OfficialSightPoints.explicitlyUnscoredSubjects,
                    "Missing reviewed replacement without explicit UNKNOWN: $subject")
            }
            val countries = if (target == null || target.binding == null) {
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
        val header = "previous_research_id\tsubject_id\tprevious_binding"
        val row = "yellowstone\tsight:old-faithful\tunesco:28"
        assertEquals(
            listOf(OfficialSightScopeAudit.Replacement("yellowstone", "sight:old-faithful", "unesco:28")),
            OfficialSightScopeAudit.parse(listOf(header, row)),
        )
        assertFails { OfficialSightScopeAudit.parse(listOf(header, row, "yellowstone\tsight:tunnel-view\t")) }
        assertFails { OfficialSightScopeAudit.parse(listOf(header, row, "some-other-area\tsight:old-faithful\t")) }
        assertFails { OfficialSightScopeAudit.parse(listOf(header, "old-area\tcandidate:new-spot\t")) }
        assertFails { OfficialSightScopeAudit.parse(listOf(header, "old-area\tsight:new-spot\tcurated:other-spot")) }
        val retired = OfficialSightScopeAudit.retiredCanonicalIds(UnescoCatalogLoader().curatedLinks)
        assertTrue(UnescoCatalogLoader.entityId("28") in retired)
        assertTrue(UnescoCatalogLoader.entityId("404") !in retired)
    }

    private companion object {
        const val seedHeader = "place_key\tpreview_id_override\tdecision\twow\tuniqueness\tsignificance\tatmosphere\texperience\tsource\trationale"
        const val scoreFixture = "\tverified\t900\t900\t900\t900\t900\thttps://example.invalid\tfixture"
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
