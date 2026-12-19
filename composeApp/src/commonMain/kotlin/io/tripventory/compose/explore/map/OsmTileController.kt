package io.tripventory.compose.explore.map

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Device tile cache is age-capped at 30 days regardless of `Cache-Control` (TV-888 condition 2). */
internal const val OSM_TILE_MAX_AGE_MS: Long = 30L * 24 * 60 * 60 * 1000

/** Pixel-byte budget: Skia decodes off-heap, so the LRU must count decoded bytes (TV-800 §3.1). */
internal const val OSM_TILE_CACHE_BUDGET_BYTES: Long = 48L * 1024 * 1024

/**
 * Hard byte-bounded, age-capped LRU. Entries in [pinned] (currently displayed) are evicted last, but the
 * budget is never exceeded: only the entry just inserted is spared (a single tile larger than the budget
 * is dropped).
 */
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
        evict(pinned, key)
    }

    private fun evict(pinned: Set<TileKey>, justInserted: TileKey) {
        val now = clockMs()
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            val e = iterator.next()
            if (now - e.value.storedAt > maxAgeMs) {
                totalBytes -= e.value.bytes
                iterator.remove()
            }
        }
        for (passPinned in listOf(false, true)) {
            if (totalBytes <= budgetBytes) return
            val victims = entries.entries.iterator()
            while (totalBytes > budgetBytes && victims.hasNext()) {
                val e = victims.next()
                if (e.key == justInserted || (e.key in pinned) != passPinned) continue
                totalBytes -= e.value.bytes
                victims.remove()
            }
        }
        if (totalBytes > budgetBytes) {
            entries.remove(justInserted)?.let { totalBytes -= it.bytes }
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
    maxConcurrent: Int = 4,
    private val maxAutoRetries: Int = 4,
    private val onDenied: () -> Unit = {},
) {
    private val cache = OsmTileLru(budgetBytes, maxAgeMs, clockMs, sizeOf)
    private val inFlight = HashMap<TileKey, Job>()
    private val failedAt = HashMap<TileKey, Long>()
    private val attempts = HashMap<TileKey, Int>()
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
        failedAt.entries.removeAll { (key, at) -> key !in wanted && now - at >= retryAfterMs }
        attempts.keys.retainAll(wanted)
        for (key in wanted) startTileIfEligible(key, now)
    }

    private fun startTileIfEligible(key: TileKey, now: Long) {
        if (disabled || key !in wanted || key in inFlight || cache[key] != null) return
        if ((attempts[key] ?: 0) > maxAutoRetries) return
        val failed = failedAt[key]
        if (failed != null && now - failed < retryAfterMs) return
        inFlight[key] = scope.launch { load(key) }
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
                    attempts.remove(key)
                    cache.put(key, image, wanted)
                    version++
                }
            }
            is TileFetchResult.Denied -> disable()
            TileFetchResult.Transient -> failedAt[key] = clockMs()
        }
        if (!disabled && key in failedAt && key in wanted) scheduleRetry(key)
    }

    /** A still camera must recover on its own once the backoff passes (bounded; a pan/zoom resets it). */
    private fun scheduleRetry(key: TileKey) {
        val count = (attempts[key] ?: 0) + 1
        attempts[key] = count
        if (count > maxAutoRetries) return
        inFlight[key] = scope.launch {
            delay(retryAfterMs)
            inFlight.remove(key)
            startTileIfEligible(key, clockMs())
        }
    }

    private fun disable() {
        disabled = true
        onDenied()
        close()
    }

    /** Cancels loads and clears the device cache (provider disabled or left composition). */
    fun close() {
        inFlight.values.forEach { it.cancel() }
        inFlight.clear()
        cache.clear()
        failedAt.clear()
        attempts.clear()
        version++
    }
}
