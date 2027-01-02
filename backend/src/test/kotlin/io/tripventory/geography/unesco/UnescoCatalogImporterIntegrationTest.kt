package io.tripventory.geography.unesco

import io.tripventory.sights.application.CuratedSightCatalogLoader
import io.tripventory.backend.TripventoryApplication
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertThrows
import org.springframework.transaction.annotation.Transactional
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.util.UUID

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], properties = ["tripventory.catalogue.identity-cutover-approved=true"])
@ActiveProfiles("local")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class UnescoCatalogImporterIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var importer: UnescoCatalogImporter
    @Autowired private lateinit var loader: UnescoCatalogLoader
    @Autowired private lateinit var setSync: UnescoWorldSetSync
    @Autowired private lateinit var curatedSync: io.tripventory.sights.application.CuratedSightCatalogSyncService
    @Autowired private lateinit var sightRepository: io.tripventory.sights.application.SightCatalogRepository

    private data class StartupChecks(
        val mapping: Result<Unit>,
        val relatedProperties: Result<Unit>,
        val membership: Result<Pair<String, UUID>>,
    )

    private lateinit var startup: StartupChecks

    @BeforeAll
    fun captureStartupContracts() {
        // Both ApplicationRunners have completed; no test has changed the catalogue yet.
        // Both mapping and membership inspect the same immutable startup WORLD_UNESCO
        // response for an empty user. Read it once; keep independent named assertions.
        val worldUnesco by lazy {
            runCatching {
                sightRepository.findCatalogItems(
                    UUID.randomUUID(), "WORLD_UNESCO", io.tripventory.geography.api.LanguagePreferences.fromAcceptLanguage("en"),
                )
            }
        }
        // Keep the result of each probe so failures are attributed to the named test.
        startup = StartupChecks(
            mapping = runCatching { assertStartupMapping { worldUnesco.getOrThrow() } },
            relatedProperties = runCatching(::assertStartupRelatedProperties),
            membership = runCatching { readStartupMembership { worldUnesco.getOrThrow() } },
        )
    }

    private fun count(sql: String, vararg args: Any): Int = jdbc.queryForObject(sql, Int::class.java, *args) ?: 0

    @Test
    fun `import is idempotent, keeps serial places as one entity and never merges`() {
        val first = importer.importCatalog()
        val entitiesAfterFirst = count("SELECT COUNT(*)::int FROM geo_entity WHERE entity_type = 'ATTRACTION'")
        val second = importer.importCatalog()
        assertEquals(entitiesAfterFirst, count("SELECT COUNT(*)::int FROM geo_entity WHERE entity_type = 'ATTRACTION'"))
        assertEquals(0, second.createdEntities)
        assertEquals(0, first.unresolvedCountryLinks, "every UNESCO country code must resolve to a territorial unit")
        assertEquals(loader.sites.size, count("SELECT COUNT(*)::int FROM place_detail WHERE unesco_ref IS NOT NULL"))
        assertEquals(first.componentPoints, count("SELECT COUNT(*)::int FROM geo_entity_geometry WHERE geometry_role = 'COMPONENT_POINT' AND source_code = 'UNESCO_WHC'"))
        assertEquals(0, count("SELECT COUNT(*)::int FROM geo_entity_relationship WHERE source_code = 'UNESCO_WHC' AND relationship_type = 'WITHIN_CITY_BOUNDARY'"))

        val serial = loader.sites.first { it.components.size > 1 }
        val serialId = UnescoCatalogLoader.entityId(serial.unescoRef)
        assertEquals(serial.components.size, count("SELECT COUNT(*)::int FROM geo_entity_geometry WHERE geo_entity_id = ? AND geometry_role = 'COMPONENT_POINT'", serialId))
        assertEquals(7, count("SELECT COUNT(*)::int FROM geo_entity_name WHERE geo_entity_id = ? AND source_code = 'UNESCO_WHC'", serialId))
        assertTrue(count("SELECT COUNT(*)::int FROM geo_entity_relationship WHERE child_geo_entity_id = ? AND relationship_type = 'LOCATED_IN'", serialId) >= 1)
    }

    @Test
    fun `an entity already carrying the UNESCO id is reused instead of duplicated`() {
        val site = loader.sites.first { it.unescoRef == "2" }
        // Detach the entity the startup import created, then simulate a pre-existing curated entity with this UNESCO id.
        jdbc.update("UPDATE place_detail SET unesco_ref = NULL WHERE unesco_ref = '2'")
        jdbc.update("DELETE FROM geo_entity_external_id WHERE source_code = 'UNESCO_WHC' AND external_id = '2'")
        val preexisting = UUID.randomUUID()
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'ATTRACTION', 'Existing Quito')", preexisting)
        jdbc.update("INSERT INTO place_detail(geo_entity_id, entity_type, category_code, unesco_ref) VALUES (?, 'ATTRACTION', 'LANDMARK', '2')", preexisting)
        importer.importCatalog()
        assertEquals(preexisting, jdbc.queryForObject("SELECT geo_entity_id FROM geo_entity_external_id WHERE source_code = 'UNESCO_WHC' AND external_id = ?", UUID::class.java, site.unescoRef))
        assertEquals(1, count("SELECT COUNT(*)::int FROM place_detail WHERE unesco_ref = '2'"))
        assertEquals(7, count("SELECT COUNT(*)::int FROM geo_entity_name WHERE geo_entity_id = ? AND source_code = 'UNESCO_WHC'", preexisting))
    }

    @Test
    fun `reviewed mapping makes the curated sight the UNESCO entity instead of a duplicate`() {
        startup.mapping.getOrThrow()
    }

    private fun assertStartupMapping(worldUnesco: () -> List<SightCatalogItemDto>) {
        // Colosseum (91) is a curated World Icons sight; the startup run linked it by the reviewed map.
        val colosseum = checkNotNull(jdbc.queryForObject("SELECT geo_entity_id FROM sight_catalog_entry WHERE slug = 'colosseum' LIMIT 1", UUID::class.java))
        assertEquals(colosseum, jdbc.queryForObject("SELECT geo_entity_id FROM geo_entity_external_id WHERE source_code = 'UNESCO_WHC' AND external_id = '91'", UUID::class.java))
        assertEquals("91", jdbc.queryForObject("SELECT unesco_ref FROM place_detail WHERE geo_entity_id = ?", String::class.java, colosseum))
        assertEquals(1, count("SELECT COUNT(*)::int FROM place_detail WHERE unesco_ref = '91'"))
        assertEquals(1, count("SELECT COUNT(*)::int FROM sight_catalog_entry e JOIN sight_collection c ON c.id = e.collection_id WHERE c.collection_code = 'WORLD_UNESCO' AND e.geo_entity_id = ?", colosseum))
        // A single-country sight (Taj Mahal, India only) reports one country even though two sources link it to India.
        val taj = checkNotNull(jdbc.queryForObject("SELECT geo_entity_id FROM sight_catalog_entry WHERE slug = 'taj-mahal' LIMIT 1", UUID::class.java))
        val items = worldUnesco()
        assertEquals(1, items.first { it.geoEntityId == taj.toString() }.countryCount)
        // The Colosseum keeps its curated Italy-only link even though UNESCO property 91 also lists the Holy See.
        assertEquals(1, items.first { it.geoEntityId == colosseum.toString() }.countryCount)
        assertTrue(items.any { it.countryCount > 1 }, "a transboundary property reports several countries")
        // The set has no row for the superseded standalone entity.
        assertEquals(0, count("SELECT COUNT(*)::int FROM sight_catalog_entry WHERE geo_entity_id = ?", UnescoCatalogLoader.entityId("91")))
    }

    @Test
    fun `the Great Wall is its UNESCO property and Iguazu only points at two`() {
        startup.relatedProperties.getOrThrow()
    }

    private fun assertStartupRelatedProperties() {
        val rows = sightRepository.findCatalogItems(UUID.randomUUID(), "WORLD_ICONS_250",
            io.tripventory.geography.api.LanguagePreferences.fromAcceptLanguage("en"))
        val wall = rows.single { it.rank == 9 }
        val falls = rows.single { it.rank == 6 }
        assertEquals(UnescoCatalogLoader.entityId("438").toString(), wall.geoEntityId)
        assertEquals("438", wall.unescoRef)
        assertEquals("CULTURAL", wall.unescoKind)
        assertTrue("WORLD_UNESCO" in wall.worldSetCodes && wall.relatedUnescoRefs.isEmpty())
        assertEquals(listOf("303", "355"), falls.relatedUnescoRefs)
        assertEquals("NATURAL", falls.relatedUnescoKind)
        assertEquals(null, falls.unescoRef)
        assertEquals(null, falls.unescoKind)
        assertTrue("WORLD_UNESCO" !in falls.worldSetCodes)
        val owners = jdbc.query("SELECT geo_entity_id FROM geo_entity_external_id WHERE source_code = 'UNESCO_WHC' AND external_id IN ('303', '355')",
            { rs, _ -> rs.getObject(1, UUID::class.java) })
        assertEquals(2, owners.toSet().size)
        assertTrue(owners.none { it.toString() == falls.geoEntityId })
        assertEquals(loader.sites.size, count(
            "SELECT COUNT(*)::int FROM sight_catalog_entry e JOIN sight_collection c ON c.id = e.collection_id " +
                "WHERE c.collection_code = 'WORLD_UNESCO' AND e.active"
        ))
        assertTrue(sightRepository.unescoEditionAvailable())
    }

    private fun curatedId(slug: String): UUID = jdbc.queryForObject(
        "SELECT geo_entity_id FROM geo_entity_external_id WHERE source_code = 'TRIPVENTORY_CURATED_SIGHT' AND external_id = ?",
        UUID::class.java, slug
    )!!

    @Test
    @Transactional
    fun `reviewed corrections reconcile legacy owners and keep Everest independent`() {
        val corrections = mapOf("yellowstone" to "28", "everglades" to "76", "serengeti" to "156",
            "kakadu" to "147", "virunga" to "63", "lalibela" to "18", "sagarmatha" to "120")
        val everest = curatedId("everest")
        assertEquals(listOf("120"), loader.relatedRefs("everest"))
        for ((slug, ref) in corrections) {
            val current = curatedId(slug)
            assertEquals(current, jdbc.queryForObject(
                "SELECT geo_entity_id FROM geo_entity_external_id WHERE source_code = 'UNESCO_WHC' AND external_id = ?",
                UUID::class.java, ref))
            jdbc.update("UPDATE place_detail SET unesco_ref = NULL WHERE geo_entity_id = ?", current)
            val legacy = if (ref == "120") everest else UnescoCatalogLoader.entityId(ref)
            if (ref != "120") {
                jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'ATTRACTION', ?) ON CONFLICT (id) DO UPDATE SET lifecycle_status = 'ACTIVE'", legacy, slug)
                jdbc.update("INSERT INTO place_detail(geo_entity_id, entity_type, category_code, unesco_ref) VALUES (?, 'ATTRACTION', 'LANDMARK', ?) ON CONFLICT (geo_entity_id) DO UPDATE SET unesco_ref = EXCLUDED.unesco_ref", legacy, ref)
            } else {
                jdbc.update("UPDATE place_detail SET unesco_ref = ? WHERE geo_entity_id = ?", ref, legacy)
            }
            jdbc.update("UPDATE geo_entity_external_id SET geo_entity_id = ? WHERE source_code = 'UNESCO_WHC' AND external_id = ?", legacy, ref)
        }
        importer.importCatalog()
        setSync.sync()
        for ((slug, ref) in corrections) {
            val current = curatedId(slug)
            assertEquals(current, jdbc.queryForObject(
                "SELECT geo_entity_id FROM geo_entity_external_id WHERE source_code = 'UNESCO_WHC' AND external_id = ?",
                UUID::class.java, ref))
            assertEquals(1, count("SELECT count(*)::int FROM place_detail WHERE unesco_ref = ?", ref))
            if (ref != "120") {
                assertEquals("DEPRECATED", jdbc.queryForObject("SELECT lifecycle_status FROM geo_entity WHERE id = ?", String::class.java, UnescoCatalogLoader.entityId(ref)))
                assertEquals(0, count("SELECT count(*)::int FROM sight_catalog_entry WHERE geo_entity_id = ? AND active", UnescoCatalogLoader.entityId(ref)))
            }
        }
        assertEquals(null, jdbc.queryForObject("SELECT unesco_ref FROM place_detail WHERE geo_entity_id = ?", String::class.java, everest))
        assertEquals("ACTIVE", jdbc.queryForObject("SELECT lifecycle_status FROM geo_entity WHERE id = ?", String::class.java, everest))
        assertEquals(0, count("SELECT count(*)::int FROM geo_entity_geometry WHERE geo_entity_id = ? AND source_code = 'UNESCO_WHC' AND geometry_role = 'PRIMARY'", everest))
        assertEquals(0, importer.importCatalog().createdEntities)
        assertTrue(sightRepository.unescoEditionAvailable())
    }

    @Test
    @Transactional
    fun `referenced legacy owner fails closed instead of silently retiring user history`() {
        val current = curatedId("yellowstone")
        val legacy = UnescoCatalogLoader.entityId("28")
        val user = UUID.randomUUID()
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", user)
        jdbc.update("UPDATE place_detail SET unesco_ref = NULL WHERE geo_entity_id = ?", current)
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'ATTRACTION', 'Legacy Yellowstone') ON CONFLICT (id) DO UPDATE SET lifecycle_status = 'ACTIVE'", legacy)
        jdbc.update("INSERT INTO place_detail(geo_entity_id, entity_type, category_code, unesco_ref) VALUES (?, 'ATTRACTION', 'LANDMARK', '28') ON CONFLICT (geo_entity_id) DO UPDATE SET unesco_ref = '28'", legacy)
        jdbc.update("UPDATE geo_entity_external_id SET geo_entity_id = ? WHERE source_code = 'UNESCO_WHC' AND external_id = '28'", legacy)
        jdbc.update("INSERT INTO place_want_revision(user_id, geo_entity_id, revision) VALUES (?, ?, 1)", user, legacy)
        assertThrows(IllegalStateException::class.java) { importer.importCatalog() }
    }

    /** One place, one id, and the UNESCO id is the primary one: also for a place that was visited before it joined a lake set. */
    @Test
    @Transactional
    fun `a UNESCO lake of a lake set is one place and keeps its history`() {
        for ((slug, ref) in listOf("lake-baikal" to "754", "west-lake" to "1334")) {
            val property = UnescoCatalogLoader.entityId(ref)
            val oldId = CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:$slug")
            val user = UUID.randomUUID()
            jdbc.update("INSERT INTO app_user(id) VALUES (?)", user)
            jdbc.update("INSERT INTO place_want_revision(user_id, geo_entity_id, revision) VALUES (?, ?, 1)", user, property)
            // As an older version left it: no cutover, no old id, no lake set, a point and names of the property only.
            jdbc.update("DELETE FROM catalogue_identity_cutover")
            jdbc.update("DELETE FROM geo_entity WHERE id = ?", oldId)
            jdbc.update("DELETE FROM sight_catalog_entry WHERE slug = ?", slug)
            jdbc.update("DELETE FROM geo_entity_external_id WHERE source_code = 'TRIPVENTORY_CURATED_SIGHT' AND external_id = ?", slug)
            jdbc.update("DELETE FROM geo_entity_geometry WHERE geo_entity_id = ? AND geometry_role = 'PRIMARY'", property)
            jdbc.update("UPDATE place_detail SET category_code = 'LANDMARK' WHERE geo_entity_id = ?", property)
            importer.importCatalog()
            curatedSync.syncCatalog()
            importer.importCatalog()
            setSync.sync()
            assertEquals(property, curatedId(slug))
            assertEquals(1, count("SELECT COUNT(*)::int FROM geo_entity WHERE id = '$property' AND lifecycle_status = 'ACTIVE'"))
            assertEquals(1, count("SELECT COUNT(*)::int FROM geo_entity WHERE id = '$oldId' AND lifecycle_status = 'MERGED' AND canonical_entity_id = '$property'"))
            assertEquals(1, count("SELECT COUNT(*)::int FROM geo_entity_geometry WHERE geo_entity_id = '$property' AND geometry_role = 'PRIMARY'"))
            assertEquals(1, count("SELECT COUNT(*)::int FROM geo_entity_relationship WHERE child_geo_entity_id = '$property' AND relationship_type = 'LOCATED_IN'"))
            assertEquals(1, count("SELECT COUNT(*)::int FROM geo_entity_name WHERE geo_entity_id = '$property' AND language_tag = 'en' AND is_preferred_name"))
            assertEquals("LAKE", jdbc.queryForObject("SELECT category_code FROM place_detail WHERE geo_entity_id = ? AND unesco_ref = ?", String::class.java, property, ref))
            val sets = jdbc.queryForList("SELECT c.collection_code FROM sight_catalog_entry e JOIN sight_collection c ON c.id = e.collection_id WHERE e.active AND e.geo_entity_id = ?", String::class.java, property)
            assertTrue("WORLD_UNESCO" in sets && sets.size >= 2, "$slug is only in $sets")
            assertEquals(1, count("SELECT COUNT(*)::int FROM place_want_revision WHERE geo_entity_id = '$property' AND user_id = '$user'"))
            assertTrue(sightRepository.unescoEditionAvailable(), "one reference to $slug must not close the edition for everybody")
        }
    }

    @Test
    fun `the WORLD_UNESCO set lists every active property once and is idempotent`() {
        importer.importCatalog()
        val size = setSync.sync()
        assertEquals(loader.sites.size, size)
        assertEquals(size, setSync.sync())
        assertEquals(size, count("SELECT COUNT(*)::int FROM sight_catalog_entry e JOIN sight_collection c ON c.id = e.collection_id WHERE c.collection_code = 'WORLD_UNESCO' AND e.active"))
        assertEquals(size * UnescoCatalogLoader.LOCALES.size, count("SELECT COUNT(*)::int FROM sight_catalog_entry_text t JOIN sight_catalog_entry e ON e.id = t.catalog_entry_id JOIN sight_collection c ON c.id = e.collection_id WHERE c.collection_code = 'WORLD_UNESCO'"))
        assertEquals(1, count("SELECT MIN(rank)::int FROM sight_catalog_entry e JOIN sight_collection c ON c.id = e.collection_id WHERE c.collection_code = 'WORLD_UNESCO'"))
    }

    private fun readStartupMembership(worldUnesco: () -> List<SightCatalogItemDto>): Pair<String, UUID> {
        assertTrue(sightRepository.unescoEditionAvailable())
        val ref = loader.sites.last { site -> site.unescoRef !in loader.curatedLinks.map { it.unescoRef } + UnescoCatalogLoader.primaryRefsBySlug.values }.unescoRef
        val id = jdbc.queryForObject("SELECT geo_entity_id FROM geo_entity_external_id WHERE source_code = 'UNESCO_WHC' AND external_id = ?", UUID::class.java, ref)!!
        assertEquals(mapOf(id to loader.kindsByRef.getValue(ref)), sightRepository.resolveUnescoKinds(setOf(id)))
        val rows = worldUnesco()
        assertEquals("unesco-" + ref.padStart(4, '0'), rows.single { it.geoEntityId == id.toString() }.illustrationAssetKey)
        return ref to id
    }

    @Test
    fun `complete membership is proven by identity and uses canonical art key`() {
        val (ref, id) = startup.membership.getOrThrow()
        try {
            // The row count remains unchanged; a wrong reference must invalidate the edition.
            jdbc.update("UPDATE place_detail SET unesco_ref = '999999' WHERE geo_entity_id = ?", id)
            assertEquals(null, sightRepository.resolveUnescoKinds(setOf(id)))
        } finally {
            jdbc.update("UPDATE place_detail SET unesco_ref = ? WHERE geo_entity_id = ?", ref, id)
        }
        assertTrue(sightRepository.unescoEditionAvailable())
    }

    @Test
    fun `a property dropped from the snapshot is retired and leaves the set`() {
        importer.importCatalog()
        val ghost = UUID.randomUUID()
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'ATTRACTION', 'Dropped property')", ghost)
        jdbc.update("INSERT INTO place_detail(geo_entity_id, entity_type, category_code, unesco_ref) VALUES (?, 'ATTRACTION', 'LANDMARK', '999999')", ghost)
        jdbc.update("INSERT INTO geo_entity_external_id(id, geo_entity_id, source_code, external_id) VALUES (?, ?, 'UNESCO_WHC', '999999')", UUID.randomUUID(), ghost)
        val summary = importer.importCatalog()
        assertEquals(1, summary.retired)
        assertEquals(0, count("SELECT COUNT(*)::int FROM geo_entity_external_id WHERE source_code = 'UNESCO_WHC' AND external_id = '999999'"))
        assertEquals(0, count("SELECT COUNT(*)::int FROM place_detail WHERE geo_entity_id = ? AND unesco_ref IS NOT NULL", ghost))
        setSync.sync()
        assertEquals(0, count("SELECT COUNT(*)::int FROM sight_catalog_entry WHERE geo_entity_id = ?", ghost))
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun databaseProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_unesco_import_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
