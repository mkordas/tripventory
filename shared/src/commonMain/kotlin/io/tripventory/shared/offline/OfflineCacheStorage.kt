package io.tripventory.shared.offline

import com.russhwolf.settings.Settings

/** Monotonic in-memory revocations distinguish a new authorization from stale rendered data. */
data class PrivateReadRevocations(val accountEpoch: Long = 0, val scopes: Map<String, Long> = emptyMap()) {
    fun currentFor(other: PrivateReadRevocations, scope: String): Boolean =
        accountEpoch == other.accountEpoch && scopes[scope] == other.scopes[scope]
}

enum class DateOnlyReceiptStatus { None, Pending, Unconfirmed, Failed }

data class DateOnlyReceiptState(val attempt: Long = 0, val status: DateOnlyReceiptStatus = DateOnlyReceiptStatus.None)

interface OfflineCacheStorage {
    fun getStringOrNull(key: String): String?
    /** For durability proofs, never use a stale legacy fallback. */
    fun getPrimaryStringOrNull(key: String): String? = getStringOrNull(key)
    fun putString(key: String, value: String)
    fun remove(key: String)
    /** Raw bytes, for a store that keeps images: text would need Base64 and a third more space. Replaces text under [key]. */
    fun putBytes(key: String, value: ByteArray) { error("Binary values are unsupported") }
    fun getBytesOrNull(key: String): ByteArray? = null
    /** Synchronous fail-closed admission for dedicated private storage; browser epochs may retire across tabs. */
    fun isDedicatedStoreCurrent(): Boolean = true
    /** Optional cross-process retirement event; caller also checks synchronous admission. */
    fun onDedicatedStoreRetired(listener: () -> Unit): () -> Unit = {}
    /** Conservative default; a dedicated backend may prove it has no private entries. */
    suspend fun hasDedicatedPrivateEntries(): Boolean = true
    /** A missing value must be proven, not inferred from a failed read. */
    suspend fun getStringStrict(key: String): String? = error("Strict dedicated-store read is unsupported")
    /** A completion fence is not a successful deletion receipt. Verify committed absence. */
    suspend fun confirmAbsent(keys: Set<String>): Boolean = keys.all { getStringStrict(it) == null }
    /** Strict complete erase for a dedicated private store; unsupported backends fail closed. */
    suspend fun eraseDedicatedStore() { error("Strict dedicated-store erasure is unsupported") }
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
