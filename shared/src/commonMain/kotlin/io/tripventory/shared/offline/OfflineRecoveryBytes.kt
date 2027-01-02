package io.tripventory.shared.offline

import kotlinx.coroutines.ensureActive

import io.tripventory.shared.offline.OfflineReadCache.Companion.KEY_FLIGHT_BRIEFINGS
import io.tripventory.shared.offline.store.ChunkedLocalStore
import io.tripventory.shared.offline.store.GenerationReceiptOutcome
import io.tripventory.shared.offline.store.LocalWriteResult
import io.tripventory.shared.offline.store.MigratingStorage
import io.tripventory.shared.offline.store.PlatformUnavailableStorage

internal data class FlightRecovery(
    val key: String,
    val encoded: String,
    val sourceAttempts: Map<String, Long> = emptyMap(),
    val expectedSources: Map<String, String> = emptyMap(),
)

internal fun hasPhysicalCopy(storage: OfflineCacheStorage, namespace: String, key: String): Boolean {
    val primary = (storage as? MigratingStorage)?.primaryPrivateMarkerStorage() ?: storage
    val fallback = (storage as? MigratingStorage)?.countryFallbackMarkerStorage()
    fun hasCopy(target: OfflineCacheStorage) =
        target.getStringOrNull("tripventory.store.cache.$namespace.$key.manifest") != null ||
            target.getStringOrNull("tripventory.cache.$namespace.$key") != null
    return hasCopy(primary) || (fallback != null && hasCopy(fallback))
}

/** Issue under the denial mutex. Only ordinary Overview retirement can await
 * the resulting receipt outside that mutex, with a pinned generation. */
internal fun prepareRecoveryBytes(
    storage: OfflineCacheStorage,
    namespace: String,
    key: String,
    value: String,
    expectedSources: Map<String, String>,
    reportStored: Boolean,
    exactOrdinaryTombstone: Boolean,
    beforeWrite: (String, String, Boolean) -> Boolean,
    onWrite: (String, LocalWriteResult) -> Unit,
    onConfirmed: (String, LocalWriteResult, Boolean) -> Unit,
): (suspend () -> Boolean)? {
    require(!exactOrdinaryTombstone || (overviewPeriodStorageKey(key) && value == "null" &&
        expectedSources.isEmpty() && !reportStored))
    if (storage is PlatformUnavailableStorage) return null
    val primary = (storage as? MigratingStorage)?.primaryPrivateMarkerStorage() ?: storage
    val fallback = (storage as? MigratingStorage)?.countryFallbackMarkerStorage()
    fun direct(target: OfflineCacheStorage, key: String) =
        ChunkedLocalStore(target, "tripventory.store.cache.$namespace.$key")
    if (expectedSources.any { (key, expected) -> direct(primary,key).read() != expected }) return null
    val tombstone = if (key == KEY_FLIGHT_BRIEFINGS) "[]" else "null"
    val primaryCopy = direct(primary,key)
    val changed = primaryCopy.read() != value
    val witnessRecorded = beforeWrite(key, value, changed)
    val result = primaryCopy.write(value)
    onWrite(key, result)
    if (result != LocalWriteResult.Stored) return null
    val singleKey = "tripventory.cache.$namespace.$key"
    // Ordinary unindexed Overview retirement must replace even a legacy key
    // forgotten from optimistic memory after a failed browser write.
    // Privacy recovery keeps its existing full-store confirmation protocol.
    val ordinaryReceipt = if (exactOrdinaryTombstone) primaryCopy.generationReceipt(value) else null
    if (exactOrdinaryTombstone && ordinaryReceipt == null) return null
    // A previous unchunked entry must not reappear if the new manifest later disappears.
    if (exactOrdinaryTombstone || primary.getStringOrNull(singleKey) != null) primary.putString(singleKey,tombstone)
    if (fallback != null) {
        val oldCopy = direct(fallback,key)
        val manifestKey = "tripventory.store.cache.$namespace.$key.manifest"
        if (oldCopy.read() != null || fallback.getStringOrNull(manifestKey) != null) {
            if (oldCopy.write(tombstone) != LocalWriteResult.Stored) return null
        }
        if (fallback.getStringOrNull(singleKey) != null) fallback.putString(singleKey,tombstone)
    }
    suspend fun confirm(): Boolean {
        if (exactOrdinaryTombstone) {
            // The exact primary manifest and its referenced chunks, plus the
            // independently written legacy key, must all have crossed the FIFO
            // transaction boundary. Later unrelated writes cannot delay them.
            if (ordinaryReceipt?.invoke() != GenerationReceiptOutcome.Confirmed) return false
            val singleConfirmed = primary.awaitPersistenceFor(setOf(singleKey)) ?: run {
                primary.awaitPersistence()
                true
            }
            if (!singleConfirmed || primary.getStringOrNull(singleKey) != tombstone) return false
        } else primary.awaitPersistence()
        fallback?.awaitPersistence()
        if (primaryCopy.read() != value || primary.getStringOrNull(singleKey).let { it != null && it != tombstone }) return false
        if (expectedSources.any { (source, expected) -> direct(primary,source).read() != expected }) return false
        if (fallback != null) {
            val old = direct(fallback,key).read()
            val manifest = fallback.getStringOrNull("tripventory.store.cache.$namespace.$key.manifest")
            if ((old != null && old != tombstone) || (old == null && manifest != null) ||
                fallback.getStringOrNull(singleKey).let { it != null && it != tombstone }) return false
        }
        onConfirmed(key, if (witnessRecorded) LocalWriteResult.Stored else LocalWriteResult.Failed("film-witness"), changed)
        return true
    }
    return ::confirm
}

/** Retire each dependent aggregate before lifting its source refusal. Preserve the independent
 * bounded receipt windows and recheck the account/generation after every suspension. */
internal suspend fun retireDerivedBeforeGrant(
    worldmark: Boolean,
    mappa: Boolean,
    clearMappaOwnScope: Boolean,
    retire: suspend (String) -> Boolean,
    clearLegacyDenial: suspend () -> Boolean,
    current: () -> Boolean,
): Boolean {
    suspend fun confirm(operation: suspend () -> Boolean): Boolean {
        val retired = try {
            kotlinx.coroutines.withTimeoutOrNull(2_000L) { operation() } == true
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Throwable) { false }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        return retired && current()
    }
    if (worldmark && !confirm { retire(OfflineReadCache.KEY_WRAPPED_ACHIEVEMENTS) }) return false
    if (mappa && !confirm { retire(OfflineReadCache.KEY_MAPPA_LIFETIME) &&
            (!clearMappaOwnScope || clearLegacyDenial()) }) return false
    return true
}
