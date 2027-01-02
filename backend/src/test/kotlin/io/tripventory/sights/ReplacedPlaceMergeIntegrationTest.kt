package io.tripventory.sights

import io.tripventory.backend.TripventoryApplication
import io.tripventory.collections.application.CollectionService
import io.tripventory.explore.application.ExploreService
import io.tripventory.geography.api.EntityDetailController
import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.geography.unesco.UnescoCatalogImporter
import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.geography.unesco.UnescoWorldSetSync
import io.tripventory.shared.api.WantAction
import io.tripventory.shared.api.WantMutationDto
import io.tripventory.sights.application.AttractionAchievementCatalogSyncService
import io.tripventory.sights.application.CuratedSightCatalogLoader
import io.tripventory.sights.application.CuratedSightCatalogSyncService
import io.tripventory.sights.application.SightCatalogRepository
import io.tripventory.sights.infrastructure.jdbc.JdbcReplacedPlaceMerge
import io.tripventory.sights.infrastructure.jdbc.CatalogueIdentityHealthIndicator
import io.tripventory.sights.infrastructure.jdbc.CatalogueIdentitySteadyHealthIndicator
import io.tripventory.sync.application.SyncMutationCommand
import io.tripventory.sync.application.SyncMutationService
import io.tripventory.sync.application.SyncWantMutationPayload
import io.tripventory.testing.SharedPostgisContainer
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.domain.VisitDatePrecision
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.boot.health.contributor.Status
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import org.testcontainers.junit.jupiter.Testcontainers
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.LocalDate
import java.util.UUID

/** An approved catalogue-only cutover refuses old user evidence and preserves all kept history. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(
    classes = [TripventoryApplication::class],
    properties = ["tripventory.catalogue.identity-cutover-approved=true"],
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
)
@ActiveProfiles("local")
class ReplacedPlaceMergeIntegrationTest {
    @LocalServerPort private var port: Int = 0
    private val healthHttp = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
    private val healthJson = ObjectMapper()
    private fun assertHealth(path: String, expected: Int, status: String) {
        val response = healthHttp.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/actuator/health/$path"))
                .timeout(Duration.ofSeconds(8)).GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(expected, response.statusCode())
        // No component names, row counts, exceptions, credentials or other details.
        assertEquals(healthJson.readTree("""{"status":"$status"}"""), healthJson.readTree(response.body()))
    }
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var catalogueIdentity: CatalogueIdentityHealthIndicator
    @Autowired private lateinit var transactionManager: PlatformTransactionManager
    @Autowired private lateinit var visits: VisitEpisodeService
    @Autowired private lateinit var curatedSync: CuratedSightCatalogSyncService
    @Autowired private lateinit var importer: UnescoCatalogImporter
    @Autowired private lateinit var achievementSync: AttractionAchievementCatalogSyncService
    @Autowired private lateinit var setSync: UnescoWorldSetSync
    @Autowired private lateinit var explore: ExploreService
    @Autowired private lateinit var sync: SyncMutationService
    @Autowired private lateinit var collections: CollectionService
    @Autowired private lateinit var pages: EntityDetailController
    @Autowired private lateinit var sights: SightCatalogRepository

    private val kept = UnescoCatalogLoader.entityId("438")
    private val old = CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:great-wall")

    private fun start() {
        curatedSync.syncCatalog()
        importer.importCatalog()
        achievementSync.sync()
        setSync.sync()
    }

    private fun count(sql: String, vararg args: Any?): Int = jdbc.queryForObject(sql, Int::class.java, *args)!!

    /** The two records as an older version kept them. */
    private fun splitAgain() {
        jdbc.update("DELETE FROM catalogue_identity_cutover")
        jdbc.update("UPDATE geo_entity SET lifecycle_status = 'ACTIVE', canonical_entity_id = NULL WHERE id = ?", old)
        jdbc.update("INSERT INTO place_detail(geo_entity_id, entity_type, category_code) VALUES (?, 'ATTRACTION', 'LANDMARK') ON CONFLICT DO NOTHING", old)
        jdbc.update("UPDATE geo_entity_external_id SET geo_entity_id = ? WHERE source_code = 'TRIPVENTORY_CURATED_SIGHT' AND external_id = 'great-wall'", old)
        jdbc.update("UPDATE geo_entity_name SET geo_entity_id = ? WHERE geo_entity_id = ? AND source_code = 'TRIPVENTORY_CURATED_SIGHT'", old, kept)
        jdbc.update("UPDATE geo_entity_name SET is_preferred_name = TRUE WHERE geo_entity_id = ?", kept)
        jdbc.update("UPDATE geo_entity_geometry SET geo_entity_id = ? WHERE geo_entity_id = ? AND source_code = 'TRIPVENTORY_CURATED_SIGHT'", old, kept)
        jdbc.update("UPDATE geo_entity_relationship SET child_geo_entity_id = ? WHERE child_geo_entity_id = ? AND source_code = 'TRIPVENTORY_CURATED_SIGHT'", old, kept)
        jdbc.update("UPDATE sight_catalog_entry SET geo_entity_id = ? WHERE geo_entity_id = ? AND slug = 'great-wall'", old, kept)
        jdbc.update("""UPDATE collection_member SET geo_entity_id = ? WHERE geo_entity_id = ?
                       AND collection_id <> (SELECT id FROM collection WHERE system_code = 'WORLD_UNESCO')""", old, kept)
        jdbc.update("INSERT INTO attraction_achievement SELECT ?, parent_entity_type, slug, published, tier, latitude, longitude FROM attraction_achievement WHERE parent_geo_entity_id = ?", old, kept)
        jdbc.update("""INSERT INTO attraction_achievement_text(parent_geo_entity_id, slug, language_tag, title, criterion)
                       SELECT ?, slug, language_tag, title, criterion FROM attraction_achievement_text WHERE parent_geo_entity_id = ?""", old, kept)
    }

    private fun user(): UUID = UUID.randomUUID().also { jdbc.update("INSERT INTO app_user(id) VALUES (?)", it) }

    private fun visit(user: UUID, place: UUID, day: String, stay: UUID?, notes: String): UUID {
        val activity = UUID.randomUUID()
        jdbc.update("INSERT INTO activity(id, user_id, activity_type, status) VALUES (?, ?, 'VISIT', 'COMPLETED')", activity, user)
        val id = UUID.randomUUID()
        jdbc.update(
            """INSERT INTO visit_episode(id, user_id, activity_id, geo_entity_id, date_precision, starts_on, ends_on, stay_group_id, source, notes)
               VALUES (?, ?, ?, ?, 'EXACT_DAY', ?, ?, ?, 'MANUAL_USER', ?)""",
            id, user, activity, place, LocalDate.parse(day), LocalDate.parse(day), stay, notes,
        )
        return id
    }

    private fun wish(user: UUID, place: UUID, at: String) {
        jdbc.update("INSERT INTO place_want_episode(id, user_id, geo_entity_id, wanted_at) VALUES (?, ?, ?, ?::timestamptz)", UUID.randomUUID(), user, place, at)
        jdbc.update("INSERT INTO place_want_revision(user_id, geo_entity_id, revision) VALUES (?, ?, 3)", user, place)
    }

    @Test
    @Transactional
    fun `catalogue health is status only and reads the committed activation receipt`() {
        assertEquals(Status.UP, catalogueIdentity.health().status)
        assertTrue(catalogueIdentity.health().details.isEmpty())
        assertHealth("catalogueIdentity", 200, "UP")
        assertHealth("readiness", 200, "UP")
        // The temporary approved candidate is ready to activate, but cannot admit ordinary rollouts.
        assertHealth("catalogueIdentitySteady", 503, "DOWN")
        val steady = CatalogueIdentitySteadyHealthIndicator(catalogueIdentity, approved = false)
        assertEquals(Status.UP, steady.health().status)
        assertTrue(steady.health().details.isEmpty())
        // The outer test transaction simulates an unfinished mutation; the receipt
        // endpoint's independent transaction sees the real committed activation.
        jdbc.update("DELETE FROM catalogue_identity_cutover")
        assertEquals(0, count("SELECT count(*)::int FROM catalogue_identity_cutover"))
        assertEquals(Status.UP, catalogueIdentity.health().status)
        // A new process has not completed the startup application runners yet.
        val notReady = CatalogueIdentityHealthIndicator(jdbc, transactionManager)
        assertEquals(Status.DOWN, notReady.health().status)
        assertTrue(notReady.health().details.isEmpty())
    }

    @Test
    fun `catalogue health refuses a missing committed receipt even after startup`() {
        // This class has its own synthetic PostGIS database and runs sequentially.
        val edition = "unesco-primary-v1"
        val activated = checkNotNull(jdbc.queryForObject(
            "SELECT activated_at::text FROM catalogue_identity_cutover WHERE edition = ?", String::class.java, edition,
        ))
        try {
            assertEquals(1, jdbc.update("DELETE FROM catalogue_identity_cutover WHERE edition = ?", edition))
            // No test-managed transaction: the deletion is genuinely committed.
            val unavailable = catalogueIdentity.health()
            assertEquals(Status.DOWN, unavailable.status)
            assertTrue(unavailable.details.isEmpty())
            assertHealth("catalogueIdentity", 503, "DOWN")
            assertHealth("readiness", 503, "DOWN")
            assertHealth("catalogueIdentitySteady", 503, "DOWN")
            assertEquals(Status.DOWN, CatalogueIdentitySteadyHealthIndicator(catalogueIdentity, approved = false).health().status)
        } finally {
            jdbc.update("INSERT INTO catalogue_identity_cutover(edition, activated_at) VALUES (?, ?::timestamptz) ON CONFLICT DO NOTHING",
                edition, activated)
        }
        assertEquals(Status.UP, catalogueIdentity.health().status)
        assertHealth("catalogueIdentity", 200, "UP")
        assertHealth("readiness", 200, "UP")
        // The temporary approved candidate is ready to activate, but cannot admit ordinary rollouts.
        assertHealth("catalogueIdentitySteady", 503, "DOWN")
        val steady = CatalogueIdentitySteadyHealthIndicator(catalogueIdentity, approved = false)
        assertEquals(Status.UP, steady.health().status)
        assertTrue(steady.health().details.isEmpty())
    }

    @Test
    @Transactional
    fun `existing old user evidence blocks without changing either identity or history`() {
        splitAgain()
        val who = user()
        val stay = UUID.randomUUID()
        val oldVisit = visit(who, old, "2019-05-01", stay, "old")
        val keptVisit = visit(who, kept, "2019-05-01", stay, "kept")
        wish(who, old, "2018-01-01T00:00:00Z")
        wish(who, kept, "2020-01-01T00:00:00Z")
        val beforeVisits = jdbc.queryForList("SELECT * FROM visit_episode WHERE user_id = ? ORDER BY id", who)
        val beforeWishes = jdbc.queryForList("SELECT * FROM place_want_episode WHERE user_id = ? ORDER BY id", who)
        assertThrows(IllegalStateException::class.java) { curatedSync.syncCatalog() }
        assertEquals(beforeVisits, jdbc.queryForList("SELECT * FROM visit_episode WHERE user_id = ? ORDER BY id", who))
        assertEquals(beforeWishes, jdbc.queryForList("SELECT * FROM place_want_episode WHERE user_id = ? ORDER BY id", who))
        assertEquals(setOf(oldVisit, keptVisit), beforeVisits.map { it["id"] }.toSet())
        assertEquals("ACTIVE", jdbc.queryForObject("SELECT lifecycle_status FROM geo_entity WHERE id = ?", String::class.java, old))
        assertEquals(0, count("SELECT count(*)::int FROM catalogue_identity_cutover"))
    }

    @Test
    @Transactional
    fun `catalogue cutover preserves every existing kept user row and creates an alias`() {
        splitAgain()
        val who = user()
        visit(who, kept, "2019-05-01", UUID.randomUUID(), "kept")
        wish(who, kept, "2020-01-01T00:00:00Z")
        val album = UUID.randomUUID()
        jdbc.update("INSERT INTO collection(id, owner_user_id, name, collection_kind) VALUES (?, ?, 'Mine', 'USER_COLLECTION')", album, who)
        jdbc.update("INSERT INTO collection_member(id, collection_id, geo_entity_id) VALUES (?, ?, ?)", UUID.randomUUID(), album, kept)
        jdbc.update("INSERT INTO attraction_achievement_confirmation(id, user_id, parent_geo_entity_id, slug, observed_on) VALUES (?, ?, ?, 'mutianyu', '2019-05-01')", UUID.randomUUID(), who, kept)
        jdbc.update("INSERT INTO auto_visit_suppression(user_id, geo_entity_id, suppression_revision, reason) VALUES (?, ?, 7, 'USER_RESET')", who, kept)
        val queries = listOf(
            "SELECT * FROM visit_episode WHERE user_id = ? ORDER BY id" to who,
            "SELECT * FROM place_want_episode WHERE user_id = ? ORDER BY id" to who,
            "SELECT * FROM place_want_revision WHERE user_id = ?" to who,
            "SELECT * FROM attraction_achievement_confirmation WHERE user_id = ?" to who,
            "SELECT * FROM auto_visit_suppression WHERE user_id = ?" to who,
            "SELECT * FROM collection_member WHERE collection_id = ?" to album,
            "SELECT * FROM collection WHERE id = ?" to album,
        )
        val before = queries.map { (sql, id) -> jdbc.queryForList(sql, id) }
        repeat(2) { start() }
        assertEquals(before, queries.map { (sql, id) -> jdbc.queryForList(sql, id) })
        assertEquals("MERGED $kept", jdbc.queryForObject("SELECT lifecycle_status || ' ' || canonical_entity_id FROM geo_entity WHERE id = ?", String::class.java, old))
        assertEquals(1, count("SELECT count(*)::int FROM catalogue_identity_cutover"))
        val wall = sights.findCatalogItems(who, "WORLD_ICONS_250", LanguagePreferences.fromAcceptLanguage("en")).single { it.rank == 9 }
        assertEquals(kept.toString(), wall.geoEntityId)
        assertTrue(wall.visited && "WORLD_UNESCO" in wall.worldSetCodes)
        assertTrue(sights.unescoEditionAvailable())
        assertEquals(1, count("SELECT count(*)::int FROM geo_entity_geometry WHERE geo_entity_id = ? AND geometry_role = 'PRIMARY'", kept))
    }

    @Test
    @Transactional
    fun `a reviewed achievement succession moves to the kept place and an unknown one blocks`() {
        val slug = "galapagos-santa-cruz"
        val oldIslands = CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:$slug")
        val islands = CuratedSightCatalogLoader.currentId(oldIslands)
        fun edges(place: UUID) = jdbc.queryForList(
            "SELECT previous_slug FROM attraction_achievement_successor WHERE previous_parent_id = ? AND successor_parent_id = ? ORDER BY 1",
            String::class.java, place, place)
        val reviewed = listOf("giant-tortoise", "sea-lion-snorkel", "tortuga-bay")
        assertEquals(reviewed, edges(islands))
        jdbc.update("DELETE FROM catalogue_identity_cutover")
        jdbc.update("UPDATE geo_entity SET lifecycle_status = 'ACTIVE', canonical_entity_id = NULL WHERE id = ?", oldIslands)
        jdbc.update("UPDATE geo_entity_external_id SET geo_entity_id = ? WHERE source_code = 'TRIPVENTORY_CURATED_SIGHT' AND external_id = ?", oldIslands, slug)
        jdbc.update("UPDATE attraction_achievement_successor SET previous_parent_id = ?, successor_parent_id = ? WHERE previous_parent_id = ?", oldIslands, oldIslands, islands)
        start()
        assertEquals(reviewed, edges(islands))
        assertEquals(emptyList<String>(), edges(oldIslands))

        jdbc.update("DELETE FROM catalogue_identity_cutover")
        jdbc.update("INSERT INTO attraction_achievement_successor VALUES (?, 'unknown-one', ?, 'unknown-two')", oldIslands, oldIslands)
        val error = assertThrows(IllegalStateException::class.java) { curatedSync.syncCatalog() }
        assertTrue(error.message.orEmpty().contains("unreviewed old achievement succession"))
        assertEquals(listOf("unknown-one"), edges(oldIslands))
    }

    @Test
    @Transactional
    fun `new opaque reference table blocks before catalogue rows change`() {
        splitAgain()
        jdbc.execute("CREATE TABLE cutover_future_reference (payload jsonb)")
        jdbc.update("INSERT INTO cutover_future_reference VALUES (?::jsonb)", "{\"place\":\"${old.toString().replace("-", "")}\"}")
        assertThrows(IllegalStateException::class.java) { curatedSync.syncCatalog() }
        assertEquals(1, count("SELECT count(*)::int FROM cutover_future_reference"))
        assertEquals(0, count("SELECT count(*)::int FROM catalogue_identity_cutover"))
    }

    @Test
    @Transactional
    fun `existing public catalogue is not admitted without explicit approval`() {
        splitAgain()
        assertThrows(IllegalStateException::class.java) { JdbcReplacedPlaceMerge(jdbc, false).prepare() }
        assertEquals("ACTIVE", jdbc.queryForObject("SELECT lifecycle_status FROM geo_entity WHERE id = ?", String::class.java, old))
        assertEquals(0, count("SELECT count(*)::int FROM catalogue_identity_cutover"))
    }

    @Test
    @Transactional
    fun `a removed personal collection reference also blocks the cutover`() {
        splitAgain()
        val who = user()
        val album = UUID.randomUUID()
        jdbc.update("INSERT INTO collection(id, owner_user_id, name, collection_kind) VALUES (?, ?, 'Mine', 'USER_COLLECTION')", album, who)
        jdbc.update("INSERT INTO collection_member(id, collection_id, geo_entity_id, removed_at) VALUES (?, ?, ?, now())", UUID.randomUUID(), album, old)
        val before = jdbc.queryForList("SELECT * FROM collection_member WHERE collection_id = ?", album)
        assertThrows(IllegalStateException::class.java) { curatedSync.syncCatalog() }
        assertEquals(before, jdbc.queryForList("SELECT * FROM collection_member WHERE collection_id = ?", album))
        assertEquals(0, count("SELECT count(*)::int FROM catalogue_identity_cutover"))
    }

    @Test
    @Transactional
    fun `unreviewable binary reference storage blocks without inspecting content`() {
        splitAgain()
        jdbc.execute("CREATE TABLE cutover_future_binary (payload bytea)")
        jdbc.update("INSERT INTO cutover_future_binary VALUES (decode('01', 'hex'))")
        assertThrows(IllegalStateException::class.java) { curatedSync.syncCatalog() }
        assertEquals(1, count("SELECT count(*)::int FROM cutover_future_binary"))
        assertEquals(0, count("SELECT count(*)::int FROM catalogue_identity_cutover"))
    }

    @Test
    @Transactional
    fun `an unreviewed sight catalogue with the same slug is never deleted`() {
        splitAgain()
        val catalogue = UUID.randomUUID()
        val entry = UUID.randomUUID()
        jdbc.update("INSERT INTO sight_collection(id, collection_code, name_key, description_key) VALUES (?, 'OPERATOR_TEST', 'name', 'description')", catalogue)
        jdbc.update("INSERT INTO sight_catalog_entry(id, collection_id, geo_entity_id, slug, rank, category_code) VALUES (?, ?, ?, 'great-wall', 1, 'LANDMARK')", entry, catalogue, old)
        val before = jdbc.queryForList("SELECT * FROM sight_catalog_entry WHERE id = ?", entry)
        val error = assertThrows(IllegalStateException::class.java) { curatedSync.syncCatalog() }
        assertTrue(error.message.orEmpty().contains("unreviewed sight catalogue"))
        assertEquals(before, jdbc.queryForList("SELECT * FROM sight_catalog_entry WHERE id = ?", entry))
        assertEquals(0, count("SELECT count(*)::int FROM catalogue_identity_cutover"))
    }

    @Test
    @Transactional
    fun `an outgoing old edge cannot be mistaken for reviewed territory ownership`() {
        splitAgain()
        val id = UUID.randomUUID()
        jdbc.update("INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, 'LOCATED_IN', 'TRIPVENTORY_CURATED_SIGHT')", id, old, kept)
        val before = jdbc.queryForList("SELECT * FROM geo_entity_relationship WHERE id = ?", id)
        val error = assertThrows(IllegalStateException::class.java) { curatedSync.syncCatalog() }
        assertTrue(error.message.orEmpty().contains("relationship parent"))
        assertEquals(before, jdbc.queryForList("SELECT * FROM geo_entity_relationship WHERE id = ?", id))
    }

    @Test
    @Transactional
    fun `an attraction parent cannot be mistaken for a reviewed territory`() {
        splitAgain()
        val id = UUID.randomUUID()
        jdbc.update("INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, 'LOCATED_IN', 'TRIPVENTORY_CURATED_SIGHT')", id, kept, old)
        val before = jdbc.queryForList("SELECT * FROM geo_entity_relationship WHERE id = ?", id)
        val error = assertThrows(IllegalStateException::class.java) { curatedSync.syncCatalog() }
        assertTrue(error.message.orEmpty().contains("unreviewed incoming old relationship"))
        assertEquals(before, jdbc.queryForList("SELECT * FROM geo_entity_relationship WHERE id = ?", id))
    }

    @Test
    @Transactional
    fun `non-primary curated geometry is not automatically removed`() {
        splitAgain()
        val id = UUID.randomUUID()
        jdbc.update("INSERT INTO geo_entity_geometry(id, geo_entity_id, geometry_role, geom, source_code) VALUES (?, ?, 'COMPONENT_POINT', ST_SetSRID(ST_Point(1, 2), 4326), 'TRIPVENTORY_CURATED_SIGHT')", id, old)
        val error = assertThrows(IllegalStateException::class.java) { curatedSync.syncCatalog() }
        assertTrue(error.message.orEmpty().contains("non-primary curated geometry"))
        assertEquals(1, count("SELECT count(*)::int FROM geo_entity_geometry WHERE id = ?", id))
    }

    @Test
    @Transactional
    fun `an unreviewed schema without a foreign key blocks instead of silently hiding references`() {
        splitAgain()
        jdbc.execute("CREATE SCHEMA cutover_unreviewed")
        jdbc.execute("CREATE TABLE cutover_unreviewed.opaque_reference (place_id uuid)")
        jdbc.update("INSERT INTO cutover_unreviewed.opaque_reference VALUES (?)", old)
        val error = assertThrows(IllegalStateException::class.java) { curatedSync.syncCatalog() }
        assertTrue(error.message.orEmpty().contains("unreviewed application storage"))
        assertEquals(1, count("SELECT count(*)::int FROM cutover_unreviewed.opaque_reference"))
        assertEquals(0, count("SELECT count(*)::int FROM catalogue_identity_cutover"))
    }

    @Test
    @Transactional
    fun `a stored materialized projection outside the scanner also blocks`() {
        splitAgain()
        jdbc.execute("CREATE MATERIALIZED VIEW cutover_stored_projection AS SELECT id FROM geo_entity")
        val error = assertThrows(IllegalStateException::class.java) { curatedSync.syncCatalog() }
        assertTrue(error.message.orEmpty().contains("unreviewed application storage"))
        assertEquals(1, count("SELECT count(*)::int FROM cutover_stored_projection WHERE id = ?", old))
        assertEquals(0, count("SELECT count(*)::int FROM catalogue_identity_cutover"))
    }

    @Test
    @Transactional
    fun `a real database rollback restores catalogue rows removed during preparation`() {
        splitAgain()
        val queries = listOf(
            "SELECT * FROM sight_catalog_entry WHERE geo_entity_id = ? ORDER BY id",
            "SELECT * FROM collection_member WHERE geo_entity_id = ? ORDER BY id",
            "SELECT * FROM geo_entity_name WHERE geo_entity_id = ? ORDER BY id",
            "SELECT id, geo_entity_id, geometry_role, ST_AsEWKT(geom) AS geometry, source_code, created_at FROM geo_entity_geometry WHERE geo_entity_id = ? ORDER BY id",
            "SELECT * FROM geo_entity_relationship WHERE child_geo_entity_id = ? ORDER BY id",
        )
        val before = queries.map { jdbc.queryForList(it, old) }
        assertTrue(before.all { it.isNotEmpty() })
        // The outer test transaction owns the synthetic pre-cutover fixture.
        // Force a genuine JDBC savepoint rollback after the actual destructive-public
        // preparation, not merely a caught exception in the same transaction.
        val isolated = TransactionTemplate(transactionManager).apply {
            propagationBehavior = TransactionDefinition.PROPAGATION_NESTED
        }
        val failure = assertThrows(IllegalStateException::class.java) {
            isolated.executeWithoutResult {
                checkNotNull(JdbcReplacedPlaceMerge(jdbc, true).prepare())
                assertTrue(queries.all { jdbc.queryForList(it, old).isEmpty() })
                error("synthetic failure after public preparation")
            }
        }
        assertEquals("synthetic failure after public preparation", failure.message)
        assertEquals(before, queries.map { jdbc.queryForList(it, old) })
        assertEquals("ACTIVE", jdbc.queryForObject("SELECT lifecycle_status FROM geo_entity WHERE id = ?", String::class.java, old))
        assertEquals(0, count("SELECT count(*)::int FROM catalogue_identity_cutover"))
    }

    @Test
    @Transactional
    fun `a visit from an app that still knows the old id reaches the place`() {
        val visit = visits.create(user(), CreateVisitCommand(old, VisitDatePrecision.UNKNOWN))
        assertEquals(kept, visit.geoEntityId)
    }

    @Test
    @Transactional
    fun `a page opened with the old id is answered with the id it asked for`() {
        val page = pages.get(old, "en")
        assertEquals(old.toString(), page.id)
        assertEquals(kept.toString(), page.replacedBy)
        assertEquals("Great Wall of China", page.name)
    }

    @Test
    @Transactional
    fun `a wish with the old id is kept, directly and from the offline queue`() {
        val direct = user()
        val wish = WantMutationDto(UUID.randomUUID().toString(), "0", WantAction.SET)
        val first = explore.mutate(direct, old, wish)
        assertEquals(first.intentRevision, explore.mutate(direct, old, wish).intentRevision, "a retry changes nothing")
        val queued = user()
        sync.apply(queued, SyncMutationCommand(UUID.randomUUID(), "WANT_MUTATE", wantMutation = SyncWantMutationPayload(old, "0", WantAction.SET, null, null, "2026-12-30T10:00:00Z")))
        for (who in listOf(direct, queued)) {
            assertEquals(1, count("SELECT count(*)::int FROM place_want_episode WHERE user_id = ? AND geo_entity_id = ? AND closed_at IS NULL", who, kept))
        }
    }

    @Test
    @Transactional
    fun `an own collection accepts and releases a place by its old id`() {
        val who = user()
        val album = UUID.randomUUID()
        jdbc.update("INSERT INTO collection(id, owner_user_id, name, collection_kind) VALUES (?, ?, 'Synthetic', 'USER_COLLECTION')", album, who)
        collections.addMember(who, album, old)
        assertEquals(1, count("SELECT count(*)::int FROM collection_member WHERE collection_id = ? AND geo_entity_id = ? AND removed_at IS NULL", album, kept))
        collections.removeMember(who, album, old)
        assertEquals(0, count("SELECT count(*)::int FROM collection_member WHERE collection_id = ? AND removed_at IS NULL", album))
    }

    @Test
    @Transactional
    fun `retired system set is removed in the admitted first cutover only`() {
        jdbc.update("DELETE FROM catalogue_identity_cutover")
        val code = "WORLD_WATERFALLS_CAVES_DESERTS"
        jdbc.update("INSERT INTO sight_collection SELECT (jsonb_populate_record(s, jsonb_build_object('id', gen_random_uuid(), 'collection_code', ?::text))).* FROM sight_collection s WHERE collection_code = 'WORLD_CAVES'", code)
        jdbc.update("INSERT INTO collection SELECT (jsonb_populate_record(c, jsonb_build_object('id', gen_random_uuid(), 'system_code', ?::text))).* FROM collection c WHERE system_code = 'WORLD_CAVES'", code)
        curatedSync.syncCatalog()
        assertEquals(0, count("SELECT (SELECT count(*) FROM sight_collection WHERE collection_code = ?)::int + (SELECT count(*) FROM collection WHERE system_code = ?)::int", code, code))
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_replaced_place_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
