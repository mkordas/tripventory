package io.tripventory.shared.offline.store

import io.tripventory.shared.offline.OfflineCacheStorage

/**
 * A durable key/value store for text and raw bytes that is not limited by the `Settings` quota (browser `localStorage` caps a whole origin
 * at about 5 MB). Backends: app files on Android and iOS, a directory on the JVM, IndexedDB on Wasm (no npm packages).
 *
 * Reads and writes stay synchronous, so [ChunkedLocalStore] and every caller keep their contract. Call [open] once
 * before use; it returns false when the platform has no usable backend, and the caller then keeps using `Settings`.
 * A write the backend refuses throws an exception whose message contains "quota" when space ran out, which
 * [ChunkedLocalStore] reports as [LocalWriteResult.QuotaExceeded].
 */
expect class PlatformBlobStorage(name: String) : OfflineCacheStorage {
    /**
     * Called for a write that was accepted but later rejected by the backend (only IndexedDB on Wasm is asynchronous);
     * [reason] contains "quota" when space ran out. A failure known before `putString` returns is thrown instead.
     */
    var onDeferredFailure: ((key: String, reason: String) -> Unit)?

    suspend fun open(): Boolean
    override suspend fun awaitPersistence()
    override fun getStringOrNull(key: String): String?
    override fun putString(key: String, value: String)
    override fun remove(key: String)
    override fun putBytes(key: String, value: ByteArray)
    override fun getBytesOrNull(key: String): ByteArray?
    override suspend fun getStringStrict(key: String): String?
    override suspend fun eraseDedicatedStore()
}


/** Browser epoch markers are conservative cleanup evidence even if another tab changed the legacy used bit. */
internal expect fun platformMapRegionEpochKnown(): Boolean
