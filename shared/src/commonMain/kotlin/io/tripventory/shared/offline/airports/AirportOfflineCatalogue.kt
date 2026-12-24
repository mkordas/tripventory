package io.tripventory.shared.offline.airports

import io.tripventory.shared.api.AirportSnapshotEntryDto
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Entry point for the UI. Nothing is read or parsed until the first search, so app start-up is unaffected; the load
 * and index build run on [dispatcher], never on the main thread, and the index is then kept in memory.
 */
class AirportOfflineCatalogue(
    private val store: AirportLocalStore,
    private val sync: AirportCatalogSync,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default
) {
    private val lock = Mutex()
    private var index: AirportSearchIndex? = null
    private var indexVersion: String? = null
    private val _revision = MutableStateFlow(0L)

    /** Changes only after a new verified snapshot invalidates the index. Active readers can reload their projections. */
    val revision = _revision.asStateFlow()

    /** Empty when no verified local copy exists yet. */
    suspend fun search(query: String, limit: Int = 8): List<AirportSnapshotEntryDto> =
        withContext(dispatcher) { index().search(query, limit) }

    /** Every airport of the local copy (empty without one); used by rankings that need the whole catalogue. */
    suspend fun all(): List<AirportSnapshotEntryDto> = withContext(dispatcher) { index().all() }

    /** True when a verified local copy with at least one airport exists. */
    suspend fun isAvailable(): Boolean = withContext(dispatcher) { index().size > 0 }

    /** Refreshes from the server; a changed copy invalidates the in-memory index so the next search reloads it. */
    suspend fun refresh(): AirportRefreshResult = withContext(dispatcher) {
        val result = sync.refresh()
        // Persistence has completed. Publish invalidation even if the requesting
        // screen is cancelled while waiting for the index lock. An Unchanged
        // result can also reveal a verified newer snapshot written by another
        // instance or before an earlier invalidation was published.
        if (result !is AirportRefreshResult.Failed) withContext(NonCancellable) {
            lock.withLock {
                if (result is AirportRefreshResult.Updated ||
                    (result is AirportRefreshResult.Unchanged && index != null && indexVersion != result.version)
                ) {
                    index = null
                    indexVersion = null
                    _revision.value++
                }
            }
        }
        result
    }

    private suspend fun index(): AirportSearchIndex = lock.withLock {
        index ?: store.load().let { snapshot ->
            AirportSearchIndex(snapshot?.airports.orEmpty()).also {
                index = it
                indexVersion = snapshot?.version
            }
        }
    }
}
