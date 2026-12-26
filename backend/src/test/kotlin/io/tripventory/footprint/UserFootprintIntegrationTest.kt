package io.tripventory.footprint

import io.tripventory.backend.TripventoryApplication
import io.tripventory.countries.infrastructure.jdbc.postgresEpochMicros
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.testing.SharedPostgisContainer
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.domain.VisitDatePrecision
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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
class UserFootprintIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var visits: VisitEpisodeService
    @Autowired private lateinit var footprint: UserFootprintService

    private val userId: UUID = UUID.fromString("44444444-4444-4444-8444-444444444411")

    @BeforeEach
    fun reset() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userId)
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
    }

    private fun entity(type: String, name: String): UUID = UUID.randomUUID().also {
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, ?, ?)", it, type, name)
    }

    private fun edge(parent: UUID, child: UUID, type: String) = jdbc.update(
        "INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, ?, 'TEST')",
        UUID.randomUUID(), parent, child, type
    )

    @Test
    fun `attraction propagates to city and unit at read time only through the boundary edge and writes no synthetic rows`() {
        val unit = entity("TERRITORIAL_UNIT", "Testland")
        val city = entity("CITY", "Testville")
        val inside = entity("ATTRACTION", "Inside museum")
        val outside = entity("ATTRACTION", "Outside castle")
        edge(unit, city, "PART_OF")
        edge(city, inside, "WITHIN_CITY_BOUNDARY")
        edge(city, outside, "CONTAINS") // administrative containment alone never propagates (OD-01)

        visits.create(userId, CreateVisitCommand(inside, VisitDatePrecision.EXACT_DAY, LocalDate.of(2025, 5, 1), LocalDate.of(2025, 5, 1), UUID.randomUUID()))
        visits.create(userId, CreateVisitCommand(outside, VisitDatePrecision.UNKNOWN))

        val synthetic = jdbc.queryForObject("SELECT count(*) FROM visit_episode WHERE user_id = ? AND source = 'DERIVED_PROPAGATION'", Int::class.java, userId)
        assertEquals(0, synthetic)

        val result = footprint.footprint(userId)
        val because = result.cities.getValue(city.toString())
        assertEquals(1, because.size)
        assertEquals(listOf(inside.toString(), city.toString()), because.single().path)
        assertTrue(unit.toString() in result.territorialUnits)
    }

    @Test
    fun `migration soft deletes legacy note free derived rows`() {
        val city = entity("CITY", "Legacy city")
        val activity = UUID.randomUUID()
        jdbc.update("INSERT INTO activity(id, user_id, activity_type, status) VALUES (?, ?, 'VISIT', 'COMPLETED')", activity, userId)
        jdbc.update(
            "INSERT INTO visit_episode(id, user_id, activity_id, geo_entity_id, date_precision, source) VALUES (?, ?, ?, ?, 'UNKNOWN', 'DERIVED_PROPAGATION')",
            UUID.randomUUID(), userId, activity, city
        )
        // Footprint ignores legacy synthetic rows even before cleanup.
        assertFalse(footprint.footprint(userId).cities.containsKey(city.toString()))
    }

    @Test
    fun `node read keeps two ancestor hops and only the links the graph uses`() {
        val continent = entity("TERRITORIAL_UNIT", "Too far")
        val parent = entity("TERRITORIAL_UNIT", "Parent unit")
        val unit = entity("TERRITORIAL_UNIT", "Unit")
        val city = entity("CITY", "City")
        val administrativeCity = entity("CITY", "Administrative city")
        val attraction = entity("ATTRACTION", "Museum")
        edge(city, attraction, "WITHIN_CITY_BOUNDARY")
        edge(administrativeCity, attraction, "CONTAINS")
        edge(unit, city, "PART_OF")
        edge(parent, unit, "PART_OF")
        edge(continent, parent, "PART_OF")

        val nodes = footprint.nodesFor(userId, setOf(attraction.toString(), UUID.randomUUID().toString()))

        assertEquals(listOf(attraction, city, unit).map(UUID::toString), nodes.keys.toList())
        assertEquals(city.toString(), nodes.getValue(attraction.toString()).withinCityId)
        assertEquals(emptyList<String>(), nodes.getValue(attraction.toString()).territorialUnitIds)
        assertEquals(listOf(unit.toString()), nodes.getValue(city.toString()).territorialUnitIds)
        // The last loaded level still names its own parent, which is not loaded itself.
        assertEquals(listOf(parent.toString()), nodes.getValue(unit.toString()).territorialUnitIds)
        // A touched entity that is also another one's ancestor starts its own two hops.
        assertEquals(
            setOf(attraction, city, unit, parent, continent).map(UUID::toString).toSet(),
            footprint.nodesFor(userId, setOf(attraction.toString(), unit.toString())).keys,
        )
    }

    @Test
    fun `node read uses the airport country only without own units`() {
        val country = entity("TERRITORIAL_UNIT", "Airport country")
        val constituent = entity("TERRITORIAL_UNIT", "Airport constituent")
        val plain = entity("AIRPORT", "Plain airport")
        val split = entity("AIRPORT", "Split airport")
        listOf(plain, split).forEach {
            jdbc.update("INSERT INTO airport_detail(geo_entity_id, country_geo_entity_id) VALUES (?, ?)", it, country)
        }
        edge(constituent, split, "LOCATED_IN")

        val plainNodes = footprint.nodesFor(userId, setOf(plain.toString()))
        assertEquals(listOf(plain, country).map(UUID::toString), plainNodes.keys.toList())
        assertEquals(plainNodes, footprint.nodesFor(userId, setOf(plain.toString().uppercase())))
        assertEquals(listOf(country.toString()), plainNodes.getValue(plain.toString()).territorialUnitIds)

        val splitNodes = footprint.nodesFor(userId, setOf(split.toString()))
        assertEquals(listOf(split, constituent).map(UUID::toString), splitNodes.keys.toList())
        assertEquals(listOf(constituent.toString()), splitNodes.getValue(split.toString()).territorialUnitIds)
    }

    @Test
    fun `visit read keeps every selected country side and undated visits`() {
        val (first, second) = listOf(entity("TERRITORIAL_UNIT", "Side A"), entity("TERRITORIAL_UNIT", "Side B"))
        val border = entity("ATTRACTION", "Border falls")
        val plain = entity("CITY", "Undated city")
        edge(first, border, "PART_OF")
        edge(second, border, "PART_OF")
        val day = LocalDate.of(2024, 2, 29)
        visits.create(userId, CreateVisitCommand(border, VisitDatePrecision.EXACT_DAY, day, day, countryGeoEntityIds = listOf(first, second)))
        visits.create(userId, CreateVisitCommand(plain, VisitDatePrecision.UNKNOWN))

        val result = footprint.footprint(userId)
        val units = result.territorialUnits
        listOf(first, second).forEach { side ->
            assertEquals(listOf(kotlinx.datetime.LocalDate(2024, 2, 29)), units.getValue(side.toString()).map { it.occurredOn }.distinct())
        }
        assertEquals(listOf(null), result.cities.getValue(plain.toString()).map { it.occurredOn })
    }

    @Test
    fun `flight timestamp offsets equal the numeric calculation to the microsecond`() {
        val expected = "((EXTRACT(EPOCH FROM at) - 946684800) * 1000000)::bigint"
        val differences = jdbc.queryForObject(
            """SELECT count(*) FILTER (WHERE ${postgresEpochMicros("at")} IS DISTINCT FROM $expected)
                 FROM (SELECT TIMESTAMPTZ '1902-01-01 00:00:00+00' + step * INTERVAL '21459 seconds 736001 microseconds'
                         FROM generate_series(0, 200000) step
                       UNION ALL
                       SELECT edge::timestamptz + shift * INTERVAL '1 microsecond'
                         FROM unnest(ARRAY['1902-01-01 00:00:00+00', '1970-01-01 00:00:00+00', '2000-01-01 00:00:00+00',
                                           '2038-01-01 00:00:00+00', '0001-01-01 00:00:00+00', '9999-12-31 23:59:59.999999+00']) edge,
                              generate_series(-3, 3) shift
                       UNION ALL SELECT NULL) samples(at)""",
            Int::class.java,
        )
        assertEquals(0, differences)
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_footprint_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
