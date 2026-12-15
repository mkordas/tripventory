package io.tripventory.compose

import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.serialization.builtins.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TravelDataOfflineCopyTest {
    private val status = OfflineCopyStatus()
    private val storage = TestStorage()
    private val cache = OfflineReadCache(storage, onSave = status::record)

    @Test
    fun quotaNoticeStaysUntilTheAffectedCopyIsStored() {
        cache.save("visits", String.serializer(), "last synced visit")
        storage.rejectedValue = "new visit"

        cache.save("visits", String.serializer(), "new visit")
        cache.save("countries", String.serializer(), "new country")

        assertEquals(UiText.OFFLINE_COPY_STORAGE_FULL, status.messageKey)
        assertEquals("last synced visit", cache.load("visits", String.serializer()))

        storage.rejectedValue = null
        cache.save("visits", String.serializer(), "new visit")

        assertNull(status.messageKey)
        assertEquals("new visit", cache.load("visits", String.serializer()))
    }

    @Test
    fun genericFailureCanBeDismissedAndReportedAgain() {
        cache.save("progress", Double.serializer(), Double.NaN)
        assertEquals(UiText.OFFLINE_COPY_FAILED, status.messageKey)

        status.dismiss()
        assertNull(status.messageKey)

        cache.save("progress", Double.serializer(), Double.NaN)
        assertEquals(UiText.OFFLINE_COPY_FAILED, status.messageKey)

        cache.save("progress", Double.serializer(), 1.0)
        assertNull(status.messageKey)
    }

    @Test
    fun successfulSameCountFlightCorrectionAdvancesCacheRevision() {
        cache.save(OfflineReadCache.KEY_FLIGHTS, String.serializer(), "FRA")
        val revision = status.worldmarkRevision
        cache.save(OfflineReadCache.KEY_FLIGHTS, String.serializer(), "CDG")
        assertEquals(revision + 1, status.worldmarkRevision)
        assertEquals("CDG", cache.load(OfflineReadCache.KEY_FLIGHTS, String.serializer()))
        storage.rejectedValue = "KRK"
        cache.save(OfflineReadCache.KEY_FLIGHTS, String.serializer(), "KRK")
        assertEquals(revision + 1, status.worldmarkRevision)
        assertEquals("CDG", cache.load(OfflineReadCache.KEY_FLIGHTS, String.serializer()))
    }

    private class TestStorage : OfflineCacheStorage {
        private val entries = mutableMapOf<String, String>()
        var rejectedValue: String? = null

        override fun getStringOrNull(key: String) = entries[key]

        override fun putString(key: String, value: String) {
            if (value == "\"$rejectedValue\"") error("QuotaExceededError")
            entries[key] = value
        }

        override fun remove(key: String) {
            entries.remove(key)
        }
    }
}
