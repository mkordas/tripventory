package io.tripventory.timeline

import io.tripventory.backend.TripventoryApplication
import io.tripventory.timeline.application.LogbookKind
import io.tripventory.timeline.application.LogbookService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName
import java.time.LocalDate
import java.util.UUID

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
class LogbookIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var logbook: LogbookService

    private val userId = UUID.fromString("55555555-5555-4555-8555-555555555555")
    private val otherId = UUID.fromString("66666666-6666-4666-8666-666666666666")

    @BeforeEach
    fun clean() {
        for (uid in listOf(userId, otherId)) {
            jdbc.update("DELETE FROM activity_relation WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM road_trip_entry WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM activity WHERE user_id = ?", uid)
            jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", uid)
        }
    }

    @Test
    fun `interleaves trips and visits newest first with undated last, pages by keyset and links relations`() {
        val city = jdbc.queryForObject("SELECT id FROM geo_entity WHERE entity_type = 'CITY' ORDER BY canonical_name LIMIT 1", UUID::class.java)!!
        val trip = trip(userId, "Alps", "2023-05-01", "2023-05-09")
        val visitInTrip = visit(userId, city, "2023-05-03")
        val newest = visit(userId, city, "2025-01-10")
        val undated = trip(userId, "Somewhere once", null, null)
        trip(otherId, "Not mine", "2024-01-01", "2024-01-02")
        jdbc.update(
            "INSERT INTO activity_relation(id, user_id, activity_id, related_activity_id, relation_type) VALUES (?, ?, ?, ?, 'VISIT_DURING_TRANSPORT_STOP')",
            UUID.randomUUID(), userId, visitInTrip, trip
        )

        val first = logbook.page(userId, 2, null, null)
        assertEquals(listOf(newest, visitInTrip), first.entries.map { it.activityId })
        assertNotNull(first.nextCursor)
        assertEquals(listOf(2023, 2025), first.eras.map { it.year })
        assertEquals(listOf(2, 3), first.eras.map { it.cumulativeItems })

        val second = logbook.page(userId, 2, first.nextCursor, null)
        assertEquals(listOf(trip, undated), second.entries.map { it.activityId })
        assertNull(second.nextCursor)
        assertEquals(LogbookKind.VISIT, first.entries[1].kind)
        assertEquals(trip, first.entries[1].relations.single().relatedActivityId)
        assertEquals(visitInTrip, second.entries[0].relations.single().relatedActivityId)
        assertNull(second.entries[1].occurredOn)
    }

    @Test
    fun `trip rows carry the road trip entry id which differs from the activity id, other kinds carry none`() {
        val city = jdbc.queryForObject("SELECT id FROM geo_entity WHERE entity_type = 'CITY' ORDER BY canonical_name LIMIT 1", UUID::class.java)!!
        val trip = trip(userId, "Coast", "2024-06-01", "2024-06-03")
        visit(userId, city, "2024-07-01")
        val entries = logbook.page(userId, 10, null, null).entries
        val tripEntry = entries.single { it.kind == LogbookKind.TRIP }
        val expected = jdbc.queryForObject("SELECT id FROM road_trip_entry WHERE activity_id = ?", UUID::class.java, trip)
        assertEquals(expected, tripEntry.targetId)
        assertEquals(trip, tripEntry.activityId)
        assertNull(entries.single { it.kind == LogbookKind.VISIT }.targetId)
    }

    @Test
    fun `soft deleted items and the year filter are respected`() {
        val a = trip(userId, "Kept", "2022-03-01", "2022-03-02")
        val b = trip(userId, "Deleted", "2022-04-01", "2022-04-02")
        trip(userId, "Other year", "2021-01-01", "2021-01-02")
        jdbc.update("UPDATE activity SET status = 'SOFT_DELETED', deleted_at = now() WHERE id = ?", b)
        assertEquals(listOf(a), logbook.page(userId, 10, null, 2022).entries.map { it.activityId })
    }

    private fun trip(user: UUID, title: String, from: String?, to: String?): UUID {
        val activityId = UUID.randomUUID()
        jdbc.update("INSERT INTO activity(id, user_id, activity_type, status) VALUES (?, ?, 'CAR_TRIP', 'COMPLETED')", activityId, user)
        jdbc.update(
            """INSERT INTO road_trip_entry(id, user_id, activity_id, title, capture_mode, status, starts_on, ends_on)
               VALUES (?, ?, ?, ?, 'HISTORICAL_CITIES', 'COMPLETED', ?, ?)""".trimIndent(),
            UUID.randomUUID(), user, activityId, title, from?.let(LocalDate::parse), to?.let(LocalDate::parse)
        )
        return activityId
    }

    private fun visit(user: UUID, city: UUID, on: String): UUID {
        val activityId = UUID.randomUUID()
        jdbc.update("INSERT INTO activity(id, user_id, activity_type, status) VALUES (?, ?, 'VISIT', 'COMPLETED')", activityId, user)
        jdbc.update(
            """INSERT INTO visit_episode(id, user_id, activity_id, geo_entity_id, date_precision, starts_on, ends_on, source)
               VALUES (?, ?, ?, ?, 'EXACT_DAY', ?, ?, 'MANUAL_USER')""".trimIndent(),
            UUID.randomUUID(), user, activityId, city, LocalDate.parse(on), LocalDate.parse(on)
        )
        return activityId
    }

    companion object {
        @field:Container
        @JvmField
        val postgis: PostgreSQLContainer = PostgreSQLContainer(
            DockerImageName.parse("postgis/postgis:18-3.7").asCompatibleSubstituteFor("postgres")
        ).withDatabaseName("tripventory_test")
            .withUsername("tripventory")
            .withPassword("tripventory-test")

        @JvmStatic
        @DynamicPropertySource
        fun databaseProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url", postgis::getJdbcUrl)
            registry.add("spring.datasource.username", postgis::getUsername)
            registry.add("spring.datasource.password", postgis::getPassword)
        }
    }
}
