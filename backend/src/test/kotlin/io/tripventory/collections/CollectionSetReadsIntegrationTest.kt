package io.tripventory.collections

import io.tripventory.backend.TripventoryApplication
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
}
