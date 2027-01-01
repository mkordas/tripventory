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
import io.tripventory.sync.application.SyncMutationCommand
import io.tripventory.sync.application.SyncMutationService
import io.tripventory.sync.application.SyncWantMutationPayload
import io.tripventory.testing.SharedPostgisContainer
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.domain.VisitDatePrecision
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.annotation.Transactional
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.LocalDate
import java.util.UUID

/** A place that had two records becomes one, and a traveller who used both keeps everything. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
class ReplacedPlaceMergeIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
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
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'ATTRACTION', 'Great Wall of China')", old)
        jdbc.update("INSERT INTO place_detail(geo_entity_id, entity_type, category_code) VALUES (?, 'ATTRACTION', 'LANDMARK')", old)
        jdbc.update("UPDATE geo_entity_external_id SET geo_entity_id = ? WHERE source_code = 'TRIPVENTORY_CURATED_SIGHT' AND external_id = 'great-wall'", old)
        jdbc.update("UPDATE geo_entity_name SET geo_entity_id = ? WHERE geo_entity_id = ? AND source_code = 'TRIPVENTORY_CURATED_SIGHT'", old, kept)
        jdbc.update("UPDATE geo_entity_name SET is_preferred_name = TRUE WHERE geo_entity_id = ?", kept)
        jdbc.update("UPDATE geo_entity_geometry SET geo_entity_id = ? WHERE geo_entity_id = ? AND source_code = 'TRIPVENTORY_CURATED_SIGHT'", old, kept)
        jdbc.update("UPDATE geo_entity_relationship SET child_geo_entity_id = ? WHERE child_geo_entity_id = ?", old, kept)
        jdbc.update("UPDATE sight_catalog_entry SET geo_entity_id = ? WHERE geo_entity_id = ? AND slug = 'great-wall'", old, kept)
        jdbc.update("""UPDATE collection_member SET geo_entity_id = ? WHERE geo_entity_id = ?
                       AND collection_id <> (SELECT id FROM collection WHERE system_code = 'WORLD_UNESCO')""", old, kept)
        jdbc.update("INSERT INTO attraction_achievement SELECT ?, parent_entity_type, slug, published, tier, latitude, longitude FROM attraction_achievement WHERE parent_geo_entity_id = ?", old, kept)
        jdbc.update("""INSERT INTO attraction_achievement_text(parent_geo_entity_id, slug, language_tag, title, criterion)
                       SELECT ?, slug, language_tag, title, criterion FROM attraction_achievement_text WHERE parent_geo_entity_id = ?""", old, kept)
        jdbc.update("DELETE FROM attraction_achievement WHERE parent_geo_entity_id = ?", kept)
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
    fun `a traveller with history on both records keeps all of it on the UNESCO record`() {
        splitAgain()
        val user = user()
        val stay = UUID.randomUUID()
        val made = listOf(visit(user, old, "2019-05-01", stay, "a"), visit(user, kept, "2019-05-01", stay, "b"), visit(user, old, "2023-07-09", null, "c"))
        wish(user, old, "2018-01-01T00:00:00Z")
        wish(user, kept, "2020-01-01T00:00:00Z")
        jdbc.update("INSERT INTO attraction_achievement_confirmation(id, user_id, parent_geo_entity_id, slug, observed_on) VALUES (?, ?, ?, 'mutianyu', '2019-05-01')", UUID.randomUUID(), user, old)
        for ((place, revision) in listOf(old to 7, kept to 2)) {
            jdbc.update("INSERT INTO auto_visit_suppression(user_id, geo_entity_id, suppression_revision, reason) VALUES (?, ?, ?, 'USER_RESET')", user, place, revision)
        }
        val album = UUID.randomUUID()
        jdbc.update("INSERT INTO collection(id, owner_user_id, name, collection_kind) VALUES (?, ?, 'Mine', 'USER_COLLECTION')", album, user)
        for (place in listOf(old, kept)) jdbc.update("INSERT INTO collection_member(id, collection_id, geo_entity_id) VALUES (?, ?, ?)", UUID.randomUUID(), album, place)

        repeat(2) { start() } // a second start changes nothing

        val after = jdbc.queryForList("SELECT id, geo_entity_id, starts_on::text AS day, notes FROM visit_episode WHERE user_id = ? ORDER BY notes", user)
        assertEquals(made.toSet(), after.map { it["id"] }.toSet())
        assertEquals(listOf("a 2019-05-01", "b 2019-05-01", "c 2023-07-09"), after.map { "${it["notes"]} ${it["day"]}" })
        assertEquals(setOf<Any?>(kept), after.map { it["geo_entity_id"] }.toSet())
        assertEquals(2, count("SELECT count(*)::int FROM place_want_episode WHERE user_id = ? AND geo_entity_id = ?", user, kept))
        assertEquals("2018", jdbc.queryForObject("SELECT to_char(wanted_at, 'YYYY') FROM place_want_episode WHERE user_id = ? AND closed_at IS NULL", String::class.java, user))
        assertEquals(6, count("SELECT revision::int FROM place_want_revision WHERE user_id = ?", user))
        assertEquals(1, count("SELECT count(*)::int FROM effective_attraction_achievement_confirmation WHERE user_id = ? AND parent_geo_entity_id = ?", user, kept))
        assertEquals(7, count("SELECT suppression_revision::int FROM auto_visit_suppression WHERE user_id = ? AND geo_entity_id = ?", user, kept))
        assertEquals(1, count("SELECT count(*)::int FROM collection_member WHERE collection_id = ? AND geo_entity_id = ? AND removed_at IS NULL", album, kept))

        assertNothingPointsAtTheOldRecord()
        val slugMember = CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SET_MEMBER:WORLD_ICONS_250:great-wall")
        assertEquals(0, count("SELECT count(*)::int FROM collection_member WHERE id = ?", slugMember), "an older version needs this id to start again")
        val wall = sights.findCatalogItems(user, "WORLD_ICONS_250", LanguagePreferences.fromAcceptLanguage("en")).single { it.rank == 9 }
        assertEquals(kept.toString(), wall.geoEntityId)
        assertEquals("Great Wall of China", wall.name)
        assertTrue(wall.visited && "WORLD_UNESCO" in wall.worldSetCodes)
        assertTrue(sights.unescoEditionAvailable())
        assertEquals(1, count("SELECT count(*)::int FROM geo_entity_geometry WHERE geo_entity_id = ? AND geometry_role = 'PRIMARY'", kept))
        assertEquals(1, count("SELECT count(*)::int FROM geo_entity_name WHERE geo_entity_id = ? AND language_tag = 'en' AND is_preferred_name", kept))
    }

    /** Every table that can hold a place, so a table added later cannot be forgotten. */
    private fun assertNothingPointsAtTheOldRecord() {
        val columns = jdbc.query(
            """SELECT c.conrelid::regclass::text, a.attname FROM pg_constraint c JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = c.conkey[1]
                WHERE c.contype = 'f' AND c.confrelid = 'geo_entity'::regclass""", { rs, _ -> rs.getString(1) to rs.getString(2) },
        )
        assertTrue(columns.size > 25)
        for ((table, column) in columns) if (table != "place_detail") assertEquals(0, count("SELECT count(*)::int FROM $table WHERE $column = ?", old), "$table.$column")
        assertEquals("MERGED $kept", jdbc.queryForObject("SELECT lifecycle_status || ' ' || canonical_entity_id FROM geo_entity WHERE id = ?", String::class.java, old))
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
    fun `the retired set does not stay after a rollback`() {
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
