package io.tripventory.shared.offline

import io.tripventory.shared.common.bestEffort
import io.tripventory.shared.domain.motion.Sha256
import io.tripventory.shared.offline.store.ChunkedLocalStore
import io.tripventory.shared.offline.store.LocalWriteResult
import io.tripventory.shared.offline.store.MigratingStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Account-specific witnesses for the actual persisted film-source bytes. */
internal class FilmSourceWitness(
    private val storage: OfflineCacheStorage,
    private val namespace: String,
    private val store: (String) -> ChunkedLocalStore,
    private val legacyStorageKey: (String) -> String,
    private val keys: Set<String>,
) {
    private val _travelFilmHistoryRevision = MutableStateFlow(0L)
    val travelFilmHistoryRevision = _travelFilmHistoryRevision.asStateFlow()
    // The independent film witness must match actual cold bytes, not an optimistic save result.
    private val filmWitnessStorage: OfflineCacheStorage
        get() = (storage as? MigratingStorage)?.countryFallbackMarkerStorage() ?: storage
    private fun filmWitnessKey(key: String) = "tripventory.cache.$namespace.film-source-witness.$key"
    fun filmDigest(raw: String) = "sha256:" + Sha256.hex(raw.encodeToByteArray())
    private fun filmRaw(key: String): String? =
        store(key).read() ?: if (key == OfflineReadCache.KEY_COUNTRIES_PROGRESS) null else storage.getStringOrNull(legacyStorageKey(key))
    private fun filmWitnessMatches(key: String): Boolean = runCatching {
        when (val witness = filmWitnessStorage.getStringOrNull(filmWitnessKey(key))) {
            null -> true
            "absent" -> filmRaw(key) == null
            "blocked" -> false
            else -> filmRaw(key)?.let(::filmDigest) == witness
        }
    }.getOrDefault(false)

    private val failedTravelFilmWrites by lazy {
        MutableStateFlow(keys.filterNot(::filmWitnessMatches).toSet())
    }
    val travelFilmHistoryWritesCurrent: Boolean get() = failedTravelFilmWrites.value.isEmpty()

    fun reportFilmWrite(key: String, result: LocalWriteResult, changed: Boolean = false) {
        if (key !in keys) return
        val before = failedTravelFilmWrites.value
        val after = if (result == LocalWriteResult.Stored && filmWitnessMatches(key)) before - key else before + key
        failedTravelFilmWrites.value = after
        if (changed || before != after) _travelFilmHistoryRevision.update { it + 1 }
    }

    fun recordFilmWitness(key: String, witness: String, retireOnFailure: Boolean = true): Boolean {
        if (key !in keys) return true
        // Initialize against previous bytes before changing the expectation.
        val before = failedTravelFilmWrites.value
        val recorded = runCatching {
            val marker = filmWitnessKey(key)
            if (filmWitnessStorage.getStringOrNull(marker) != witness) filmWitnessStorage.putString(marker, witness)
            filmWitnessStorage.getStringOrNull(marker) == witness
        }.getOrDefault(false)
        if (!recorded) {
            // A failed witness retires payloads where possible; both-store failure is not a durable purge.
            failedTravelFilmWrites.value = before + key
            _travelFilmHistoryRevision.update { it + 1 }
            if (retireOnFailure) {
                bestEffort { store(key).clear() }
                bestEffort { storage.remove(legacyStorageKey(key)) }
            }
        }
        return recorded
    }

}
