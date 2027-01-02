package io.tripventory.shared.offline

import io.tripventory.shared.offline.store.LocalWriteResult
import io.tripventory.shared.offline.store.MigratingStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

/** Shares the cache's denial mutex and generation state; never owns a second authorization state. */
internal class FlightJourneyReadAuthorization(
    private val storage: OfflineCacheStorage,
    private val namespace: String,
    private val json: Json,
    private val denialSerializer: KSerializer<Set<String>>,
    private val denialPersistence: Mutex,
    private val denials: MutableStateFlow<Set<String>>,
    private val revocations: MutableStateFlow<PrivateReadRevocations>,
    private val epochNow: () -> Long,
    private val currentPrivateRead: (String, Long) -> Boolean,
    private val storageAvailable: () -> Boolean,
    private val primaryMarkerWrite: suspend (Set<String>) -> Boolean,
    private val clearLegacyDenial: suspend (String) -> Boolean,
) {
    private val cacheEpoch get() = epochNow()
    private fun privateReadDenied(scope: String) = scope in denials.value
    // Journey denials preserve the archive and use an independent fallback.
    private suspend fun persistJourneyFallback(scope: String): Boolean {
        val fallback = (storage as? MigratingStorage)?.countryFallbackMarkerStorage() ?: return false
        return try {
            val old = readLegacyCountryMarkers(fallback, namespace, json, denialSerializer)
            val desired = old.scopes + scope
            if (old.chunked != desired &&
                fallbackMarkerStore(fallback, namespace).write(json.encodeToString(denialSerializer, desired)) != LocalWriteResult.Stored) return false
            fallback.awaitPersistence()
            val confirmed = readLegacyCountryMarkers(fallback, namespace, json, denialSerializer)
            confirmed.chunked == desired && desired.all { it in confirmed.scopes }
        } catch (cancelled: CancellationException) { throw cancelled } catch (_: Throwable) { false }
    }

    suspend fun denyFlightJourneyRead(scope: String, attempt: Long): Boolean {
        if (!currentPrivateRead(scope, attempt)) return false
        val epoch = cacheEpoch
        denials.update { it + scope }
        revocations.update { it.copy(scopes = it.scopes + (scope to attempt)) }
        // Persist revocations even after a new read or route disposal.
        val confirmed = withContext(NonCancellable) {
            // Time each storage operation separately from lock acquisition.
            denialPersistence.withLock {
                if (cacheEpoch != epoch || !privateReadDenied(scope)) return@withLock false
                val fallback = withTimeoutOrNull(900L) { persistJourneyFallback(scope) } == true
                val primary = withTimeoutOrNull(900L) { primaryMarkerWrite(denials.value) } == true
                fallback || primary
            }
        }
        currentCoroutineContext().ensureActive()
        return confirmed && cacheEpoch == epoch
    }

    /**
     * The caller has checked a positive authoritative same-flight response. The
     * old route must be reconciled durably while its refusal is still in force.
     * A bare generic grant cannot reopen this domain.
     */
    suspend fun grantFlightJourneyRead(scope: String, attempt: Long, stillAuthorized: () -> Boolean = { true }, reconcileArchive: suspend () -> Boolean): Boolean {
        require(scope.startsWith("flight-journey:"))
        val epoch = cacheEpoch
        fun current() = cacheEpoch == epoch && currentPrivateRead(scope, attempt) && stillAuthorized()
        return denialPersistence.withLock {
            if (!current()) return@withLock false
            val recovering = privateReadDenied(scope)
            if (recovering && !storageAvailable()) return@withLock false
            if (withTimeoutOrNull(2_000L) { reconcileArchive() } != true || !current()) return@withLock false
            if (!recovering) return@withLock !privateReadDenied(scope)
            // Retain the fallback until the primary grant commits.
            suspend fun repair() {
                if (cacheEpoch != epoch) return
                withContext(NonCancellable) {
                    withTimeoutOrNull(2_000L) {
                        try { persistJourneyFallback(scope) } catch (_: Throwable) { Unit }
                        try { primaryMarkerWrite(denials.value) } catch (_: Throwable) { Unit }
                    }
                }
            }
            try {
                val granted = withTimeoutOrNull(2_000L) {
                    (storage !is MigratingStorage || persistJourneyFallback(scope)) && current() &&
                        primaryMarkerWrite(denials.value - scope) && current() &&
                        clearLegacyDenial(scope) && current()
                } == true
                if (!granted || !current()) {
                    repair()
                    return@withLock false
                }
                denials.update { it - scope }
                true
            } catch (cancelled: CancellationException) {
                repair()
                throw cancelled
            } catch (_: Throwable) {
                repair()
                false
            }
        }
    }

}
