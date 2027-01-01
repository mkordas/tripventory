package io.tripventory.shared.offline.store

import com.russhwolf.settings.Settings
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

    override fun getPrimaryStringOrNull(key: String): String? = primary.getPrimaryStringOrNull(key)

    /** Read this sensitive domain from the current store only; an older Settings copy must never reappear.
     * Deletions still hit both stores, but safety does not depend on either deletion succeeding. */
    internal fun withoutLegacyReads(): OfflineCacheStorage = object : OfflineCacheStorage by this@MigratingStorage {
        override fun getStringOrNull(key: String): String? = primary.getStringOrNull(key)
    }

    /** A denial made when the platform was unavailable survives in this marker store. */
    internal fun countryFallbackMarkerStorage(): OfflineCacheStorage = legacy

    /** A primary marker's generation and durability must never depend on fallback chunks. */
    internal fun primaryPrivateMarkerStorage(): OfflineCacheStorage = primary

    /** Primary migration/refresh must not delete an independent fallback authorization marker. */
    internal fun removePrimaryLegacyEntry(key: String) = primary.remove(key)

    override fun putString(key: String, value: String) = primary.putString(key, value)

    override suspend fun awaitPersistence() { primary.awaitPersistence(); legacy.awaitPersistence() }

    override suspend fun awaitPersistenceFor(keys: Set<String>): Boolean? =
        primary.awaitPersistenceFor(keys) ?: run { primary.awaitPersistence(); true }

    override fun remove(key: String) {
        primary.remove(key)
        bestEffort { legacy.remove(key) }
    }
}

/**
 * The platform store could have been used on an earlier launch. Its old Settings copy
 * cannot prove that a later denial/recovery did not happen in the unavailable store.
 * Keep ordinary fallback behavior for every other domain; country offline access is
 * unavailable until the primary is ready. Explicit standalone stores remain supported.
 */
internal class PlatformUnavailableStorage(private val fallback: OfflineCacheStorage) : OfflineCacheStorage by fallback {
    internal fun withoutCountryPayload(): OfflineCacheStorage = object : OfflineCacheStorage by fallback {
        override fun getStringOrNull(key: String): String? = null
        override fun putString(key: String, value: String) {
            error("Country offline platform store is unavailable")
        }
    }
}

internal fun countryProgressStorage(storage: OfflineCacheStorage): OfflineCacheStorage = when (storage) {
    is MigratingStorage -> storage.withoutLegacyReads()
    is PlatformUnavailableStorage -> storage.withoutCountryPayload()
    else -> storage // explicit, independent direct store rather than the provider's legacy fallback
}

/** Holds only map tiles that can be downloaded again, so iOS leaves it out of backups. */
internal const val MAP_REGION_STORE = "tripventory-map-regions"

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

    private var mapRegions: PlatformBlobStorage? = null

    /** A retired browser handle may not reopen or erase a different tab's current epoch. */
    val mapRegionStoreRetired: Boolean
        get() = mapRegions?.isDedicatedStoreCurrent() == false

    /**
     * A separate store for downloaded map regions, opened on first use. The browser store loads every entry into
     * memory when it opens, so tiles must not slow the start of an app that never shows them. Null when the platform
     * has no blob store; map tiles never fall back to the small `Settings` quota.
     */
    suspend fun mapRegionStorage(): OfflineCacheStorage? {
        // Every time, not only on the first opening: erasure clears the flag while the store stays open.
        mapRegions?.let { mapRegionsUsed = true; return it }
        val candidate = PlatformBlobStorage(MAP_REGION_STORE)
        if (!runCatching { candidate.open() }.getOrDefault(false)) return null
        mapRegionsUsed = true
        return mapRegions ?: candidate.also { mapRegions = it }
    }

    /** Whether this device may hold map regions, known without opening their store. An unreadable flag counts as yes. */
    var mapRegionsUsed: Boolean
        get() = platformMapRegionEpochKnown() || runCatching { Settings().getBoolean(MAP_REGIONS_USED, false) }.getOrDefault(true)
        set(value) = Settings().putBoolean(MAP_REGIONS_USED, value)

    private const val MAP_REGIONS_USED = "tripventory.regions.used"

    /**
     * Opens the platform blob store. The optional synthetic preview namespace isolates its whole database,
     * so browser startup never loads every historical preview's chunks into memory. Normal accounts use the
     * original store. Safe to call more than once in the same process; Settings remains the fallback.
     */
    suspend fun prepare(previewNamespace: String? = null) {
        if (blobs != null) return
        require(previewNamespace == null || previewNamespace.matches(Regex("preview-p[0-9]+-[a-f0-9]{40}-[a-f0-9]{32}")))
        val candidate = PlatformBlobStorage(previewNamespace?.let { "tripventory-offline-$it" } ?: "tripventory-offline")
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

    /** Platform store with legacy fallback; before/without [prepare], other domains still use Settings. */
    fun cacheStorage(legacy: OfflineCacheStorage = SettingsCacheStorage()): OfflineCacheStorage =
        blobs?.let { MigratingStorage(it, legacy) } ?: PlatformUnavailableStorage(legacy)
}
