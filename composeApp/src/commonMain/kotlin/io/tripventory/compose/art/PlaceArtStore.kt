package io.tripventory.compose.art

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.compose.resources.readBundledResourceBytesSyncOrNull
import io.tripventory.shared.art.PlaceArtCompiledPack
import io.tripventory.shared.art.PlaceArtDrawing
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

    private var indexLoaded: Boolean = false
    private var index: PlaceArtPackIndex? = null

    private val drawingCache = LinkedHashMap<String, PlaceArtDrawing>()
    private val chunkCache = LinkedHashMap<Int, ByteArray>()
    private data class GlyphKey(val artKey: String, val state: InkState, val sizePx: Int, val darkTheme: Boolean)
    private val glyphCache = LinkedHashMap<GlyphKey, ImageBitmap>()
    private val glyphMutex = Mutex()
    private var glyphBytes = 0L
    private var glyphGeneration = 0L
    private var cachedGeneration = 0L

    /** Shared, bounded raster cache for map surfaces; vectors remain the canonical assets. */
    internal suspend fun mapGlyph(artKey: String, state: InkState, sizePx: Int, darkTheme: Boolean): ImageBitmap? =
        glyphMutex.withLock {
            if (cachedGeneration != glyphGeneration) {
                glyphCache.clear()
                glyphBytes = 0L
                cachedGeneration = glyphGeneration
            }
            val generation = glyphGeneration
            val canonical = canonicalArtKey(artKey) ?: return@withLock null
            val key = GlyphKey(canonical, state, sizePx, darkTheme)
            glyphCache.remove(key)?.let { image ->
                glyphCache[key] = image
                return@withLock image
            }
            val drawing = get(canonical) ?: return@withLock null
            val image = PlaceArtRasterizer.renderDrawing(drawing, state, sizePx, darkTheme, ArtLod.GLYPH)
            val bytes = sizePx.toLong() * sizePx * 4
            if (generation == glyphGeneration && bytes <= MAX_GLYPH_BYTES) {
                glyphCache[key] = image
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

    // Store lifecycle is UI-confined; a clear during a suspended load invalidates
    // that load's cache insertion without blocking the UI or racing the bitmap map.
    private fun clearGlyphCache() {
        glyphGeneration++
        if (!glyphMutex.tryLock()) return
        try {
            glyphCache.clear()
            glyphBytes = 0L
            cachedGeneration = glyphGeneration
        } finally {
            glyphMutex.unlock()
        }
    }

    var chunkLoadCount: Int = 0
        private set

    val cachedDrawingCount: Int get() = drawingCache.size
    val cachedChunkCount: Int get() = chunkCache.size

    fun cachedOrNull(artKey: String): PlaceArtDrawing? = canonicalArtKey(artKey)?.let(::touchDrawing)

    // The initial Taj Mahal fixture predates the catalogue's canonical sight key.
    private fun canonicalArtKey(artKey: String?): String? = when (val key = artKey?.trim()) {
        null, "" -> null
        "sight-taj-mahal", "unesco-252" -> "unesco-0252"
        else -> key
    }

    /** Synchronous lookup for JVM/Android/iOS and rasterization; returns null on Web/Wasm if not cached. */
    fun getSyncOrNull(artKey: String?): PlaceArtDrawing? {
        val key = canonicalArtKey(artKey) ?: return null
        touchDrawing(key)?.let { return it }
        val idx = loadIndexSyncOrNull() ?: return null
        val entry = idx.entryFor(key) ?: return null
        val chunkBytes = touchChunk(entry.chunkIndex) ?: run {
            val loaded = source.readBytesSyncOrNull(PlaceArtPackIndex.chunkFileName(entry.chunkIndex)) ?: return null
            chunkLoadCount++
            putChunk(entry.chunkIndex, loaded)
            loaded
        }
        val drawing = runCatching { PlaceArtPack.decodeEntry(chunkBytes, entry) }.getOrNull() ?: return null
        putDrawing(key, drawing)
        return drawing
    }

    /** Asynchronous lookup for every platform including Web/Wasm. */
    suspend fun get(artKey: String?): PlaceArtDrawing? {
        val key = canonicalArtKey(artKey) ?: return null
        touchDrawing(key)?.let { return it }
        val idx = loadIndex() ?: return null
        val entry = idx.entryFor(key) ?: return null
        val chunkBytes = touchChunk(entry.chunkIndex) ?: run {
            val loaded = source.readBytes(PlaceArtPackIndex.chunkFileName(entry.chunkIndex)) ?: return null
            chunkLoadCount++
            putChunk(entry.chunkIndex, loaded)
            loaded
        }
        val drawing = runCatching { PlaceArtPack.decodeEntry(chunkBytes, entry) }.getOrNull() ?: return null
        putDrawing(key, drawing)
        return drawing
    }

    /** Drops chunk buffers and evicts least-recently-used drawings down to [keepDrawings]. */
    fun onLowMemory(keepDrawings: Int = 0) {
        chunkCache.clear()
        clearGlyphCache()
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
        clearGlyphCache()
    }

    private fun loadIndexSyncOrNull(): PlaceArtPackIndex? {
        if (indexLoaded) return index
        val bytes = source.readBytesSyncOrNull(PlaceArtPackIndex.INDEX_FILE_NAME) ?: return null
        index = runCatching { PlaceArtPackIndex.decode(bytes) }.getOrNull()
        indexLoaded = index != null
        return index
    }

    private suspend fun loadIndex(): PlaceArtPackIndex? {
        if (indexLoaded) return index
        val bytes = source.readBytes(PlaceArtPackIndex.INDEX_FILE_NAME)
        index = bytes?.let { runCatching { PlaceArtPackIndex.decode(it) }.getOrNull() }
        indexLoaded = index != null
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
        private const val MAX_GLYPH_ENTRIES = 256
        private const val MAX_GLYPH_BYTES = 4L * 1024 * 1024
        const val DEFAULT_MAX_CACHED_DRAWINGS: Int = 128
        const val DEFAULT_MAX_CACHED_CHUNKS: Int = 4

        val default: PlaceArtStore = PlaceArtStore(BundledPlaceArtByteSource)
    }
}

val LocalPlaceArtStore = staticCompositionLocalOf { PlaceArtStore.default }
