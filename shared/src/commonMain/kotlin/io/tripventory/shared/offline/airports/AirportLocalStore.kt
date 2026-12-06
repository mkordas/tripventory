package io.tripventory.shared.offline.airports

import io.tripventory.shared.api.AirportSnapshotDto
import io.tripventory.shared.offline.OfflineCacheStorage
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.random.Random

/**
 * Persists the airport snapshot in an [OfflineCacheStorage] without any extra dependency.
 *
 * The airport catalogue is public reference data, so it is deliberately not partitioned by account. A save writes a
 * complete new generation of chunks first and only then switches the manifest; a crash or a storage error part-way
 * therefore leaves the previous copy fully readable. [load] verifies chunk count and checksum and returns null for a
 * missing or damaged copy instead of exposing partial data.
 */
class AirportLocalStore(
    private val storage: OfflineCacheStorage,
    private val maxChunkChars: Int = DEFAULT_CHUNK_CHARS
) {
    init {
        require(maxChunkChars >= 1_000) { "Chunks must be at least 1000 characters" }
    }

    @Serializable
    private data class Manifest(val generation: Long, val version: String, val count: Int, val chunks: Int, val checksum: String)

    private val json = Json { ignoreUnknownKeys = true }

    /** The version of the stored copy as written by [save]; it is not a proof the data is intact (use [load]). */
    fun storedVersion(): String? = manifest()?.version

    fun load(): AirportSnapshotDto? {
        val manifest = manifest() ?: return null
        val text = buildString {
            for (i in 0 until manifest.chunks) {
                append(runCatching { storage.getStringOrNull(chunkKey(manifest.generation, i)) }.getOrNull() ?: return null)
            }
        }
        if (checksum(text) != manifest.checksum) return null
        val snapshot = AirportSnapshotCodec.decode(text) ?: return null
        return snapshot.takeIf { it.version == manifest.version && it.airports.size == manifest.count }
    }

    /**
     * Returns true when the new copy is stored; on false the previous copy (if any) is still readable.
     * Normally both generations exist for a moment. When that does not fit (a small browser quota), the old copy is
     * loaded, dropped to free its space, and the new one is written; if even that fails the old copy is written back.
     */
    fun save(snapshot: AirportSnapshotDto): Boolean {
        if (writeGeneration(snapshot)) return true
        val old = load() ?: return false
        clear()
        if (writeGeneration(snapshot)) return true
        // Restoring is best effort: the old copy fit before, so this normally works. If it somehow does not, the caller
        // sees false and the next online refresh downloads a copy again; nothing half-written is ever readable.
        writeGeneration(old)
        return false
    }

    private fun writeGeneration(snapshot: AirportSnapshotDto): Boolean {
        val previous = manifest()
        // A random generation id means two writers can never overwrite each other's chunks; the last manifest write wins
        // and always points at a complete, self-consistent generation.
        var generation = Random.nextLong(1, Long.MAX_VALUE)
        while (generation == previous?.generation) generation = Random.nextLong(1, Long.MAX_VALUE)
        val text = AirportSnapshotCodec.encode(snapshot)
        val chunks = split(text)
        val written = mutableListOf<String>()
        return try {
            chunks.forEachIndexed { i, chunk ->
                val key = chunkKey(generation, i)
                storage.putString(key, chunk)
                written += key
            }
            val next = Manifest(generation, snapshot.version, snapshot.airports.size, chunks.size, checksum(text))
            storage.putString(MANIFEST_KEY, json.encodeToString(Manifest.serializer(), next))
            previous?.let { removeChunks(it) }
            true
        } catch (error: Exception) {
            if (error is kotlin.coroutines.cancellation.CancellationException) throw error
            written.forEach { runCatching { storage.remove(it) } }
            false
        }
    }

    fun clear() {
        manifest()?.let { removeChunks(it) }
        runCatching { storage.remove(MANIFEST_KEY) }
    }

    private fun manifest(): Manifest? {
        val raw = runCatching { storage.getStringOrNull(MANIFEST_KEY) }.getOrNull() ?: return null
        return runCatching { json.decodeFromString(Manifest.serializer(), raw) }.getOrNull()
    }

    private fun removeChunks(manifest: Manifest) {
        for (i in 0 until manifest.chunks) runCatching { storage.remove(chunkKey(manifest.generation, i)) }
    }

    /** Splits on line boundaries so no chunk cuts a record (or a surrogate pair) in half. */
    private fun split(text: String): List<String> {
        val chunks = mutableListOf<String>()
        val current = StringBuilder()
        text.split('\n').forEachIndexed { index, line ->
            val piece = if (index == 0) line else "\n$line"
            if (current.isNotEmpty() && current.length + piece.length > maxChunkChars) {
                chunks += current.toString()
                current.clear()
            }
            current.append(piece)
        }
        if (current.isNotEmpty() || chunks.isEmpty()) chunks += current.toString()
        return chunks
    }

    /** FNV-1a 64-bit: detects truncation and corruption, not tampering. */
    private fun checksum(text: String): String {
        var hash = -3750763034362895579L // 0xcbf29ce484222325
        for (ch in text) {
            hash = (hash xor ch.code.toLong()) * 1099511628211L
        }
        return hash.toULong().toString(16)
    }

    private fun chunkKey(generation: Long, index: Int) = "$PREFIX.g$generation.c$index"

    companion object {
        const val DEFAULT_CHUNK_CHARS = 100_000
        private const val PREFIX = "tripventory.airports.v1"
        private const val MANIFEST_KEY = "$PREFIX.manifest"
    }
}
