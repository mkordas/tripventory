package io.tripventory.compose.timeline

import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.serialization.builtins.ListSerializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OfflineLogbookTest {
    private fun cache() = OfflineReadCache(object : OfflineCacheStorage {
        private val data = mutableMapOf<String, String>()
        override fun getStringOrNull(key: String): String? = data[key]
        override fun putString(key: String, value: String) { data[key] = value }
        override fun remove(key: String) { data.remove(key) }
    }, "account")

    private fun visit(id: String, date: String?, source: String = "MANUAL") = VisitTimelineEntryDto(
        id, "VISIT", id, "geo-$id", "Place $id", startsOn = date, precision = "EXACT_DAY", source = source, confidence = "HIGH")

    @Test
    fun `saved trips and visits form one newest-first page with era totals`() {
        val cache = cache()
        assertNull(offlineLogbook(cache, null))
        cache.save(OfflineReadCache.KEY_VISIT_TIMELINE, ListSerializer(VisitTimelineEntryDto.serializer()),
            listOf(visit("a", "2019-05-01"), visit("b", null), visit("derived", "2020-01-01", "DERIVED_PROPAGATION")))
        cache.save(OfflineReadCache.KEY_ROAD_TRIPS, ListSerializer(RoadTripDto.serializer()), listOf(
            RoadTripDto("t1", "trip", "Coast", "MANUAL", "COMPLETED", startsOn = "2021-06-01", rowVersion = 1, createdAt = "2021-06-01")))

        val all = offlineLogbook(cache, null)!!
        assertEquals(listOf("trip", "a", "b"), all.entries.map { it.activityId })
        assertEquals(listOf(Triple(2019, 1, 1), Triple(2021, 1, 2)), all.eras.map { Triple(it.year, it.items, it.cumulativeItems) })
        assertEquals(listOf("a"), offlineLogbook(cache, 2019)!!.entries.map { it.activityId })
    }
}
