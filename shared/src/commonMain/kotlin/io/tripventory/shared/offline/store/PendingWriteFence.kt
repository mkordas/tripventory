package io.tripventory.shared.offline.store

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/** Single-dispatcher FIFO receipt tracker. A transaction completion (success or failure)
 * advances the queue; the caller separately validates exact committed payload readback. */
internal class PendingWriteFence {
    private var submitted = 0L
    private val pending = mutableMapOf<String, Long>()
    private val completed = MutableStateFlow(0L)

    fun enqueue(key: String): Long = (++submitted).also { pending[key] = it }

    fun complete(key: String, sequence: Long) {
        check(sequence == completed.value + 1)
        if (pending[key] == sequence) pending.remove(key)
        completed.value = sequence
    }

    suspend fun await(keys: Set<String>): Boolean {
        val through = keys.maxOfOrNull { pending[it] ?: 0L } ?: 0L
        if (through > completed.value) completed.first { it >= through }
        // A newer write to one of these same keys may not have committed yet.
        return keys.none { it in pending }
    }
}
