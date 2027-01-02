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
    fun diagnosticNeverReportsRawPrivateKeysOrFailureText() {
        val events = mutableListOf<String>()
        val observed = OfflineCopyStatus { events.add(it) }
        val privateKey = "overview_stats_v3_private-date"
        observed.record(privateKey, io.tripventory.shared.offline.store.LocalWriteResult.Failed("secret payload"))
        observed.record(privateKey, io.tripventory.shared.offline.store.LocalWriteResult.Failed("secret payload"))
        observed.record(privateKey, io.tripventory.shared.offline.store.LocalWriteResult.Stored)
        observed.record(OfflineReadCache.KEY_OVERVIEW_PERIOD_KEYS,
            io.tripventory.shared.offline.store.LocalWriteResult.Failed("period-index-receipt"))
        assertEquals(listOf("scope=overview-period outcome=other", "scope=overview-period outcome=stored",
            "scope=overview-index outcome=period-index-receipt"), events)
    }

    @Test
    fun diagnosticNeverIncludesPrivateOrUnrecognizedFailureText() {
        val messages = mutableListOf<String>()
        val observed = OfflineCopyStatus { messages.add(it) }
        val key = "overview_stats_v3_private-period"
        observed.record(key, io.tripventory.shared.offline.store.LocalWriteResult.Failed("private detail"))
        observed.record(key, io.tripventory.shared.offline.store.LocalWriteResult.Failed("private detail"))
        observed.record(key, io.tripventory.shared.offline.store.LocalWriteResult.Stored)
        assertEquals(listOf("scope=overview-period outcome=other", "scope=overview-period outcome=stored"), messages)
        assertNull(observed.messageKey)
    }

    @Test
    fun lateDateReceiptClearsOnlyItsOwnPendingState() {
        val receipt = io.tripventory.shared.offline.DateOnlyReceiptState(1, io.tripventory.shared.offline.DateOnlyReceiptStatus.Pending)
        status.recordDateOnlyReceipt(receipt)
        assertEquals(UiText.OFFLINE_COPY_PENDING, status.messageKey)
        status.record("visits", io.tripventory.shared.offline.store.LocalWriteResult.QuotaExceeded)
        assertEquals(UiText.OFFLINE_COPY_STORAGE_FULL, status.messageKey)
        status.recordDateOnlyReceipt(receipt.copy(status = io.tripventory.shared.offline.DateOnlyReceiptStatus.Unconfirmed))
        assertEquals(UiText.OFFLINE_COPY_STORAGE_FULL, status.messageKey)
        status.recordDateOnlyReceipt(receipt)
        assertEquals(UiText.OFFLINE_COPY_STORAGE_FULL, status.messageKey)
        status.recordDateOnlyReceipt(receipt.copy(status = io.tripventory.shared.offline.DateOnlyReceiptStatus.None))
        assertEquals(UiText.OFFLINE_COPY_STORAGE_FULL, status.messageKey)
        status.record("visits", io.tripventory.shared.offline.store.LocalWriteResult.Stored)
        status.record(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, io.tripventory.shared.offline.store.LocalWriteResult.Failed("write"))
        status.recordDateOnlyReceipt(receipt.copy(status = io.tripventory.shared.offline.DateOnlyReceiptStatus.None))
        assertEquals(UiText.OFFLINE_COPY_FAILED, status.messageKey)
        status.record(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, io.tripventory.shared.offline.store.LocalWriteResult.Stored)
        assertNull(status.messageKey)
        status.recordDateOnlyReceipt(receipt.copy(attempt = 2, status = io.tripventory.shared.offline.DateOnlyReceiptStatus.Unconfirmed))
        assertEquals(UiText.OFFLINE_COPY_UNCONFIRMED, status.messageKey)
        status.recordDateOnlyReceipt(receipt.copy(attempt = 3, status = io.tripventory.shared.offline.DateOnlyReceiptStatus.Failed))
        assertEquals(UiText.OFFLINE_COPY_FAILED, status.messageKey)
    }

    @Test
    fun slowOverviewReceiptIsUnconfirmedAndNeverClearsAnIndependentFailure() {
        val key = OfflineReadCache.KEY_OVERVIEW_PERIOD_KEYS
        status.record(key, io.tripventory.shared.offline.store.LocalWriteResult.Failed("period-index-unconfirmed"))
        val period = "overview_stats_v3_all"
        status.record(period, io.tripventory.shared.offline.store.LocalWriteResult.Failed("period-retirement-unconfirmed"))
        assertEquals(UiText.OFFLINE_COPY_UNCONFIRMED, status.messageKey)
        status.record(period, io.tripventory.shared.offline.store.LocalWriteResult.Stored)
        status.record("visits", io.tripventory.shared.offline.store.LocalWriteResult.Failed("write"))
        assertEquals(UiText.OFFLINE_COPY_FAILED, status.messageKey)
        status.record(key, io.tripventory.shared.offline.store.LocalWriteResult.Stored)
        assertEquals(UiText.OFFLINE_COPY_FAILED, status.messageKey)
        status.record("visits", io.tripventory.shared.offline.store.LocalWriteResult.Stored)
        assertNull(status.messageKey)
    }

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
