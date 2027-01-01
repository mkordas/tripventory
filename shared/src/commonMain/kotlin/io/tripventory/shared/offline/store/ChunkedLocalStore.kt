package io.tripventory.shared.offline.store

import io.tripventory.shared.common.bestEffort
import io.tripventory.shared.offline.OfflineCacheStorage
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random

internal enum class GenerationReceiptOutcome { Confirmed, Failed, Superseded }

/** Outcome of a [ChunkedLocalStore.write]. A failed write never leaves a half-written copy readable. */
sealed interface LocalWriteResult {
    /** The new copy is stored and is what [ChunkedLocalStore.read] returns now. */
    data object Stored : LocalWriteResult

    /** The device or browser refused the space. Any previous copy is still readable (or was restored). */
    data object QuotaExceeded : LocalWriteResult

    /** Any other storage error. Any previous copy is still readable (or was restored). */
    data class Failed(val reason: String) : LocalWriteResult
}

/**
 * Stores one text document in an [OfflineCacheStorage] as numbered chunks, so a value larger than a single
 * storage entry (browser `localStorage` caps the whole origin at about 5 MB) can still be kept offline.
 *
 * Every key is built from [keyPrefix], so the caller decides the partition. Account-partitioned data passes a prefix
 * that includes the account namespace; public reference data passes a fixed one.
 *
 * A write goes in three steps: all chunks of a fresh random generation are written, then one manifest is switched to
 * point at them, then the previous generation's chunks are removed. A crash or storage error before the switch leaves
 * the previous copy fully readable. [read] verifies the chunk count and a checksum and returns null for a missing or
 * damaged copy instead of exposing partial data.
 */
class ChunkedLocalStore(
    private val storage: OfflineCacheStorage,
    private val keyPrefix: String,
    private val maxChunkChars: Int = DEFAULT_CHUNK_CHARS,
) {
    init {
        require(maxChunkChars >= 1_000) { "Chunks must be at least 1000 characters" }
    }

    /**
     * [version] is the field name the pre-TV-260 airport manifest used for the same value. It is read so existing offline
     * copies keep working after upgrade, and never written.
     */
    @Serializable
    private data class Manifest(
        val generation: Long,
        val chunks: Int,
        val checksum: String,
        val label: String? = null,
        val version: String? = null,
    )

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }
    private val manifestKey = "$keyPrefix.manifest"

    /** The label given to the current copy by [write]. It is not proof the chunks are intact (use [read] for that). */
    fun storedLabel(): String? = manifest()?.let { it.label ?: it.version ?: "" }

    /** Strict index identity, for privacy-sensitive callers. Storage failures propagate. */
    suspend fun storedLabelStrict(): String? = strictManifest()?.let { it.label ?: it.version ?: "" }

    /** Strictly read a complete generation. A missing/corrupt generation returns null, not an I/O failure. */
    suspend fun readStrict(): String? {
        val manifest = strictManifest() ?: return null
        val text = buildString {
            for (i in 0 until manifest.chunks) {
                append(storage.getStringStrict(chunkKey(manifest.generation, i)) ?: return null)
            }
        }
        return text.takeIf { checksum(it) == manifest.checksum }
    }

    private suspend fun strictManifest(): Manifest? {
        val raw = storage.getStringStrict(manifestKey) ?: return null
        return runCatching { json.decodeFromString(Manifest.serializer(), raw) }.getOrNull()
    }

    /** The stored text, or null when there is no copy or it is missing a chunk or fails its checksum. */
    fun read(): String? {
        val manifest = manifest() ?: return null
        val text = buildString {
            for (i in 0 until manifest.chunks) {
                append(readOrNull(chunkKey(manifest.generation, i)) ?: return null)
            }
        }
        return text.takeIf { checksum(it) == manifest.checksum }
    }

    /** A receipt belongs to this exact manifest and its immutable chunks. Do not accept a newer in-memory copy. */
    suspend fun confirmsGeneration(expected: String): Boolean =
        generationReceipt(expected)?.invoke() == GenerationReceiptOutcome.Confirmed

    /** Capture once, so resumed observation after a bounded timeout cannot accept a newer identical payload. */
    internal fun generationReceipt(expected: String): (suspend () -> GenerationReceiptOutcome)? {
        val before = manifest() ?: return null
        if (read() != expected) return null
        val keys = buildSet {
            add(manifestKey)
            repeat(before.chunks) { add(chunkKey(before.generation, it)) }
        }
        return suspend {
            val receipt = storage.awaitPersistenceFor(keys) ?: run { storage.awaitPersistence(); true }
            val after = manifest()
            when {
                after != null && after != before -> GenerationReceiptOutcome.Superseded
                receipt && after == before && read() == expected -> GenerationReceiptOutcome.Confirmed
                else -> GenerationReceiptOutcome.Failed
            }
        }
    }

    /**
     * Stores [text] as the new copy. When the first attempt fails and an older copy exists, that copy is dropped to free
     * its space and the write is retried; if the retry also fails the older copy is written back (best effort).
     */
    fun write(text: String, label: String = ""): LocalWriteResult {
        val first = writeGeneration(text, label)
        if (first == LocalWriteResult.Stored) return first
        val oldLabel = storedLabel() ?: return first
        val old = read() ?: return first
        clear()
        val retry = writeGeneration(text, label)
        if (retry == LocalWriteResult.Stored) return retry
        // The old copy fit before, so restoring normally works. If it somehow does not, the caller sees the failure and
        // nothing half-written is ever readable.
        writeGeneration(old, oldLabel)
        return retry
    }

    fun clear() {
        manifest()?.let { removeChunks(it) }
        bestEffort { storage.remove(manifestKey) }
    }

    private fun writeGeneration(text: String, label: String): LocalWriteResult {
        val previous = manifest()
        // A random generation id means two writers never overwrite each other's chunks; the last manifest write wins
        // and always points at a complete, self-consistent generation.
        var generation = Random.nextLong(1, Long.MAX_VALUE)
        while (generation == previous?.generation) generation = Random.nextLong(1, Long.MAX_VALUE)
        val chunks = split(text)
        val written = mutableListOf<String>()
        return try {
            chunks.forEachIndexed { i, chunk ->
                val key = chunkKey(generation, i)
                storage.putString(key, chunk)
                written += key
            }
            val next = Manifest(generation = generation, chunks = chunks.size, checksum = checksum(text), label = label)
            storage.putString(manifestKey, json.encodeToString(Manifest.serializer(), next))
            previous?.let { removeChunks(it) }
            LocalWriteResult.Stored
        } catch (error: Throwable) {
            // Browser storage errors can arrive as JavaScript exceptions on Wasm.
            if (error is CancellationException || error is Error) throw error
            written.forEach { key -> bestEffort { storage.remove(key) } }
            // Only the exception type and message classify the failure; the stored content is never copied into it.
            if (error.isQuotaError()) LocalWriteResult.QuotaExceeded
            else LocalWriteResult.Failed(error::class.simpleName ?: "storage error")
        }
    }

    private fun manifest(): Manifest? {
        val raw = readOrNull(manifestKey) ?: return null
        return runCatching { json.decodeFromString(Manifest.serializer(), raw) }.getOrNull()
    }

    private fun readOrNull(key: String): String? = runCatching { storage.getStringOrNull(key) }.getOrNull()

    private fun removeChunks(manifest: Manifest) {
        for (i in 0 until manifest.chunks) bestEffort { storage.remove(chunkKey(manifest.generation, i)) }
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

    private fun chunkKey(generation: Long, index: Int) = "$keyPrefix.g$generation.c$index"

    companion object {
        const val DEFAULT_CHUNK_CHARS = 100_000
    }
}

private fun Throwable.isQuotaError(): Boolean =
    message?.contains("quota", ignoreCase = true) == true ||
        this::class.simpleName?.contains("Quota", ignoreCase = true) == true
