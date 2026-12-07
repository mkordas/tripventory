package io.tripventory.countries

import io.tripventory.backend.TripventoryApplication
import io.tripventory.countries.application.CountryCatalogService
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
class IntegralOverseasCountingIntegrationTest {
    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var countries: CountryCatalogService

    @Autowired
    private lateinit var visits: VisitEpisodeService

    private val userId: UUID = UUID.fromString("33333333-3333-4333-8333-333333333333")

    @BeforeEach
    fun resetUser() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userId)
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM user_country_category_preference WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM user_country_counting_options WHERE user_id = ?", userId)
        // These tests mark countries by hand, which is an opt-in profile mode.
        jdbc.update("INSERT INTO user_country_counting_options(user_id, allow_manual_country_marking) VALUES (?, TRUE)", userId)
    }

    @Test
    fun `Saint Martin counts toward France only when toggle is ON, while Saint Barthelemy never counts as France`() {
        val blmId = territoryId("BLM")
        val mafId = territoryId("MAF")

        // 1. Visit Saint Barthélemy (undated UNKNOWN precision): never counts as France, and not counted in default UN Members
        visits.create(userId, CreateVisitCommand(blmId, VisitDatePrecision.UNKNOWN, null, null))

        val afterBlmDefault = countries.progress(userId, "en")
        assertFalse(afterBlmDefault.countIntegralOverseasInSovereign)
        assertTrue(afterBlmDefault.countries.first { it.mapKey == "BLM" }.visited)
        assertFalse(afterBlmDefault.countries.first { it.mapKey == "FRA" }.visited)
        assertEquals(0, afterBlmDefault.visitedCount)
        assertEquals(0, countries.visitedCount(userId))
        // Stats page still counts BLM under ISO 3166-1 and Dependent territories even when excluded from home total
        assertEquals(1, afterBlmDefault.categoryProgress.first { it.code == "ISO_3166_1_ENTITY" }.visitedCount)
        assertEquals(1, afterBlmDefault.categoryProgress.first { it.code == "DEPENDENT_TERRITORY" }.visitedCount)
        assertEquals(0, afterBlmDefault.categoryProgress.first { it.code == "UN_MEMBER_STATE" }.visitedCount)

        // Enabling integral-overseas toggle MUST NOT make Saint Barthélemy count as France
        val afterBlmToggleOn = countries.updateIncludedCategories(
            userId = userId,
            includedCategoryCodes = setOf("UN_MEMBER_STATE", "UN_OBSERVER_STATE"),
            countWesternSaharaCityVisits = true,
            countIntegralOverseasInSovereign = true,
            acceptLanguage = "en"
        )
        assertTrue(afterBlmToggleOn.countIntegralOverseasInSovereign)
        assertFalse(afterBlmToggleOn.countries.first { it.mapKey == "FRA" }.visited)
        assertEquals(0, afterBlmToggleOn.visitedCount)

        // 2. Visit Saint Martin (YEAR precision): counts as France ONLY when toggle is ON
        visits.create(
            userId,
            CreateVisitCommand(mafId, VisitDatePrecision.YEAR, LocalDate.of(2023, 1, 1), LocalDate.of(2023, 12, 31))
        )

        val afterMafToggleOn = countries.progress(userId, "en")
        assertTrue(afterMafToggleOn.countries.first { it.mapKey == "MAF" }.visited)
        assertTrue(afterMafToggleOn.countries.first { it.mapKey == "FRA" }.visited)
        assertEquals(1, afterMafToggleOn.visitedCount)
        assertEquals(1, countries.visitedCount(userId))

        // Turning toggle back OFF stops counting Saint Martin as France
        val afterMafToggleOff = countries.updateIncludedCategories(
            userId = userId,
            includedCategoryCodes = setOf("UN_MEMBER_STATE", "UN_OBSERVER_STATE"),
            countWesternSaharaCityVisits = true,
            countIntegralOverseasInSovereign = false,
            acceptLanguage = "en"
        )
        assertFalse(afterMafToggleOff.countries.first { it.mapKey == "FRA" }.visited)
        assertEquals(0, afterMafToggleOff.visitedCount)
        assertEquals(0, countries.visitedCount(userId))
    }

    @Test
    fun `Saba propagates consistently to BES and only to Netherlands when toggle is ON, while Aruba never counts as Netherlands`() {
        val sabaId = territoryId("SABA")
        val arubaId = territoryId("ABW")

        // Visit Aruba: never counts as Netherlands even with toggle ON
        visits.create(userId, CreateVisitCommand(arubaId, VisitDatePrecision.UNKNOWN, null, null))
        val afterArubaToggleOn = countries.updateIncludedCategories(
            userId = userId,
            includedCategoryCodes = setOf("UN_MEMBER_STATE", "UN_OBSERVER_STATE"),
            countWesternSaharaCityVisits = true,
            countIntegralOverseasInSovereign = true,
            acceptLanguage = "en"
        )
        assertTrue(afterArubaToggleOn.countries.first { it.mapKey == "ABW" }.visited)
        assertFalse(afterArubaToggleOn.countries.first { it.mapKey == "NLD" }.visited)
        assertEquals(0, afterArubaToggleOn.visitedCount)

        // Turn toggle OFF and visit Saba: must mark SABA and BES visited, NOT NLD
        countries.updateIncludedCategories(
            userId = userId,
            includedCategoryCodes = setOf("UN_MEMBER_STATE", "UN_OBSERVER_STATE"),
            countWesternSaharaCityVisits = true,
            countIntegralOverseasInSovereign = false,
            acceptLanguage = "en"
        )
        visits.create(userId, CreateVisitCommand(sabaId, VisitDatePrecision.UNKNOWN, null, null))

        val afterSabaToggleOff = countries.progress(userId, "en")
        assertTrue(afterSabaToggleOff.countries.first { it.mapKey == "SABA" }.visited)
        assertTrue(afterSabaToggleOff.countries.first { it.mapKey == "BES" }.visited)
        assertFalse(afterSabaToggleOff.countries.first { it.mapKey == "NLD" }.visited)
        assertEquals(0, afterSabaToggleOff.visitedCount)

        // Turn toggle ON: Saba -> BES -> NLD now counts Netherlands
        val afterSabaToggleOn = countries.updateIncludedCategories(
            userId = userId,
            includedCategoryCodes = setOf("UN_MEMBER_STATE", "UN_OBSERVER_STATE"),
            countWesternSaharaCityVisits = true,
            countIntegralOverseasInSovereign = true,
            acceptLanguage = "en"
        )
        assertTrue(afterSabaToggleOn.countries.first { it.mapKey == "NLD" }.visited)
        assertEquals(1, afterSabaToggleOn.visitedCount)
        assertEquals(1, countries.visitedCount(userId))
    }

    private fun territoryId(mapKey: String): UUID =
        jdbc.queryForObject(
            "SELECT geo_entity_id FROM territorial_unit_detail WHERE map_key = ?",
            UUID::class.java,
            mapKey
        ) ?: error("Missing territory $mapKey")

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_overseas_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
