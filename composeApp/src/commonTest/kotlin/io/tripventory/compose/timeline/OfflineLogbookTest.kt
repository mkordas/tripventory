package io.tripventory.compose.timeline

import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.serialization.builtins.ListSerializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException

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
    fun `denied aggregate and retired sources cannot render an old derived logbook`() = runTest {
        val cache = cache()
        cache.save(OfflineReadCache.KEY_VISIT_TIMELINE, ListSerializer(VisitTimelineEntryDto.serializer()),
            listOf(visit("private", "2020-01-01")))
        val old = LogbookState().withPage(requireNotNull(offlineLogbook(cache, null)), false)
            .copy(fromCopy = true, readStamp = cache.privateReadRevocations.value)
        assertTrue(old.currentFor(cache))
        val denied = cache.beginPrivateRead(LOGBOOK_READ_SCOPE)
        assertTrue(cache.resolvePrivateRead(LOGBOOK_READ_SCOPE, denied, false, LOGBOOK_COPY_SOURCES))
        assertFalse(old.currentFor(cache))
        assertNull(offlineLogbook(cache, null))
        assertTrue(old.retireRead().entries.isEmpty() && old.retireRead().eras.isEmpty())
        val fresh = cache.beginPrivateRead(LOGBOOK_READ_SCOPE)
        assertTrue(cache.resolvePrivateRead(LOGBOOK_READ_SCOPE, fresh, true, LOGBOOK_COPY_SOURCES))
        assertFalse(old.currentFor(cache))
        val current = old.copy(readStamp = cache.privateReadRevocations.value)
        val visitRead = cache.beginPrivateRead(OfflineReadCache.KEY_VISIT_TIMELINE)
        cache.resolvePrivateRead(OfflineReadCache.KEY_VISIT_TIMELINE, visitRead, false, listOf(OfflineReadCache.KEY_VISIT_TIMELINE))
        assertFalse(current.currentFor(cache))
        assertTrue(logbookCopyTransportFailure(IOException("offline")))
        assertFalse(logbookCopyTransportFailure(IllegalStateException("broken decoder")))
    }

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
