package io.tripventory.shared.offline.places

import io.tripventory.shared.api.PlaceSnapshotDto
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.store.ChunkedLocalStore
import io.tripventory.shared.offline.store.LocalWriteResult

/**
 * Persists the offline World Sets and core cities snapshot in [ChunkedLocalStore].
 *
 * The places snapshot is public reference data, so it is shared across accounts under a fixed key prefix.
 * Chunking, atomic generation-manifest switching, FNV-1a checksum verification, and quota fallback are handled
 * by [ChunkedLocalStore]; writes return [LocalWriteResult] explicitly so quota failures are never silently dropped.
 */
class PlaceLocalStore(
    storage: OfflineCacheStorage,
    maxChunkChars: Int = DEFAULT_CHUNK_CHARS
) {
    private val store = ChunkedLocalStore(storage, KEY_PREFIX, maxChunkChars)

    /** The version label recorded for the stored copy; use [load] to verify chunk integrity. */
    fun storedVersion(): String? = store.storedLabel()?.substringBeforeLast(LABEL_SEPARATOR)

    /** Whether the stored copy holds everything the server sends today. */
    fun usesCurrentFormat(): Boolean = store.read()?.let(PlaceSnapshotCodec::isCurrent) == true

    fun load(): PlaceSnapshotDto? {
        val label = store.storedLabel() ?: return null
        val text = store.read() ?: return null
        val snapshot = PlaceSnapshotCodec.decode(text) ?: return null
        val version = label.substringBeforeLast(LABEL_SEPARATOR)
        val count = label.substringAfterLast(LABEL_SEPARATOR, missingDelimiterValue = "")
        return snapshot.takeIf { it.version == version && (count.isEmpty() || it.places.size.toString() == count) }
    }

    /** Stores [snapshot] atomically; on [LocalWriteResult.QuotaExceeded] or [LocalWriteResult.Failed] any previous copy remains readable. */
    fun save(snapshot: PlaceSnapshotDto): LocalWriteResult {
        val label = "${snapshot.version}$LABEL_SEPARATOR${snapshot.places.size}"
        return store.write(PlaceSnapshotCodec.encode(snapshot), label)
    }

    fun clear() = store.clear()

    companion object {
        const val DEFAULT_CHUNK_CHARS = ChunkedLocalStore.DEFAULT_CHUNK_CHARS
        private const val KEY_PREFIX = "tripventory.places.v1"
        private const val LABEL_SEPARATOR = '|'
    }
}
