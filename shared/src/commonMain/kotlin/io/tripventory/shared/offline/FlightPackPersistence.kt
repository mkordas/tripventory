package io.tripventory.shared.offline

import io.tripventory.shared.common.bestEffort
import io.tripventory.shared.offline.store.ChunkedLocalStore
import io.tripventory.shared.offline.store.LocalWriteResult
import io.tripventory.shared.offline.store.MigratingStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Owns the recorded-track cache's local retirement and exact generation, independent of
 * film source witnesses and private-history denial markers. Authorization remains in OfflineReadCache. */
internal class FlightPackPersistence(private val storage: OfflineCacheStorage, private val namespace: String) {
    private val packKey = OfflineReadCache.KEY_FLIGHT_PACKS
    private fun legacyStorageKey(key: String) = "tripventory.cache.$namespace.$key"
    val retirementKey = legacyStorageKey("flight_journey_packs_retirement")
    private fun flightPackMarkerStores(): List<OfflineCacheStorage> =
        if (storage is MigratingStorage) listOf(storage.primaryPrivateMarkerStorage(), storage.countryFallbackMarkerStorage())
        else listOf(storage)
    fun flightPacksRetired(): Boolean = flightPackMarkerStores().any { target ->
        runCatching { target.getStringOrNull(retirementKey) !in setOf(null, "active") }.getOrDefault(true)
    }
    private fun markFlightPacksRetired() {
        // Settings is a separately durable fallback for IndexedDB's deferred writes.
        flightPackMarkerStores().asReversed().forEach { target ->
            bestEffort { target.putString(retirementKey, "retired") }
        }
    }
    private val _flightPackAccess = MutableStateFlow(OfflineReadCache.FlightPackReadState(allowed = !flightPacksRetired()))
    val flightPackAccess = _flightPackAccess.asStateFlow()
    private var pendingFlightPackGeneration: Long? = null
    fun invalidateFlightPacks(allowed: Boolean) {
        pendingFlightPackGeneration = null
        _flightPackAccess.update { OfflineReadCache.FlightPackReadState(it.generation + 1L, allowed) }
    }

    fun replace(write: () -> LocalWriteResult): LocalWriteResult {
        invalidateFlightPacks(false)
        val generation = flightPackAccess.value.generation
        markFlightPacksRetired()
        if (flightPackMarkerStores().none { target ->
                runCatching { target.getStringOrNull(retirementKey) == "retired" }.getOrDefault(false)
            }) return LocalWriteResult.Failed("flight-pack-retirement-marker")
        val result = write()
        if (result == LocalWriteResult.Stored && flightPackAccess.value.generation == generation) {
            pendingFlightPackGeneration = generation
        }
        return result
    }

    /** Caller already checked private access and awaited the existing full storage barrier. */
    suspend fun confirm(generation: Long, expected: String): Boolean {
        val primary = flightPackMarkerStores().first()
        val prefix = "tripventory.store.cache.$namespace.$packKey"
        if (ChunkedLocalStore(primary, prefix).read() != expected) return false
        if (flightPackAccess.value.generation != generation || pendingFlightPackGeneration != generation) return false
        if (flightPacksRetired()) {
            // Retire old fallback representations without relying on physical deletion.
            val copies = flightPackMarkerStores()
            val oldKey = legacyStorageKey(packKey)
            try {
                for ((index, target) in copies.withIndex()) {
                    if (target.getStringOrNull(oldKey) != null) target.putString(oldKey, "[]")
                    if (index > 0) {
                        val fallback = ChunkedLocalStore(target, prefix)
                        if (fallback.read() != null || target.getStringOrNull("$prefix.manifest") != null) {
                            if (fallback.write("[]") != LocalWriteResult.Stored) return false
                        }
                    }
                }
                storage.awaitPersistence()
                if (flightPackAccess.value.generation != generation ||
                    ChunkedLocalStore(copies.first(), prefix).read() != expected ||
                    copies.any { it.getStringOrNull(oldKey).let { raw -> raw != null && raw != "[]" } } ||
                    copies.drop(1).any { target ->
                        val raw = ChunkedLocalStore(target, prefix).read()
                        raw != "[]" && (raw != null || target.getStringOrNull("$prefix.manifest") != null)
                    }) return false
                copies.forEach { it.putString(retirementKey, "active") }
                storage.awaitPersistence()
                if (flightPackAccess.value.generation != generation) return false
                if (copies.any { it.getStringOrNull(retirementKey) != "active" } ||
                    ChunkedLocalStore(copies.first(), prefix).read() != expected) {
                    markFlightPacksRetired()
                    return false
                }
            } catch (error: Throwable) {
                if (flightPackAccess.value.generation == generation) {
                    markFlightPacksRetired()
                    withContext(NonCancellable) { bestEffort { withTimeoutOrNull(2_000L) { storage.awaitPersistence() } } }
                }
                if (error is CancellationException) throw error
                return false
            }
        }
        // A later failure or removal may invalidate this generation, never reauthorize it.
        if (flightPackAccess.value.generation != generation) return false
        if (!flightPackAccess.value.allowed) invalidateFlightPacks(true)
        pendingFlightPackGeneration = null
        return true
    }

    fun canInitialize(): Boolean {
        val retired = flightPacksRetired()
        val prefix = "tripventory.store.cache.$namespace.$packKey"
        val oldKey = legacyStorageKey(packKey)
        return runCatching { flightPackMarkerStores().all { target ->
            val raw = ChunkedLocalStore(target, prefix).read()
            val legacy = target.getStringOrNull(oldKey)
            if (retired) raw == "[]" && (legacy == null || legacy == "[]")
            else raw == null && legacy == null && target.getStringOrNull("$prefix.manifest") == null
        } }.getOrDefault(false)
    }

    fun retire() {
        invalidateFlightPacks(false)
        markFlightPacksRetired()
        // Overwrite surviving old representations as well: a failed remove must not
        // make an old archive readable even if a separate marker cannot be written.
        flightPackMarkerStores().forEach { target ->
            bestEffort {
                ChunkedLocalStore(target, "tripventory.store.cache.$namespace.$packKey").write("[]")
                val oldKey = legacyStorageKey(packKey)
                if (target.getStringOrNull(oldKey) != null) target.putString(oldKey, "[]")
            }
        }
    }
}
