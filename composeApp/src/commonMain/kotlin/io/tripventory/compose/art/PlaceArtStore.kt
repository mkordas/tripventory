package io.tripventory.compose.art

import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.compose.resources.readBundledResourceBytesSyncOrNull
import io.tripventory.shared.art.PlaceArtCompiledPack
import io.tripventory.shared.art.PlaceArtDrawing
import io.tripventory.shared.art.PlaceArtIndexEntry
import io.tripventory.shared.art.PlaceArtPack
import io.tripventory.shared.art.PlaceArtPackIndex

/** Byte loader abstraction for place-art index and chunk files (`files/art/`). */
interface PlaceArtByteSource {
    suspend fun readBytes(fileName: String): ByteArray?
    fun readBytesSyncOrNull(fileName: String): ByteArray? = null
}

/** Reads compiled place-art packs from `composeResources/files/art/`. */
object BundledPlaceArtByteSource : PlaceArtByteSource {
    private const val PREFIX = "files/art/"

    override suspend fun readBytes(fileName: String): ByteArray? =
        try {
            readBundledResourceBytes(PREFIX + fileName)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }

    override fun readBytesSyncOrNull(fileName: String): ByteArray? =
        runCatching { readBundledResourceBytesSyncOrNull(PREFIX + fileName) }.getOrNull()
}

/** Deterministic in-memory byte source backed by a compiled pack (tests, previews, CLI). */
class InMemoryPlaceArtByteSource(
    private val files: Map<String, ByteArray>
) : PlaceArtByteSource {
    constructor(pack: PlaceArtCompiledPack) : this(
        buildMap {
            put(PlaceArtPackIndex.INDEX_FILE_NAME, pack.indexBytes)
            for (chunk in pack.chunks) put(chunk.fileName, chunk.bytes)
        }
    )

    override suspend fun readBytes(fileName: String): ByteArray? = files[fileName]
    override fun readBytesSyncOrNull(fileName: String): ByteArray? = files[fileName]
}

/**
 * Lazy per-chunk loader with a bounded LRU cache for decoded [PlaceArtDrawing] instances and raw chunks.
 * Supports explicit low-memory eviction (`onLowMemory`) without mutating persisted resources.
 */
class PlaceArtStore(
    private val source: PlaceArtByteSource,
    val maxCachedDrawings: Int = DEFAULT_MAX_CACHED_DRAWINGS,
    val maxCachedChunks: Int = DEFAULT_MAX_CACHED_CHUNKS
) {
    init {
        require(maxCachedDrawings > 0) { "maxCachedDrawings must be > 0" }
        require(maxCachedChunks > 0) { "maxCachedChunks must be > 0" }
    }

    // Compose callers share one asynchronous loader; recheck caches after acquiring the lock.
    private val loadMutex = Mutex()
    private var indexLoaded: Boolean = false
    private var index: PlaceArtPackIndex? = null

    private val drawingCache = LinkedHashMap<String, PlaceArtDrawing>()
    private val chunkCache = LinkedHashMap<Int, ByteArray>()

    var chunkLoadCount: Int = 0
        private set

    val cachedDrawingCount: Int get() = drawingCache.size
    val cachedChunkCount: Int get() = chunkCache.size

    fun cachedOrNull(artKey: String): PlaceArtDrawing? = touchDrawing(artKey)
        ?: index?.resolveEntry(artKey)?.artKey?.let(::touchDrawing)

    /** Synchronous lookup for JVM/Android/iOS and rasterization; returns null on Web/Wasm if not cached. */
    fun getSyncOrNull(artKey: String?): PlaceArtDrawing? {
        val key = artKey?.trim().takeUnless { it.isNullOrEmpty() } ?: return null
        touchDrawing(key)?.let { return it }
        val idx = loadIndexSyncOrNull() ?: return null
        val entry = idx.resolveEntry(key) ?: return null
        touchDrawing(entry.artKey)?.let { return it }
        val chunkBytes = touchChunk(entry.chunkIndex) ?: run {
            val loaded = source.readBytesSyncOrNull(PlaceArtPackIndex.chunkFileName(entry.chunkIndex)) ?: return null
            chunkLoadCount++
            putChunk(entry.chunkIndex, loaded)
            loaded
        }
        val drawing = runCatching { PlaceArtPack.decodeEntry(chunkBytes, entry) }.getOrNull() ?: return null
        putDrawing(entry.artKey, drawing)
        return drawing
    }

    /** Asynchronous lookup for every platform including Web/Wasm. */
    suspend fun get(artKey: String?): PlaceArtDrawing? = loadMutex.withLock {
        val key = artKey?.trim().takeUnless { it.isNullOrEmpty() } ?: return@withLock null
        touchDrawing(key)?.let { return@withLock it }
        val idx = loadIndex() ?: return@withLock null
        val entry = idx.resolveEntry(key) ?: return@withLock null
        touchDrawing(entry.artKey)?.let { return@withLock it }
        val chunkBytes = touchChunk(entry.chunkIndex) ?: run {
            val loaded = source.readBytes(PlaceArtPackIndex.chunkFileName(entry.chunkIndex)) ?: return@withLock null
            chunkLoadCount++
            putChunk(entry.chunkIndex, loaded)
            loaded
        }
        val drawing = runCatching { PlaceArtPack.decodeEntry(chunkBytes, entry) }.getOrNull() ?: return@withLock null
        putDrawing(entry.artKey, drawing)
        drawing
    }

    /** Drops chunk buffers and evicts least-recently-used drawings down to [keepDrawings]. */
    fun onLowMemory(keepDrawings: Int = 0) {
        chunkCache.clear()
        evictDrawingsTo(keepDrawings.coerceAtLeast(0))
    }

    /** Evicts least-recently-used drawings until at most [targetSize] remain. */
    fun evictDrawingsTo(targetSize: Int) {
        val limit = targetSize.coerceAtLeast(0)
        val iter = drawingCache.entries.iterator()
        while (drawingCache.size > limit && iter.hasNext()) {
            iter.next()
            iter.remove()
        }
    }

    fun clear() {
        drawingCache.clear()
        chunkCache.clear()
    }

    /** Published legacy packs pad UNESCO refs; the art registry uses unpadded numeric refs. Exact keys win. */
    private fun PlaceArtPackIndex.resolveEntry(key: String): PlaceArtIndexEntry? {
        entryFor(key)?.let { return it }
        // The published pilot used a numeric key for Taj Mahal; the registry canonical key is sight-taj-mahal.
        // Prefer exact canonical art once it ships, but retain the pilot until then.
        if (key == "sight-taj-mahal") return entryFor("unesco-0252") ?: entryFor("unesco-252")
        if (!key.startsWith("unesco-")) return null
        val digits = key.removePrefix("unesco-")
        if (digits.isEmpty() || digits.any { it !in '0'..'9' }) return null
        val canonical = digits.trimStart('0').ifEmpty { "0" }
        return entryFor("unesco-$canonical") ?: entryFor("unesco-${canonical.padStart(4, '0')}")
            ?: if (canonical == "252") entryFor("sight-taj-mahal") else null
    }

    private fun loadIndexSyncOrNull(): PlaceArtPackIndex? {
        if (indexLoaded) return index
        val bytes = source.readBytesSyncOrNull(PlaceArtPackIndex.INDEX_FILE_NAME) ?: return null
        index = runCatching { PlaceArtPackIndex.decode(bytes) }.getOrNull()
        indexLoaded = true
        return index
    }

    private suspend fun loadIndex(): PlaceArtPackIndex? {
        if (indexLoaded) return index
        // A missing/transient read is not a permanent negative cache entry.
        val bytes = source.readBytes(PlaceArtPackIndex.INDEX_FILE_NAME) ?: return null
        index = runCatching { PlaceArtPackIndex.decode(bytes) }.getOrNull()
        indexLoaded = true
        return index
    }

    private fun touchDrawing(key: String): PlaceArtDrawing? {
        val existing = drawingCache.remove(key) ?: return null
        drawingCache[key] = existing
        return existing
    }

    private fun putDrawing(key: String, drawing: PlaceArtDrawing) {
        drawingCache.remove(key)
        drawingCache[key] = drawing
        evictDrawingsTo(maxCachedDrawings)
    }

    private fun touchChunk(chunkIndex: Int): ByteArray? {
        val existing = chunkCache.remove(chunkIndex) ?: return null
        chunkCache[chunkIndex] = existing
        return existing
    }

    private fun putChunk(chunkIndex: Int, bytes: ByteArray) {
        chunkCache.remove(chunkIndex)
        chunkCache[chunkIndex] = bytes
        val iter = chunkCache.entries.iterator()
        while (chunkCache.size > maxCachedChunks && iter.hasNext()) {
            iter.next()
            iter.remove()
        }
    }

    companion object {
        const val DEFAULT_MAX_CACHED_DRAWINGS: Int = 128
        const val DEFAULT_MAX_CACHED_CHUNKS: Int = 4

        val default: PlaceArtStore = PlaceArtStore(BundledPlaceArtByteSource)
    }
}

val LocalPlaceArtStore = staticCompositionLocalOf { PlaceArtStore.default }
