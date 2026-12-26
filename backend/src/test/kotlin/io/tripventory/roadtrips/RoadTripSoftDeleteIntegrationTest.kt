package io.tripventory.roadtrips

import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.NotFoundException
import io.tripventory.collections.application.CollectionService
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.roadtrips.application.HistoricalCityStopInput
import io.tripventory.roadtrips.application.RoadTripService
import io.tripventory.shared.domain.TravelMode
import io.tripventory.testing.SharedPostgisContainer
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.domain.VisitDatePrecision
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.dao.DataAccessException
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.sql.SQLException
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.LocalDate
import java.util.UUID

/** TV-202: deleting a road trip only soft-deletes its `activity`; child rows stay and every read ignores the trip. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class RoadTripSoftDeleteIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var countries: CountryCatalogService
    @Autowired private lateinit var roadTrips: RoadTripService
    @Autowired private lateinit var visits: VisitEpisodeService
    @Autowired private lateinit var collections: CollectionService
    @Autowired private lateinit var transactionManager: PlatformTransactionManager

    private val userId: UUID = UUID.fromString("55555555-5555-4555-8555-555555555555")

    @BeforeEach
    fun resetUser() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userId)
        jdbc.update("DELETE FROM collection_member WHERE collection_id IN (SELECT id FROM collection WHERE owner_user_id = ?)", userId)
        jdbc.update("DELETE FROM collection WHERE owner_user_id = ?", userId)
        jdbc.update("DELETE FROM road_trip_entry WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
    }

    private fun cityId(name: String): UUID =
        jdbc.queryForObject("SELECT id FROM geo_entity WHERE entity_type = 'CITY' AND canonical_name = ?", UUID::class.java, name)
            ?: error("Missing city $name")

    private fun franceVisited(): Boolean =
        countries.progress(userId, "en").countries.single { it.isoAlpha2 == "FR" }.visited

    @Test
    fun `trip deletion cannot change presence while a live snapshot is locked`() {
        val trip = roadTrips.createHistorical(
            userId, "Paris", LocalDate.of(2021, 3, 1), LocalDate.of(2021, 3, 2),
            listOf(HistoricalCityStopInput(cityId("Paris"))), null, TravelMode.CAR,
        )
        val concurrent = TransactionTemplate(transactionManager).apply {
            propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
        }
        TransactionTemplate(transactionManager).executeWithoutResult {
            jdbc.queryForObject("SELECT id FROM app_user WHERE id = ? FOR UPDATE", UUID::class.java, userId)
            val failure = assertThrows(DataAccessException::class.java) {
                concurrent.executeWithoutResult {
                    jdbc.execute("SET LOCAL lock_timeout = '250ms'")
                    roadTrips.delete(userId, trip.id)
                }
            }
            assertEquals("55P03", (failure.mostSpecificCause as SQLException).sqlState)
            assertTrue(franceVisited())
        }
        roadTrips.delete(userId, trip.id)
        assertFalse(franceVisited())
    }

    @Test
    fun `deleting a trip keeps its rows, hides it everywhere and stops counting its country`() {
        val trip = roadTrips.createHistorical(
            userId, "Paris", LocalDate.of(2021, 3, 1), LocalDate.of(2021, 3, 2),
            listOf(HistoricalCityStopInput(cityId("Paris"))), null, TravelMode.CAR
        )
        assertTrue(franceVisited())

        roadTrips.delete(userId, trip.id)

        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM road_trip_entry WHERE id = ?", Int::class.java, trip.id))
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM road_trip_city_stop WHERE road_trip_id = ?", Int::class.java, trip.id))
        assertEquals(
            "SOFT_DELETED",
            jdbc.queryForObject("SELECT status FROM activity WHERE id = ?", String::class.java, trip.activityId)
        )
        assertTrue(roadTrips.list(userId).isEmpty())
        assertThrows(NotFoundException::class.java) { roadTrips.get(userId, trip.id) }
        assertFalse(franceVisited())
        assertThrows(NotFoundException::class.java) { roadTrips.delete(userId, trip.id) }
    }

    @Test
    fun `a deleted GPS recording no longer blocks starting a new one`() {
        val recording = roadTrips.startRecording(userId, null, null, TravelMode.CAR)
        roadTrips.delete(userId, recording.id)
        val next = roadTrips.startRecording(userId, null, null, TravelMode.CAR)
        assertEquals(1, roadTrips.list(userId).size)
        assertEquals(next.id, roadTrips.list(userId).single().id)
    }

    @Test
    fun `a visit whose activity is soft-deleted disappears from the visit list and country progress`() {
        val visit = visits.create(userId, CreateVisitCommand(cityId("Paris"), VisitDatePrecision.EXACT_DAY, LocalDate.of(2021, 3, 1), LocalDate.of(2021, 3, 1)))
        val paris = cityId("Paris")
        val collection = collections.create(userId, "Soft delete", null)
        collections.addMember(userId, collection.id, paris)
        assertEquals(1, visits.list(userId).count { it.id == visit.id })
        assertTrue(franceVisited())
        assertEquals(1, collections.getOne(userId, collection.id).visitedCount)

        jdbc.update("UPDATE activity SET status = 'SOFT_DELETED', deleted_at = now() WHERE id = ?", visit.activityId)

        assertTrue(visits.list(userId).none { it.id == visit.id })
        assertThrows(NotFoundException::class.java) { visits.findOne(userId, visit.id) }
        assertFalse(franceVisited())
        assertEquals(0, collections.getOne(userId, collection.id).visitedCount)
        assertFalse(collections.members(userId, collection.id).single().visited)
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_road_trip_soft_delete_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
