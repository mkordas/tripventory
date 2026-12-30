package io.tripventory.shared.offline

import io.tripventory.shared.common.bestEffort
import io.tripventory.shared.domain.motion.Sha256
import io.tripventory.shared.offline.store.ChunkedLocalStore
import io.tripventory.shared.offline.store.LocalWriteResult
import io.tripventory.shared.offline.store.MigratingStorage
import kotlinx.coroutines.flow.MutableStateFlow

/** Tracks per-source digests for travel-film history keys so failed writes remain fail-closed on reopen. */
internal class OfflineFilmWitnessTracker(
    private val storage: OfflineCacheStorage,
    private val namespace: String,
    private val watchedKeys: Set<String>,
    private val countriesKey: String,
    private val store: (String) -> ChunkedLocalStore,
    private val legacyStorageKey: (String) -> String,
    private val onRevisionBump: () -> Unit,
) {
    // On reopen, match the intended source digest against readable bytes. Legacy caches gain a witness on replacement.
    private val witnessStorage: OfflineCacheStorage
        get() = (storage as? MigratingStorage)?.countryFallbackMarkerStorage() ?: storage

    private fun witnessKey(key: String) = "tripventory.cache.$namespace.film-source-witness.$key"
    fun digest(raw: String) = "sha256:" + Sha256.hex(raw.encodeToByteArray())
    private fun raw(key: String): String? =
        store(key).read() ?: if (key == countriesKey) null else storage.getStringOrNull(legacyStorageKey(key))

    private fun matches(key: String): Boolean = runCatching {
        when (val witness = witnessStorage.getStringOrNull(witnessKey(key))) {
            null -> true
            "absent" -> raw(key) == null
            "blocked" -> false
            else -> raw(key)?.let(::digest) == witness
        }
    }.getOrDefault(false)

    private val failedWrites by lazy {
        MutableStateFlow(watchedKeys.filterNot(::matches).toSet())
    }

    val writesCurrent: Boolean get() = failedWrites.value.isEmpty()

    fun report(key: String, result: LocalWriteResult, changed: Boolean = false) {
        if (key !in watchedKeys) return
        val before = failedWrites.value
        val after = if (result == LocalWriteResult.Stored && matches(key)) before - key else before + key
        failedWrites.value = after
        if (changed || before != after) onRevisionBump()
    }

    fun record(key: String, witness: String, retireOnFailure: Boolean = true): Boolean {
        if (key !in watchedKeys) return true
        // Initialize against previous bytes before changing the expectation.
        val before = failedWrites.value
        val recorded = runCatching {
            val marker = witnessKey(key)
            if (witnessStorage.getStringOrNull(marker) != witness) witnessStorage.putString(marker, witness)
            witnessStorage.getStringOrNull(marker) == witness
        }.getOrDefault(false)
        if (!recorded) {
            // If the witness fails, attempt retirement without claiming a purge.
            failedWrites.value = before + key
            onRevisionBump()
            if (retireOnFailure) {
                bestEffort { store(key).clear() }
                bestEffort { storage.remove(legacyStorageKey(key)) }
            }
        }
        return recorded
    }
}
