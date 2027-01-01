package io.tripventory.shared.offline

import io.tripventory.shared.offline.store.ChunkedLocalStore
import io.tripventory.shared.offline.store.LocalWriteResult
import io.tripventory.shared.offline.store.MigratingStorage
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

internal data class LegacyCountryMarkers(val chunked: Set<String>?, val single: Set<String>?) {
    val scopes: Set<String> get() = chunked.orEmpty() + single.orEmpty()
}

internal fun fallbackMarkerStore(legacy: OfflineCacheStorage, namespace: String) =
    ChunkedLocalStore(legacy, "tripventory.store.cache.$namespace.${OfflineReadCache.KEY_PRIVATE_READ_DENIALS}")

private fun legacyDenialKey(namespace: String): String =
    "tripventory.cache.$namespace.${OfflineReadCache.KEY_PRIVATE_READ_DENIALS}"

internal fun readLegacyCountryMarkers(
    legacy: OfflineCacheStorage,
    namespace: String,
    json: Json,
    denialSerializer: KSerializer<Set<String>>,
): LegacyCountryMarkers {
    val raw = fallbackMarkerStore(legacy, namespace).read()
    // A present but corrupt marker is not evidence that the refusal was lifted.
    check(raw != null || legacy.getStringOrNull("tripventory.store.cache.$namespace.${OfflineReadCache.KEY_PRIVATE_READ_DENIALS}.manifest") == null)
    val single = legacy.getStringOrNull(legacyDenialKey(namespace))
    return LegacyCountryMarkers(
        raw?.let { json.decodeFromString(denialSerializer, it) },
        single?.let { json.decodeFromString(denialSerializer, it) },
    )
}

internal fun readLegacySensitiveDenials(
    storage: OfflineCacheStorage,
    namespace: String,
    sensitive: Set<String>,
    journeyPrefix: String,
    uncertainMarker: String,
    json: Json,
    denialSerializer: KSerializer<Set<String>>,
): Set<String> {
    val legacy = (storage as? MigratingStorage)?.countryFallbackMarkerStorage() ?: return emptySet()
    return runCatching {
        readLegacyCountryMarkers(legacy, namespace, json, denialSerializer).scopes.filter {
            it in sensitive || overviewReadScope(it) || it.startsWith(journeyPrefix)
        }.toSet()
    }.getOrDefault(sensitive + uncertainMarker)
}

/** Under the denial mutex, only after the exact replacement is independently durable. */
internal suspend fun clearLegacyDenialMarker(
    storage: OfflineCacheStorage,
    namespace: String,
    scope: String,
    json: Json,
    denialSerializer: KSerializer<Set<String>>,
): Boolean {
    val legacy = (storage as? MigratingStorage)?.countryFallbackMarkerStorage() ?: return true
    val old = readLegacyCountryMarkers(legacy, namespace, json, denialSerializer)
    if (scope !in old.scopes && old.single == null) return true
    // Retain all other scopes even when the single-entry marker differs from chunks.
    val chunked = old.scopes - scope
    val single = old.single?.minus(scope)
    if (chunked != old.chunked &&
        fallbackMarkerStore(legacy, namespace).write(json.encodeToString(denialSerializer, chunked)) != LocalWriteResult.Stored) return false
    if (single != old.single) legacy.putString(legacyDenialKey(namespace),
        json.encodeToString(denialSerializer, checkNotNull(single)))
    legacy.awaitPersistence()
    val confirmed = readLegacyCountryMarkers(legacy, namespace, json, denialSerializer)
    return scope !in confirmed.scopes && confirmed.chunked == chunked && confirmed.single == single
}

/** Independent fallback marker persisted when the primary denial write cannot be confirmed. */
internal suspend fun persistLegacyDenialMarker(
    storage: OfflineCacheStorage,
    namespace: String,
    scope: String,
    json: Json,
    denialSerializer: KSerializer<Set<String>>,
    strictChunkMatch: Boolean = false,
): Boolean {
    val legacy = (storage as? MigratingStorage)?.countryFallbackMarkerStorage() ?: return false
    return try {
        val old = readLegacyCountryMarkers(legacy, namespace, json, denialSerializer)
        val desired = old.scopes + scope
        if ((!strictChunkMatch || old.chunked != desired) &&
            fallbackMarkerStore(legacy, namespace).write(json.encodeToString(denialSerializer, desired)) != LocalWriteResult.Stored
        ) return false
        legacy.awaitPersistence()
        val confirmed = readLegacyCountryMarkers(legacy, namespace, json, denialSerializer)
        if (strictChunkMatch) confirmed.chunked == desired && desired.all { it in confirmed.scopes }
        else scope in confirmed.scopes
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        false
    }
}
