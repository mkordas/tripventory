package io.tripventory.sync

import io.tripventory.backend.TripventoryApplication
import io.tripventory.collections.application.CollectionService
import io.tripventory.sync.application.SyncActivitySoftDeletePayload
import io.tripventory.sync.application.SyncCollectionMemberPayload
import io.tripventory.sync.application.SyncMutationCommand
import io.tripventory.sync.application.SyncMutationService
import io.tripventory.sync.application.SyncTripCityStop
import io.tripventory.sync.application.SyncTripUpsertPayload
import io.tripventory.sync.application.SyncVisitPayload
import io.tripventory.sync.application.SyncVisitUpdatePayload
import io.tripventory.testing.SharedPostgisContainer
import io.tripventory.visits.domain.VisitDatePrecision
import org.junit.jupiter.api.Assertions.assertEquals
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
class OfflineSyncMutationsIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var sync: SyncMutationService
    @Autowired private lateinit var collections: CollectionService

    private val userId: UUID = UUID.fromString("44444444-4444-4444-8444-444444444462")

    @BeforeEach
    fun reset() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userId)
        jdbc.update("DELETE FROM sync_mutation WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM road_trip_entry WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM collection_member WHERE collection_id IN (SELECT id FROM collection WHERE owner_user_id = ?)", userId)
        jdbc.update("DELETE FROM collection WHERE owner_user_id = ?", userId)
    }

    private fun entity(type: String, name: String): UUID = UUID.randomUUID().also {
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, ?, ?)", it, type, name)
    }

    private fun cmd(type: String, build: SyncMutationCommand.() -> SyncMutationCommand) =
        SyncMutationCommand(UUID.randomUUID(), type).build()

    @Test
    fun `visit update then soft delete keep the activity row and are idempotent`() {
        val place = entity("ATTRACTION", "Sync tower")
        val created = sync.apply(userId, cmd("VISIT_CREATE") {
            copy(visit = SyncVisitPayload(place, VisitDatePrecision.EXACT_DAY, LocalDate.of(2025, 5, 1), LocalDate.of(2025, 5, 1)))
        })
        val visitId = UUID.fromString(created["id"].asString())
        val activityId = UUID.fromString(created["activityId"].asString())

        val update = cmd("VISIT_UPDATE") {
            copy(visitUpdate = SyncVisitUpdatePayload(visitId, place, 0, VisitDatePrecision.YEAR, LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31)))
        }
        sync.apply(userId, update)
        sync.apply(userId, update) // retry returns the first response; the row version is bumped only once
        assertEquals("YEAR", jdbc.queryForObject("SELECT date_precision FROM visit_episode WHERE id = ?", String::class.java, visitId))
        assertEquals(1L, jdbc.queryForObject("SELECT row_version FROM visit_episode WHERE id = ?", Long::class.java, visitId))

        val delete = cmd("ACTIVITY_SOFT_DELETE") { copy(activitySoftDelete = SyncActivitySoftDeletePayload(activityId)) }
        sync.apply(userId, delete)
        sync.apply(userId, cmd("ACTIVITY_SOFT_DELETE") { copy(activitySoftDelete = SyncActivitySoftDeletePayload(activityId)) })
        assertEquals("SOFT_DELETED", jdbc.queryForObject("SELECT status FROM activity WHERE id = ?", String::class.java, activityId))
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM visit_episode WHERE id = ?", Int::class.java, visitId), "child rows are preserved (OD-08)")
    }

    @Test
    fun `soft delete of a foreign activity changes nothing`() {
        val other = UUID.randomUUID()
        val response = sync.apply(userId, cmd("ACTIVITY_SOFT_DELETE") { copy(activitySoftDelete = SyncActivitySoftDeletePayload(other)) })
        assertEquals(false, response["deleted"].asBoolean())
    }

    @Test
    fun `collection member toggle has set semantics`() {
        val place = entity("CITY", "Setville")
        val collection = collections.create(userId, "Offline list", null)
        fun toggle(member: Boolean) = sync.apply(userId, cmd("COLLECTION_MEMBER_TOGGLE") {
            copy(collectionMember = SyncCollectionMemberPayload(collection.id, place, member))
        })
        toggle(true); toggle(true)
        assertEquals(1, collections.members(userId, collection.id).size)
        toggle(false); toggle(false) // removing an already absent member must not fail the queue
        assertTrue(collections.members(userId, collection.id).isEmpty())
    }

    @Test
    fun `historical trip upsert creates then replaces the same trip`() {
        val city = entity("CITY", "Tripton")
        val created = sync.apply(userId, cmd("TRIP_HISTORICAL_UPSERT") {
            copy(tripHistoricalUpsert = SyncTripUpsertPayload(
                title = "Offline trip", startsOn = LocalDate.of(2025, 6, 1), endsOn = LocalDate.of(2025, 6, 2),
                cityStops = listOf(SyncTripCityStop(city))
            ))
        })
        val tripId = UUID.fromString(created["id"].asString())
        val updated = sync.apply(userId, cmd("TRIP_HISTORICAL_UPSERT") {
            copy(tripHistoricalUpsert = SyncTripUpsertPayload(
                tripId = tripId, title = "Renamed", startsOn = LocalDate.of(2025, 6, 1), endsOn = LocalDate.of(2025, 6, 3),
                cityStops = listOf(SyncTripCityStop(city))
            ))
        })
        assertEquals(tripId.toString(), updated["id"].asString())
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM activity WHERE user_id = ?", Int::class.java, userId))
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_sync_offline_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
