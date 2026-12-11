package io.tripventory.compose.offline

import io.tripventory.shared.offline.LocalFootprintBase
import io.tripventory.shared.offline.LocalFootprintProjection
import io.tripventory.shared.offline.OptimisticFootprint
import io.tripventory.shared.offline.PendingMutation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Holds the optimistic Footprint/`TP` projection of `(local store + outbox)`. It is recomputed from scratch whenever the
 * outbox or the local base changes, so a synced, discarded or conflicted edit can never leave a stale number behind.
 */
class LocalFootprintState(private var base: LocalFootprintBase = LocalFootprintBase()) {
    private val mutable = MutableStateFlow(LocalFootprintProjection.project(base, emptyList()))
    val projection: StateFlow<OptimisticFootprint> = mutable.asStateFlow()
    private var lastQueue: List<PendingMutation> = emptyList()

    fun onOutboxChanged(queue: List<PendingMutation>) {
        lastQueue = queue
        mutable.value = LocalFootprintProjection.project(base, queue)
    }

    fun onBaseChanged(newBase: LocalFootprintBase) {
        base = newBase
        mutable.value = LocalFootprintProjection.project(base, lastQueue)
    }
}
