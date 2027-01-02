package io.tripventory.compose.explore.map

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Device tile cache is age-capped at 30 days regardless of `Cache-Control` (TV-888 condition 2). */
internal const val OSM_TILE_MAX_AGE_MS: Long = 30L * 24 * 60 * 60 * 1000

/**
 * Loads only the tiles that are on screen (cancels the rest), keeps a bounded cache, and disables the
 * provider for the session on a denial. [version] changes whenever the drawable tile set changes.
 */
@Stable
internal class OsmTileController<T : Any>(
    private val provider: OsmTileProvider,
    private val fetcher: OsmTileFetcher,
    private val decode: (ByteArray) -> T?,
    private val sizeOf: (T) -> Long,
    scope: CoroutineScope,
    private val clockMs: () -> Long,
    private val budget: ImageBudget = mapImages,
    private val decodedBytes: Long = provider.tilePx.toLong() * provider.tilePx * 4,
    maxAgeMs: Long = OSM_TILE_MAX_AGE_MS,
    private val retryAfterMs: Long = 15_000L,
    maxConcurrent: Int = 4,
    private val maxAutoRetries: Int = 4,
    private val onDenied: () -> Unit = {},
) {
    private val cache = ImageLru<TileKey, T>(budget, maxAgeMs, clockMs, { it in wanted }) { version++ }
    private val inFlight = VisibleLoads<TileKey>(scope)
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
        inFlight.retain(wanted)
        val now = clockMs()
        failedAt.entries.removeAll { (key, at) -> key !in wanted && now - at >= retryAfterMs }
        attempts.keys.retainAll(wanted)
        for (key in wanted) startTileIfEligible(key, now)
    }

    private fun startTileIfEligible(key: TileKey, now: Long) {
        if (disabled || key !in wanted || cache[key] != null) return
        if ((attempts[key] ?: 0) > maxAutoRetries) return
        val failed = failedAt[key]
        if (failed != null && now - failed < retryAfterMs) return
        inFlight.start(key) {
            while (key in wanted && !disabled) {
                val result = permits.withPermit { budget.fetching { fetcher.fetch(provider.url(key)) } }
                currentCoroutineContext().ensureActive()
                when (result) {
                    is TileFetchResult.Ok -> {
                        val stored = cache.decode(key, decodedBytes) {
                            decode(result.bytes)?.takeIf { sizeOf(it) in 1..decodedBytes }
                        }
                        if (stored) {
                            failedAt.remove(key)
                            attempts.remove(key)
                            return@start
                        }
                    }
                    // The owner-controlled relay pause is not a CARTO response. If
                    // misrouted here, fail closed rather than extending provider retries.
                    is TileFetchResult.Denied, TileFetchResult.RelayPaused -> {
                        disable()
                        return@start
                    }
                    TileFetchResult.Transient -> Unit
                }
                // CARTO alone retries a still viewport, bounded until it leaves the screen.
                val failedAtMs = clockMs()
                failedAt[key] = failedAtMs
                val count = (attempts[key] ?: 0) + 1
                attempts[key] = count
                if (count > maxAutoRetries) return@start
                delay(retryAfterMs)
                if (clockMs() - failedAtMs < retryAfterMs) return@start
            }
        }
    }

    private fun disable() {
        disabled = true
        onDenied()
        close()
    }

    /** Cancels loads and clears the device cache (provider disabled or left composition). */
    fun close() {
        wanted = emptySet()
        inFlight.retain(wanted)
        cache.clear()
        failedAt.clear()
        attempts.clear()
        version++
    }
}
