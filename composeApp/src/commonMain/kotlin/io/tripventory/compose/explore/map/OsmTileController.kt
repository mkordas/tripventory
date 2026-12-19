package io.tripventory.compose.explore.map

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Device tile cache is age-capped at 30 days regardless of `Cache-Control` (TV-888 condition 2). */
internal const val OSM_TILE_MAX_AGE_MS: Long = 30L * 24 * 60 * 60 * 1000

/** Pixel-byte budget: Skia decodes off-heap, so the LRU must count decoded bytes (TV-800 §3.1). */
internal const val OSM_TILE_CACHE_BUDGET_BYTES: Long = 48L * 1024 * 1024

/** Byte-bounded, age-capped LRU. Entries in [pinned] (currently displayed) are evicted last. */
internal class OsmTileLru<T>(
    private val budgetBytes: Long,
    private val maxAgeMs: Long,
    private val clockMs: () -> Long,
    private val sizeOf: (T) -> Long,
) {
    private class Entry<T>(val value: T, val bytes: Long, val storedAt: Long)

    private val entries = LinkedHashMap<TileKey, Entry<T>>()
    var totalBytes: Long = 0L
        private set
    val size: Int get() = entries.size

    operator fun get(key: TileKey): T? {
        val entry = entries.remove(key) ?: return null
        if (clockMs() - entry.storedAt > maxAgeMs) {
            totalBytes -= entry.bytes
            return null
        }
        entries[key] = entry
        return entry.value
    }

    fun put(key: TileKey, value: T, pinned: Set<TileKey>) {
        entries.remove(key)?.let { totalBytes -= it.bytes }
        val bytes = sizeOf(value)
        entries[key] = Entry(value, bytes, clockMs())
        totalBytes += bytes
        evict(pinned)
    }

    private fun evict(pinned: Set<TileKey>) {
        val now = clockMs()
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            val e = iterator.next()
            if (now - e.value.storedAt > maxAgeMs) {
                totalBytes -= e.value.bytes
                iterator.remove()
            }
        }
        if (totalBytes <= budgetBytes) return
        val victims = entries.entries.iterator()
        while (totalBytes > budgetBytes && victims.hasNext()) {
            val e = victims.next()
            if (e.key in pinned) continue
            totalBytes -= e.value.bytes
            victims.remove()
        }
    }

    fun clear() {
        entries.clear()
        totalBytes = 0L
    }
}

/**
 * Loads only the tiles that are on screen (cancels the rest), keeps a bounded cache, and disables the
 * provider for the session on a denial. [version] changes whenever the drawable tile set changes.
 */
@Stable
internal class OsmTileController<T : Any>(
    private val provider: OsmTileProvider,
    private val fetcher: OsmTileFetcher,
    private val decode: (ByteArray) -> T?,
    sizeOf: (T) -> Long,
    private val scope: CoroutineScope,
    private val clockMs: () -> Long,
    budgetBytes: Long = OSM_TILE_CACHE_BUDGET_BYTES,
    maxAgeMs: Long = OSM_TILE_MAX_AGE_MS,
    private val retryAfterMs: Long = 15_000L,
    maxConcurrent: Int = 6,
) {
    private val cache = OsmTileLru(budgetBytes, maxAgeMs, clockMs, sizeOf)
    private val inFlight = HashMap<TileKey, Job>()
    private val failedAt = HashMap<TileKey, Long>()
    private val permits = Semaphore(maxConcurrent)
    private var wanted: Set<TileKey> = emptySet()

    var version: Int by mutableIntStateOf(0)
        private set

    /** True after the provider denied access (or [close]); `ATLAS` is then the only basemap. */
    var disabled: Boolean by mutableStateOf(false)
        private set

    val cachedBytes: Long get() = cache.totalBytes

    fun peek(key: TileKey): T? = if (disabled) null else cache[key]

    /** Declares the full set of displayed tiles; anything not in it is cancelled, never prefetched. */
    fun request(keys: Collection<TileKey>) {
        if (disabled) return
        wanted = keys.toSet()
        inFlight.entries.removeAll { (key, job) ->
            if (key in wanted) false else { job.cancel(); true }
        }
        val now = clockMs()
        for (key in keys) {
            if (key in inFlight || cache[key] != null) continue
            val failed = failedAt[key]
            if (failed != null && now - failed < retryAfterMs) continue
            inFlight[key] = scope.launch { load(key) }
        }
    }

    private suspend fun load(key: TileKey) {
        val result = permits.withPermit { fetcher.fetch(provider.url(key)) }
        inFlight.remove(key)
        when (result) {
            is TileFetchResult.Ok -> {
                val image = decode(result.bytes)
                if (image == null) {
                    failedAt[key] = clockMs()
                } else if (!disabled) {
                    failedAt.remove(key)
                    cache.put(key, image, wanted)
                    version++
                }
            }
            is TileFetchResult.Denied -> disable()
            TileFetchResult.Transient -> failedAt[key] = clockMs()
        }
    }

    private fun disable() {
        disabled = true
        close()
    }

    /** Cancels loads and clears the device cache (provider disabled or left composition). */
    fun close() {
        inFlight.values.forEach { it.cancel() }
        inFlight.clear()
        cache.clear()
        failedAt.clear()
        version++
    }
}
