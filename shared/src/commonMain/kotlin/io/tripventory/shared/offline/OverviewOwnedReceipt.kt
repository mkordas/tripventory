package io.tripventory.shared.offline

import io.tripventory.shared.offline.store.ChunkedLocalStore
import io.tripventory.shared.offline.store.GenerationReceiptOutcome
import io.tripventory.shared.offline.store.LocalWriteResult
import io.tripventory.shared.offline.store.MigratingStorage
import io.tripventory.shared.offline.store.PlatformUnavailableStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Serialize index mutations, not platform callbacks. Each owner observes the exact current
 * index generation including its key. A superseded observer adopts a newer matching generation,
 * and a foreground deadline never joins a noncooperative platform callback. */
internal class OverviewOwnedReceipt(
    storage: OfflineCacheStorage,
    private val namespace: String,
    private val denialLock: Mutex,
    private val keys: () -> Set<String>,
    private val retire: (String) -> (suspend () -> Boolean)?,
    private val writeIndex: (Set<String>) -> LocalWriteResult,
    private val writePayload: (String, String) -> LocalWriteResult,
    private val clearLegacy: (String) -> Unit,
    private val failureRevision: (String) -> Long,
    private val report: (String, LocalWriteResult) -> Unit,
) {
    private val primary = (storage as? MigratingStorage)?.primaryPrivateMarkerStorage() ?: storage
    private val available = storage !is PlatformUnavailableStorage
    private val indexKey = OfflineReadCache.KEY_OVERVIEW_PERIOD_KEYS
    private val codec = SetSerializer(String.serializer())
    private fun store(key: String) = ChunkedLocalStore(primary, "tripventory.store.cache.$namespace.$key")
    private fun failure(reason: String) = LocalWriteResult.Failed(reason)

    suspend fun publish(
        key: String, encoded: String, current: () -> Boolean,
        launch: (suspend () -> Unit) -> Job,
        pending: () -> Unit, settled: () -> Unit,
    ): LocalWriteResult {
        val result = CompletableDeferred<LocalWriteResult>()
        val startingRevision = failureRevision(key)
        val observer = launch {
            try {
                val outcome = run operation@ {
                    if (!current()) return@operation failure("retired-owner")
                    if (!available) return@operation failure("platform-storage-unavailable").also { report(key, it) }
                    val revision = failureRevision(key)
                    val retirement: (suspend () -> Boolean)? = denialLock.withLock inner@ {
                        if (!current()) return@inner null
                        if (key in keys()) return@inner suspend { true }
                        retire(key)
                    }
                    if (!current()) return@operation failure("retired-owner")
                    val retired = retirement?.invoke() == true
                    currentCoroutineContext().ensureActive()
                    if (!retired) {
                        return@operation failure("period-retirement-receipt").also {
                            if (current() && failureRevision(key) == revision) report(key, it)
                        }
                    }
                    if (!current()) return@operation failure("retired-owner")
                    val indexRevision = failureRevision(indexKey)
                    val index = store(indexKey)
                    val indexWitness = denialLock.withLock inner@ {
                        if (!current()) return@inner null
                        val next = keys() + key
                        val expected = Json.encodeToString(codec, next)
                        if (index.read() != expected && writeIndex(next) != LocalWriteResult.Stored) return@inner null
                        index.generationReceipt(expected)
                    }
                    if (!current()) return@operation failure("retired-owner")
                    var indexOutcome = indexWitness?.invoke()
                    // A typed recovery of another period may have replaced the shared
                    // manifest while this observer was waiting. A superseded witness is
                    // not a failed transaction; adopt only a new exact witness retaining
                    // this key, and never write another index just to observe it.
                    while (indexOutcome == GenerationReceiptOutcome.Superseded && current()) {
                        currentCoroutineContext().ensureActive()
                        val latest = denialLock.withLock {
                            if (current() && key in keys()) index.read()?.let(index::generationReceipt) else null
                        }
                        indexOutcome = latest?.invoke()
                        kotlinx.coroutines.yield()
                    }
                    currentCoroutineContext().ensureActive()
                    if (indexOutcome != GenerationReceiptOutcome.Confirmed) {
                        return@operation failure("period-index-receipt").also {
                            if (current() && failureRevision(indexKey) == indexRevision) report(indexKey, it)
                        }
                    }
                    if (!current()) return@operation failure("retired-owner")
                    if (failureRevision(indexKey) == indexRevision) report(indexKey, LocalWriteResult.Stored)
                    val payload = store(key)
                    val payloadWitness = denialLock.withLock inner@ {
                        if (!current() || key !in keys()) return@inner null
                        if (payload.read() != encoded && writePayload(key, encoded) != LocalWriteResult.Stored) return@inner null
                        payload.generationReceipt(encoded)
                    }
                    if (!current()) return@operation failure("retired-owner")
                    val payloadOutcome = payloadWitness?.invoke()
                    currentCoroutineContext().ensureActive()
                    if (payloadOutcome != GenerationReceiptOutcome.Confirmed) {
                        return@operation failure("period-payload-receipt").also {
                            if (current() && failureRevision(key) == revision) report(key, it)
                        }
                    }
                    denialLock.withLock finalLock@ {
                        if (!current() || key !in keys()) return@finalLock failure("retired-owner")
                        // Retirement wrote an independent legacy tombstone. Remove it
                        // only once the exact replacement and its index are durable.
                        clearLegacy(key)
                        if (failureRevision(key) == revision) report(key, LocalWriteResult.Stored)
                        LocalWriteResult.Stored
                    }
                }
                if (current()) settled()
                result.complete(outcome)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                val failed = failure("period-receipt")
                if (current()) {
                    if (failureRevision(key) == startingRevision) report(key, failed)
                    settled()
                }
                result.complete(failed)
            }
        }
        observer.invokeOnCompletion {
            if (!current()) settled()
            result.complete(failure("retired-owner"))
        }
        return try {
            val immediate = withTimeoutOrNull(4_000L) { result.await() }
            currentCoroutineContext().ensureActive()
            if (!current()) {
                observer.cancel()
                failure("retired-owner")
            } else if (immediate != null) immediate
            else {
                // Await independently in the same login, never reissue writes. Pending/unknown
                // is not a storage failure; exact success or rejection will replace this status.
                if (!result.isCompleted && current()) pending()
                launch {
                    try {
                        if (withTimeoutOrNull(30_000L) { result.await() } == null) observer.cancel()
                    } finally {
                        if (!current()) observer.cancel()
                    }
                }
                failure("period-receipt-unconfirmed")
            }
        } catch (cancelled: CancellationException) {
            observer.cancel()
            throw cancelled
        }
    }
}
