@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package io.tripventory.shared.offline.store

import io.tripventory.shared.offline.OfflineCacheStorage
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.js.js

private fun idbOpen(name: String, onDone: (Boolean) -> Unit): Unit = js("""(() => {
    try {
        if (typeof indexedDB === 'undefined') { onDone(false); return; }
        const request = indexedDB.open(name, 1);
        request.onupgradeneeded = () => request.result.createObjectStore('kv');
        request.onsuccess = () => { globalThis.__tvIdb = globalThis.__tvIdb || {}; globalThis.__tvIdb[name] = request.result; onDone(true); };
        request.onerror = () => onDone(false);
        request.onblocked = () => onDone(false);
    } catch (e) { onDone(false); }
})()""")

/** Calls [onEntry] for each stored pair, then [onDone] (false when the read failed). */
private fun idbLoadAll(name: String, onEntry: (String, String) -> Unit, onDone: (Boolean) -> Unit): Unit = js("""(() => {
    try {
        const tx = globalThis.__tvIdb[name].transaction('kv', 'readonly');
        const request = tx.objectStore('kv').openCursor();
        request.onsuccess = () => {
            const cursor = request.result;
            if (cursor) { onEntry(String(cursor.key), String(cursor.value)); cursor.continue(); }
        };
        tx.oncomplete = () => onDone(true);
        tx.onerror = () => onDone(false);
        tx.onabort = () => onDone(false);
    } catch (e) { onDone(false); }
})()""")

/** Writes or (when [value] is null) deletes one key. [onDone] gets null on success, else the error text. */
private fun idbWrite(name: String, key: String, value: String?, onDone: (String?) -> Unit): Unit = js("""(() => {
    // A failed transaction fires both error and abort; the callback must run exactly once.
    let finished = false;
    const finish = (result) => { if (!finished) { finished = true; onDone(result); } };
    try {
        const tx = globalThis.__tvIdb[name].transaction('kv', 'readwrite');
        const store = tx.objectStore('kv');
        if (value === null) store.delete(key); else store.put(value, key);
        tx.oncomplete = () => finish(null);
        const fail = () => finish((tx.error && (tx.error.name + ': ' + tx.error.message)) || 'transaction failed');
        tx.onerror = fail;
        tx.onabort = fail;
    } catch (e) { finish(String((e && e.name) || 'Error') + ': ' + String((e && e.message) || e)); }
})()""")

/**
 * IndexedDB (no origin-wide 5 MB cap) behind the synchronous [OfflineCacheStorage] contract: [open] loads every entry into
 * memory, reads are served from memory, and writes update memory at once and are flushed to IndexedDB in order.
 *
 * A flush rejected before `putString` returns (idle queue) is thrown from that call, with "quota" in the message for
 * QuotaExceededError, so [ChunkedLocalStore] reports [LocalWriteResult.QuotaExceeded] and retries or restores. A flush
 * rejected later cannot fail the earlier call, so it is reported through [onDeferredFailure] against its own key. The
 * entry that failed to flush is dropped from memory, so a read never returns data that was not persisted; the checksum
 * then makes [ChunkedLocalStore.read] return null.
 */
actual class PlatformBlobStorage actual constructor(private val name: String) : OfflineCacheStorage {
    private val memory = HashMap<String, String>()
    private data class Write(val sequence: Long, val key: String, val value: String?)
    private val queue = ArrayDeque<Write>()
    private val writeFence = PendingWriteFence()
    private var flushing = false
    private val persistenceWaiters = mutableListOf<() -> Unit>()
    private var opened = false
    private var failureDuringCall: String? = null
    private var inPut = false

    actual var onDeferredFailure: ((key: String, reason: String) -> Unit)? = null

    actual suspend fun open(): Boolean {
        if (opened) return true
        val ready = suspendCancellableCoroutine { cont -> idbOpen(name) { ok -> if (cont.isActive) cont.resume(ok) } }
        if (!ready) return false
        val loaded = suspendCancellableCoroutine { cont ->
            val fresh = HashMap<String, String>()
            idbLoadAll(name, { k, v -> fresh[k] = v }) { ok ->
                if (ok) { memory.clear(); memory.putAll(fresh) }
                if (cont.isActive) cont.resume(ok)
            }
        }
        opened = loaded
        return loaded
    }

    actual override suspend fun awaitPersistence() {
        if (!flushing) return
        suspendCancellableCoroutine<Unit> { cont ->
            val waiter: () -> Unit = { if (cont.isActive) cont.resume(Unit) }
            persistenceWaiters.add(waiter)
        }
    }

    override suspend fun awaitPersistenceFor(keys: Set<String>): Boolean? = writeFence.await(keys)

    actual override fun getStringOrNull(key: String): String? = memory[key]

    actual override fun putString(key: String, value: String) {
        check(opened) { "Offline storage is not open" }
        memory[key] = value
        failureDuringCall = null
        inPut = true
        try { enqueue(key, value) } finally { inPut = false }
        // The backend rejected it before this call returned (idle queue): report it on this very write.
        failureDuringCall?.let { reason ->
            failureDuringCall = null
            throw RuntimeException(if (reason.contains("Quota", ignoreCase = true)) "quota: $reason" else reason)
        }
    }

    actual override fun remove(key: String) {
        if (!opened) return
        memory.remove(key)
        enqueue(key, null)
    }

    private fun enqueue(key: String, value: String?) {
        queue.addLast(Write(writeFence.enqueue(key), key, value))
        if (!flushing) flushNext()
    }

    private fun flushNext() {
        val (sequence, key, value) = queue.removeFirstOrNull() ?: run {
            flushing = false
            val waiters = persistenceWaiters.toList()
            persistenceWaiters.clear()
            waiters.forEach { it() }
            return
        }
        flushing = true
        idbWrite(name, key, value) { error ->
            // A failed delete only leaves a stale entry; it is not a lost write.
            if (error != null && value != null) {
                // Not persisted: forget it so it is never read back as if it were durable.
                if (memory[key] == value) memory.remove(key)
                if (inPut && queue.isEmpty()) failureDuringCall = error
                else onDeferredFailure?.invoke(key, error)
            }
            writeFence.complete(key, sequence)
            flushNext()
        }
    }
}
