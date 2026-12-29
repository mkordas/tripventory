package io.tripventory.shared.offline

import com.russhwolf.settings.Settings
import io.tripventory.shared.offline.store.GenerationReceiptOutcome

enum class DateOnlyReceiptStatus { None, Pending, Unconfirmed, Failed }

data class DateOnlyReceiptState(val attempt: Long = 0, val status: DateOnlyReceiptStatus = DateOnlyReceiptStatus.None)

/** Monotonic in-memory revocations distinguish a new authorization from stale rendered data. */
data class PrivateReadRevocations(val accountEpoch: Long = 0, val scopes: Map<String, Long> = emptyMap()) {
    fun currentFor(other: PrivateReadRevocations, scope: String): Boolean =
        accountEpoch == other.accountEpoch && scopes[scope] == other.scopes[scope]
}

interface OfflineCacheStorage {
    fun getStringOrNull(key: String): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
    /** Wait until previously accepted writes are persisted (IndexedDB queues them asynchronously). */
    suspend fun awaitPersistence() = Unit
    /** Optional exact-key receipt; null means the caller must use the existing full persistence barrier. */
    suspend fun awaitPersistenceFor(keys: Set<String>): Boolean? = null
}

/** Browser demo history exists only for this authenticated composition. */
class SessionCacheStorage : OfflineCacheStorage {
    private val values = mutableMapOf<String, String>()
    override fun getStringOrNull(key: String) = values[key]
    override fun putString(key: String, value: String) { values[key] = value }
    override fun remove(key: String) { values.remove(key) }
}

class SettingsCacheStorage(private val settings: Settings = Settings()) : OfflineCacheStorage {
    override fun getStringOrNull(key: String): String? = settings.getStringOrNull(key)
    override fun putString(key: String, value: String) {
        settings.putString(key, value)
    }
    override fun remove(key: String) {
        settings.remove(key)
    }
}

internal data class FlightRecovery(
    val key: String,
    val encoded: String,
    val sourceAttempts: Map<String, Long> = emptyMap(),
    val expectedSources: Map<String, String> = emptyMap(),
)

internal data class PeriodIndexWitness(val encoded: String, val manifest: String,
    val receipt: suspend () -> GenerationReceiptOutcome, val failureRevision: Long)
