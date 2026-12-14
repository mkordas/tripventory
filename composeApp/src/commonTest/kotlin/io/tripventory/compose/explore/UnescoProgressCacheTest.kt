package io.tripventory.compose.explore

import io.tripventory.shared.api.SightCatalogItemDto
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UnescoProgressCacheTest {
    private val site = SightCatalogItemDto("entry", "site", 1, "LANDMARK", "Site", visited = true, unescoKind = "MIXED", unescoRef = "274")

    @Test
    fun rejectsInvalidRosterAndWrongLocale() {
        assertTrue(UnescoProgressCache("en", "2026-12-14", listOf(site)).isUsableFor("en"))
        assertFalse(UnescoProgressCache("en", "2026-12-14", listOf(site)).isUsableFor("pl"))
        assertFalse(UnescoProgressCache.isCompleteRoster(emptyList()))
        assertFalse(UnescoProgressCache.isCompleteRoster(listOf(site.copy(unescoKind = null))))
        assertFalse(UnescoProgressCache.isCompleteRoster(listOf(site, site.copy(geoEntityId = "other"))))
        assertFalse(UnescoProgressCache.isCompleteRoster(listOf(site, site.copy(unescoRef = "2"))))
    }
}
