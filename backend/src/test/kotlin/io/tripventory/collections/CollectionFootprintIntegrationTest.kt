package io.tripventory.collections

import io.tripventory.backend.TripventoryApplication
import io.tripventory.collections.application.CollectionService
import io.tripventory.common.NotFoundException
import io.tripventory.testing.SharedPostgisContainer
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.domain.VisitDatePrecision
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.LocalDate
import java.util.UUID

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class CollectionFootprintIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var visits: VisitEpisodeService
    @Autowired private lateinit var collections: CollectionService

    private val userId: UUID = UUID.fromString("44444444-4444-4444-8444-444444444413")

    @BeforeEach
    fun reset() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userId)
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM collection_member WHERE collection_id IN (SELECT id FROM collection WHERE owner_user_id = ?)", userId)
        jdbc.update("DELETE FROM collection WHERE owner_user_id = ?", userId)
    }

    private fun entity(type: String, name: String): UUID = UUID.randomUUID().also {
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, ?, ?)", it, type, name)
    }

    private fun visit(id: UUID, day: Int) {
        val date = LocalDate.of(2025, 5, day)
        visits.create(userId, CreateVisitCommand(id, VisitDatePrecision.EXACT_DAY, date, date, UUID.randomUUID()))
    }

    @Test
    fun `progress counts cities and attractions from the read-time footprint`() {
        val city = entity("CITY", "Testville")
        val sight = entity("ATTRACTION", "Test tower")
        val other = entity("ATTRACTION", "Unvisited fort")
        visit(city, 1)
        visit(sight, 2)
        val collection = collections.create(userId, "Mixed list", null)
        listOf(city, sight, other).forEach { collections.addMember(userId, collection.id, it) }

        val summary = collections.getOne(userId, collection.id)
        assertEquals(3, summary.memberCount)
        assertEquals(2, summary.visitedCount)
        assertEquals(setOf(city, sight), collections.members(userId, collection.id).filter { it.visited }.map { it.geoEntityId }.toSet())
    }

    @Test
    fun `system sets are listed for every user but cannot be edited`() {
        val system = collections.list(userId).filter { it.kind == "SYSTEM_SET" }
        assertTrue(system.any { it.systemCode == "WORLD_ICONS_250" })
        val id = system.first().id
        val member = entity("CITY", "X")
        assertThrows(NotFoundException::class.java) { collections.addMember(userId, id, member) }
        assertThrows(NotFoundException::class.java) { collections.removeMember(userId, id, member) }
        assertTrue(system.first().nameKey != null)
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_collection_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
