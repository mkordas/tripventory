package io.tripventory.shared.offline.store

import io.tripventory.shared.common.bestEffort
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.SettingsCacheStorage

/**
 * Reads [primary] first and falls back to [legacy], so copies written to `Settings` before the platform store existed
 * stay readable with no re-download. Writes go only to [primary]; removes hit both, so replacing a legacy copy frees
 * its old space.
 */
class MigratingStorage(
    private val primary: OfflineCacheStorage,
    private val legacy: OfflineCacheStorage,
) : OfflineCacheStorage {
    override fun getStringOrNull(key: String): String? =
        primary.getStringOrNull(key) ?: runCatching { legacy.getStringOrNull(key) }.getOrNull()

    override fun putString(key: String, value: String) = primary.putString(key, value)

    override fun remove(key: String) {
        primary.remove(key)
        bestEffort { legacy.remove(key) }
    }
}

/** Where the offline read cache and the public offline catalogues keep their chunked payloads. */
object OfflineStorageProvider {
    private var blobs: PlatformBlobStorage? = null
    private val failureListeners = ArrayDeque<(String, LocalWriteResult) -> Unit>()

    /**
     * Listens for a write that the platform store accepted and rejected later (IndexedDB is asynchronous), with the
     * storage key it was for. Only the newest [MAX_LISTENERS] are kept, because screens create short-lived caches.
     */
    fun addDeferredFailureListener(listener: (storageKey: String, result: LocalWriteResult) -> Unit) {
        failureListeners.addLast(listener)
        while (failureListeners.size > MAX_LISTENERS) failureListeners.removeFirst()
    }

    /** Fans a rejected write out to every cache listener. */
    internal fun reportDeferredFailure(storageKey: String, result: LocalWriteResult) {
        failureListeners.toList().forEach { listener -> bestEffort { listener(storageKey, result) } }
    }

    private const val MAX_LISTENERS = 32

    /** Opens the platform blob store. Safe to call more than once; when it is unavailable `Settings` is used. */
    suspend fun prepare() {
        if (blobs != null) return
        val candidate = PlatformBlobStorage("tripventory-offline")
        if (runCatching { candidate.open() }.getOrDefault(false)) {
            candidate.onDeferredFailure = { key, reason ->
                val result = if (reason.contains("quota", ignoreCase = true)) LocalWriteResult.QuotaExceeded
                else LocalWriteResult.Failed("deferred")
                reportDeferredFailure(key, result)
            }
            blobs = candidate
        }
    }

    /** True once [prepare] found a platform store, so payloads no longer share the `Settings` quota. */
    val usesPlatformStorage: Boolean get() = blobs != null

    /** The platform store backed by the legacy `Settings` copy, or plain `Settings` before/without [prepare]. */
    fun cacheStorage(legacy: OfflineCacheStorage = SettingsCacheStorage()): OfflineCacheStorage =
        blobs?.let { MigratingStorage(it, legacy) } ?: legacy
}
