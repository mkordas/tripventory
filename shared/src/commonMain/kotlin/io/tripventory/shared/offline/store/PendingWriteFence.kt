package io.tripventory.shared.offline.store

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/** Single-dispatcher FIFO receipt tracker. A transaction completion (success or failure)
 * advances the queue; the caller separately validates exact committed payload readback. */
internal class PendingWriteFence {
    private var submitted = 0L
    private val pending = mutableMapOf<String, Long>()
    private val completed = MutableStateFlow(0L)
    private val keyReceiptProgress = MutableStateFlow(0L)

    private val finished = mutableMapOf<Long, String>()

    fun enqueue(key: String): Long = (++submitted).also { pending[key] = it }

    fun complete(key: String, sequence: Long, successful: Boolean = true) {
        // An IndexedDB call can reject synchronously while older transactions
        // still await their callbacks. Only expose a contiguous committed prefix.
        check(sequence > completed.value && sequence <= submitted && sequence !in finished)
        finished[sequence] = key
        // A successful IndexedDB transaction is itself a durable witness for
        // this key. An older unrelated callback can be delayed by UI load.
        // Failures still retire only with the contiguous prefix (including
        // synchronous quota rejection); awaitAll retains the same FIFO fence.
        if (successful && pending[key] == sequence) pending.remove(key)
        var through = completed.value
        while (true) {
            val nextKey = finished.remove(through + 1) ?: break
            through++
            if (pending[nextKey] == through) pending.remove(nextKey)
        }
        completed.value = through
        keyReceiptProgress.value++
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
                complete(key, sequence, successful = error == null)
            }
        }
        synchronous = false
    }

    suspend fun await(keys: Set<String>): Boolean {
        val expected = keys.mapNotNull { key -> pending[key]?.let { key to it } }.toMap()
        if (expected.isNotEmpty()) keyReceiptProgress.first {
            expected.all { (key, sequence) -> pending[key] != sequence }
        }
        // A newer write to one of these same keys may not have committed yet.
        return keys.none { it in pending }
    }
}
