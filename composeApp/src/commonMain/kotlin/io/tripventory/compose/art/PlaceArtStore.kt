package io.tripventory.compose.art

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.compose.resources.readBundledResourceBytesSyncOrNull
import io.tripventory.shared.art.PlaceArtCompiledPack
import io.tripventory.shared.art.PlaceArtSvgSubset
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
    private fun path(fileName: String): String =
        if (fileName.startsWith("explore/")) "files/$fileName" else "files/art/$fileName"

    override suspend fun readBytes(fileName: String): ByteArray? =
        try {
            readBundledResourceBytes(path(fileName))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }

    override fun readBytesSyncOrNull(fileName: String): ByteArray? =
        runCatching { readBundledResourceBytesSyncOrNull(path(fileName)) }.getOrNull()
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
class PlaceArtStore internal constructor(
    private val source: PlaceArtByteSource,
    val maxCachedDrawings: Int,
    val maxCachedChunks: Int,
    private val decodeIndex: (ByteArray) -> PlaceArtPackIndex
) {
    constructor(
        source: PlaceArtByteSource,
        maxCachedDrawings: Int = DEFAULT_MAX_CACHED_DRAWINGS,
        maxCachedChunks: Int = DEFAULT_MAX_CACHED_CHUNKS
    ) : this(source, maxCachedDrawings, maxCachedChunks, { PlaceArtPackIndex.decode(it) })

    init {
        require(maxCachedDrawings > 0) { "maxCachedDrawings must be > 0" }
        require(maxCachedChunks > 0) { "maxCachedChunks must be > 0" }
    }

    // Async resource reads are serialized. All cache metadata, including synchronous callers and
    // evictions, is published atomically as immutable snapshots. Synchronous readers do not take the mutex.
    private val loadMutex = Mutex()
    private class CacheState(
        val index: PlaceArtPackIndex? = null,
        val drawings: Map<String, PlaceArtDrawing> = emptyMap(),
        val chunks: Map<Int, ByteArray> = emptyMap(),
        val chunkLoadCount: Int = 0,
        val generation: Long = 0,
        val indexDecodeAttempts: Int = 0,
        val indexDecodesInFlight: Int = 0,
        val indexEpoch: Long = 0
    ) {
        fun copy(
            index: PlaceArtPackIndex? = this.index,
            drawings: Map<String, PlaceArtDrawing> = this.drawings,
            chunks: Map<Int, ByteArray> = this.chunks,
            chunkLoadCount: Int = this.chunkLoadCount,
            generation: Long = this.generation,
            indexDecodeAttempts: Int = this.indexDecodeAttempts,
            indexDecodesInFlight: Int = this.indexDecodesInFlight,
            indexEpoch: Long = this.indexEpoch
        ) = CacheState(index, drawings, chunks, chunkLoadCount, generation, indexDecodeAttempts, indexDecodesInFlight, indexEpoch)
    }

    private val cache = MutableStateFlow(CacheState())
    private data class GlyphKey(val artKey: String, val state: InkState, val sizePx: Int, val darkTheme: Boolean, val outlined: Boolean)
    private val glyphCache = LinkedHashMap<GlyphKey, ImageBitmap>()
    private val glyphMutex = Mutex()
    private var glyphBytes = 0L
    private var glyphCacheGeneration = 0L

    /** Shared, bounded raster cache for map surfaces; vectors remain canonical. */
    internal suspend fun mapGlyph(artKey: String, state: InkState, sizePx: Int, darkTheme: Boolean, outlined: Boolean = false): ImageBitmap? =
        glyphMutex.withLock {
            val generation = cache.value.generation
            if (glyphCacheGeneration != generation) resetGlyphCache(generation)
            val requested = artKey.trim().takeIf { it.isNotEmpty() } ?: return@withLock null
            val canonical = cache.value.drawingKey(requested)
            val key = GlyphKey(canonical, state, sizePx, darkTheme, outlined)
            glyphCache.remove(key)?.let { image ->
                glyphCache[key] = image
                return@withLock image
            }
            val drawing = get(requested) ?: return@withLock null
            val resolvedKey = key.copy(artKey = drawing.artKey)
            glyphCache.remove(resolvedKey)?.let { image ->
                glyphCache[resolvedKey] = image
                return@withLock image
            }
            val image = PlaceArtRasterizer.renderDrawing(
                drawing, state, sizePx, darkTheme,
                lod = if (outlined) ArtLod.ICON else ArtLod.GLYPH,
                mapOutline = outlined,
            )
            val bytes = sizePx.toLong() * sizePx * 4
            if (generation == cache.value.generation && bytes <= MAX_GLYPH_BYTES) {
                glyphCache[resolvedKey] = image
                glyphBytes += bytes
                val iterator = glyphCache.entries.iterator()
                while ((glyphCache.size > MAX_GLYPH_ENTRIES || glyphBytes > MAX_GLYPH_BYTES) && iterator.hasNext()) {
                    val evicted = iterator.next().key
                    glyphBytes -= evicted.sizePx.toLong() * evicted.sizePx * 4
                    iterator.remove()
                }
            }
            image
        }

    private fun resetGlyphCache(generation: Long) {
        glyphCache.clear()
        glyphBytes = 0L
        glyphCacheGeneration = generation
    }

    private fun clearGlyphCache() {
        // If a glyph is currently loading, its generation check prevents republishing stale data.
        if (!glyphMutex.tryLock()) return
        try {
            resetGlyphCache(cache.value.generation)
        } finally {
            glyphMutex.unlock()
        }
    }

    val chunkLoadCount: Int get() = cache.value.chunkLoadCount
    val cachedDrawingCount: Int get() = cache.value.drawings.size
    val cachedChunkCount: Int get() = cache.value.chunks.size

    fun cachedOrNull(artKey: String): PlaceArtDrawing? {
        val previous = cache.getAndUpdate { state ->
            val key = state.drawingKey(artKey)
            val touched = state.drawings.touch(key)
            if (touched === state.drawings) state else state.copy(drawings = touched)
        }
        return previous.drawings[previous.drawingKey(artKey)]
    }

    private fun CacheState.drawingKey(key: String): String =
        if (drawings.containsKey(key)) key else index?.resolveEntry(key)?.artKey ?: key

    // Keep the approved Concept #3 pack intact. Prefer its entries when new editions ship.
    private fun supplementalFile(key: String): String? = when (key) {
        "sight-petra", "unesco-326", "unesco-0326" -> "explore/sight-petra.svg"
        "sight-machu-picchu", "unesco-274", "unesco-0274" -> "explore/sight-machu-picchu.svg"
        else -> null
    }

    private fun decodeSupplement(key: String, bytes: ByteArray, generation: Long): PlaceArtDrawing? =
        runCatching { PlaceArtSvgSubset.parse(key, bytes.decodeToString()) }.getOrNull()
            ?.also { putDrawing(key, it, generation) }

    /** Synchronous lookup for JVM/Android/iOS and rasterization; returns null on Web/Wasm if not cached. */
    fun getSyncOrNull(artKey: String?): PlaceArtDrawing? {
        val key = artKey?.trim().takeUnless { it.isNullOrEmpty() } ?: return null
        val generation = cache.value.generation
        cachedOrNull(key)?.let { return it }
        val idx = loadIndexSyncOrNull() ?: return null
        val entry = idx.resolveEntry(key) ?: return supplementalFile(key)
            ?.let { source.readBytesSyncOrNull(it) }?.let { decodeSupplement(key, it, generation) }
        cachedOrNull(entry.artKey)?.let { return it }
        val chunkBytes = touchChunk(entry.chunkIndex) ?: run {
            val loaded = source.readBytesSyncOrNull(PlaceArtPackIndex.chunkFileName(entry.chunkIndex)) ?: return null
            putChunk(entry.chunkIndex, loaded, generation)
            loaded
        }
        val drawing = runCatching { PlaceArtPack.decodeEntry(chunkBytes, entry) }.getOrNull() ?: return null
        putDrawing(entry.artKey, drawing, generation)
        return drawing
    }

    /** Asynchronous lookup for every platform including Web/Wasm. */
    suspend fun get(artKey: String?): PlaceArtDrawing? = loadMutex.withLock {
        val key = artKey?.trim().takeUnless { it.isNullOrEmpty() } ?: return@withLock null
        val generation = cache.value.generation
        cachedOrNull(key)?.let { return@withLock it }
        val idx = loadIndex() ?: return@withLock null
        val entry = idx.resolveEntry(key) ?: return@withLock supplementalFile(key)
            ?.let { source.readBytes(it) }?.let { decodeSupplement(key, it, generation) }
        cachedOrNull(entry.artKey)?.let { return@withLock it }
        val chunkBytes = touchChunk(entry.chunkIndex) ?: run {
            val loaded = source.readBytes(PlaceArtPackIndex.chunkFileName(entry.chunkIndex)) ?: return@withLock null
            putChunk(entry.chunkIndex, loaded, generation)
            loaded
        }
        val drawing = runCatching { PlaceArtPack.decodeEntry(chunkBytes, entry) }.getOrNull() ?: return@withLock null
        putDrawing(entry.artKey, drawing, generation)
        drawing
    }

    /** Drops chunk buffers and evicts least-recently-used drawings down to [keepDrawings]. */
    fun onLowMemory(keepDrawings: Int = 0) {
        cache.update { state ->
            state.copy(chunks = emptyMap(), drawings = state.drawings.trimTo(keepDrawings),
                generation = state.generation + 1)
        }
        clearGlyphCache()
    }

    /** Evicts least-recently-used drawings until at most [targetSize] remain. */
    fun evictDrawingsTo(targetSize: Int) {
        cache.update { state ->
            state.copy(drawings = state.drawings.trimTo(targetSize), generation = state.generation + 1)
        }
        clearGlyphCache()
    }

    fun clear() {
        cache.update { state ->
            state.copy(drawings = emptyMap(), chunks = emptyMap(), generation = state.generation + 1,
                indexDecodeAttempts = 0, indexDecodesInFlight = 0, indexEpoch = state.indexEpoch + 1)
        }
        clearGlyphCache()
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
        val state = cache.value
        if (state.index != null || state.indexDecodeAttempts >= MAX_INDEX_DECODE_ATTEMPTS) return state.index
        val bytes = source.readBytesSyncOrNull(PlaceArtPackIndex.INDEX_FILE_NAME) ?: return null
        return publishIndex(bytes, state.indexEpoch)
    }

    private suspend fun loadIndex(): PlaceArtPackIndex? {
        val state = cache.value
        state.index?.let { return it }
        if (state.indexDecodeAttempts < MAX_INDEX_DECODE_ATTEMPTS) {
            // Missing/transient reads do not spend a decode attempt.
            val bytes = source.readBytes(PlaceArtPackIndex.INDEX_FILE_NAME)
            if (bytes != null) publishIndex(bytes, state.indexEpoch)
        }
        // Reserved slots are not failures until their owners finish. Await a published
        // index, all pending decodes finishing, or clear(), without blocking a thread.
        val settled = cache.first {
            it.indexEpoch != state.indexEpoch || it.index != null || it.indexDecodesInFlight == 0
        }
        return settled.index.takeIf { settled.indexEpoch == state.indexEpoch }
    }

    private fun publishIndex(bytes: ByteArray, epoch: Long): PlaceArtPackIndex? {
        // Reserve a decode slot before decoding. Sync callers do not hold loadMutex,
        // so checking the limit only after decoding would allow an unbounded burst.
        val previous = cache.getAndUpdate { state ->
            if (state.indexEpoch != epoch || state.index != null ||
                state.indexDecodeAttempts >= MAX_INDEX_DECODE_ATTEMPTS) state
            else state.copy(indexDecodeAttempts = state.indexDecodeAttempts + 1,
                indexDecodesInFlight = state.indexDecodesInFlight + 1)
        }
        if (previous.indexEpoch != epoch) return null
        if (previous.index != null) return previous.index
        if (previous.indexDecodeAttempts >= MAX_INDEX_DECODE_ATTEMPTS) return null

        var decoded: PlaceArtPackIndex? = null
        try {
            decoded = runCatching { decodeIndex(bytes) }.getOrNull()
        } finally {
            cache.update { state ->
                if (state.indexEpoch != epoch) state
                else state.copy(index = state.index ?: decoded,
                    indexDecodesInFlight = state.indexDecodesInFlight - 1)
            }
        }
        val current = cache.value
        // A pre-clear read must not publish success or consume the new epoch's budget.
        return current.index.takeIf { current.indexEpoch == epoch }
    }

    private fun putDrawing(key: String, drawing: PlaceArtDrawing, generation: Long) {
        cache.update { state ->
            if (state.generation != generation) state
            else state.copy(drawings = state.drawings.insert(key, drawing, maxCachedDrawings))
        }
    }

    private fun touchChunk(chunkIndex: Int): ByteArray? {
        val previous = cache.getAndUpdate { state ->
            val touched = state.chunks.touch(chunkIndex)
            if (touched === state.chunks) state else state.copy(chunks = touched)
        }
        return previous.chunks[chunkIndex]
    }

    private fun putChunk(chunkIndex: Int, bytes: ByteArray, generation: Long) {
        cache.update { state ->
            state.copy(
                chunks = if (state.generation == generation) state.chunks.insert(chunkIndex, bytes, maxCachedChunks) else state.chunks,
                chunkLoadCount = state.chunkLoadCount + 1
            )
        }
    }

    private fun <K, V : Any> Map<K, V>.touch(key: K): Map<K, V> {
        val value = this[key] ?: return this
        if (keys.lastOrNull() == key) return this
        return LinkedHashMap(this).apply { remove(key); put(key, value) }
    }

    private fun <K, V : Any> Map<K, V>.insert(key: K, value: V, capacity: Int): Map<K, V> =
        LinkedHashMap(this).apply { remove(key); put(key, value) }.trimTo(capacity)

    private fun <K, V> Map<K, V>.trimTo(capacity: Int): Map<K, V> {
        val limit = capacity.coerceAtLeast(0)
        if (size <= limit) return this
        return LinkedHashMap(this).apply {
            val iter = entries.iterator()
            while (size > limit && iter.hasNext()) { iter.next(); iter.remove() }
        }
    }

    companion object {
        // Permit one fresh read after malformed bytes, but do not hammer a broken bundled pack.
        private const val MAX_INDEX_DECODE_ATTEMPTS = 2
        private const val MAX_GLYPH_ENTRIES = 256
        private const val MAX_GLYPH_BYTES = 4L * 1024 * 1024
        const val DEFAULT_MAX_CACHED_DRAWINGS: Int = 128
        const val DEFAULT_MAX_CACHED_CHUNKS: Int = 4

        val default: PlaceArtStore = PlaceArtStore(BundledPlaceArtByteSource)
    }
}

val LocalPlaceArtStore = staticCompositionLocalOf { PlaceArtStore.default }
