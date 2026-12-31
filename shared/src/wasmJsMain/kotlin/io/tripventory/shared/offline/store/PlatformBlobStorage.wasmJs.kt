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

/** The private map store uses one opaque, durable epoch in the same transaction as its values. */
private fun idbOpenMapEpoch(name: String, onDone: (String?) -> Unit): Unit = js("""(() => {
    let finished = false, epoch = null;
    const finish = value => { if (!finished) { finished = true; onDone(value); } };
    try {
        const tx = globalThis.__tvIdb[name].transaction('kv', 'readwrite');
        const store = tx.objectStore('kv');
        const request = store.get('__tv_map_epoch_v1');
        request.onsuccess = () => {
            try {
                epoch = typeof request.result === 'string' ? request.result : crypto.randomUUID();
                if (request.result !== epoch) store.put(epoch, '__tv_map_epoch_v1');
                // The shared synchronous mirror is updated while this exclusive transaction owns
                // the epoch, never later from a stale open. Failure is fail-closed.
                localStorage.setItem('__tv_map_epoch_v1:' + name, epoch);
            } catch (_) { tx.abort(); }
        };
        tx.oncomplete = () => finish(epoch);
        tx.onerror = () => finish(null);
        tx.onabort = () => finish(null);
    } catch (_) { finish(null); }
})()""")

private fun idbMapEpochCurrent(name: String, epoch: String): Boolean = js("""(() => {
    try { return localStorage.getItem('__tv_map_epoch_v1:' + name) === epoch; }
    catch (_) { return false; }
})()""")

/** Browser storage events invalidate already painted account data, not just future I/O. */
private fun idbObserveMapEpoch(name: String, epoch: String, token: String, onRetired: () -> Unit): Unit = js("""(() => {
    const key = '__tv_map_epoch_v1:' + name;
    const listener = event => {
        if (event.key === key || event.key === null) {
            try { if (localStorage.getItem(key) !== epoch) onRetired(); } catch (_) { onRetired(); }
        }
    };
    globalThis.__tvMapEpochListeners = globalThis.__tvMapEpochListeners || {};
    globalThis.__tvMapEpochListeners[token] = listener;
    globalThis.addEventListener('storage', listener);
    try { if (localStorage.getItem(key) !== epoch) onRetired(); }
    catch (_) { onRetired(); }
})()""")

private fun idbStopMapEpochObserver(token: String): Unit = js("""(() => {
    const listener = globalThis.__tvMapEpochListeners?.[token];
    if (listener) {
        globalThis.removeEventListener('storage', listener);
        delete globalThis.__tvMapEpochListeners[token];
    }
})()""")

/** Calls [onEntry] for each value, not the reserved epoch; an old map instance cannot read a newer epoch. */
private fun idbLoadAll(name: String, epoch: String?, onEntry: (String, String?, JsAny?) -> Unit, onDone: (Boolean) -> Unit): Unit = js("""(() => {
    let finished = false;
    const finish = ok => { if (!finished) { finished = true; onDone(ok); } };
    try {
        const tx = globalThis.__tvIdb[name].transaction('kv', 'readonly');
        const store = tx.objectStore('kv');
        function load() {
            const request = store.openCursor();
            request.onsuccess = () => {
                const cursor = request.result;
                if (cursor) {
                    if (epoch == null || cursor.key !== '__tv_map_epoch_v1') {
                        const value = cursor.value, raw = value instanceof Uint8Array;
                        onEntry(String(cursor.key), raw ? null : String(value), raw ? value : null);
                    }
                    cursor.continue();
                }
            };
        }
        if (epoch == null) load();
        else {
            const owner = store.get('__tv_map_epoch_v1');
            owner.onsuccess = () => { if (owner.result === epoch) load(); else tx.abort(); };
        }
        tx.oncomplete = () => finish(true);
        tx.onerror = () => finish(false);
        tx.onabort = () => finish(false);
    } catch (_) { finish(false); }
})()""")

/** Every map write/delete compares the durable epoch inside the same read/write transaction. */
private fun idbWrite(name: String, key: String, value: JsAny?, epoch: String?, onDone: (String?) -> Unit): Unit = js("""(() => {
    let finished = false;
    const finish = result => { if (!finished) { finished = true; onDone(result); } };
    try {
        const tx = globalThis.__tvIdb[name].transaction('kv', 'readwrite');
        const store = tx.objectStore('kv');
        let retired = false;
        function write() { if (value === null) store.delete(key); else store.put(value, key); }
        if (epoch == null) write();
        else {
            const owner = store.get('__tv_map_epoch_v1');
            owner.onsuccess = () => {
                if (owner.result !== epoch || key === '__tv_map_epoch_v1') {
                    retired = true;
                    tx.abort();
                } else write();
            };
        }
        tx.oncomplete = () => finish(null);
        const fail = () => finish(retired ? 'map store epoch retired' :
            (tx.error && (tx.error.name + ': ' + tx.error.message)) || 'transaction failed');
        tx.onerror = fail;
        tx.onabort = fail;
    } catch (e) { finish(String((e && e.name) || 'Error') + ': ' + String((e && e.message) || e)); }
})()""")

/** Read committed storage; an unsuccessful transaction never looks like a missing key. */
private fun idbRead(name: String, key: String, epoch: String, onDone: (Boolean, String?) -> Unit): Unit = js("""(() => {
    let finished = false, value = null;
    const finish = ok => { if (!finished) { finished = true; onDone(ok, value); } };
    try {
        const tx = globalThis.__tvIdb[name].transaction('kv', 'readonly');
        const store = tx.objectStore('kv');
        const owner = store.get('__tv_map_epoch_v1');
        owner.onsuccess = () => {
            if (owner.result !== epoch) { tx.abort(); return; }
            const request = store.get(key);
            request.onsuccess = () => { value = request.result === undefined ? null : String(request.result); };
        };
        tx.oncomplete = () => finish(true);
        tx.onerror = () => finish(false);
        tx.onabort = () => finish(false);
    } catch (_) { finish(false); }
})()""")

/** Clear and rotate in one committed CAS. A stale tab cannot clear the new owner's data. */
private fun idbClear(name: String, epoch: String, onDone: (String?) -> Unit): Unit = js("""(() => {
    let finished = false, next = null;
    const finish = value => { if (!finished) { finished = true; onDone(value); } };
    try {
        const tx = globalThis.__tvIdb[name].transaction('kv', 'readwrite');
        const store = tx.objectStore('kv');
        const owner = store.get('__tv_map_epoch_v1');
        owner.onsuccess = () => {
            if (owner.result !== epoch) { tx.abort(); return; }
            try {
                next = crypto.randomUUID();
                // Revoke stale synchronous readers before the asynchronous clear can commit.
                localStorage.setItem('__tv_map_epoch_v1:' + name, next);
                store.clear();
                store.put(next, '__tv_map_epoch_v1');
            } catch (_) { tx.abort(); }
        };
        tx.oncomplete = () => finish(next);
        tx.onerror = () => finish(null);
        tx.onabort = () => finish(null);
    } catch (_) { finish(null); }
})()""")

private fun newJsBytes(size: Int): JsAny = js("new Uint8Array(size)")
private fun setJsByte(bytes: JsAny, at: Int, value: Byte): Unit = js("{ bytes[at] = value; }")
private fun jsByte(bytes: JsAny, at: Int): Byte = js("(bytes[at] << 24 >> 24)")
private fun jsSize(bytes: JsAny): Int = js("bytes.length")

/**
 * IndexedDB (no origin-wide 5 MB cap) behind the synchronous [OfflineCacheStorage] contract: [open] loads every entry into
 * memory, reads are served from memory, and writes update memory at once and are submitted to IndexedDB in order.
 *
 * A flush rejected before `putString` or `putBytes` returns is thrown from that call, with "quota" in the message for
 * QuotaExceededError, so [ChunkedLocalStore] reports [LocalWriteResult.QuotaExceeded] and retries or restores. A flush
 * rejected later cannot fail the earlier call, so it is reported through [onDeferredFailure] against its own key. The
 * entry that failed to flush is dropped from memory, so a read never returns data that was not persisted; the checksum
 * then makes [ChunkedLocalStore.read] return null.
 */
actual class PlatformBlobStorage actual constructor(private val name: String) : OfflineCacheStorage {
    /** Bytes stay outside the Wasm heap and are copied in only when read. */
    private class Entry(val text: String?, val bytes: JsAny?)

    private val memory = HashMap<String, Entry>()
    private val writeFence = PendingWriteFence()
    private var opened = false
    private var mapEpoch: String? = null

    actual var onDeferredFailure: ((key: String, reason: String) -> Unit)? = null

    actual suspend fun open(): Boolean {
        if (opened) return isDedicatedStoreCurrent()
        val ready = suspendCancellableCoroutine { cont -> idbOpen(name) { ok -> if (cont.isActive) cont.resume(ok) } }
        if (!ready) return false
        if (name == MAP_REGION_STORE) {
            mapEpoch = suspendCancellableCoroutine { cont -> idbOpenMapEpoch(name) { epoch ->
                if (cont.isActive) cont.resume(epoch)
            } }
            if (mapEpoch == null) return false
        }
        val loaded = suspendCancellableCoroutine { cont ->
            val fresh = HashMap<String, Entry>()
            idbLoadAll(name, mapEpoch, { key, text, bytes -> fresh[key] = Entry(text, bytes) }) { ok ->
                if (ok) { memory.clear(); memory.putAll(fresh) }
                if (cont.isActive) cont.resume(ok)
            }
        }
        opened = loaded
        return loaded && isDedicatedStoreCurrent()
    }

    actual override suspend fun awaitPersistence() = writeFence.awaitAll()

    override suspend fun awaitPersistenceFor(keys: Set<String>): Boolean? = writeFence.await(keys)

    override fun isDedicatedStoreCurrent(): Boolean =
        name != MAP_REGION_STORE || (opened && mapEpoch?.let { idbMapEpochCurrent(name, it) } == true)

    override fun onDedicatedStoreRetired(listener: () -> Unit): () -> Unit {
        if (name != MAP_REGION_STORE) return {}
        val epoch = mapEpoch
        if (epoch == null || !isDedicatedStoreCurrent()) {
            listener()
            return {}
        }
        val token = kotlin.random.Random.nextLong().toString()
        idbObserveMapEpoch(name, epoch, token, listener)
        return { idbStopMapEpochObserver(token) }
    }

    actual override fun getStringOrNull(key: String): String? =
        if (isDedicatedStoreCurrent()) memory[key]?.text else null

    actual override fun getBytesOrNull(key: String): ByteArray? {
        val bytes = (if (isDedicatedStoreCurrent()) memory[key]?.bytes else null) ?: return null
        return ByteArray(jsSize(bytes)) { jsByte(bytes, it) }
    }

    actual override fun putString(key: String, value: String) = put(key, Entry(value, null), value.toJsString())

    actual override fun putBytes(key: String, value: ByteArray) {
        val bytes = newJsBytes(value.size)
        for (at in value.indices) setJsByte(bytes, at, value[at])
        put(key, Entry(null, bytes), bytes)
    }

    private fun put(key: String, entry: Entry, value: JsAny) {
        check(opened && isDedicatedStoreCurrent()) { "Offline storage is not open or map epoch retired" }
        memory[key] = entry
        var failureDuringCall: String? = null
        val expectedEpoch = mapEpoch
        writeFence.submit(key, { done -> idbWrite(name, key, value, expectedEpoch, done) }) { error, synchronous ->
            memory.remove(key)
            if (synchronous) failureDuringCall = error else onDeferredFailure?.invoke(key, error)
        }
        failureDuringCall?.let { reason ->
            throw RuntimeException(if (reason.contains("Quota", ignoreCase = true)) "quota: $reason" else reason)
        }
    }

    actual override suspend fun getStringStrict(key: String): String? {
        check(name == MAP_REGION_STORE && isDedicatedStoreCurrent()) { "Map region storage is not open or epoch retired" }
        check(writeFence.await(setOf(key))) { "Map region writes are still pending" }
        val (ok, value) = suspendCancellableCoroutine<Pair<Boolean, String?>> { cont ->
            idbRead(name, key, checkNotNull(mapEpoch)) { success, data -> if (cont.isActive) cont.resume(success to data) }
        }
        check(ok) { "Cannot read map region entry" }
        return value
    }

    override suspend fun confirmAbsent(keys: Set<String>): Boolean {
        check(name == MAP_REGION_STORE && isDedicatedStoreCurrent()) { "Map region storage is not open or epoch retired" }
        check(writeFence.await(keys)) { "Map region writes are still pending" }
        val (ok, found) = suspendCancellableCoroutine<Pair<Boolean, Boolean>> { cont ->
            var found = false
            idbLoadAll(name, checkNotNull(mapEpoch), { key, _, _ -> if (key in keys) found = true }) { success ->
                if (cont.isActive) cont.resume(success to found)
            }
        }
        check(ok) { "Cannot verify map region deletion" }
        return !found
    }

    override suspend fun hasDedicatedPrivateEntries(): Boolean {
        check(name == MAP_REGION_STORE && isDedicatedStoreCurrent()) { "Map region storage is not open or epoch retired" }
        writeFence.awaitAll()
        val (ok, found) = suspendCancellableCoroutine<Pair<Boolean, Boolean>> { cont ->
            var found = false
            idbLoadAll(name, checkNotNull(mapEpoch), { _, _, _ -> found = true }) { success ->
                if (cont.isActive) cont.resume(success to found)
            }
        }
        check(ok) { "Cannot prove map region storage contents" }
        return found
    }

    actual override suspend fun eraseDedicatedStore() {
        check(name == MAP_REGION_STORE && opened) { "Map region storage is not open" }
        writeFence.awaitAll()
        val expected = checkNotNull(mapEpoch)
        val next = suspendCancellableCoroutine<String?> { cont -> idbClear(name, expected) { epoch ->
            if (cont.isActive) cont.resume(epoch)
        } }
        // If another tab already rotated the epoch, this old handle cannot acknowledge a new erase.
        // Leave the used marker set; a newly authenticated process must reconcile the current store.
        mapEpoch = checkNotNull(next) { "Map region storage erase was not committed (possibly retired epoch)" }
        memory.clear()
    }

    actual override fun remove(key: String) {
        if (!opened) return
        check(isDedicatedStoreCurrent()) { "Map region epoch retired" }
        memory.remove(key)
        // A failed delete leaves a stale entry, not a lost write.
        val expectedEpoch = mapEpoch
        writeFence.submit(key, { done -> idbWrite(name, key, null, expectedEpoch, done) }) { _, _ -> }
    }
}


/** A shared epoch is conservative evidence that this origin has used private map storage.
 * Never let a racing tab's legacy false marker hide a newly written map. */
internal actual fun platformMapRegionEpochKnown(): Boolean = js("""(() => {
    try { return localStorage.getItem('__tv_map_epoch_v1:tripventory-map-regions') !== null; }
    catch (_) { return true; }
})()""")
