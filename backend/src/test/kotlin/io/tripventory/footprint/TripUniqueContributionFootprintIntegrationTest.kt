package io.tripventory.footprint

import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.NotFoundException
import io.tripventory.roadtrips.application.HistoricalCityStopInput
import io.tripventory.roadtrips.application.RoadTripService
import io.tripventory.roadtrips.application.TripUniqueContributionService
import io.tripventory.shared.domain.TravelMode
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

/** TV-367: unique trip credit is a private, zero-write footprint scenario. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
class TripUniqueContributionFootprintIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var roadTrips: RoadTripService
    @Autowired private lateinit var visits: VisitEpisodeService
    @Autowired private lateinit var contribution: TripUniqueContributionService
    @Autowired private lateinit var footprint: io.tripventory.footprint.application.UserFootprintService

    private val userId = UUID.fromString("77777777-7777-4777-8777-777777777777")
    private val otherUserId = UUID.fromString("77777777-7777-4777-8777-777777777778")

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_trip_unique_contribution_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }

    @BeforeEach
    fun resetUsers() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?), (?) ON CONFLICT (id) DO NOTHING", userId, otherUserId)
        listOf(userId, otherUserId).forEach { owner ->
            jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", owner)
            jdbc.update("DELETE FROM road_trip_entry WHERE user_id = ?", owner)
            jdbc.update("DELETE FROM activity WHERE user_id = ?", owner)
        }
    }

    @Test
    fun `two trips in one country keep the country and credit each unique city`() {
        val paris = parisId()
        val france = frenchParent(paris)
        val lyon = seedSecondFrenchCity(france)
        assertTrue(paris != lyon)
        val first = trip("Paris", paris)
        // Establish that France really is credited before comparing two distinct cities.
        val alone = contribution.evaluate(userId, first.id, "en")
        assertEquals(listOf(france.toString()), alone.countries.map { it.entityId })
        val second = trip("Lyon", lyon)
        val onlyFirst = contribution.evaluate(userId, first.id, "en")
        val onlySecond = contribution.evaluate(userId, second.id, "en")
        assertTrue(onlyFirst.countries.isEmpty())
        assertTrue(onlySecond.countries.isEmpty())
        assertEquals(listOf(paris.toString()), onlyFirst.cities.map { it.entityId })
        assertEquals("Paris", onlyFirst.cities.single().stopName)
        assertEquals(listOf(lyon.toString()), onlySecond.cities.map { it.entityId })
        assertEquals("Lyon", onlySecond.cities.single().stopName)
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM road_trip_entry WHERE user_id = ?", Int::class.java, userId))
    }

    @Test
    fun `independent visit keeps credit without changing the footprint`() {
        val paris = parisId()
        val trip = trip("Paris", paris)
        visits.create(userId, CreateVisitCommand(paris, VisitDatePrecision.EXACT_DAY, LocalDate.of(2024, 5, 1), LocalDate.of(2024, 5, 1)))
        val before = footprint.footprint(userId)
        val result = contribution.evaluate(userId, trip.id, "en")
        assertTrue(result.cities.none { it.entityId == paris.toString() })
        assertEquals(before, footprint.footprint(userId))
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM road_trip_entry WHERE user_id = ?", Int::class.java, userId))
    }

    @Test
    fun `another account cannot read the contribution`() {
        val trip = trip("Paris", parisId())
        assertThrows(NotFoundException::class.java) { contribution.evaluate(otherUserId, trip.id, "en") }
    }

    private fun trip(title: String, city: UUID) = roadTrips.createHistorical(
        userId, title, LocalDate.of(2024, 6, 1), LocalDate.of(2024, 6, 2),
        listOf(HistoricalCityStopInput(city)), null, TravelMode.CAR,
    )

    private fun parisId(): UUID {
        // LocalReferenceDataSeeder pins this exact reference city; names need not be unique
        // in a larger catalogue. Use the existing identity rather than an arbitrary name match.
        val id = UUID.fromString("20000000-0000-4000-8000-000000000003")
        assertEquals(1, jdbc.queryForObject(
            "SELECT count(*) FROM geo_entity WHERE id = ? AND entity_type = 'CITY' AND canonical_name = 'Paris'",
            Int::class.java, id,
        ))
        return id
    }

    private fun frenchParent(paris: UUID): UUID = requireNotNull(jdbc.queryForObject(
        """SELECT DISTINCT r.parent_geo_entity_id FROM geo_entity_relationship r
           JOIN territorial_unit_detail t ON t.geo_entity_id = r.parent_geo_entity_id
           WHERE r.child_geo_entity_id = ? AND r.relationship_type = 'CONTAINS'
             AND r.source_code = 'LOCAL_FIXTURE' AND t.iso_3166_1_alpha3 = 'FRA'""".trimIndent(),
        UUID::class.java, paris,
    ))

    /** The minimal local reference catalogue contains Paris, not Lyon. Seed only this test DB. */
    private fun seedSecondFrenchCity(france: UUID): UUID {
        val id = UUID.nameUUIDFromBytes("TV-367:fixture:Lyon".toByteArray())
        jdbc.update(
            "INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'CITY', 'Lyon') ON CONFLICT (id) DO NOTHING",
            id,
        )
        jdbc.update(
            "INSERT INTO city_detail(geo_entity_id, settlement_kind) VALUES (?, 'CITY') ON CONFLICT (geo_entity_id) DO NOTHING",
            id,
        )
        jdbc.update(
            """INSERT INTO geo_entity_geometry(id, geo_entity_id, geometry_role, geom, source_code)
               VALUES (?, ?, 'PRIMARY', ST_SetSRID(ST_Point(?, ?), 4326), 'LOCAL_FIXTURE')
               ON CONFLICT (id) DO NOTHING""".trimIndent(),
            UUID.nameUUIDFromBytes("TV-367:fixture:Lyon:point".toByteArray()), id, 4.8357, 45.7640,
        )
        jdbc.update(
            """INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
               VALUES (?, ?, ?, 'CONTAINS', 'LOCAL_FIXTURE') ON CONFLICT DO NOTHING""".trimIndent(),
            UUID.nameUUIDFromBytes("TV-367:fixture:Lyon:FRA".toByteArray()), france, id,
        )
        assertEquals(1, jdbc.queryForObject(
            "SELECT count(*) FROM geo_entity WHERE id = ? AND entity_type = 'CITY' AND canonical_name = 'Lyon'",
            Int::class.java, id,
        ))
        assertEquals(france, frenchParent(id))
        return id
    }
}
