package io.tripventory.shared.offline.store

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/** Single-dispatcher FIFO receipt tracker. A transaction completion (success or failure)
 * advances the queue; the caller separately validates exact committed payload readback. */
internal class PendingWriteFence {
    private var submitted = 0L
    private val pending = mutableMapOf<String, Long>()
    private val completed = MutableStateFlow(0L)

    private val finished = mutableMapOf<Long, String>()

    fun enqueue(key: String): Long = (++submitted).also { pending[key] = it }

    fun complete(key: String, sequence: Long) {
        // An IndexedDB call can reject synchronously while older transactions
        // still await their callbacks. Only expose a contiguous committed prefix.
        check(sequence > completed.value && sequence <= submitted && sequence !in finished)
        finished[sequence] = key
        var through = completed.value
        while (true) {
            val nextKey = finished.remove(through + 1) ?: break
            through++
            if (pending[nextKey] == through) pending.remove(nextKey)
        }
        completed.value = through
    }

    suspend fun awaitAll() {
        completed.first { it == submitted }
    }

    /** Dispatch now. IndexedDB serializes read-write transactions on the same store
     * in creation order, even while the UI thread is busy delivering older callbacks. */
    fun submit(
        key: String,
        issue: ((String?) -> Unit) -> Unit,
        onFailure: (reason: String, synchronous: Boolean) -> Unit,
    ) {
        val sequence = enqueue(key)
        var synchronous = true
        issue { error ->
            try {
                // A failed older write cannot evict a newer copy, even with identical bytes.
                if (error != null && pending[key] == sequence) onFailure(error, synchronous)
            } finally {
                complete(key, sequence)
            }
        }
        synchronous = false
    }

    suspend fun await(keys: Set<String>): Boolean {
        val through = keys.maxOfOrNull { pending[it] ?: 0L } ?: 0L
        if (through > completed.value) completed.first { it >= through }
        // A newer write to one of these same keys may not have committed yet.
        return keys.none { it in pending }
    }
}
