package io.tripventory.geography

import io.tripventory.backend.TripventoryApplication
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.UUID

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class PlaceSnapshotIntegrationTest {
    @LocalServerPort
    private var port: Int = 0

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var sightRepository: io.tripventory.sights.application.SightCatalogRepository

    @Autowired
    private lateinit var scoreSeeder: io.tripventory.explore.application.ApprovedSightScoreSeedRunner

    @Autowired
    private lateinit var editorialScores: io.tripventory.explore.application.EditorialCandidateScores

    @Test
    fun `approved catalogue seed is exact and preserves operator edits`() {
        val matterhorn = io.tripventory.sights.application.CuratedSightCatalogLoader
            .deterministicUuid("TRIPVENTORY_SIGHT:matterhorn")
        val broader = io.tripventory.sights.application.CuratedSightCatalogLoader
            .deterministicUuid("TRIPVENTORY_SIGHT:angkor-wat")
        fun rationale() = jdbc.queryForObject("SELECT rationale FROM sight_score WHERE geo_entity_id = ?",
            String::class.java, matterhorn)
        val original = requireNotNull(rationale())
        val startingPreview = editorialScores.current()
        assertEquals(original, startingPreview.getValue("matterhorn").rationale)
        assertTrue("sung-sot-cave" in startingPreview)
        assertFalse("ha-long-bay" in startingPreview)
        assertTrue("acropolis" in startingPreview)
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM current_sight_score WHERE geo_entity_id = ?",
            Int::class.java, matterhorn))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM current_sight_score WHERE geo_entity_id = ?",
            Int::class.java, broader))
        try {
            // Operator-managed rows stay stored but never publish in the official ranking.
            jdbc.update(
                "UPDATE sight_score SET rationale = 'operator change', repository_managed = FALSE WHERE geo_entity_id = ?",
                matterhorn,
            )
            org.junit.jupiter.api.assertThrows<IllegalStateException> {
                scoreSeeder.run(org.springframework.boot.DefaultApplicationArguments())
            }
            assertEquals("operator change", rationale())
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM current_sight_score WHERE geo_entity_id = ?",
                Int::class.java, matterhorn))
            val updatedPreview = editorialScores.current()
            assertEquals(startingPreview.getValue("matterhorn").rationale, updatedPreview.getValue("matterhorn").rationale)
            val official = editorialScores.official(io.tripventory.explore.application.CandidatePreviewCatalogue().snapshot)
            for (slug in listOf("upper-antelope-canyon", "jungfraujoch", "four-corners-monument", "jasna-chopok")) {
                val visitor = official.single { it.subjectId == "curated:$slug" }
                assertEquals(visitor.subjectId, visitor.place.canonicalIdentity)
                assertTrue(visitor.canRecordVisit)
            }
            val ratedMatterhorn = official.single { it.subjectId == "curated:matterhorn" }
            assertEquals(matterhorn.toString(), ratedMatterhorn.canonicalEntityId)
            assertTrue(ratedMatterhorn.canRecordVisit)
            assertEquals(original, ratedMatterhorn.publishedScore.score.rationale)
            assertNull(editorialScores.forCanonicalEntities(listOf(matterhorn))[matterhorn])
            val acropolis = official.single { it.subjectId == "unesco:404" }
            assertTrue(acropolis.canonicalEntityId != null && acropolis.canRecordVisit)
            val angkorWat = official.single { it.subjectId == "sight:angkor-wat" }
            assertNull(angkorWat.canonicalEntityId)
            assertNull(angkorWat.place.canonicalIdentity)
            assertFalse(angkorWat.canRecordVisit)
            assertEquals(startingPreview.getValue("sung-sot-cave"), updatedPreview.getValue("sung-sot-cave"))
        } finally {
            jdbc.update(
                "UPDATE sight_score SET rationale = ?, repository_managed = TRUE WHERE geo_entity_id = ?",
                original, matterhorn,
            )
            scoreSeeder.run(org.springframework.boot.DefaultApplicationArguments())
        }
    }

    @Test
    fun `repo corrections replace owned rows but not operator or ambiguous legacy rows`() {
        val seed = io.tripventory.explore.application.ApprovedSightScoreSeeds.entries
            .single { it.researchId == "matterhorn" }
        val id = requireNotNull(seed.binding).expectedId
        val scoreB = seed.score.copy(wow = seed.score.wow - 1, rationale = "Corrected repository reason")
        val revised = listOf(seed.copy(score = scoreB))

        fun assertPublished(score: io.tripventory.shared.api.SightScore, managed: Boolean?, visible: Boolean) {
            assertEquals(managed, jdbc.queryForObject(
                "SELECT repository_managed FROM sight_score WHERE geo_entity_id = ?", Boolean::class.javaObjectType, id
            ))
            assertEquals(
                if (visible) 1 else 0,
                jdbc.queryForObject("SELECT count(*) FROM current_sight_score WHERE geo_entity_id = ?", Int::class.java, id),
            )
            if (visible) {
                assertEquals(score.wow, jdbc.queryForObject(
                    "SELECT wow FROM current_sight_score WHERE geo_entity_id = ?", Int::class.java, id
                ))
                assertEquals(score.rationale, jdbc.queryForObject(
                    "SELECT rationale FROM current_sight_score WHERE geo_entity_id = ?", String::class.java, id
                ))
            }
            assertEquals(score.rationale, jdbc.queryForObject(
                "SELECT rationale FROM sight_score WHERE geo_entity_id = ?", String::class.java, id
            ))
            val previewScore = if (visible) {
                score
            } else {
                io.tripventory.explore.application.ApprovedSightScoreSeeds.entries
                    .single { it.researchId == seed.researchId }.score
            }
            assertEquals(previewScore, editorialScores.current().getValue(seed.researchId))
        }

        try {
            // An unchanged pre-provenance preview row can safely become repository-managed.
            jdbc.update("UPDATE sight_score SET repository_managed = NULL WHERE geo_entity_id = ?", id)
            scoreSeeder.publish(listOf(seed))
            assertPublished(seed.score, true, visible = true)
            scoreSeeder.publish(revised)
            assertPublished(scoreB, true, visible = true)

            val manual = scoreB.copy(rationale = "Operator override")
            jdbc.update("UPDATE sight_score SET rationale = ?, repository_managed = FALSE WHERE geo_entity_id = ?",
                manual.rationale, id)
            org.junit.jupiter.api.assertThrows<IllegalStateException> {
                scoreSeeder.publish(listOf(seed))
            }
            assertPublished(manual, false, visible = false)

            // An old preview's direct SQL edit must be protected even without an origin marker.
            jdbc.update("UPDATE sight_score SET repository_managed = NULL WHERE geo_entity_id = ?", id)
            org.junit.jupiter.api.assertThrows<IllegalStateException> {
                scoreSeeder.publish(revised)
            }
        } finally {
            jdbc.update("UPDATE sight_score SET repository_managed = TRUE WHERE geo_entity_id = ?", id)
            scoreSeeder.run(org.springframework.boot.DefaultApplicationArguments())
        }
    }

    @Test
    fun `exact dual catalogue sights publish scores on their reconciled canonical UUID`() {
        val refs = mapOf(
            "acropolis" to "404",
            "himeji-castle" to "661",
        )
        for ((slug, ref) in refs) {
            val id = io.tripventory.sights.application.CuratedSightCatalogLoader
                .deterministicUuid("TRIPVENTORY_SIGHT:$slug")
            assertEquals(id, jdbc.queryForObject(
                "SELECT geo_entity_id FROM geo_entity_external_id WHERE source_code = ? AND external_id = ?",
                UUID::class.java, io.tripventory.geography.unesco.UnescoCatalogLoader.SOURCE_CODE, ref,
            ), slug)
            assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM current_sight_score WHERE geo_entity_id = ?", Int::class.java, id,
            ), slug)
        }
    }

    @Test
    fun `upgrade preserves old scores in storage but drops broad scores from every read`() {
        val oldYellowstone = io.tripventory.explore.application.ApprovedSightScoreSeeds.entries
            .single { it.subjectId == "unesco:404" }
            .copy(
                subjectId = "unesco:28", researchId = "yellowstone",
                binding = io.tripventory.explore.application.ApprovedSightScoreSeeds.Binding(
                    io.tripventory.geography.unesco.UnescoCatalogLoader.SOURCE_CODE, "28",
                    io.tripventory.geography.unesco.UnescoCatalogLoader.entityId("28"),
                ),
            )
        val oldId = requireNotNull(jdbc.queryForObject(
            "SELECT geo_entity_id FROM geo_entity_external_id WHERE source_code = ? AND external_id = ?",
            UUID::class.java, requireNotNull(oldYellowstone.binding).sourceCode, "28",
        ))
        val expected = editorialScores.official(io.tripventory.explore.application.CandidatePreviewCatalogue().snapshot)
        for ((key, name, alias) in listOf(
            Triple("sight:colosseum", "Colosseum Amphitheatre", "Colosseum"),
            Triple("sight:machu-picchu", "Machu Picchu Citadel", "Machu Picchu"),
            Triple("sight:sagrada-familia", "Sagrada Família Basilica", "Sagrada Família"),
        )) {
            val point = expected.single { it.subjectId == key }
            assertEquals(name, point.place.name)
            assertTrue(alias in point.place.aliases)
            assertNull(point.canonicalEntityId)
            assertFalse(point.canRecordVisit)
        }
        val oldFaithful = expected.single { it.subjectId == "sight:old-faithful-geyser" }
        assertFalse(oldFaithful.canRecordVisit)
        assertNull(oldFaithful.canonicalEntityId)
        // Bernina Railway is now a separately reviewed, explicitly published visitor point.
        assertEquals(323, expected.size)
        val bernina = expected.single { it.subjectId == "curated:bernina-railway" }
        assertEquals("Bernina Railway", bernina.place.name)
        assertTrue(expected.none { it.subjectId == "sight:st-stanislaus-church-altos-de-chavon" })
        assertEquals((1..100).toList(), expected.take(100).map { it.publishedScore.ordinal })
        scoreSeeder.publish(listOf(oldYellowstone))
        try {
            for (origin in listOf(true, false, null)) {
                jdbc.update("UPDATE sight_score SET repository_managed = ? WHERE geo_entity_id = ?", origin, oldId)
                assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM sight_score WHERE geo_entity_id = ?",
                    Int::class.java, oldId))
                val snapshot = get("/api/v1/places/snapshot")
                assertEquals(200, snapshot.statusCode(), snapshot.body())
                val parent = mapper.readTree(snapshot.body())["places"].single { it["geoEntityId"].asString() == oldId.toString() }
                val listedScore = parent.path("explore").path("publishedScore")
                assertTrue(listedScore.isMissingNode || listedScore.isNull)
                val detail = get("/api/v1/entities/$oldId")
                assertEquals(200, detail.statusCode(), detail.body())
                val detailedScore = mapper.readTree(detail.body()).path("explore").path("publishedScore")
                assertTrue(detailedScore.isMissingNode || detailedScore.isNull, detail.body())
                assertEquals(expected, editorialScores.official(io.tripventory.explore.application.CandidatePreviewCatalogue().snapshot))
            }
        } finally {
            jdbc.update("DELETE FROM sight_score WHERE geo_entity_id = ?", oldId)
        }
    }

    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
    private val mapper = ObjectMapper()

    private fun get(path: String, ifNoneMatch: String? = null): HttpResponse<String> {
        val builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
            .timeout(Duration.ofSeconds(10))
            .GET()
        ifNoneMatch?.let { builder.header("If-None-Match", it) }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString())
    }

    @Test
    fun `places snapshot serves ETag-versioned World Sets, Capitals, and core cities with 304 and OD-11 rules`() {
        val polandId = jdbc.queryForObject(
            "SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha3 = 'POL' LIMIT 1",
            UUID::class.java
        )!!
        val franceId = jdbc.queryForObject(
            "SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha3 = 'FRA' LIMIT 1",
            UUID::class.java
        )!!
        val parisId = UUID.fromString("20000000-0000-4000-8000-000000000003")

        val lodzId = UUID.randomUUID()
        val unescoId = UUID.randomUUID()
        val relLodzId = UUID.randomUUID()
        val relUnescoCityId = UUID.randomUUID()
        val relUnescoCountryId = UUID.randomUUID()

        try {
            // Non-curated city (Łódź) must appear for offline search/pick with null rarityTier and no World Sets (OD-11)
            jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'CITY', 'Łódź')", lodzId)
            jdbc.update("INSERT INTO city_detail(geo_entity_id, settlement_kind, population) VALUES (?, 'CITY', 670000)", lodzId)
            val translations = listOf("pl", "de", "es", "fr", "it", "pt").associateWith { "Test:$it Łódź" }
            for ((language, text) in translations) {
                jdbc.update("INSERT INTO geo_entity_name(id, geo_entity_id, name, language_tag, name_type, is_preferred_name) VALUES (?, ?, ?, ?, 'LOCAL', TRUE)", UUID.randomUUID(), lodzId, text, language)
            }
            jdbc.update("INSERT INTO geo_entity_name(id, geo_entity_id, name, language_tag, name_type, is_preferred_name) VALUES (?, ?, 'A unpreferred', 'DE', 'ALIAS', FALSE)", UUID.randomUUID(), lodzId)

            jdbc.update(
                "INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, 'CONTAINS', 'TEST')",
                relLodzId, polandId, lodzId
            )

            // UNESCO attraction linked via WITHIN_CITY_BOUNDARY to Paris with cited visitors -> MYTHIC rarity
            jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'ATTRACTION', 'Test UNESCO Pavilion')", unescoId)
            jdbc.update(
                """INSERT INTO place_detail(geo_entity_id, entity_type, category_code, annual_visitors, visitors_source, unesco_ref)
                   VALUES (?, 'ATTRACTION', 'LANDMARK', 3200, 'UNESCO 2024', '99999')""".trimIndent(),
                unescoId
            )
            jdbc.update(
                "INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, 'WITHIN_CITY_BOUNDARY', 'TEST')",
                relUnescoCityId, parisId, unescoId
            )
            jdbc.update(
                "INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, 'CONTAINS', 'TEST')",
                relUnescoCountryId, franceId, unescoId
            )

            val first = get("/api/v1/places/snapshot")
            assertEquals(200, first.statusCode(), first.body())
            val etag = first.headers().firstValue("ETag").orElseThrow()
            assertTrue(first.headers().firstValue("Cache-Control").orElse("").contains("no-cache"))

            val json = mapper.readTree(first.body())
            assertEquals("\"${json["version"].asString()}\"", etag)
            val entries = (0 until json["places"].size()).map { json["places"][it] }
            val byId = entries.associateBy { it["geoEntityId"].asString() }

            assertEquals(entries.size, byId.size)
            val catalogue = entries.filter {
                it["entityType"].asString() == "ATTRACTION" && it["lifecycleStatus"].asString() == "ACTIVE"
            }
            val expected = jdbc.queryForList(
                """SELECT DISTINCT e.id FROM geo_entity e
                   LEFT JOIN sight_catalog_entry s ON s.geo_entity_id = e.id
                   LEFT JOIN place_detail pd ON pd.geo_entity_id = e.id
                   WHERE e.entity_type = 'ATTRACTION' AND e.lifecycle_status = 'ACTIVE'
                     AND (s.active OR pd.unesco_ref IS NOT NULL OR EXISTS (
                         SELECT 1 FROM standalone_sight st WHERE st.geo_entity_id = e.id AND st.active
                     ))""",
                UUID::class.java
            )
            assertEquals(expected.map { it.toString() }.toSet(), catalogue.map { it["geoEntityId"].asString() }.toSet())
            assertEquals(
                jdbc.queryForObject(
                    """SELECT count(*) FROM geo_entity_geometry g JOIN geo_entity e ON e.id = g.geo_entity_id
                       WHERE g.source_code = 'UNESCO_WHC' AND g.geometry_role = 'COMPONENT_POINT'
                         AND e.lifecycle_status = 'ACTIVE'""", Int::class.java
                ),
                catalogue.sumOf { it["explore"]["componentPoints"].size() }
            )

            // Real UNESCO categories travel by reference, including reused curated attractions.
            val kinds = io.tripventory.geography.unesco.UnescoCatalogLoader().kindsByRef
            val classified = jdbc.query(
                """SELECT pd.geo_entity_id, pd.unesco_ref FROM place_detail pd
                   JOIN geo_entity e ON e.id = pd.geo_entity_id
                   WHERE e.entity_type = 'ATTRACTION' AND e.lifecycle_status = 'ACTIVE' AND pd.unesco_ref IS NOT NULL"""
            ) { rs, _ -> rs.getObject(1, UUID::class.java).toString() to rs.getString(2) }
            assertEquals(kinds.keys, classified.map { it.second }.filter { it in kinds }.toSet())
            assertEquals(catalogue.size, json["exploreEdition"]["activeAttractionCount"].asInt())
            assertEquals(kinds.size, json["exploreEdition"]["unescoKindsByRef"].size())
            classified.forEach { (id, ref) ->
                val actual = byId.getValue(id).path("explore").path("unescoKind")
                val expectedKind = kinds[ref]?.name
                if (expectedKind == null) assertTrue(actual.isMissingNode || actual.isNull)
                else assertEquals(expectedKind, actual.asString(), "UNESCO $ref")
            }

            val standalone = io.tripventory.sights.application.CuratedSightCatalogLoader().standaloneEntries
            assertTrue(standalone.isNotEmpty())
            fun prominence(slug: String): Int {
                val id = io.tripventory.sights.application.CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:$slug")
                return byId.getValue(id.toString()).path("explore").path("prominence").asInt()
            }
            assertTrue(prominence("jungfraujoch") in 1 until prominence("jungfrau"))
            standalone.forEach { sight ->
                val item = byId.getValue(sight.geoEntityId.toString())
                assertEquals(0, item["worldSetCodes"].size(), sight.slug)
                assertEquals(sight.latitude, item["latitude"].asDouble(), 0.000001)
                assertEquals(sight.longitude, item["longitude"].asDouble(), 0.000001)
                sight.localizedDescriptions.forEach { (lang, description) ->
                    assertEquals(description, item.path("explore").path("localizedDescriptions").path(lang).asString(), "${sight.slug}/$lang")
                }
            }

            // Seeded curated sights (World Icons / Nature sets) are present
            assertTrue(entries.any { it["entityType"].asString() == "ATTRACTION" && it["worldSetCodes"].toString().contains("WORLD_ICONS_250") })

            // A local reference fixture with no pinned external identity is search-only (OD-11).
            val paris = byId.getValue(parisId.toString())
            val parisSets = (0 until paris["worldSetCodes"].size()).map { paris["worldSetCodes"][it].asString() }
            assertTrue(parisSets.isEmpty(), "A homonym without the pinned GeoNames ID is not a curated city")
            assertTrue(paris.path("rarityTier").isMissingNode || paris.path("rarityTier").isNull)

            // An unpinned reference Kraków is likewise not promoted by its name.
            val krakow = byId.getValue("20000000-0000-4000-8000-000000000001")
            val krakowSets = (0 until krakow["worldSetCodes"].size()).map { krakow["worldSetCodes"][it].asString() }
            assertTrue(krakowSets.isEmpty(), "Accents or name equality cannot substitute for the pinned identity")
            assertTrue(krakow.path("rarityTier").isMissingNode || krakow.path("rarityTier").isNull)

            // Non-curated city Łódź is present for search/pick only: no rarityTier, no worldSetCodes (OD-11)
            val lodz = byId.getValue(lodzId.toString())
            assertEquals("CITY", lodz["entityType"].asString())
            assertEquals("Łódź", lodz["name"].asString())
            assertEquals(translations.size, lodz["localizedNames"].size())
            translations.forEach { (language, text) -> assertEquals(text, lodz["localizedNames"][language].asString()) }

            assertTrue(lodz.path("rarityTier").isMissingNode || lodz.path("rarityTier").isNull, "non-curated city must not expose rarityTier")
            assertEquals(0, lodz["worldSetCodes"].size(), "non-curated city must not belong to any World Set")

            // UNESCO attraction carries WITHIN_CITY_BOUNDARY parent ID, parentCountryIds, UNESCO_SITES set, and MYTHIC tier
            val unesco = byId.getValue(unescoId.toString())
            assertEquals("ATTRACTION", unesco["entityType"].asString())
            assertEquals(parisId.toString(), unesco["withinCityBoundaryParentId"].asString())
            assertEquals("MYTHIC", unesco["rarityTier"].asString())
            assertTrue(unesco["worldSetCodes"].toString().contains("UNESCO_SITES"))
            assertTrue(unesco["parentCountryIds"].toString().contains(franceId.toString()))

            // Conditional ETag checks: strong, weak, wildcard, stale
            val unchanged = get("/api/v1/places/snapshot", ifNoneMatch = etag)
            assertEquals(304, unchanged.statusCode())
            assertTrue(unchanged.body().isEmpty())
            assertEquals(304, get("/api/v1/places/snapshot", ifNoneMatch = "W/$etag").statusCode())
            assertEquals(304, get("/api/v1/places/snapshot", ifNoneMatch = "*").statusCode())
            assertEquals(200, get("/api/v1/places/snapshot", ifNoneMatch = "\"stale\"").statusCode())

            // Score edits change snapshot identity even if the visible rounded badge does not change.
            jdbc.update(
                """INSERT INTO sight_score(geo_entity_id, wow, uniqueness, significance, atmosphere, experience,
                   rationale, source, reviewed_on, review_reference, repository_managed)
                   VALUES (?, 991, 991, 991, 991, 991, 'test', 'fixture', CURRENT_DATE, 'test-review', TRUE)""",
                unescoId
            )
            val rated = get("/api/v1/places/snapshot", ifNoneMatch = etag)
            assertEquals(200, rated.statusCode())
            val ratedItem = mapper.readTree(rated.body())["places"].first { it["geoEntityId"].asString() == unescoId.toString() }
            assertEquals(991, ratedItem.path("explore").path("publishedScore").path("score").path("wow").asInt())
            assertTrue(ratedItem.path("explore").path("publishedScore").path("officialRank").asBoolean(false))
            val ratedEtag = rated.headers().firstValue("ETag").orElseThrow()
            jdbc.update("UPDATE sight_score SET wow = 994 WHERE geo_entity_id = ?", unescoId)
            val rescored = get("/api/v1/places/snapshot", ifNoneMatch = ratedEtag)
            assertEquals(200, rescored.statusCode())
            assertNotEquals(ratedEtag, rescored.headers().firstValue("ETag").orElseThrow())

            val rescoredEtag = rescored.headers().firstValue("ETag").orElseThrow()
            jdbc.update("UPDATE sight_score SET repository_managed = FALSE WHERE geo_entity_id = ?", unescoId)
            val projected = get("/api/v1/places/snapshot", ifNoneMatch = rescoredEtag)
            assertEquals(200, projected.statusCode())
            assertNotEquals(rescoredEtag, projected.headers().firstValue("ETag").orElseThrow())
            val noScore = mapper.readTree(projected.body())["places"]
                .first { it["geoEntityId"].asString() == unescoId.toString() }.path("explore").path("publishedScore")
            assertTrue(noScore.isMissingNode || noScore.isNull)
            assertEquals(994, jdbc.queryForObject("SELECT wow FROM sight_score WHERE geo_entity_id = ?", Int::class.java, unescoId))

            // Mutating place_detail changes the ETag and returns 200
            jdbc.update("UPDATE place_detail SET annual_visitors = 3000000 WHERE geo_entity_id = ?", unescoId)
            val updated = get("/api/v1/places/snapshot", ifNoneMatch = etag)
            assertEquals(200, updated.statusCode())
            assertNotEquals(etag, updated.headers().firstValue("ETag").orElseThrow())
            val updatedUnesco = mapper.readTree(updated.body())["places"]
                .first { it["geoEntityId"].asString() == unescoId.toString() }
            assertEquals("COMMON", updatedUnesco["rarityTier"].asString())
        } finally {
            jdbc.update("DELETE FROM geo_entity_relationship WHERE id IN (?, ?, ?)", relLodzId, relUnescoCityId, relUnescoCountryId)
            jdbc.update("DELETE FROM sight_score WHERE geo_entity_id = ?", unescoId)
            jdbc.update("DELETE FROM place_detail WHERE geo_entity_id = ?", unescoId)
            jdbc.update("DELETE FROM geo_entity_name WHERE geo_entity_id = ?", lodzId)
            jdbc.update("DELETE FROM city_detail WHERE geo_entity_id = ?", lodzId)
            jdbc.update("DELETE FROM geo_entity WHERE id IN (?, ?)", lodzId, unescoId)
        }
    }

    @Test
    fun `withdrawn standalone retains physical lifecycle geography and copy and can be republished`() {
        val loader = io.tripventory.sights.application.CuratedSightCatalogLoader()
        val target = loader.standaloneEntries.single { it.slug == "ometepe-island" }
        fun countries() = jdbc.queryForList(
            "SELECT parent_geo_entity_id FROM geo_entity_relationship WHERE child_geo_entity_id = ? AND source_code = 'TRIPVENTORY_CURATED_SIGHT'",
            UUID::class.java, target.geoEntityId
        ).toSet()
        fun snapshotEntry(): tools.jackson.databind.JsonNode {
            val response = get("/api/v1/places/snapshot")
            assertEquals(200, response.statusCode(), response.body())
            val entries = mapper.readTree(response.body()).path("places")
            return (0 until entries.size()).map { entries[it] }.single { it.path("geoEntityId").asString() == target.geoEntityId.toString() }
        }
        val originalCountries = countries()
        assertTrue(originalCountries.isNotEmpty())
        try {
            sightRepository.syncStandaloneSights(loader.standaloneEntries.filterNot { it.geoEntityId == target.geoEntityId })
            sightRepository.reconcileCountryRelationships(loader.allEntries.filterNot { it.geoEntityId == target.geoEntityId })
            assertEquals(originalCountries, countries())
            val historical = snapshotEntry()
            assertEquals("ACTIVE", historical.path("lifecycleStatus").asString())
            assertFalse(historical.path("explore").path("cataloguePublished").asBoolean())
            assertEquals(0, historical.path("worldSetCodes").size())
            assertEquals(target.localizedDescriptions.getValue("pl"),
                historical.path("explore").path("localizedDescriptions").path("pl").asString())
            val detail = get("/api/v1/entities/${target.geoEntityId}")
            assertEquals(200, detail.statusCode(), detail.body())
            assertEquals(target.localizedDescriptions.getValue("en"),
                mapper.readTree(detail.body()).path("shortDescription").asString())
            sightRepository.syncStandaloneSights(loader.standaloneEntries)
            sightRepository.reconcileCountryRelationships(loader.allEntries)
            val republished = snapshotEntry()
            assertEquals("ACTIVE", republished.path("lifecycleStatus").asString())
            assertTrue(republished.path("explore").path("cataloguePublished").asBoolean())
            assertEquals(originalCountries, countries())
        } finally {
            sightRepository.syncStandaloneSights(loader.standaloneEntries)
            sightRepository.reconcileCountryRelationships(loader.allEntries)
        }
    }

    @Autowired
    private lateinit var entityCardExtras: io.tripventory.geography.infrastructure.jdbc.JdbcEntityCardExtras

    @Autowired
    private lateinit var memoryHunt: io.tripventory.geography.infrastructure.jdbc.JdbcMemoryHuntRepository

    @Test
    fun `capital pin is shared by snapshot card and Memory Hunt without relying on the city name`() {
        val country = requireNotNull(jdbc.queryForObject(
            "SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha3 = 'AND'",
            UUID::class.java
        ))
        val pinned = UUID.randomUUID()
        val homonym = UUID.randomUUID()
        val alias = "Capital d’Andorra"
        val sameName = "Andorra la Vella"

        fun insertCity(id: UUID, name: String, externalId: String) {
            jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'CITY', ?)", id, name)
            jdbc.update("INSERT INTO city_detail(geo_entity_id, settlement_kind, population) VALUES (?, 'CITY', 100)", id)
            jdbc.update(
                "INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, 'CONTAINS', 'TEST')",
                UUID.randomUUID(), country, id
            )
            jdbc.update(
                "INSERT INTO geo_entity_external_id(id, geo_entity_id, source_code, external_id) VALUES (?, ?, 'GEONAMES', ?)",
                UUID.randomUUID(), id, externalId
            )
        }

        try {
            insertCity(pinned, alias, "3041563")
            insertCity(homonym, sameName, "900000001")
            val response = get("/api/v1/places/snapshot")
            assertEquals(200, response.statusCode(), response.body())
            val places = mapper.readTree(response.body())["places"]
            val actual = places.single { it["geoEntityId"].asString() == pinned.toString() }
            fun worldSetCodes(place: tools.jackson.databind.JsonNode): List<String> {
                val codes = place["worldSetCodes"]
                return (0 until codes.size()).map { index -> codes[index].asString() }
            }
            assertEquals(listOf("NATIONAL_CAPITALS"), worldSetCodes(actual))
            assertFalse(places.any { place ->
                place["geoEntityId"].asString() == homonym.toString() &&
                    "NATIONAL_CAPITALS" in worldSetCodes(place)
            })
            assertTrue(entityCardExtras.cityRarity(pinned, alias, listOf(country))?.because?.contains("national capital") == true)
            assertNull(entityCardExtras.cityRarity(homonym, sameName, listOf(country)))
            assertTrue(memoryHunt.offered(pinned, "CITY", alias, listOf(country)))
            assertFalse(memoryHunt.offered(homonym, "CITY", sameName, listOf(country)))
        } finally {
            jdbc.update("DELETE FROM geo_entity_external_id WHERE geo_entity_id IN (?, ?)", pinned, homonym)
            jdbc.update("DELETE FROM geo_entity_relationship WHERE child_geo_entity_id IN (?, ?)", pinned, homonym)
            jdbc.update("DELETE FROM city_detail WHERE geo_entity_id IN (?, ?)", pinned, homonym)
            jdbc.update("DELETE FROM geo_entity WHERE id IN (?, ?)", pinned, homonym)
        }
    }

    @Test
    fun `browser GET preflight for places snapshot allows If-None-Match from configured origin only`() {
        fun preflight(origin: String) = client.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/v1/places/snapshot"))
                .timeout(Duration.ofSeconds(5))
                .header("Origin", origin)
                .header("Access-Control-Request-Method", "GET")
                .header("Access-Control-Request-Headers", "if-none-match,authorization")
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )
        val allowed = preflight("http://127.0.0.1:8080")
        assertEquals(200, allowed.statusCode())
        assertEquals("http://127.0.0.1:8080", allowed.headers().firstValue("Access-Control-Allow-Origin").orElse(null))
        assertTrue(allowed.headers().firstValue("Access-Control-Allow-Headers").orElse("").contains("If-None-Match", ignoreCase = true))
        assertNull(preflight("https://untrusted.example").headers().firstValue("Access-Control-Allow-Origin").orElse(null))
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
            registry.add("tripventory.places.snapshot-cache-seconds") { "0" }
        }
    }
}
