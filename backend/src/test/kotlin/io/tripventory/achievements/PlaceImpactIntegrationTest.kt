package io.tripventory.achievements

import io.tripventory.achievements.application.AchievementInputs
import io.tripventory.achievements.application.AchievementService
import io.tripventory.achievements.application.PlaceImpactSelection
import io.tripventory.achievements.application.PlaceImpactService
import io.tripventory.backend.TripventoryApplication
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.testing.SharedPostgisContainer
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.domain.VisitDatePrecision
import java.time.LocalDate
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.mockito.Mockito.clearInvocations
import org.mockito.Mockito.mockingDetails
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers

/** TV-832: the read-only prediction must match the real check-in projection in a PostGIS fixture. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
class PlaceImpactIntegrationTest {
    @MockitoSpyBean private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var impact: PlaceImpactService
    @Autowired private lateinit var visits: VisitEpisodeService
    @Autowired private lateinit var footprint: UserFootprintService
    @Autowired private lateinit var achievements: AchievementService

    private val userId = UUID.fromString("77777777-7777-4777-8777-777777777777")

    @BeforeEach
    fun resetUser() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userId)
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
    }

    @Test
    fun `a predicted first visit equals the real delta after an actual check-in`() {
        val country = jdbc.queryForObject(
            "SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha2 = 'PL' LIMIT 1",
            UUID::class.java,
        )
        val place = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'ATTRACTION', 'TV-832 parity fixture', 'ACTIVE')",
            place,
        )
        jdbc.update(
            """INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
               VALUES (?, ?, ?, 'CONTAINS', 'TEST')""".trimIndent(),
            UUID.randomUUID(), country, place,
        )
        var created: io.tripventory.visits.domain.VisitEpisode? = null
        try {
            val predicted = impact.evaluate(userId, listOf(PlaceImpactSelection(place)))
            val beforeActual = actualTotal()

            created = visits.create(
                userId,
                CreateVisitCommand(
                    geoEntityId = place,
                    precision = VisitDatePrecision.EXACT_DAY,
                    startsOn = LocalDate.of(2026, 12, 24),
                    endsOn = LocalDate.of(2026, 12, 24),
                ),
            )
            val afterActual = actualTotal()

            assertEquals(beforeActual, predicted.travelPoints.beforeTotal)
            assertEquals(afterActual, predicted.travelPoints.afterTotal)
            assertEquals(if (predicted.travelPoints.resolved) afterActual - beforeActual else null, predicted.travelPoints.totalDelta)
            assertEquals(
                1,
                jdbc.queryForObject("SELECT count(*) FROM visit_episode WHERE user_id = ?", Int::class.java, userId),
            )
        } finally {
            created?.let { episode ->
                jdbc.update("DELETE FROM visit_episode WHERE id = ? AND user_id = ?", episode.id, userId)
                jdbc.update("DELETE FROM activity WHERE id = ? AND user_id = ?", episode.activityId, userId)
            }
            jdbc.update("DELETE FROM geo_entity_relationship WHERE child_geo_entity_id = ?", place)
            jdbc.update("DELETE FROM geo_entity WHERE id = ?", place)
        }
    }

    @Test
    fun `one and twenty same-depth places use bounded grouped SQL entry points without writes`() {
        val country = jdbc.queryForObject(
            "SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha2 = 'PL' LIMIT 1",
            UUID::class.java,
        )
        val places = List(PlaceImpactService.MAX_SELECTED_PLACES) { UUID.randomUUID() }
        val sets = List(2) { UUID.randomUUID() }
        try {
            for (set in sets) {
                jdbc.update(
                    "INSERT INTO collection(id, name, collection_kind, system_code, name_key) VALUES (?, 'TV-832 budget fixture', 'SYSTEM_SET', ?, 'test.tv832')",
                    set, "TEST_TV832_$set",
                )
            }
            for (place in places) {
                jdbc.update(
                    "INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'ATTRACTION', 'TV-832 budget fixture', 'ACTIVE')",
                    place,
                )
                jdbc.update(
                    """INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
                       VALUES (?, ?, ?, 'CONTAINS', 'TEST')""".trimIndent(),
                    UUID.randomUUID(), country, place,
                )
                for (set in sets) {
                    jdbc.update(
                        "INSERT INTO collection_member(id, collection_id, geo_entity_id) VALUES (?, ?, ?)",
                        UUID.randomUUID(), set, place,
                    )
                }
            }
            val before = jdbc.queryForObject("SELECT count(*) FROM activity WHERE user_id = ?", Int::class.java, userId)
            impact.evaluate(userId, listOf(PlaceImpactSelection(places.first()))) // warm shared catalogue
            fun countQueries(selected: List<UUID>): Int {
                clearInvocations(jdbc)
                val result = impact.evaluate(userId, selected.map { PlaceImpactSelection(it) })
                assertEquals(selected.size, result.places.size)
                for (set in sets) {
                    val progress = result.setProgress.single { it.collectionId == set }
                    assertEquals(0, progress.beforeCollected)
                    assertEquals(selected.size, progress.afterCollected)
                    assertEquals(places.size, progress.total)
                }
                // Count real SQL-string JDBC entry points on the Spring-managed template;
                // same-depth fixtures make the batch shape comparable. This is not a
                // wall-time budget or a count of physical network round trips.
                return mockingDetails(jdbc).invocations.count {
                    it.method.name in setOf("query", "queryForObject", "queryForList", "execute") &&
                        it.arguments.firstOrNull() is String
                }
            }
            val single = countQueries(places.take(1))
            val maximum = countQueries(places)
            assertTrue(single > 0, "The spy must observe real SQL calls")
            assertEquals(single, maximum, "Query entry points must not grow with selection count")
            assertEquals(before, jdbc.queryForObject("SELECT count(*) FROM activity WHERE user_id = ?", Int::class.java, userId))
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM visit_episode WHERE user_id = ?", Int::class.java, userId))
        } finally {
            for (set in sets) {
                jdbc.update("DELETE FROM collection_member WHERE collection_id = ?", set)
                jdbc.update("DELETE FROM collection WHERE id = ?", set)
            }
            for (place in places) {
                jdbc.update("DELETE FROM geo_entity_relationship WHERE child_geo_entity_id = ?", place)
                jdbc.update("DELETE FROM geo_entity WHERE id = ?", place)
            }
        }
    }

    private fun actualTotal(): Int {
        val projection = footprint.projection(userId)
        val view = achievements.achievements(
            AchievementInputs(
                countryIds = projection.result.countedCountries.map(UUID::fromString).toSet(),
                airportIds = projection.result.airports.keys.map(UUID::fromString).toSet(),
                placeIds = projection.result.places.keys.map(UUID::fromString).toSet(),
            )
        )
        return view.totalTp.total
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_place_impact_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
