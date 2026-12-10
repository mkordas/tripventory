package io.tripventory.shared.offline.store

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
        runCatching { legacy.remove(key) }
    }
}

/** Where the offline read cache and the public offline catalogues keep their chunked payloads. */
object OfflineStorageProvider {
    private var blobs: PlatformBlobStorage? = null

    /** Opens the platform blob store. Safe to call more than once; when it is unavailable `Settings` is used. */
    suspend fun prepare() {
        if (blobs != null) return
        val candidate = PlatformBlobStorage("tripventory-offline")
        if (runCatching { candidate.open() }.getOrDefault(false)) blobs = candidate
    }

    /** True once [prepare] found a platform store, so payloads no longer share the `Settings` quota. */
    val usesPlatformStorage: Boolean get() = blobs != null

    /** The platform store backed by the legacy `Settings` copy, or plain `Settings` before/without [prepare]. */
    fun cacheStorage(legacy: OfflineCacheStorage = SettingsCacheStorage()): OfflineCacheStorage =
        blobs?.let { MigratingStorage(it, legacy) } ?: legacy
}
