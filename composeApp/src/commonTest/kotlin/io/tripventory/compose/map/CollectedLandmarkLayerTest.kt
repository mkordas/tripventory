package io.tripventory.compose.map

import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.serialization.builtins.ListSerializer
import kotlin.test.Test
import kotlin.test.assertEquals

class CollectedLandmarkLayerTest {
    @Test
    fun entitySubcategoryNamingAnEmblemWins() {
        assertEquals(CollectibleCategory.VOLCANO, collectibleCategoryFor("NATURAL", "volcano"))
        assertEquals(CollectibleCategory.WATERFALL, collectibleCategoryFor("natural", " WATERFALL "))
    }

    @Test
    fun unknownOrMissingSubcategoryFallsBackToCatalogueSplit() {
        assertEquals(CollectibleCategory.MONUMENT, collectibleCategoryFor("CULTURAL", null))
        assertEquals(CollectibleCategory.MONUMENT, collectibleCategoryFor("CULTURAL", "CULTURAL"))
        assertEquals(CollectibleCategory.NATIONAL_PARK, collectibleCategoryFor("NATURAL", ""))
        assertEquals(CollectibleCategory.NATIONAL_PARK, collectibleCategoryFor("NATURAL", "SOMETHING_NEW"))
    }

    @Test
    fun everyPlaceCategoryGetsItsOwnPin() {
        val expected = mapOf(
            "LANDMARK" to CollectibleCategory.LANDMARK, "PARK" to CollectibleCategory.NATIONAL_PARK, "ISLAND" to CollectibleCategory.ISLAND,
            "PEAK" to CollectibleCategory.MOUNTAIN_PEAK, "VOLCANO" to CollectibleCategory.VOLCANO, "WATERFALL" to CollectibleCategory.WATERFALL,
            "CAVE" to CollectibleCategory.CAVE, "GLACIER" to CollectibleCategory.GLACIER, "DESERT" to CollectibleCategory.DESERT,
            "CANYON" to CollectibleCategory.CANYON, "CAPE" to CollectibleCategory.CAPE
        )
        expected.forEach { (code, pin) -> assertEquals(pin, collectibleCategoryFor("CULTURAL", code), code) }
        assertEquals(expected.values.toSet().size, expected.size, "no two place categories share a pin")
    }

    @Test
    fun unknownSightCategoryDefaultsToLandmark() {
        assertEquals(CollectibleCategory.LANDMARK, collectibleCategoryFor("", null))
    }
    private fun sight(id: String, visited: Boolean = true, latitude: Double? = 0.0, longitude: Double? = 0.0) =
        SightCatalogItemDto(
            catalogEntryId = id, geoEntityId = id, rank = 1, categoryCode = "CULTURAL",
            name = id, visited = visited, latitude = latitude, longitude = longitude
        )

    @Test
    fun onlyVisitedSightsWithValidCoordinatesBecomePins() {
        val known = sight("known", latitude = -90.0, longitude = 180.0)
        val pins = collectedLandmarkPins(listOf(
            known, known, sight("unvisited", visited = false), sight("missing", latitude = null),
            sight("invalid", longitude = 181.0), sight("nan", latitude = Double.NaN)
        ))
        assertEquals(listOf("known"), pins.map { it.geoEntityId })
        assertEquals(-90.0, pins.single().latitude)
        assertEquals(180.0, pins.single().longitude)
    }

    @Test
    fun cachedCatalogueAndUpdatedVisitStateUseTheSameProjection() {
        val storage = object : OfflineCacheStorage {
            private val entries = mutableMapOf<String, String>()
            override fun getStringOrNull(key: String) = entries[key]
            override fun putString(key: String, value: String) { entries[key] = value }
            override fun remove(key: String) { entries.remove(key) }
        }
        val cache = OfflineReadCache(storage, "map-test")
        val serializer = ListSerializer(SightCatalogItemDto.serializer())
        val initial = listOf(sight("first"), sight("second", visited = false))
        cache.save(OfflineReadCache.KEY_TOP_SIGHTS, serializer, initial)
        val offline = cache.load(OfflineReadCache.KEY_TOP_SIGHTS, serializer).orEmpty()
        assertEquals(initial, offline)
        assertEquals(offline.count { it.visited }, collectedLandmarkPins(offline).size)
        val updated = initial.map { it.copy(visited = it.geoEntityId == "second") }
        cache.save(OfflineReadCache.KEY_TOP_SIGHTS, serializer, updated)
        val refreshed = cache.load(OfflineReadCache.KEY_TOP_SIGHTS, serializer).orEmpty()
        assertEquals(listOf("second"), collectedLandmarkPins(refreshed).map { it.geoEntityId })
        assertEquals(1, refreshed.count { it.visited })
        assertEquals(emptyList(), collectedLandmarkPins(emptyList()))
    }

}
