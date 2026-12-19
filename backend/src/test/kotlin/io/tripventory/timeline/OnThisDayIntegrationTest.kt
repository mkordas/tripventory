package io.tripventory.timeline

import io.tripventory.backend.TripventoryApplication
import io.tripventory.timeline.application.LogbookKind
import io.tripventory.timeline.application.OnThisDayService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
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
class OnThisDayIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var onThisDay: OnThisDayService

    private val userId = UUID.fromString("77777777-7777-4777-8777-777777777777")
    private val otherId = UUID.fromString("88888888-8888-4888-8888-888888888888")
    private lateinit var cityA: UUID
    private lateinit var cityB: UUID

    @BeforeEach
    fun clean() {
        for (uid in listOf(userId, otherId)) {
            jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM road_trip_entry WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM activity WHERE user_id = ?", uid)
            jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", uid)
        }
        val cities = jdbc.queryForList("SELECT id FROM geo_entity WHERE entity_type = 'CITY' ORDER BY canonical_name LIMIT 2", UUID::class.java).filterNotNull()
        cityA = cities[0]; cityB = cities[1]
    }

    @Test
    fun `lists prior years newest first with years ago and echoes only for the same place`() {
        val old = visit(userId, cityA, "2019-07-04", "EXACT_DAY")
        val recent = visit(userId, cityA, "2023-07-04", "EXACT_DAY")
        val elsewhere = visit(userId, cityB, "2021-07-04", "EXACT_DAY")
        visit(userId, cityA, "2024-07-05", "EXACT_DAY") // other day
        visit(userId, cityA, "2025-07-04", "EXACT_DAY") // same year as today: not "prior"

        val page = onThisDay.page(userId, LocalDate.parse("2025-07-04"), 30, null)
        assertEquals(listOf(recent, elsewhere, old), page.entries.map { it.activityId })
        assertEquals(listOf(2, 4, 6), page.entries.map { it.yearsAgo })
        assertEquals(page.entries, page.highlights)
        assertEquals(listOf(old), page.entries[0].echoes.map { it.activityId })
        assertEquals(6, page.entries[0].echoes.single().yearsAgo)
        assertTrue(page.entries[1].echoes.isEmpty(), "a different place never echoes")
        assertTrue(page.entries[2].echoes.isEmpty(), "the earliest visit has nothing earlier to echo")
    }

    @Test
    fun `month and year precision, undated trips, deleted and foreign items never match, and highlights cap at three`() {
        visit(userId, cityA, "2020-03-10", "MONTH")
        visit(userId, cityA, "2020-01-01", "YEAR")
        trip(userId, "Undated", null)
        val deleted = trip(userId, "Deleted", "2020-03-10")
        jdbc.update("UPDATE activity SET status = 'SOFT_DELETED', deleted_at = now() WHERE id = ?", deleted)
        trip(otherId, "Not mine", "2020-03-10")
        val tripId = trip(userId, "Starts today", "2018-03-10")
        val today = LocalDate.parse("2025-03-10")
        val initial = onThisDay.page(userId, today, 30, null).entries
        assertEquals(listOf(tripId), initial.map { it.activityId })
        assertEquals(LogbookKind.TRIP, initial.single().kind)

        val visits = (2010..2014).map { year -> visit(userId, cityB, "$year-03-10", "EXACT_DAY") }
        val expected = listOf(tripId) + visits.asReversed()
        val first = onThisDay.page(userId, today, 2, null)
        assertEquals(expected.take(3), first.highlights.map { it.activityId })
        assertEquals(expected.take(2), first.entries.map { it.activityId })
        assertNotNull(first.nextCursor)
        val second = onThisDay.page(userId, today, 10, first.nextCursor)
        assertTrue(second.highlights.isEmpty())
        assertEquals(expected.drop(2), second.entries.map { it.activityId })
        assertNull(second.nextCursor)
    }

    @Test
    fun `two trips starting the same day both appear`() {
        trip(userId, "Morning", "2022-07-14")
        trip(userId, "Evening", "2022-07-14")
        assertEquals(2, onThisDay.page(userId, LocalDate.parse("2025-07-14"), 30, null).entries.size)
    }

    @Test
    fun `feb 29 matches only on feb 29 and duplicate visits collapse to one event`() {
        visit(userId, cityA, "2020-02-29", "EXACT_DAY")
        visit(userId, cityA, "2020-02-29", "EXACT_DAY")
        assertTrue(onThisDay.page(userId, LocalDate.parse("2025-02-28"), 30, null).entries.isEmpty())
        assertTrue(onThisDay.page(userId, LocalDate.parse("2025-03-01"), 30, null).entries.isEmpty())
        assertEquals(1, onThisDay.page(userId, LocalDate.parse("2028-02-29"), 30, null).entries.size)
    }

    @Test
    fun `flights use the local departure day and echo through a shared airport`() {
        val (a, b, c) = jdbc.queryForList("SELECT geo_entity_id FROM airport_detail ORDER BY geo_entity_id LIMIT 3", UUID::class.java).filterNotNull()
        val older = dateOnlyFlight(userId, a, b, "2019-09-09")
        val newer = timedFlight(userId, a, c, "2022-09-09T23:50", "2022-09-10T03:10") // near midnight: stays on Sep 9
        val page = onThisDay.page(userId, LocalDate.parse("2025-09-09"), 30, null)
        assertEquals(listOf(newer, older), page.entries.map { it.activityId })
        assertEquals(listOf(older), page.entries[0].echoes.map { it.activityId })
        assertNotNull(page.entries[0].echoes.single().sharedAirports)
        assertEquals(newer, page.entries[0].targetId)
        assertTrue(onThisDay.page(userId, LocalDate.parse("2025-09-10"), 30, null).entries.isEmpty())
    }

    @Test
    fun `default page handles more than three memories and keeps distinct flights`() {
        val (a, b) = jdbc.queryForList("SELECT geo_entity_id FROM airport_detail ORDER BY geo_entity_id LIMIT 2", UUID::class.java).filterNotNull()
        val f1 = dateOnlyFlight(userId, a, b, "2020-06-01")
        val f2 = dateOnlyFlight(userId, a, b, "2020-06-01")
        repeat(30) { trip(userId, "Trip $it", "2020-06-01") }
        val today = LocalDate.parse("2025-06-01")
        val page = onThisDay.page(userId, today, 30, null)
        assertEquals(3, page.highlights.size)
        assertEquals(30, page.entries.size)
        assertNotNull(page.nextCursor)
        val next = onThisDay.page(userId, today, 30, page.nextCursor)
        val ids = (page.entries + next.entries).map { it.activityId }
        assertEquals(32, ids.size)
        assertEquals(32, ids.toSet().size)
        assertTrue(f1 in ids && f2 in ids)
        assertNull(next.nextCursor)
    }

    @Test
    fun `echo examples are bounded but total is exact`() {
        for (year in 2000..2020) visit(userId, cityA, "$year-06-15", "EXACT_DAY")
        val page = onThisDay.page(userId, LocalDate.parse("2025-06-15"), 1, null)
        val newest = page.entries.single()
        assertEquals(20, newest.echoCount)
        assertEquals(OnThisDayService.MAX_ECHOES, newest.echoes.size)
        assertEquals("2019-06-15", newest.echoes.first().occurredOn.toString())
        assertEquals("2008-06-15", newest.echoes.last().occurredOn.toString())
        assertEquals(3, page.highlights.size)
    }

    private fun activity(user: UUID, type: String): UUID {
        val id = UUID.randomUUID()
        jdbc.update("INSERT INTO activity(id, user_id, activity_type, status) VALUES (?, ?, ?, 'COMPLETED')", id, user, type)
        return id
    }

    private fun trip(user: UUID, title: String, on: String?): UUID {
        val id = activity(user, "CAR_TRIP")
        jdbc.update(
            """INSERT INTO road_trip_entry(id, user_id, activity_id, title, capture_mode, status, starts_on, ends_on)
               VALUES (?, ?, ?, ?, 'HISTORICAL_CITIES', 'COMPLETED', ?, ?)""".trimIndent(),
            UUID.randomUUID(), user, id, title, on?.let(LocalDate::parse), on?.let(LocalDate::parse)
        )
        return id
    }

    private fun visit(user: UUID, place: UUID, on: String, precision: String): UUID {
        val id = activity(user, "VISIT")
        jdbc.update(
            """INSERT INTO visit_episode(id, user_id, activity_id, geo_entity_id, date_precision, starts_on, ends_on, source)
               VALUES (?, ?, ?, ?, ?, ?, ?, 'MANUAL_USER')""".trimIndent(),
            UUID.randomUUID(), user, id, place, precision, LocalDate.parse(on), LocalDate.parse(on)
        )
        return id
    }

    private fun dateOnlyFlight(user: UUID, from: UUID, to: UUID, on: String): UUID {
        val id = activity(user, "FLIGHT")
        jdbc.update(
            """INSERT INTO flight_activity(activity_id, user_id, provider_code, provider_candidate_id, origin_airport_id, destination_airport_id,
                   time_precision, scheduled_departure_date, scheduled_arrival_date, flight_status)
               VALUES (?, ?, 'MANUAL', ?, ?, ?, 'DATE_ONLY', ?, ?, 'COMPLETED')""".trimIndent(),
            id, user, "otd:$id", from, to, LocalDate.parse(on), LocalDate.parse(on)
        )
        return id
    }

    private fun timedFlight(user: UUID, from: UUID, to: UUID, dep: String, arr: String): UUID {
        val id = activity(user, "FLIGHT")
        jdbc.update(
            """INSERT INTO flight_activity(activity_id, user_id, provider_code, provider_candidate_id, flight_number, origin_airport_id, destination_airport_id,
                   scheduled_departure_local, scheduled_departure_zone, scheduled_departure_offset, scheduled_departure_at,
                   scheduled_arrival_local, scheduled_arrival_zone, scheduled_arrival_offset, scheduled_arrival_at, flight_status)
               VALUES (?, ?, 'MANUAL', ?, 'LO1', ?, ?, ?::timestamp, 'UTC', '+00:00', ?::timestamp AT TIME ZONE 'UTC',
                       ?::timestamp, 'UTC', '+00:00', ?::timestamp AT TIME ZONE 'UTC', 'COMPLETED')""".trimIndent(),
            id, user, "otd:$id", from, to, dep, dep, arr, arr
        )
        return id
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
