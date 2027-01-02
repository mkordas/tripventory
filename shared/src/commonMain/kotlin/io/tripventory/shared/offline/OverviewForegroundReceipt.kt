package io.tripventory.shared.offline

import io.tripventory.shared.offline.store.ChunkedLocalStore
import io.tripventory.shared.offline.store.GenerationReceiptOutcome
import io.tripventory.shared.offline.store.LocalWriteResult
import io.tripventory.shared.offline.store.MigratingStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Foreground-only compatibility entrypoint; application reads use the typed owner observer instead. */
internal suspend fun saveForegroundOverview(
    storage: OfflineCacheStorage, namespace: String, key: String, denialPersistence: Mutex,
    current: () -> Boolean, allowSecondWindow: Boolean, keys: () -> Set<String>,
    retire: (String) -> (suspend () -> Boolean)?, periodFailureRevision: () -> Long,
    writeIndex: (Set<String>) -> LocalWriteResult, writePayload: () -> LocalWriteResult,
    failureRevision: () -> Long, report: (String, LocalWriteResult) -> Unit,
): LocalWriteResult {
    val denialSerializer = SetSerializer(String.serializer())
    val json = Json
        val primary = (storage as? MigratingStorage)?.primaryPrivateMarkerStorage() ?: storage
        val root = "tripventory.store.cache.$namespace.${OfflineReadCache.KEY_OVERVIEW_PERIOD_KEYS}"
        val index = ChunkedLocalStore(primary, root)
        val failed = LocalWriteResult.Failed("period-index")
        data class IndexWitness(val encoded: String, val manifest: String, val receipt: suspend () -> GenerationReceiptOutcome, val failureRevision: Long)
        // An unindexed period may still have inaccessible older physical copies.
        // Confirm their exact retirement before publishing the index; callbacks
        // must never hold the denial mutex or delay revocation.
        val retirementRevision = periodFailureRevision()
        val retired = try {
            val receipt = denialPersistence.withLock {
                if (!current()) return LocalWriteResult.Failed("denied")
                if (key in keys()) suspend { true } else retire(key)
            }
            receipt?.let {
                withTimeoutOrNull(2_000L) { it() }
                    ?: if (allowSecondWindow && current()) withTimeoutOrNull(2_000L) { it() } else null
            } == true
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Throwable) { false }
        currentCoroutineContext().ensureActive()
        if (!current()) return LocalWriteResult.Failed("denied")
        if (!retired) return LocalWriteResult.Failed("period-retirement-receipt").also {
            if (current() && periodFailureRevision() == retirementRevision) report(key, it)
        }
        val witness = denialPersistence.withLock {
            if (!current()) return LocalWriteResult.Failed("denied")
            val keys = keys() + key
            val encoded = json.encodeToString(denialSerializer, keys)
            // A refresh may arrive while the browser is still delivering the first
            // transaction's callback. Never replace an identical primary generation.
            val revision = failureRevision()
            if (index.read() != encoded) {
                val result = writeIndex(keys)
                if (result != LocalWriteResult.Stored) {
                    val failure = if (result == LocalWriteResult.QuotaExceeded) result else failed
                    if (current()) report(key, failure)
                    return failure
                }
            }
            IndexWitness(encoded, primary.getStringOrNull("$root.manifest") ?: return failed,
                index.generationReceipt(encoded) ?: return failed, revision)
        }
        // Never block a revocation on browser callbacks. Only an owner who can
        // revalidate both reads may observe the same late receipt for a second window.
        val outcome = try {
            withTimeoutOrNull(2_000L) { witness.receipt() }
                ?: if (allowSecondWindow && current()) withTimeoutOrNull(2_000L) { witness.receipt() } else null
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Throwable) { null }
        return denialPersistence.withLock {
            currentCoroutineContext().ensureActive()
            if (!current()) return@withLock LocalWriteResult.Failed("denied")
            if (primary.getStringOrNull("$root.manifest") != witness.manifest || index.read() != witness.encoded) return@withLock failed
            if (outcome != GenerationReceiptOutcome.Confirmed) {
                // A stale receipt must never overwrite a later quota or storage failure.
                if (outcome != GenerationReceiptOutcome.Superseded && failureRevision() == witness.failureRevision)
                    report(OfflineReadCache.KEY_OVERVIEW_PERIOD_KEYS, LocalWriteResult.Failed("period-index-receipt"))
                if (current() && primary.getStringOrNull("$root.manifest") == witness.manifest) report(key, failed)
                return@withLock failed
            }
            if (failureRevision() == witness.failureRevision) report(OfflineReadCache.KEY_OVERVIEW_PERIOD_KEYS, LocalWriteResult.Stored)
            writePayload()
        }
    }
