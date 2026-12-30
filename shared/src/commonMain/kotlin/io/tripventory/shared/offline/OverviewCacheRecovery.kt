package io.tripventory.shared.offline

import io.tripventory.shared.api.OverviewStatsDto
import io.tripventory.shared.offline.store.ChunkedLocalStore
import io.tripventory.shared.offline.store.GenerationReceiptOutcome
import io.tripventory.shared.offline.store.LocalWriteResult
import io.tripventory.shared.offline.store.MigratingStorage
import io.tripventory.shared.offline.store.PlatformUnavailableStorage
import io.tripventory.shared.offline.store.PlatformBlobStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

internal const val OVERVIEW_READ_SCOPE = "overview-stats"
internal fun overviewPeriodStorageKey(key: String) = key.startsWith("overview_stats_v3_")
internal fun overviewReadScope(key: String) = key == OVERVIEW_READ_SCOPE || overviewPeriodStorageKey(key)
internal fun overviewPeriodKey(value: OverviewStatsDto): String? =
    if (value.year != null && value.through != null) null
    else if (value.through != null) "overview_stats_v3_through_${value.through}"
    else "overview_stats_v3_${value.year ?: "all"}"

enum class OverviewReadGrant { Ordinary, Recovered, Rejected }

internal data class OverviewRecovery(val periodKey: String, val periodAttempt: Long, val encoded: String)

/** Read both physical indices independently: choosing a primary index must not hide an older fallback. */
internal fun physicalOverviewPeriods(storage: OfflineCacheStorage, namespace: String): Set<String>? = runCatching {
    check(storage !is PlatformUnavailableStorage)
    val index = OfflineReadCache.KEY_OVERVIEW_PERIOD_KEYS
    val codec = SetSerializer(String.serializer())
    val json = Json
    val primary = (storage as? MigratingStorage)?.primaryPrivateMarkerStorage() ?: storage
    val fallback = (storage as? MigratingStorage)?.countryFallbackMarkerStorage()
    fun read(target: OfflineCacheStorage): Set<String> {
        val root = "tripventory.store.cache.$namespace.$index"
        val raw = ChunkedLocalStore(target, root).read()
        check(raw != null || target.getStringOrNull("$root.manifest") == null)
        fun decode(value: String?) = if (value == null || value == "null") emptySet()
            else json.decodeFromString(codec, value)
        return decode(raw) + decode(target.getStringOrNull("tripventory.cache.$namespace.$index"))
    }
    (read(primary) + fallback?.let(::read).orEmpty()).filterTo(mutableSetOf(), ::overviewPeriodStorageKey)
}.getOrNull()

/** Called only under the existing denial lock. Failure leaves the primary denial in force. */
internal suspend fun recoverOverviewPeriods(
    storage: OfflineCacheStorage, namespace: String, recovery: OverviewRecovery,
    denied: Set<String>, current: () -> Boolean,
    persist: suspend (String, String) -> Boolean, clearLegacy: suspend (String) -> Boolean,
): Boolean {
    val index = OfflineReadCache.KEY_OVERVIEW_PERIOD_KEYS
    val existing = physicalOverviewPeriods(storage, namespace) ?: return false
    val indexed = existing + denied.filter(::overviewPeriodStorageKey) + recovery.periodKey + "overview_stats_v3_all"
    if (OVERVIEW_READ_SCOPE in denied) {
        for (key in indexed - recovery.periodKey)
            if (!current() || !persist(key, "null") || !current()) return false
    }
    val encodedIndex = Json.encodeToString(SetSerializer(String.serializer()), indexed)
    if (!current() || !persist(index, encodedIndex) || !current() ||
        !persist(recovery.periodKey, recovery.encoded) || !current()) return false
    for (key in listOf(OVERVIEW_READ_SCOPE, recovery.periodKey))
        if (key in denied && (!clearLegacy(key) || !current())) return false
    return current()
}

/** Before indexing an ordinary new period, rule out any surviving older unindexed copy. */
internal fun preparePeriodRetirement(
    storage: OfflineCacheStorage, namespace: String, key: String, current: () -> Boolean,
    retire: () -> (suspend () -> Boolean)?,
): (suspend () -> Boolean)? {
    if (storage is PlatformUnavailableStorage || !current()) return null
    return try {
        val root = "tripventory.store.cache.$namespace.$key"
        // Wasm can drop a rejected optimistic manifest from memory while an old
        // physical generation survives. Its MigratingStorage cannot prove absence
        // by getStringOrNull; always establish a durable tombstone before indexing.
        val mustRetire = storage is MigratingStorage || storage is PlatformBlobStorage || storage.getStringOrNull("$root.manifest") != null ||
            storage.getStringOrNull("tripventory.cache.$namespace.$key") != null
        if (!mustRetire) return { current() }
        // The retirement callback establishes the exact replacement in the
        // primary FIFO (and independently checks legacy). A separate global
        // drain here would wait for unrelated later catalogue writes.
        if (current()) retire() else null
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (_: Throwable) { null }
}

/** A slow browser transaction can complete after the foreground budget. Keep
 * observing the same receipt for a live owner, without issuing another write. */
private suspend fun awaitPeriodRetirement(receipt: suspend () -> Boolean, live: () -> Boolean): Boolean? =
    kotlinx.coroutines.coroutineScope {
        val pending = async {
            try { receipt() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Throwable) { false }
        }
        try {
            withTimeoutOrNull(2_000L) { pending.await() }
                ?: if (live()) withTimeoutOrNull(2_000L) { pending.await() } else null
        } finally { pending.cancel() }
    }

internal data class PeriodRetirement(val failureRevision: Long, val manifest: String?, val receipt: (suspend () -> Boolean)?)

/** A slow retirement is not a rejected transaction. The exact already-issued
 * tombstone is observed again in the account scope, never written a second time. */
internal suspend fun finishOverviewRetirement(
    retirement: PeriodRetirement?, live: () -> Boolean,
    launchLateReceipt: ((suspend () -> Unit) -> Job)?,
    publish: suspend (Boolean?) -> LocalWriteResult,
): LocalWriteResult {
    if (retirement == null) return publish(true)
    val receipt = retirement.receipt ?: return publish(false)
    val retired = awaitPeriodRetirement(receipt, live)
    if (retired != null || !live() || launchLateReceipt == null) return publish(retired ?: false)
    val result = publish(null)
    if (result == LocalWriteResult.Failed("period-retirement-unconfirmed") && live()) {
        launchLateReceipt {
            val late = try { withTimeoutOrNull(30_000L) { receipt() } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Throwable) { false }
            if (live()) publish(late)
        }
    }
    return result
}

internal inline fun periodIndexWitness(
    primary: OfflineCacheStorage, root: String, index: ChunkedLocalStore, encoded: String,
    failureRevision: Long, write: () -> LocalWriteResult,
): PeriodIndexWitness? {
    // Reuse a current identical generation instead of superseding a pending receipt.
    if (index.read() != encoded && write() != LocalWriteResult.Stored) return null
    val manifest = primary.getStringOrNull("$root.manifest") ?: return null
    val receipt = index.generationReceipt(encoded) ?: return null
    return PeriodIndexWitness(encoded, manifest, receipt, failureRevision)
}

internal fun PrivateReadRevocations.overviewCurrentFor(live: PrivateReadRevocations, period: String): Boolean =
    currentFor(live, OVERVIEW_READ_SCOPE) && currentFor(live, period)

/** A timeout is not a failed browser transaction. Keep the same captured generation
 * in the account-owned scope, never repeat the write or outlive the private-read fence. */
internal suspend fun awaitOverviewIndexReceipt(
    receipt: suspend () -> GenerationReceiptOutcome,
    live: () -> Boolean,
    launchLateReceipt: ((suspend () -> Unit) -> Job)?,
    finish: suspend (GenerationReceiptOutcome?, Boolean) -> LocalWriteResult,
): LocalWriteResult {
    suspend fun observe(timeout: Long): GenerationReceiptOutcome? = try {
        withTimeoutOrNull(timeout) { receipt() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        GenerationReceiptOutcome.Failed
    }
    val immediate = observe(2_000L) ?: if (live()) observe(2_000L) else null
    if (immediate != null || !live() || launchLateReceipt == null) return finish(immediate, false)
    val result = finish(null, true)
    if (result == LocalWriteResult.Failed("period-index-unconfirmed") && live()) {
        launchLateReceipt {
            if (live()) {
                val outcome = observe(30_000L)
                if (live()) finish(outcome, outcome == null)
            }
        }
    }
    return result
}
