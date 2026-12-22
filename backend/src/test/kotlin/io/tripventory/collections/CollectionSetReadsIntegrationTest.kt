package io.tripventory.collections

import io.tripventory.backend.TripventoryApplication
import io.tripventory.achievements.application.AchievementArtworkResolver
import io.tripventory.collections.application.CollectionService
import io.tripventory.collections.application.SetState
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.ActiveProfiles
import org.testcontainers.junit.jupiter.Testcontainers
import java.util.UUID

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class CollectionSetReadsIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var collections: CollectionService
    @Autowired private lateinit var almostComplete: io.tripventory.collections.application.AlmostCompleteReader
    @Autowired private lateinit var artwork: AchievementArtworkResolver

    private val userId: UUID = UUID.fromString("44444444-4444-4444-8444-444444444427")
    private val setId: UUID = UUID.fromString("66666666-6666-4666-8666-666666666327")
    private val code = "TEST_TV327_SET"
    private val OTHER_OWNER_ID: UUID = UUID.fromString("44444444-4444-4444-8444-444444444428")

    @BeforeEach
    fun reset() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userId)
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM collection_member WHERE collection_id IN (SELECT id FROM collection WHERE system_code = ?)", code)
        jdbc.update("DELETE FROM collection WHERE system_code = ?", code)
        jdbc.update("DELETE FROM collection WHERE owner_user_id = ?", OTHER_OWNER_ID)
        jdbc.update(
            "INSERT INTO collection(id, owner_user_id, name, collection_kind, system_code, name_key) VALUES (?, NULL, 'TV-327 test', 'SYSTEM_SET', ?, 'test.tv327')",
            setId, code
        )
    }

    private fun member(name: String): UUID {
        val id = UUID.randomUUID()
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'ATTRACTION', ?)", id, name)
        jdbc.update("INSERT INTO collection_member(id, collection_id, geo_entity_id) VALUES (?, ?, ?)", UUID.randomUUID(), setId, id)
        return id
    }

    @Test
    fun `adding a collection member distinguishes missing data and only bumps changed editions`() {
        val attraction = member("Test membership")
        val own = collections.create(userId, "My membership test", null)
        try {
            fun edition() = jdbc.queryForObject(
                "SELECT row_version FROM collection WHERE id = ?", Long::class.java, own.id
            )
            val initial = checkNotNull(edition())
            val unknown = UUID.randomUUID()
            assertEquals("Collection was not found", assertThrows(io.tripventory.common.NotFoundException::class.java) {
                collections.addMember(OTHER_OWNER_ID, own.id, unknown)
            }.message)
            assertEquals("Place was not found", assertThrows(io.tripventory.common.NotFoundException::class.java) {
                collections.addMember(userId, own.id, unknown)
            }.message)
            assertEquals(initial, edition())

            collections.addMember(userId, own.id, attraction)
            assertEquals(initial + 1, edition())
            collections.addMember(userId, own.id, attraction)
            assertEquals(initial + 1, edition())
            assertEquals(attraction, collections.members(userId, own.id).single().geoEntityId)
            collections.removeMember(userId, own.id, attraction)
            assertEquals(initial + 2, edition())
            collections.addMember(userId, own.id, attraction)
            assertEquals(initial + 3, edition())
            assertEquals(attraction, collections.members(userId, own.id).single().geoEntityId)
        } finally {
            jdbc.update("DELETE FROM collection_member WHERE collection_id = ?", own.id)
            jdbc.update("DELETE FROM collection WHERE id = ?", own.id)
        }
    }

    @Test
    fun `progress reports collected and total and marks foreign ids unavailable`() {
        member("Alpha")
        member("Beta")
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", OTHER_OWNER_ID)
        val privateList = UUID.randomUUID()
        jdbc.update("INSERT INTO collection(id, owner_user_id, name) VALUES (?, ?, 'Private')", privateList, OTHER_OWNER_ID)
        val unknown = UUID.randomUUID()

        val rows = collections.progress(userId, listOf(setId, privateList, unknown))
        val set = rows.first { it.collectionId == setId }
        assertEquals(2, set.total)
        assertEquals(0, set.collected)
        assertEquals(SetState.AVAILABLE, set.state)
        assertNotNull(set.editionToken)
        assertEquals(SetState.UNAVAILABLE, rows.first { it.collectionId == privateList }.state)
        assertEquals(SetState.UNAVAILABLE, rows.first { it.collectionId == unknown }.state)
        assertNull(rows.first { it.collectionId == unknown }.total)
    }

    @Test
    fun `system set membership is read only and both member reads carry canonical artwork`() {
        val attraction = member("Test heritage")
        jdbc.update("INSERT INTO place_detail(geo_entity_id, category_code, unesco_ref) VALUES (?, 'LANDMARK', '987654321')", attraction)
        val summary = collections.list(userId).single { it.id == setId }
        assertEquals("SYSTEM_SET", summary.kind)
        val full = collections.members(userId, setId).single()
        val paged = collections.pagedMembers(userId, setId, "ALL", null, 2).items.single()
        assertEquals("LANDMARK", full.categoryCode)
        assertEquals("unesco-987654321", full.artKey)
        assertEquals(full, paged)
        assertThrows(io.tripventory.common.NotFoundException::class.java) {
            collections.removeMember(userId, setId, attraction)
        }
        assertThrows(io.tripventory.common.NotFoundException::class.java) {
            collections.addMember(userId, setId, attraction)
        }
        assertEquals(listOf(attraction), collections.members(userId, setId).map { it.geoEntityId })
    }

    @Test
    fun `curated member reads use registry art keys and localized country metadata`() {
        val icons = collections.list(userId).single { it.systemCode == "WORLD_ICONS_250" }
        val full = collections.members(userId, icons.id)
        val eiffel = full.single { it.name == "Eiffel Tower" }
        val taj = full.single { it.name == "Taj Mahal" }
        assertEquals("sight-eiffel-tower", eiffel.artKey)
        assertEquals("France", eiffel.countryName)
        assertEquals("sight-taj-mahal", taj.artKey)
        assertEquals("CULTURAL", taj.unescoKind)
        assertEquals("India", taj.countryName)
        val falls = full.single { it.artKey == "sight-iguazu-falls" }
        val wall = full.single { it.artKey == "sight-great-wall" }
        assertNull(falls.unescoKind)
        assertEquals(listOf("303", "355"), falls.relatedUnescoRefs)
        assertEquals("NATURAL", falls.relatedUnescoKind)
        assertEquals("Iguaçu National Park · Brazil", falls.relatedUnescoLabels["355"])
        assertNull(wall.unescoKind)
        assertEquals(listOf("438"), wall.relatedUnescoRefs)
        assertEquals("CULTURAL", wall.relatedUnescoKind)
        assertEquals(falls, collections.pagedMembers(userId, icons.id, "ALL", null, 30, query = falls.name).items.single())
        assertEquals(wall, collections.pagedMembers(userId, icons.id, "ALL", null, 30, query = wall.name).items.single())
        val paged = collections.pagedMembers(userId, icons.id, "ALL", null, 200).items
        assertEquals(eiffel, paged.single { it.geoEntityId == eiffel.geoEntityId })
        val localized = collections.pagedMembers(userId, icons.id, "ALL", null, 30,
            languageTag = "pl", query = "Wieża Eiffla").items.single()
        assertEquals(eiffel.geoEntityId, localized.geoEntityId)
        assertEquals("Wieża Eiffla", localized.name)
        assertEquals("Francja", localized.countryName)
        val unesco = collections.list(userId).single { it.systemCode == "WORLD_UNESCO" }
        val quito = collections.pagedMembers(userId, unesco.id, "ALL", null, 30, query = "City of Quito").items.single()
        assertEquals("LANDMARK", quito.categoryCode)
        assertEquals("CULTURAL", quito.unescoKind)
        assertEquals("OLD_TOWN", quito.thumbnailCategoryCode)
    }

    @Test
    fun `achievement artwork resolution reuses canonical registry keys`() {
        val eiffel = jdbc.queryForList(
            "SELECT geo_entity_id FROM sight_catalog_entry WHERE slug = 'eiffel-tower'",
            UUID::class.java
        ).single()
        val heritage = member("TV-818 heritage")
        jdbc.update(
            "INSERT INTO place_detail(geo_entity_id, category_code, unesco_ref) VALUES (?, 'LANDMARK', '987654321')",
            heritage
        )

        val resolved = artwork.resolve(setOf(eiffel.toString(), heritage.toString(), "not-a-uuid"))

        assertEquals("sight-eiffel-tower", resolved.getValue(eiffel.toString()).artKey)
        assertEquals("Eiffel Tower", resolved.getValue(eiffel.toString()).name)
        assertEquals("LANDMARK", resolved.getValue(eiffel.toString()).categoryCode)
        assertEquals("unesco-987654321", resolved.getValue(heritage.toString()).artKey)
        assertEquals("TV-818 heritage", resolved.getValue(heritage.toString()).name)
        assertEquals(2, resolved.size)
    }

    @Test
    fun `search finds members beyond the first page and binds cursors to the search`() {
        member("Alpha")
        member("Beta crater")
        member("Zulu crater")
        val first = collections.pagedMembers(userId, setId, "ALL", null, 1, query = "CRATER")
        assertEquals(listOf("Beta crater"), first.items.map { it.name })
        assertNotNull(first.nextCursor)
        val second = collections.pagedMembers(userId, setId, "ALL", first.nextCursor, 1, query = "CRATER")
        assertEquals(listOf("Zulu crater"), second.items.map { it.name })
        assertNull(second.nextCursor)
        assertThrows(IllegalArgumentException::class.java) {
            collections.pagedMembers(userId, setId, "ALL", first.nextCursor, 1, query = "Zulu")
        }
        assertEquals(emptyList<Any>(), collections.pagedMembers(userId, setId, "ALL", null, 1, query = "%").items)
    }

    @Test
    fun `private membership mutations invalidate cursors but idempotent adds do not`() {
        val first = member("First")
        val second = member("Second")
        val collection = collections.create(userId, "Cursor regression", null)
        try {
            collections.addMember(userId, collection.id, first)
            collections.addMember(userId, collection.id, second)
            val page = collections.pagedMembers(userId, collection.id, "ALL", null, 1)
            assertNotNull(page.nextCursor)
            collections.addMember(userId, collection.id, first)
            assertEquals(listOf(second), collections.pagedMembers(userId, collection.id, "ALL", page.nextCursor, 1).items.map { it.geoEntityId })
            collections.removeMember(userId, collection.id, second)
            assertThrows(IllegalArgumentException::class.java) {
                collections.pagedMembers(userId, collection.id, "ALL", page.nextCursor, 1)
            }
        } finally {
            jdbc.update("DELETE FROM collection_member WHERE collection_id = ?", collection.id)
            jdbc.update("DELETE FROM collection WHERE id = ?", collection.id)
        }
    }

    @Test
    fun `paged members use keyset pages and reject a cursor after an edition change`() {
        member("Alpha")
        member("Beta")
        member("Gamma")

        val first = collections.pagedMembers(userId, setId, "ALL", null, 2)
        assertEquals(listOf("Alpha", "Beta"), first.items.map { it.name })
        val second = collections.pagedMembers(userId, setId, "ALL", first.nextCursor, 2)
        assertEquals(listOf("Gamma"), second.items.map { it.name })
        assertNull(second.nextCursor)

        jdbc.update("UPDATE collection SET row_version = row_version + 1 WHERE id = ?", setId)
        assertThrows(IllegalArgumentException::class.java) {
            collections.pagedMembers(userId, setId, "ALL", first.nextCursor, 2)
        }
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_collection_setreads_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }

    @Test
    fun `last members ranks explicit open wants before equally useful alphabetic places`() {
        val done = member("Done")
        val alpha = member("Alpha missing")
        val zulu = member("Zulu missing")
        val otherSet = UUID.randomUUID()
        try {
            jdbc.update("UPDATE collection_member SET removed_at = now() WHERE collection_id = ? AND geo_entity_id = ?", setId, zulu)
            jdbc.update("INSERT INTO collection(id, name, collection_kind, system_code, name_key) VALUES (?, 'Other', 'SYSTEM_SET', ?, 'test.other')", otherSet, "TEST_" + otherSet)
            for (id in listOf(done, zulu)) {
                jdbc.update("INSERT INTO collection_member(id, collection_id, geo_entity_id) VALUES (?, ?, ?)", UUID.randomUUID(), otherSet, id)
            }
            assertEquals(listOf(alpha, zulu), almostComplete.lastMembers(setOf(done), "en", "en", 20, userId).map { it.geoEntityId })
            jdbc.update("INSERT INTO place_want_episode(id, user_id, geo_entity_id, wanted_at) VALUES (?, ?, ?, now())", UUID.randomUUID(), userId, zulu)
            assertEquals(listOf(zulu, alpha), almostComplete.lastMembers(setOf(done), "en", "en", 20, userId).map { it.geoEntityId })
            assertEquals(listOf(alpha, zulu), almostComplete.lastMembers(setOf(done), "en", "en", 20, OTHER_OWNER_ID).map { it.geoEntityId })
        } finally {
            jdbc.update("DELETE FROM place_want_episode WHERE user_id = ? AND geo_entity_id = ?", userId, zulu)
            jdbc.update("DELETE FROM collection_member WHERE collection_id = ?", otherSet)
            jdbc.update("DELETE FROM collection WHERE id = ?", otherSet)
        }
    }

    @Test
    fun `last members groups one missing entity across started sets and omits others`() {
        val second = UUID.fromString("66666666-6666-4666-8666-666666666328")
        val code2 = "TEST_TV327_SET2"
        jdbc.update("DELETE FROM collection_member WHERE collection_id = ?", second)
        jdbc.update("DELETE FROM collection WHERE id = ?", second)
        jdbc.update("INSERT INTO collection(id, owner_user_id, name, collection_kind, system_code, name_key) VALUES (?, NULL, 'TV-335 other', 'SYSTEM_SET', ?, 'test.tv335')", second, code2)
        val shared = member("Shared last")
        val doneA = member("Done A")
        val doneB = UUID.randomUUID()
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'ATTRACTION', 'Done B')", doneB)
        jdbc.update("INSERT INTO collection_member(id, collection_id, geo_entity_id) VALUES (?, ?, ?)", UUID.randomUUID(), second, doneB)
        jdbc.update("INSERT INTO collection_member(id, collection_id, geo_entity_id) VALUES (?, ?, ?)", UUID.randomUUID(), second, shared)
        val collected = setOf(doneA, doneB)
        val rows = almostComplete.lastMembers(collected, "en", "en", 20)
        val row = rows.single { it.geoEntityId == shared }
        assertEquals(2, row.setCount)
        assertEquals(setOf(setId, second), row.sets.map { it.collectionId }.toSet())
        assertEquals(listOf(2, 2), row.sets.map { it.total })
        assertEquals(emptyList<Any>(), almostComplete.lastMembers(collected + shared, "en", "en", 20).filter { it.geoEntityId == shared })
        // Unstarted sets never match.
        assertEquals(emptyList<Any>(), almostComplete.lastMembers(emptySet(), "en", "en", 20).filter { it.geoEntityId == shared })
        jdbc.update("DELETE FROM collection_member WHERE collection_id = ?", second)
        jdbc.update("DELETE FROM collection WHERE id = ?", second)
    }
}
