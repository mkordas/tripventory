package io.tripventory.sights

import io.tripventory.archive.application.PersonalArchiveService
import io.tripventory.backend.TripventoryApplication
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.shared.domain.footprint.BecauseKind
import io.tripventory.sights.application.AttractionAchievementService
import io.tripventory.sights.application.CuratedSightCatalogLoader
import io.tripventory.sights.domain.AchievementObservation
import io.tripventory.sights.domain.AttractionAchievementKey
import io.tripventory.testing.SharedPostgisContainer
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.domain.VisitDatePrecision
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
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
import java.util.UUID

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class AttractionAchievementIntegrationTest {
    @LocalServerPort private var port: Int = 0

    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var mapper: ObjectMapper
    @Autowired private lateinit var catalogue: CuratedSightCatalogLoader
    @Autowired private lateinit var archive: PersonalArchiveService
    @Autowired private lateinit var achievements: AttractionAchievementService
    @Autowired private lateinit var catalogSync: io.tripventory.sights.application.AttractionAchievementCatalogSyncService
    @Autowired private lateinit var footprint: UserFootprintService
    @Autowired private lateinit var visits: VisitEpisodeService
    @Value("\${tripventory.local.user-id}") private lateinit var userId: UUID

    private val client = HttpClient.newHttpClient()

    @Test
    fun `manual confirmations share one parent credit and preserve independent visits on revocation`() {
        val parent = catalogue.catalog("WORLD_ICONS_250").entries.single { it.slug == "matterhorn" }.geoEntityId
        val path = "/api/v1/sights/$parent/achievements"
        val summit = "$path/summit/confirmation"
        val approach = "$path/approach/confirmation"
        val draft = "$path/draft/confirmation"
        // "summit" is the approved catalogue entry seeded at startup; the others are test-only fixtures.
        insertDefinition(parent, "approach")
        insertDefinition(parent, "draft", missingLocale = "pt")

        val listed = mapper.readTree(request("GET", path).body())
        // 8 approved Matterhorn milestones from the catalogue plus the "approach" fixture.
        assertEquals(9, listed.size())
        assertEquals("Szczyt Matterhornu", listed.single { it.path("slug").asString() == "summit" }.path("title").asString())
        assertEquals(390, jdbc.queryForObject("SELECT count(*) FROM published_attraction_achievement WHERE slug <> 'approach'", Int::class.java))
        val reflection = listed.single { it.path("slug").asString() == "riffelsee-reflection" }
        assertEquals(45.9833, reflection.path("latitude").asDouble(), 0.001)
        assertEquals(7.7622, reflection.path("longitude").asDouble(), 0.001)
        assertTrue(listed.single { it.path("slug").asString() == "approach" }.path("latitude").let { it.isNull || it.isMissingNode })
        assertEquals(404, request("PUT", draft, "{}").statusCode())
        assertEquals(400, request("PUT", summit, """{"observedTerritoryId":"$parent"}""").statusCode())

        val independent = visits.create(userId, CreateVisitCommand(parent, VisitDatePrecision.UNKNOWN))
        assertTrue(achievements.list(userId, parent, "en").all { it.confirmation == null })
        visits.softDelete(userId, independent.id)

        val territory = jdbc.queryForObject(
            "SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha3 = 'CHE'", UUID::class.java,
        )!!
        val observation = """{"observedOn":"2019-08-03","observedTerritoryId":"$territory","observedElevationMeters":4300}"""
        assertEquals(204, request("PUT", summit, observation).statusCode())
        val firstConfirmation = achievements.list(userId, parent, "en").last().confirmation!!
        assertEquals(4300, firstConfirmation.observation.observedElevationMeters)
        assertEquals(territory, firstConfirmation.observation.observedTerritoryId)
        assertEquals("2019-08-03", firstConfirmation.observation.observedOn.toString())
        assertEquals(204, request("PUT", summit, observation).statusCode())
        assertEquals(firstConfirmation, achievements.list(userId, parent, "en").last().confirmation)
        assertEquals(204, request("PUT", approach, "{}").statusCode())
        assertNull(achievements.list(userId, parent, "en").first().confirmation!!.observation.observedElevationMeters)
        assertTrue(achievements.list(UUID.randomUUID(), parent, "en").all { it.confirmation == null })
        assertTrue(visits.list(userId).isEmpty())

        val projection = footprint.footprint(userId)
        val reasons = projection.places.getValue(parent.toString())
        assertEquals(2, reasons.size)
        assertTrue(reasons.all { it.kind == BecauseKind.ATTRACTION_ACHIEVEMENT })
        assertTrue(projection.territorialUnits.isEmpty())
        val legacyProgress = mapper.readTree(request("GET", "/api/v1/sights/top-1000/progress").body())
        assertEquals(1, legacyProgress.path("visitedGeoEntityIds").size())
        assertEquals(parent.toString(), legacyProgress.path("visitedGeoEntityIds").get(0).asString())

        assertEquals(204, request("DELETE", summit).statusCode())
        assertEquals(1, footprint.footprint(userId).places.getValue(parent.toString()).size)
        assertEquals(204, request("DELETE", approach).statusCode())
        assertFalse(parent.toString() in footprint.footprint(userId).places)

        // Re-syncing the catalogue is idempotent, republishes nothing extra and unpublishes (never deletes) fixtures that are not in it.
        catalogSync.sync()
        assertEquals(390, jdbc.queryForObject("SELECT count(*) FROM published_attraction_achievement", Int::class.java))
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM attraction_achievement WHERE slug = 'approach'", Int::class.java))
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM attraction_achievement_confirmation WHERE slug = 'approach'", Int::class.java))
        jdbc.update("UPDATE attraction_achievement SET published = true WHERE slug = 'approach'")

        visits.create(userId, CreateVisitCommand(parent, VisitDatePrecision.UNKNOWN))
        assertEquals(204, request("PUT", summit, "{}").statusCode())
        assertEquals(firstConfirmation.id, achievements.list(userId, parent, "en").last().confirmation?.id)
        assertEquals(204, request("DELETE", summit).statusCode())
        assertEquals(204, request("DELETE", summit).statusCode())
        assertEquals(BecauseKind.DIRECT_VISIT, footprint.footprint(userId).places.getValue(parent.toString()).single().kind)

        val archiveJson = mapper.readTree(archive.exportArchiveJson(userId))
        assertEquals(2, archiveJson.path("account").path("counts").path("attractionAchievements").asInt())
        assertTrue(archiveJson.path("attractionAchievements").get(0).hasNonNull("revokedAt"))

        val otherUser = UUID.randomUUID()
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", otherUser)
        achievements.confirm(otherUser, AttractionAchievementKey(parent, "summit"), AchievementObservation())
        assertEquals(1, archive.eraseAccount(otherUser).deletedCounts["attraction_achievement_confirmation"])
        assertTrue(achievements.list(otherUser, parent, "en").all { it.confirmation == null })
        assertEquals(2, archive.exportArchive(userId).attractionAchievements.size)
    }

    @Test
    fun `Sagarmatha confirmation credits the Everest experience without a summit or UNESCO park visit`() {
        val everest = catalogue.allEntries.first { it.slug == "everest" }.geoEntityId
        val park = catalogue.allEntries.first { it.slug == "sagarmatha" }.geoEntityId
        val user = UUID.randomUUID()
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", user)
        try {
            achievements.confirm(user, AttractionAchievementKey(everest, "sagarmatha-national-park-v2"), AchievementObservation())
            val items = achievements.list(user, everest, "en")
            assertTrue(items.single { it.slug == "sagarmatha-national-park-v2" }.confirmation != null)
            assertNull(items.single { it.slug == "summit" }.confirmation)
            val projected = footprint.footprint(user)
            assertTrue(projected.places.getValue(everest.toString()).all { it.kind == BecauseKind.ATTRACTION_ACHIEVEMENT })
            assertFalse(park.toString() in projected.places)
            assertTrue(visits.list(user).isEmpty())
            assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM geo_entity_external_id WHERE source_code = 'UNESCO_WHC' AND external_id = '120' AND geo_entity_id = ?",
                Int::class.java, park
            ))
        } finally {
            archive.eraseAccount(user)
        }
    }

    @Test
    fun `UNESCO subattractions are visible through existing achievement API`() {
        val parent = jdbc.queryForObject(
            "SELECT geo_entity_id FROM geo_entity_external_id WHERE source_code = 'UNESCO_WHC' AND external_id = '640'",
            UUID::class.java,
        )!!
        val response = request("GET", "/api/v1/sights/$parent/achievements")
        assertEquals(200, response.statusCode())
        val items = mapper.readTree(response.body())
        val elevator = items.single { it.path("slug").asString() == "bailong-elevator" }
        assertEquals("Winda Bailong", elevator.path("title").asString())
        assertEquals(29.3515, elevator.path("latitude").asDouble(), 0.0001)
        assertTrue(elevator.path("confirmation").isNull || elevator.path("confirmation").isMissingNode)
        val sanJuan = jdbc.queryForObject(
            "SELECT geo_entity_id FROM geo_entity_external_id WHERE source_code = 'UNESCO_WHC' AND external_id = '266'",
            UUID::class.java,
        )!!
        val expected = setOf("la-fortaleza", "castillo-san-cristobal", "castillo-san-felipe-del-morro")
        assertPublishedSlugs(sanJuan, expected)
        val fortsResponse = request("GET", "/api/v1/sights/$sanJuan/achievements")
        assertEquals(200, fortsResponse.statusCode(), fortsResponse.body())
        val forts = mapper.readTree(fortsResponse.body())
        assertTrue(forts.isArray, fortsResponse.body())
        assertEquals(expected, (0 until forts.size()).map { forts[it].path("slug").asString() }.toSet(), fortsResponse.body())
        assertTrue(forts.all { it.path("confirmation").isNull || it.path("confirmation").isMissingNode })
    }

    @Test
    fun `standalone parent exposes achievements without a ranked collection membership`() {
        val parent = catalogue.standaloneEntries.single { it.slug == "ometepe-island" }.geoEntityId
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM sight_catalog_entry WHERE geo_entity_id = ?", Int::class.java, parent))
        val response = request("GET", "/api/v1/sights/$parent/achievements")
        assertEquals(200, response.statusCode())
        val expected = setOf("concepcion-volcano", "ojo-de-agua")
        assertPublishedSlugs(parent, expected)
        val items = mapper.readTree(response.body())
        assertTrue(items.isArray, response.body())
        assertEquals(expected, (0 until items.size()).map { items[it].path("slug").asString() }.toSet(), response.body())
        assertTrue(items.all { it.path("confirmation").isNull || it.path("confirmation").isMissingNode })
        catalogSync.sync()
        assertPublishedSlugs(parent, expected)
    }

    @Test
    fun `a rarity revision preserves the prior award and counts only one confirmation`() {
        val parent = catalogue.allEntries.first { it.slug == "everest" }.geoEntityId
        val owner = UUID.randomUUID()
        val slug = "namche-bazaar"
        val current = AttractionAchievementKey(parent, "$slug-v2")
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", owner)
        try {
            insertDefinition(parent, slug)
            jdbc.update("UPDATE attraction_achievement SET tier = 'UNCOMMON' WHERE parent_geo_entity_id = ? AND slug = ?", parent, slug)
            achievements.confirm(owner, AttractionAchievementKey(parent, slug), AchievementObservation())
            val before = achievements.list(owner, parent, "en").single { it.slug == slug }
            catalogSync.sync()
            val after = achievements.list(owner, parent, "en")
            val archived = after.single { it.slug == slug }
            assertTrue(archived.archived && archived.countsTowardProgress)
            assertEquals(before.confirmation, archived.confirmation)
            assertEquals(before.tp, archived.tp)
            assertEquals("UNCOMMON", archived.tier)
            val active = after.single { it.slug == current.slug }
            assertEquals("RARE", active.tier)
            assertTrue(active.confirmation == null && !active.archived)
            achievements.confirm(owner, current, AchievementObservation())
            assertEquals(listOf(current.slug), achievements.list(owner, parent, "en").filter { it.countsTowardProgress }.map { it.slug })
            achievements.revoke(owner, current)
            assertTrue(achievements.list(owner, parent, "en").single { it.slug == slug }.countsTowardProgress)
        } finally {
            archive.eraseAccount(owner)
            catalogSync.sync()
        }
    }

    @Test
    fun `withdrawing duplicate peak preserves previous confirmation without publishing it again`() {
        val jamaica = catalogue.allEntries.single { it.slug == "jamaica" }.geoEntityId
        val heritage = jdbc.queryForObject(
            "SELECT geo_entity_id FROM geo_entity_external_id WHERE source_code = 'UNESCO_WHC' AND external_id = '1356'",
            UUID::class.java
        )!!
        verifySuccession(jamaica, "blue-mountain-peak", heritage, "blue-mountain-peak")
    }

    @Test
    fun `Le Morne resolves to the single UNESCO place and keeps confirmations from the island parent`() {
        val island = catalogue.allEntries.single { it.slug == "mauritius" }.geoEntityId
        val property = UnescoCatalogLoader.entityId("1259")
        fun assertOnePlace() {
            assertEquals(listOf(property), jdbc.queryForList(
                """SELECT e.id FROM geo_entity e
                    WHERE e.entity_type = 'ATTRACTION' AND e.lifecycle_status = 'ACTIVE' AND (e.canonical_name ILIKE '%Le Morne%'
                       OR e.id IN (SELECT geo_entity_id FROM geo_entity_external_id WHERE source_code = 'UNESCO_WHC' AND external_id = '1259')
                       OR e.id IN (SELECT geo_entity_id FROM place_detail WHERE unesco_ref = '1259')
                       OR e.id IN (SELECT parent_geo_entity_id FROM published_attraction_achievement WHERE slug LIKE 'le-morne-brabant%'))""".trimIndent(),
                UUID::class.java
            ))
            assertPublishedSlugs(property, setOf("le-morne-brabant"))
        }
        assertOnePlace()
        verifySuccession(island, "le-morne-brabant-v2", property, "le-morne-brabant")
        verifySuccession(island, "le-morne-brabant", property, "le-morne-brabant")
        catalogSync.sync()
        assertOnePlace()
    }

    @Test
    fun `station credit moves only on explicit confirmation and returns on revocation`() {
        val sights = catalogue.allEntries.associateBy { it.slug }
        verifySuccession(sights.getValue("jungfrau").geoEntityId, "jungfraujoch",
            sights.getValue("jungfraujoch").geoEntityId, "station")
    }

    private fun verifySuccession(oldParent: UUID, slug: String, newParent: UUID, newSlug: String) {
        val previous = UUID.randomUUID()
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", previous)
        try {
            insertDefinition(oldParent, slug)
            achievements.confirm(previous, AttractionAchievementKey(oldParent, slug), AchievementObservation())
            val confirmation = jdbc.queryForObject(
                "SELECT id FROM attraction_achievement_confirmation WHERE user_id = ? AND parent_geo_entity_id = ? AND slug = ?",
                UUID::class.java, previous, oldParent, slug
            )
            catalogSync.sync()
            val archived = achievements.list(previous, oldParent, "en").single { it.slug == slug }
            assertTrue(archived.archived)
            assertTrue(archived.countsTowardProgress)
            assertEquals(confirmation, archived.confirmation?.id)
            assertTrue(achievements.list(previous, newParent, "en").single { it.slug == newSlug }.confirmation == null)
            assertTrue(achievements.list(UUID.randomUUID(), oldParent, "en").none { it.slug == slug })
            assertTrue(oldParent.toString() in footprint.footprint(previous).places)
            org.junit.jupiter.api.Assertions.assertThrows(io.tripventory.common.NotFoundException::class.java) {
                achievements.confirm(previous, AttractionAchievementKey(oldParent, slug), AchievementObservation())
            }
            achievements.confirm(previous, AttractionAchievementKey(newParent, newSlug), AchievementObservation())
            assertFalse(achievements.list(previous, oldParent, "en").single { it.slug == slug }.countsTowardProgress)
            assertFalse(oldParent.toString() in footprint.footprint(previous).places)
            assertTrue(newParent.toString() in footprint.footprint(previous).places)
            achievements.revoke(previous, AttractionAchievementKey(newParent, newSlug))
            assertTrue(oldParent.toString() in footprint.footprint(previous).places)
            assertFalse(newParent.toString() in footprint.footprint(previous).places)
            assertEquals(confirmation, jdbc.queryForObject(
                "SELECT id FROM attraction_achievement_confirmation WHERE user_id = ? AND parent_geo_entity_id = ? AND slug = ? AND revoked_at IS NULL",
                UUID::class.java, previous, oldParent, slug
            ))
            achievements.revoke(previous, AttractionAchievementKey(oldParent, slug))
            assertTrue(achievements.list(previous, oldParent, "en").none { it.slug == slug })
            assertFalse(oldParent.toString() in footprint.footprint(previous).places)
        } finally {
            archive.eraseAccount(previous)
            catalogSync.sync()
        }
    }

    private fun assertPublishedSlugs(parent: UUID, expected: Set<String>) {
        assertEquals(expected, jdbc.queryForList(
            "SELECT slug FROM published_attraction_achievement WHERE parent_geo_entity_id = ?",
            String::class.java, parent
        ).toSet(), "Published database keys for $parent")
    }

    @Test
    fun `successor credit follows confirmed descendants even through an uninstalled intermediate`() {
        val parent = catalogue.allEntries.single { it.slug == "matterhorn" }.geoEntityId
        val owner = UUID.randomUUID()
        val old = "history-chain-old"
        val middle = "history-chain-middle"
        val latest = "history-chain-latest"
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", owner)
        try {
            insertDefinition(parent, old)
            insertDefinition(parent, latest)
            achievements.confirm(owner, AttractionAchievementKey(parent, old), AchievementObservation())
            jdbc.update("UPDATE attraction_achievement SET published = FALSE WHERE parent_geo_entity_id = ? AND slug = ?", parent, old)
            jdbc.update(
                """INSERT INTO attraction_achievement_successor(previous_parent_id, previous_slug, successor_parent_id, successor_slug)
                   VALUES (?, ?, ?, ?), (?, ?, ?, ?)""".trimIndent(),
                parent, old, parent, middle, parent, middle, parent, latest
            )
            assertTrue(achievements.list(owner, parent, "en").single { it.slug == old }.countsTowardProgress)
            achievements.confirm(owner, AttractionAchievementKey(parent, latest), AchievementObservation())
            val items = achievements.list(owner, parent, "en")
            assertFalse(items.single { it.slug == old }.countsTowardProgress)
            assertTrue(items.single { it.slug == latest }.countsTowardProgress)
            assertTrue(items.none { it.slug == middle })
            achievements.revoke(owner, AttractionAchievementKey(parent, latest))
            assertTrue(achievements.list(owner, parent, "en").single { it.slug == old }.countsTowardProgress)
        } finally {
            jdbc.update("DELETE FROM attraction_achievement_successor WHERE previous_parent_id = ? AND previous_slug IN (?, ?)", parent, old, middle)
            archive.eraseAccount(owner)
            catalogSync.sync()
        }
    }

    @Test
    fun `observed elevation extrema use only active evidence, count tied sites once and stay account scoped`() {
        val entries = catalogue.catalog("WORLD_ICONS_250").entries
        val sites = listOf("matterhorn", "mont-blanc").mapNotNull { slug -> entries.firstOrNull { it.slug == slug }?.geoEntityId }
            .takeIf { it.size == 2 } ?: entries.map { it.geoEntityId }.distinct().take(2)
        val (a, b) = sites
        val owner = UUID.randomUUID()
        val stranger = UUID.randomUUID()
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", owner)
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", stranger)
        try {
            listOf(a to listOf("t346-one", "t346-two"), b to listOf("t346-one", "t346-two")).forEach { (parent, slugs) ->
                slugs.forEach { insertDefinition(parent, it) }
            }
            assertNull(achievements.elevationExtrema(owner, "en").highest, "no observation is known-empty, never 0 m")
            assertNull(achievements.elevationExtrema(owner, "en").lowest)

            // Observation without an elevation does not count; an explicit zero does.
            achievements.confirm(owner, AttractionAchievementKey(a, "t346-one"), AchievementObservation())
            assertNull(achievements.elevationExtrema(owner, "en").highest)
            achievements.confirm(owner, AttractionAchievementKey(a, "t346-one"), AchievementObservation(observedElevationMeters = 0))
            achievements.elevationExtrema(owner, "en").let {
                val zero = requireNotNull(it.highest)
                assertEquals(0, zero.meters)
                assertEquals(1, zero.siteCount)
                assertEquals(zero, it.lowest, "One active observation is both the highest and lowest")
            }

            // Duplicate evidence for one site counts once; a tie across two sites reports the exact distinct total.
            achievements.confirm(owner, AttractionAchievementKey(a, "t346-two"), AchievementObservation(observedElevationMeters = 1900))
            achievements.confirm(owner, AttractionAchievementKey(b, "t346-one"), AchievementObservation(observedElevationMeters = 1900))
            achievements.confirm(owner, AttractionAchievementKey(b, "t346-two"), AchievementObservation(observedElevationMeters = -430))
            val both = achievements.elevationExtrema(owner, "en")
            assertEquals(1900, both.highest!!.meters)
            assertEquals(2, both.highest!!.siteCount)
            assertEquals(setOf(a.toString(), b.toString()), both.highest!!.sites.map { it.id }.toSet())
            assertEquals(both.highest!!.sites.map { it.name }.sorted(), both.highest!!.sites.map { it.name })
            assertEquals(-430, both.lowest!!.meters)
            assertEquals(1, both.lowest!!.siteCount)
            assertEquals(b.toString(), both.lowest!!.sites.single().id)

            // Undo removes only that observation.
            achievements.revoke(owner, AttractionAchievementKey(b, "t346-two"))
            assertEquals(0, achievements.elevationExtrema(owner, "en").lowest!!.meters)
            achievements.revoke(owner, AttractionAchievementKey(a, "t346-two"))
            achievements.elevationExtrema(owner, "en").let {
                assertEquals(1900, it.highest!!.meters)
                assertEquals(1, it.highest!!.siteCount)
            }

            // Another account never sees or affects these values.
            assertNull(achievements.elevationExtrema(stranger, "en").highest)
        } finally {
            archive.eraseAccount(owner)
            archive.eraseAccount(stranger)
            jdbc.update("DELETE FROM attraction_achievement_text WHERE slug LIKE 't346-%'")
            jdbc.update("DELETE FROM attraction_achievement WHERE slug LIKE 't346-%'")
        }
    }

    private fun insertDefinition(parent: UUID, slug: String, missingLocale: String? = null) {
        jdbc.update("INSERT INTO attraction_achievement (parent_geo_entity_id, slug, published) VALUES (?, ?, true)", parent, slug)
        for (locale in listOf("en", "pl", "de", "es", "fr", "it", "pt").filterNot { it == missingLocale }) {
            jdbc.update(
                """INSERT INTO attraction_achievement_text (parent_geo_entity_id, slug, language_tag, title, criterion)
                    VALUES (?, ?, ?, ?, ?)""",
                parent, slug, locale, "$locale $slug", "$locale criterion"
            )
        }
    }

    private fun request(method: String, path: String, body: String? = null): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI.create("http://localhost:$port$path"))
            .header("Accept-Language", "pl-PL")
            .header("Content-Type", "application/json")
            .method(method, body?.let(HttpRequest.BodyPublishers::ofString) ?: HttpRequest.BodyPublishers.noBody())
            .build()
        return client.send(request, HttpResponse.BodyHandlers.ofString())
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_achievement_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
