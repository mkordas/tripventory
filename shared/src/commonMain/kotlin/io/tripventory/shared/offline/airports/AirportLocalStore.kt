package io.tripventory.shared.offline.airports

import io.tripventory.shared.api.AirportSnapshotDto
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.store.ChunkedLocalStore
import io.tripventory.shared.offline.store.LocalWriteResult

/**
 * Persists the airport snapshot in an [OfflineCacheStorage] without any extra dependency.
 *
 * The airport catalogue is public reference data, so it is deliberately not partitioned by account. Storage (chunking,
 * generation manifest, checksum, quota fallback) is delegated to [ChunkedLocalStore]; this class only adds the airport
 * version label and the snapshot codec. Keys keep the original prefix, so an existing offline copy stays readable.
 */
class AirportLocalStore(
    storage: OfflineCacheStorage,
    maxChunkChars: Int = DEFAULT_CHUNK_CHARS
) {
    private val store = ChunkedLocalStore(storage, KEY_PREFIX, maxChunkChars)

    /** The version of the stored copy as written by [save]; it is not a proof the data is intact (use [load]). */
    fun storedVersion(): String? = store.storedLabel()

    fun load(): AirportSnapshotDto? {
        val text = store.read() ?: return null
        val snapshot = AirportSnapshotCodec.decode(text) ?: return null
        return snapshot.takeIf { it.version == store.storedLabel() }
    }

    /** Returns true when the new copy is stored; on false the previous copy (if any) is still readable. */
    fun save(snapshot: AirportSnapshotDto): Boolean =
        store.write(AirportSnapshotCodec.encode(snapshot), snapshot.version) == LocalWriteResult.Stored

    fun clear() = store.clear()

    companion object {
        const val DEFAULT_CHUNK_CHARS = ChunkedLocalStore.DEFAULT_CHUNK_CHARS
        private const val KEY_PREFIX = "tripventory.airports.v1"
    }
}
