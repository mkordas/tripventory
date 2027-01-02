package io.tripventory.experience.api

import io.tripventory.backend.TripventoryApplication
import io.tripventory.experience.application.ExperienceCatalogueSource
import io.tripventory.experience.application.ExperienceGuideReader
import io.tripventory.explore.application.ExploreIdentity
import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.connect.application.tools.GetPlaceDetailsTool
import io.tripventory.connect.domain.ConnectPrincipal
import io.tripventory.connect.domain.ConnectScope
import io.tripventory.shared.api.ExperienceGuideDto
import io.tripventory.sights.application.CuratedSightCatalogLoader
import io.tripventory.testing.SharedPostgisContainer
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.greaterThan
import org.hamcrest.Matchers.hasItem
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.AfterEach
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.http.HttpHeaders
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.context.WebApplicationContext
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/** Real PostGIS HTTP integration test for `GET /api/v1/places/{id}/experience`. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
@Import(PlaceExperienceIntegrationTest.FixedClock::class)
class PlaceExperienceIntegrationTest {
    @TestConfiguration(proxyBeanMethods = false)
    class FixedClock {
        @Bean
        @Primary
        fun fixedClock(): Clock =
            Clock.fixed(TEST_TODAY.atStartOfDay(ZoneOffset.UTC).toInstant(), ZoneOffset.UTC)
    }

    @Autowired private lateinit var context: WebApplicationContext
    @Autowired private lateinit var source: ExperienceCatalogueSource
    @Autowired private lateinit var experience: ExperienceGuideReader
    @Autowired private lateinit var connectDetails: GetPlaceDetailsTool
    @Autowired private lateinit var jdbc: JdbcTemplate

    private val testOwnedAttractions = mutableListOf<UUID>()

    private fun unseededFixture(): UUID = UUID.randomUUID().also { id ->
        jdbc.update(
            "INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'ATTRACTION', 'Test unseeded place', 'ACTIVE')",
            id,
        )
        testOwnedAttractions += id
    }

    @AfterEach
    fun deleteTestOwnedAttractions() {
        testOwnedAttractions.forEach { id -> jdbc.update("DELETE FROM geo_entity WHERE id = ?", id) }
        testOwnedAttractions.clear()
    }

    private val mockMvc: MockMvc by lazy {
        MockMvcBuilders.webAppContextSetup(context).build()
    }

    @Test
    @Transactional
    fun `inactive alternative target is omitted without breaking the guide`() {
        val colosseumId = CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:colosseum")
        val eiffelTowerId = CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:eiffel-tower")
        jdbc.update("UPDATE geo_entity SET lifecycle_status = 'HISTORICAL' WHERE id = ?", eiffelTowerId)

        val guide = checkNotNull(experience.guide(colosseumId, LanguagePreferences.fromAcceptLanguage("en"), LocalDate.of(2026, 12, 22)))
        assertTrue(guide.alternatives.isEmpty())
        assertTrue(guide.hasFreshContent)
    }

    @Test
    fun `every bound experience identity resolves to an active attraction in PostGIS`() {
        val ids = source.boundEntityIds
        assertTrue(ids.size >= 12, "Expected the original ten anchors and both independent Antelope Canyon sections")
        val inactive = ids.filterNot { id ->
            jdbc.queryForObject(
                """SELECT EXISTS (
                       SELECT 1 FROM geo_entity
                       WHERE id = ? AND entity_type = 'ATTRACTION' AND lifecycle_status = 'ACTIVE'
                   )""".trimIndent(),
                Boolean::class.java,
                id,
            ) == true
        }
        assertTrue(inactive.isEmpty(), "Unknown or inactive experience guide IDs: $inactive")
    }

    @Test
    fun `serves localized Colosseum experience guide and 204 for unseeded active attraction`() {
        val colosseumId = CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:colosseum")
        val eiffelTowerId = CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:eiffel-tower")
        mockMvc.perform(get("/api/v1/places/$colosseumId/experience").header("Accept-Language", "en"))
            .andExpect(status().isOk)
            .andExpect(header().stringValues(HttpHeaders.VARY, hasItem(HttpHeaders.ACCEPT_LANGUAGE)))
            .andExpect(jsonPath("$.attractionId").value(colosseumId.toString()))
            .andExpect(jsonPath("$.typicalDuration.minMinutes").value(75))
            .andExpect(jsonPath("$.factors[?(@.code=='TIME_LIMIT_INSIDE')]").isNotEmpty)
            .andExpect(jsonPath("$.variants[?(@.variantId=='arena' && @.label=='ARENA_ACCESS')]").isNotEmpty)
            .andExpect(jsonPath("$.variants[?(@.variantId=='standard' && @.label=='AMPHITHEATRE_ENTRY')]").isNotEmpty)
            .andExpect(jsonPath("$.alternatives[?(@.targetAttractionId=='$eiffelTowerId' && @.targetName=='Eiffel Tower')]").isNotEmpty)

        mockMvc.perform(get("/api/v1/places/$colosseumId/experience").header("Accept-Language", "pl"))
            .andExpect(status().isOk)
            .andExpect(header().stringValues(HttpHeaders.VARY, hasItem(HttpHeaders.ACCEPT_LANGUAGE)))
            .andExpect(jsonPath("$.proTip", containsString("75 minut")))

        // A test-owned active attraction remains unbound even when real catalogue coverage reaches 100%.
        val unseededId = unseededFixture()
        mockMvc.perform(get("/api/v1/places/$unseededId/experience"))
            .andExpect(status().isNoContent)
            .andExpect(header().stringValues(HttpHeaders.VARY, hasItem(HttpHeaders.ACCEPT_LANGUAGE)))

        mockMvc.perform(get("/api/v1/places/${UUID.randomUUID()}/experience"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("not_found"))
    }

    @Test
    fun `Connect uses the same localized fresh guide and bulk read omits unbound ids`() {
        val colosseumId = CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:colosseum")
        val eiffelTowerId = CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:eiffel-tower")
        val unseededId = unseededFixture()
        val missing = UUID.randomUUID()
        val today = TEST_TODAY
        val language = LanguagePreferences.fromAcceptLanguage("pl")
        val expected = checkNotNull(experience.guide(colosseumId, language, today))
        val alternative = expected.alternatives.single()
        assertEquals(eiffelTowerId.toString(), alternative.targetAttractionId)
        assertEquals("Wieża Eiffla", alternative.targetName)
        val bulk = experience.guides(listOf(colosseumId, colosseumId, unseededId, missing), language, today)
        assertEquals(mapOf(colosseumId to expected), bulk)
        assertTrue(expected.proTip.orEmpty().contains("75 minut"))

        val principal = ConnectPrincipal(UUID.randomUUID(), UUID.randomUUID(), "test", "test",
            "https://api.tripventory.app/mcp", setOf(ConnectScope.DISCOVERY_READ.value))
        val result = connectDetails.execute(principal, mapOf("geoEntityId" to colosseumId.toString(), "locale" to "pl"))
        assertFalse(result.isError)
        val payload = result.structuredContent as Map<*, *>
        assertEquals(expected, payload["experienceGuide"] as? ExperienceGuideDto)
    }

    @Test
    fun `seasonal discovery and coverage expose active canonical attractions only`() {
        val colosseumId = CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:colosseum")
        val expectedActive = jdbc.queryForObject(
            "SELECT count(*) FROM geo_entity e WHERE ${ExploreIdentity.PUBLISHED}",
            Long::class.java,
        ) ?: 0L
        val today = TEST_TODAY
        val activeBoundIds = source.boundEntityIds.filter { id ->
            jdbc.queryForObject(
                """SELECT EXISTS (
                       SELECT 1 FROM geo_entity
                       WHERE id = ? AND entity_type = 'ATTRACTION' AND lifecycle_status = 'ACTIVE'
                   )""".trimIndent(),
                Boolean::class.java,
                id,
            ) == true
        }
        val expectedGuides = activeBoundIds.mapNotNull { source.buildGuide(it, "en", today) }.filter { it.hasVerifiedContent }
        val expectedKnownSeasons = expectedGuides.count {
            !it.stale && it.bestMonths.isNotEmpty() || it.variants.any { variant -> variant.bestMonths.isNotEmpty() }
        }
        val expectedTop1000Ids = jdbc.query(
            "SELECT s.geo_entity_id FROM current_sight_score s JOIN geo_entity e ON e.id = s.geo_entity_id " +
                "WHERE ${ExploreIdentity.PUBLISHED} ORDER BY s.score_ordinal LIMIT 1000",
            { rs, _ -> rs.getObject("geo_entity_id", UUID::class.java) },
        ).toSet()
        val expectedTop1000Guides = expectedGuides.count { UUID.fromString(it.attractionId) in expectedTop1000Ids }
        mockMvc.perform(get("/api/v1/places/experience-calendar"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$[?(@.attractionId=='$colosseumId')]").isNotEmpty)
        mockMvc.perform(get("/api/v1/places/experience-coverage"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.activeAttractions").value(expectedActive))
            .andExpect(jsonPath("$.attractionsWithFreshGuide").value(expectedGuides.size))
            .andExpect(jsonPath("$.attractionsWithKnownSeason").value(expectedKnownSeasons))
            .andExpect(jsonPath("$.freshFactorCoverage.TIME_LIMIT_INSIDE").isNumber)
            .andExpect(jsonPath("$.byContinent.EU.activeAttractions").value(greaterThan(0)))
            .andExpect(jsonPath("$.byCategory.LANDMARK.activeAttractions").value(greaterThan(0)))
            .andExpect(jsonPath("$.top1000.activeAttractions").value(expectedTop1000Ids.size))
            .andExpect(jsonPath("$.top1000.attractionsWithFreshGuide").value(expectedTop1000Guides))
            .andExpect(jsonPath("$.unmatchedBoundIds").isEmpty())
    }

    companion object {
        private val TEST_TODAY = LocalDate.now(ZoneOffset.UTC)

        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_place_experience_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
