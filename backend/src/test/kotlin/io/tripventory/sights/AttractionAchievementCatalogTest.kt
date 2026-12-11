package io.tripventory.sights

import io.tripventory.sights.application.AttractionAchievementCatalogLoader
import io.tripventory.sights.application.CuratedSightCatalogLoader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Pure resource tests for the approved attraction-achievement catalogue (TV-238): no database. */
class AttractionAchievementCatalogTest {
    private val sights = CuratedSightCatalogLoader()
    private val definitions = AttractionAchievementCatalogLoader(sights).definitions

    @Test
    fun `all approved entries load with copy in all seven locales`() {
        assertEquals(170, definitions.size)
        definitions.forEach { d ->
            assertEquals(CuratedSightCatalogLoader.SUPPORTED_LOCALES.toSet(), d.titles.keys, d.slug)
            assertEquals(CuratedSightCatalogLoader.SUPPORTED_LOCALES.toSet(), d.criteria.keys, d.slug)
            assertTrue((d.titles.values + d.criteria.values).all { it.isNotBlank() })
        }
    }

    @Test
    fun `same achievement slug may repeat under different attractions but never within one`() {
        assertEquals(definitions.size, definitions.map { it.parentSlug to it.slug }.toSet().size)
        assertTrue(definitions.count { it.slug == "summit" } > 1)
    }

    @Test
    fun `parents resolve to canonical attraction ids`() {
        val ids = sights.catalogs.flatMap { it.entries }.associate { it.slug to it.geoEntityId }
        definitions.forEach { assertEquals(ids.getValue(it.parentSlug), it.parentGeoEntityId) }
    }

    @Test
    fun `difficulty tiers span the full range so TP reflects hardness`() {
        assertEquals(io.tripventory.shared.domain.RarityTier.entries.toSet(), definitions.map { it.tier }.toSet())
        assertEquals(io.tripventory.shared.domain.RarityTier.MYTHIC, definitions.single { it.parentSlug == "everest" && it.slug == "summit" }.tier)
        assertEquals(io.tripventory.shared.domain.RarityTier.COMMON, definitions.single { it.parentSlug == "yellowstone" && it.slug == "old-faithful" }.tier)
    }
}
