package io.tripventory.collections

import io.tripventory.backend.TripventoryApplication
import io.tripventory.collections.application.RegionalCollectionService
import io.tripventory.collections.application.RegionalEdition
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.shared.domain.footprint.GeoType
import io.tripventory.shared.domain.footprint.RegionalPresenceCriterion
import io.tripventory.shared.domain.footprint.RegionalPresenceTarget
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Bean
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(
    classes = [TripventoryApplication::class, RegionalCollectionIntegrationTest.Fixture::class],
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["tripventory.local.demo-data.enabled=false"],
)
@ActiveProfiles("local")
class RegionalCollectionIntegrationTest {
    @LocalServerPort private var port: Int = 0
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var collections: RegionalCollectionService
    @Autowired private lateinit var footprint: UserFootprintService

    @TestConfiguration(proxyBeanMethods = false)
    class Fixture {
        @Bean
        fun syntheticEdition(): RegionalEdition {
            fun target(id: UUID) = RegionalPresenceTarget(id.toString(), types.getValue(id))
            return RegionalEdition(
                "quartet", "synthetic-1", listOf("catalonia", "andorra", "valencia", "balearics"),
                listOf(
                    RegionalPresenceCriterion("catalonia", setOf(target(bcn), target(gro), target(city), target(sight))),
                    RegionalPresenceCriterion("andorra", setOf(target(ad))),
                    RegionalPresenceCriterion("valencia", setOf(target(valencia))),
                    RegionalPresenceCriterion("balearics", setOf(target(palma))),
                ),
                visibleCityIds = setOf(city, valencia, palma), fixedIsoIds = setOf(ad),
            )
        }
    }

    private fun activity(type: String, user: UUID = owner, status: String = "COMPLETED") = UUID.randomUUID().also {
        jdbc.update("INSERT INTO activity(id,user_id,activity_type,status) VALUES (?,?,?,?)", it, user, type, status)
    }

    private fun flight(from: UUID, to: UUID, hour: Int, status: String = "COMPLETED", actual: UUID? = null): UUID {
        val generic = when (status) {
            "PLANNED", "UNCONFIRMED" -> "PLANNED"
            "CANCELLED" -> "CANCELLED"
            else -> "COMPLETED"
        }
        val id = activity("FLIGHT", status = generic)
        val dep = LocalDateTime.of(2025, 1, 2, hour, 0)
        val arr = dep.plusHours(1)
        jdbc.update(
            """INSERT INTO flight_activity(activity_id,user_id,provider_code,provider_candidate_id,flight_number,
               origin_airport_id,destination_airport_id,actual_destination_airport_id,flight_status,
               scheduled_departure_local,scheduled_departure_zone,scheduled_departure_offset,scheduled_departure_at,
               scheduled_arrival_local,scheduled_arrival_zone,scheduled_arrival_offset,scheduled_arrival_at)
               VALUES (?,?,'MANUAL',?,'XX601',?,?,?,?,?,'UTC','+00:00',?,?,'UTC','+00:00',?)""",
            id, owner, id.toString(), from, to, actual, status,
            dep, dep.atOffset(ZoneOffset.UTC), arr, arr.atOffset(ZoneOffset.UTC),
        )
        return id
    }

    private fun visit(entity: UUID, user: UUID = owner) = UUID.randomUUID().also {
        jdbc.update(
            """INSERT INTO visit_episode(id,user_id,activity_id,geo_entity_id,date_precision,starts_on,ends_on,source)
               VALUES (?,?,?,?,'EXACT_DAY','2025-01-03','2025-01-03','MANUAL_USER')""",
            it, user, activity("VISIT", user), entity,
        )
    }

    private fun delete(id: UUID) {
        jdbc.update("UPDATE activity SET status='SOFT_DELETED',deleted_at=now(),status_before_delete=status WHERE id=?", id)
    }

    private fun restore(id: UUID) {
        jdbc.update("UPDATE activity SET status=status_before_delete,deleted_at=NULL,status_before_delete=NULL WHERE id=?", id)
    }

    private fun read() = collections.read(owner, "quartet")

    @Test
    fun `owner reads track actual endpoints onward imports overrides corrections and confirmed stops`() {
        listOf(owner, other).forEach { jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT DO NOTHING", it) }
        types.forEach { (id, type) ->
            jdbc.update("INSERT INTO geo_entity(id,entity_type,canonical_name) VALUES (?,?,?)", id, type.name, "Fixture $id")
            if (type == GeoType.AIRPORT) jdbc.update("INSERT INTO airport_detail(geo_entity_id) VALUES (?)", id)
        }
        jdbc.update("INSERT INTO geo_entity_country_category(geo_entity_id,category_code,source_code) VALUES (?,'ISO_3166_1_ENTITY','TEST')", ad)
        val foreign = visit(palma, other)
        visit(es)
        visit(bcn)
        flight(bcn, mad, 1)
        flight(mad, bcn, 2, "CANCELLED")
        flight(mad, gro, 3, "UNCONFIRMED")
        flight(mad, bcn, 4, "PLANNED")
        flight(gro, bcn, 5, "DIVERTED", mad)
        flight(mad, bcn, 6, "DIVERTED") // missing actual endpoint cannot prove the scheduled region
        assertEquals("UNVISITED", read().state)
        assertNull(collections.read(owner, "withheld").total)

        val landed = flight(mad, gro, 7, "DIVERTED", bcn)
        val first = read()
        assertEquals(1, first.collected)
        assertEquals(4, first.total)
        assertEquals("PARTIAL", first.state)
        assertEquals(listOf("andorra", "valencia", "balearics"), first.missingCriterionIds)
        val proof = first.members.first().evidence.single()
        assertEquals(bcn.toString(), proof.entityId)
        assertEquals(landed.toString(), proof.target.id)
        assertFalse(city.toString() in footprint.footprint(owner).cities)
        val onward = flight(bcn, mad, 14, "PLANNED")
        assertEquals(1, read().collected) // six hours exactly
        jdbc.update("INSERT INTO user_country_counting_options(user_id,transit_threshold_minutes) VALUES (?,361)", owner)
        assertEquals(0, read().collected)
        jdbc.update("INSERT INTO flight_country_stay_override(activity_id,user_id,mode) VALUES (?,?,'COUNT')", landed, other)
        assertEquals(0, read().collected)
        jdbc.update("UPDATE flight_country_stay_override SET user_id=? WHERE activity_id=?", owner, landed)
        assertEquals(1, read().collected)
        delete(landed)
        assertEquals(0, read().collected)
        restore(landed)
        assertEquals(1, read().collected)
        delete(onward)
        jdbc.update("UPDATE flight_country_stay_override SET mode='TRANSIT' WHERE activity_id=?", landed)
        assertEquals(0, read().collected)

        val tripActivity = activity("CAR_TRIP")
        val trip = UUID.randomUUID()
        jdbc.update(
            """INSERT INTO road_trip_entry(id,user_id,activity_id,title,capture_mode,status,starts_on,ends_on)
               VALUES (?,?,?,'Fixture','HISTORICAL_CITIES','COMPLETED','2025-01-01','2025-01-02')""",
            trip, owner, tripActivity,
        )
        jdbc.update(
            """INSERT INTO road_trip_city_stop(id,road_trip_id,user_id,ordinal,city_geo_entity_id,is_transit)
               VALUES (?,?,?,0,?,true)""", UUID.randomUUID(), trip, owner, city,
        )
        assertEquals(0, read().collected)
        jdbc.update("UPDATE road_trip_city_stop SET is_transit=false WHERE road_trip_id=?", trip)
        for (status in listOf("PLANNED", "CANCELLED", "CONFIRMED")) {
            jdbc.update("UPDATE activity SET status=? WHERE id=?", status, tripActivity)
            assertEquals(0, read().collected)
        }
        jdbc.update("UPDATE activity SET status='COMPLETED' WHERE id=?", tripActivity)
        assertEquals(trip.toString(), read().members.first().evidence.single().target.id)
        delete(tripActivity)
        assertEquals(0, read().collected)
        restore(tripActivity)
        jdbc.update("UPDATE road_trip_city_stop SET city_geo_entity_id=? WHERE road_trip_id=?", sight, trip)
        val stopProof = read().members.first().evidence.single()
        assertEquals(sight.toString(), stopProof.entityId)
        assertEquals("TRIP_STOP", stopProof.sourceKind)
        assertEquals(trip.toString(), stopProof.target.id)
        val direct = visit(sight)
        val activityId = requireNotNull(jdbc.queryForObject("SELECT activity_id FROM visit_episode WHERE id=?", UUID::class.java, direct))
        for (status in listOf("PLANNED", "CANCELLED", "CONFIRMED")) {
            jdbc.update("UPDATE activity SET status=? WHERE id=?", status, activityId)
            assertEquals(trip.toString(), read().members.first().evidence.single().target.id)
        }
        jdbc.update("UPDATE activity SET status='COMPLETED' WHERE id=?", activityId)
        delete(activityId)
        assertEquals(trip.toString(), read().members.first().evidence.single().target.id)
        restore(activityId)
        assertEquals(2, read().members.first().evidence.size)
        jdbc.update("UPDATE road_trip_city_stop SET city_geo_entity_id=? WHERE road_trip_id=?", valencia, trip)
        assertEquals(direct.toString(), read().members.first().evidence.single().target.id)
        visit(ad)
        val before = read()
        assertEquals(3, before.collected)
        jdbc.update("INSERT INTO user_country_category_preference(user_id,category_code,included) VALUES (?,'ISO_3166_1_ENTITY',true)", owner)
        assertEquals(before, read())
        assertEquals(1, collections.read(other, "quartet").collected)

        val request = HttpRequest.newBuilder(URI.create(
            "http://localhost:$port/api/v1/collections/regional/quartet?userId=$other",
        )).GET().build()
        val response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString())
        assertEquals(200, response.statusCode())
        assertTrue(response.headers().firstValue("Cache-Control").orElse("").contains("no-store"))
        assertFalse(response.body().contains(foreign.toString()))
        assertTrue(response.body().contains(direct.toString()))
        assertEquals(3, ObjectMapper().readTree(response.body()).get("collected").asInt())
        visit(palma)
        val count = jdbc.queryForObject("SELECT count(*) FROM visit_episode WHERE user_id=?", Long::class.java, owner)
        assertEquals("COMPLETE", read().state)
        assertEquals(count, jdbc.queryForObject("SELECT count(*) FROM visit_episode WHERE user_id=?", Long::class.java, owner))
    }

    companion object {
        private val owner = UUID.randomUUID()
        private val other = UUID.randomUUID()
        private val bcn = UUID.randomUUID()
        private val gro = UUID.randomUUID()
        private val mad = UUID.randomUUID()
        private val city = UUID.randomUUID()
        private val sight = UUID.randomUUID()
        private val valencia = UUID.randomUUID()
        private val palma = UUID.randomUUID()
        private val es = UUID.randomUUID()
        private val ad = UUID.randomUUID()
        private val types = mapOf(
            bcn to GeoType.AIRPORT, gro to GeoType.AIRPORT, mad to GeoType.AIRPORT,
            city to GeoType.CITY, sight to GeoType.ATTRACTION, valencia to GeoType.CITY,
            palma to GeoType.CITY, es to GeoType.TERRITORIAL_UNIT, ad to GeoType.TERRITORIAL_UNIT,
        )

        @JvmStatic
        @DynamicPropertySource
        fun datasource(registry: DynamicPropertyRegistry) {
            registry.add("tripventory.local.user-id") { owner.toString() }
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_regional_presence_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
