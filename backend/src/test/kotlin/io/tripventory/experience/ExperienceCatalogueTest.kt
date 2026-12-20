package io.tripventory.experience

import io.tripventory.experience.application.ExperienceCatalogue
import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.sights.application.CuratedSightCatalogLoader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.UUID

/** Startup load of the shipped experience shards with no database: an unknown place answers no guide (`204`). */
class ExperienceCatalogueTest {
    private val catalogue = ExperienceCatalogue(CuratedSightCatalogLoader(), UnescoCatalogLoader())

    @Test
    fun `shipped shards load and an unverified place has no guide`() {
        assertNull(catalogue.guideFor(UUID.fromString("00000000-0000-4000-8000-000000000000"), "en"))
    }

    @Test
    fun `the matterhorn anchor answers exactly the facts its official page states`() {
        val id = CuratedSightCatalogLoader().allEntries.single { it.slug == "matterhorn" }.geoEntityId
        val guide = requireNotNull(catalogue.guideFor(id, "en"))
        assertEquals(listOf("CLEAR_SKY"), guide.signatureConditions)
        assertEquals("HIGH", guide.weatherSensitivity)
        assertEquals(listOf("https://www.zermatt.ch/en/matterhorn"), guide.sourceUrls)
        assertEquals("2026-12-20", guide.verifiedOn)
        assertNull(guide.bestMonths)
        assertNull(guide.reservation)
    }
    @Test
    fun `the basilica guide requires the timed ticket without giving the whole serial property a guide`() {
        val id = CuratedSightCatalogLoader().allEntries.single { it.slug == "sagrada-familia" }.geoEntityId
        val guide = requireNotNull(catalogue.guideFor(id, "en"))
        assertEquals("REQUIRED", guide.reservation)
        assertEquals(listOf("https://sagradafamilia.org/en/sagrada-familia-ticket"), guide.sourceUrls)
        assertNull(guide.typicalDurationMin)
        assertNull(catalogue.guideFor(UnescoCatalogLoader.entityId("320"), "en"))
    }
    @Test
    fun `the caves guide publishes the standard route duration and steps`() {
        val id = CuratedSightCatalogLoader().allEntries.single { it.slug == "skocjan-caves" }.geoEntityId
        val guide = requireNotNull(catalogue.guideFor(id, "en"))
        assertEquals("120-180", guide.typicalDurationMin)
        assertEquals(listOf("STEPS"), guide.access)
        assertNull(guide.reservation)
    }
}
