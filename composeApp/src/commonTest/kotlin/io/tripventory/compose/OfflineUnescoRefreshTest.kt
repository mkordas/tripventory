package io.tripventory.compose

import io.tripventory.compose.autovisit.MapSettings
import io.tripventory.compose.explore.UnescoProgressCache
import io.tripventory.compose.explore.refreshOfflineUnesco
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class OfflineUnescoRefreshTest {
    private val cache = OfflineReadCache(MapSettings())
    private val row = SightCatalogItemDto("entry", "place", 1, "CULTURAL", "Wieliczka", visited = false,
        unescoRef = "32", unescoKind = "CULTURAL")

    private fun saved() = cache.load(OfflineReadCache.KEY_UNESCO_SIGHTS, UnescoProgressCache.serializer())

    @Test
    fun `saves the roster once a day and keeps it when a read fails`() = runTest {
        var calls = 0
        val now = Instant.parse("2027-01-02T08:00:00Z")
        refreshOfflineUnesco(cache, "pl", now) { calls++; listOf(row) }
        refreshOfflineUnesco(cache, "pl", now) { calls++; listOf(row) }
        assertEquals(1, calls)
        refreshOfflineUnesco(cache, "pl", Instant.parse("2027-01-03T08:00:00Z")) { error("offline") }
        refreshOfflineUnesco(cache, "pl", Instant.parse("2027-01-03T09:00:00Z")) { emptyList() }
        assertEquals(listOf(row), saved()?.items)
        assertEquals(now.toString(), saved()?.fetchedAt)
    }

    @Test
    fun `saved English country names follow the interface language`() = runTest {
        TerritoryNames.ensureLoaded("pl")
        val polish = UiLanguages.fromTag("pl")
        assertEquals("Watykan", TerritoryNames.localize("Vatican City", polish))
        assertEquals("Indie", TerritoryNames.localize("India", polish))
        assertEquals("Rome", TerritoryNames.localize("Rome", polish))
        assertEquals("India", TerritoryNames.localize("India", UiLanguages.fromTag("en")))
    }
}
