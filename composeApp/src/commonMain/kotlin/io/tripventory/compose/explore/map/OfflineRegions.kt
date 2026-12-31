package io.tripventory.compose.explore.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import io.tripventory.compose.map.WorldMapData
import io.tripventory.shared.explore.GeoBounds
import io.tripventory.shared.offline.store.OfflineStorageProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.time.Clock
import kotlin.time.Instant

/** What the user asked to save. */
internal sealed interface OfflineRegionTarget {
    val territoryKey: String?

    data class View(val bounds: GeoBounds, override val territoryKey: String?) : OfflineRegionTarget
    data class Country(override val territoryKey: String) : OfflineRegionTarget
}

internal enum class OfflineRegionFailure {
    /** Connection lost or tiles unavailable. Saved tiles stay; the user can resume. */
    INTERRUPTED,
    STORAGE_FULL,

    /** Not even the overview levels fit the size limit. */
    TOO_LARGE,

    /** The provider refused, or its reviewed terms no longer allow saved areas. */
    NOT_PERMITTED,
}

internal data class OfflineDownload(val regionId: String, val done: Int, val total: Int)

/**
 * Downloads and keeps map regions for one account. State is confined to the UI dispatcher; storage and planning
 * run elsewhere. One download runs at a time and continues when the map screen closes.
 */
@Stable
internal class OfflineRegions(
    private val store: OfflineRegionStore,
    private val sources: List<OfflineTileSource>,
    private val scope: CoroutineScope,
    private val now: () -> Instant,
    private val background: CoroutineDispatcher,
) {
    var regions: List<OfflineRegion> by mutableStateOf(emptyList())
        private set
    var download: OfflineDownload? by mutableStateOf(null)
        private set
    var failures: Map<String, OfflineRegionFailure> by mutableStateOf(emptyMap())
        private set

    /** The last attempt that ended before a region could be recorded. */
    var startFailure: OfflineRegionFailure? by mutableStateOf(null)
        private set

    /** True from the tap until the attempt ends, including planning. */
    var busy: Boolean by mutableStateOf(false)
        private set

    private var job: Job? = null

    /** Set when the provider refused in this session. A denied source is not asked again until restart. */
    private val denied = mutableSetOf<String>()

    val totalLimit: Long get() = store.totalLimit
    val usedBytes: Long get() = regions.sumOf { it.bytes }

    /** The source for new downloads, or null when no reviewed terms allow saving an area. */
    fun source(): OfflineTileSource? = sources.firstOrNull { it.permitted(now()) != null }

    fun drawable(): List<OfflineRegion> = regions.filter(::isDrawable)

    fun isDrawable(region: OfflineRegion): Boolean {
        val at = now()
        return region.drawable(at.toEpochMilliseconds()) && sourceOf(region)?.permitted(at) != null
    }

    /** A source for one country saves views of that country only, judged by the middle of the map. */
    fun covers(source: OfflineTileSource, target: OfflineRegionTarget): Boolean =
        source.coverage == null || target.territoryKey in source.coverage.territoryKeys

    /** Withdrawn or changed terms remove what was saved under them. */
    suspend fun open() {
        store.open { sourceOf(it)?.permitted(now()) != null }
        refresh()
    }

    /** Drops areas that expired or lost their permission while the app was running. */
    suspend fun purge() {
        store.purge { sourceOf(it)?.permitted(now()) != null }
        refresh()
    }

    suspend fun plan(target: OfflineRegionTarget, source: OfflineTileSource): TilePlan? = withContext(background) {
        val terms = source.permitted(now()) ?: return@withContext null
        // Stored text is a third larger than the image bytes.
        val fitting = store.regionLimit / (source.typicalTileBytes * 4L / 3L)
        val maxTiles = minOf(terms.maxTiles.toLong(), MAX_OFFLINE_REGION_TILES.toLong(), fitting).toInt()
        if (!covers(source, target)) return@withContext null
        when (target) {
            is OfflineRegionTarget.View -> {
                val bounds = if (source.coverage == null) target.bounds else source.coverage.clip(target.bounds)
                bounds?.let { box -> planLevels(source.maxZoom, maxTiles) { boundsLevel(box, it) } }
            }
            is OfflineRegionTarget.Country -> {
                val rings = WorldMapData.ensureLoaded().filter { it.countryKey == target.territoryKey }
                planLevels(source.maxZoom, maxTiles) { outlineLevel(rings, it) }
            }
        }
    }

    fun start(target: OfflineRegionTarget) = launchDownload {
        startFailure = null
        val source = source()
        val terms = source?.permitted(now())
        if (source == null || terms == null) {
            startFailure = OfflineRegionFailure.NOT_PERMITTED
            return@launchDownload
        }
        val plan = plan(target, source)
        if (plan == null) {
            startFailure = OfflineRegionFailure.TOO_LARGE
            return@launchDownload
        }
        val expiry = minOf(now() + terms.maxAge, terms.expiresAt).toEpochMilliseconds()
        val region = store.begin(source, plan, target.territoryKey, target is OfflineRegionTarget.Country, expiry)
        if (region == null) {
            refresh()
            startFailure = OfflineRegionFailure.STORAGE_FULL
            return@launchDownload
        }
        download = OfflineDownload(region.id, 0, plan.size)
        refresh()
        fetchMissing(region)
        if (failures[region.id] == OfflineRegionFailure.TOO_LARGE) {
            // Resuming could never finish it, so do not leave a paused area behind.
            remove(region.id)
            startFailure = OfflineRegionFailure.TOO_LARGE
        }
    }

    /** Continues an unfinished download or replaces damaged tiles. Tiles that still verify are not fetched again. */
    fun resume(id: String) = launchDownload {
        purge() // an area that expired while paused has nothing worth finishing
        regions.firstOrNull { it.id == id }?.let { fetchMissing(it) }
    }

    /** Stops the download. An area that was never finished is removed; a repair keeps the tiles it had. */
    fun cancel() {
        val running = job ?: return
        val id = download?.regionId
        scope.launch {
            running.cancelAndJoin()
            withContext(NonCancellable) {
                refresh()
                val unfinished = if (id != null) regions.firstOrNull { it.id == id && !it.finished } else null
                if (unfinished != null) remove(unfinished.id)
            }
        }
    }

    fun delete(id: String) {
        scope.launch {
            if (download?.regionId == id) job?.cancelAndJoin()
            withContext(NonCancellable) { remove(id) }
        }
    }

    /** Ends the running download and removes every saved tile from the device. */
    suspend fun erase() {
        job?.cancelAndJoin()
        withContext(NonCancellable) {
            store.deleteAll()
            refresh()
        }
    }

    suspend fun close() {
        job?.cancelAndJoin()
    }

    /** An intact saved tile, or null. A lost or altered tile marks its region so the user can repair it. */
    suspend fun readTile(region: OfflineRegion, key: TileKey): ByteArray? {
        store.readTile(region.id, key)?.let { return it }
        store.markDamaged(region.id)
        refresh()
        return null
    }

    suspend fun touch(region: OfflineRegion) = store.touch(region.id)

    private fun sourceOf(region: OfflineRegion): OfflineTileSource? =
        sources.firstOrNull { it.id == region.sourceId && it.edition == region.edition }

    private fun launchDownload(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        job = scope.launch {
            try {
                block()
            } finally {
                download = null
                busy = false
            }
        }
    }

    private suspend fun fetchMissing(region: OfflineRegion) {
        failures = failures - region.id
        val failure = runDownload(region)
        refresh()
        if (failure != null) failures = failures + (region.id to failure)
    }

    private suspend fun runDownload(region: OfflineRegion): OfflineRegionFailure? {
        val source = sourceOf(region)
        val terms = source?.permitted(now())
        if (source == null || terms == null || source.id in denied) return OfflineRegionFailure.NOT_PERMITTED
        val plan = TilePlan(region.runs)
        val missing = store.missing(region.id)
        download = OfflineDownload(region.id, plan.size - missing.size, plan.size)
        // One level at a time: a pack that reaches its size limit then still ends on a complete level.
        for ((zoom, tiles) in missing.groupBy { it.z }) {
            when (val stop = fetchLevel(region.id, source, tiles, terms.maxConcurrent)) {
                null -> Unit
                Stop.RegionFull -> {
                    if (!store.trimTo(region.id, zoom - 1)) return OfflineRegionFailure.TOO_LARGE
                    break
                }
                is Stop.Failed -> return stop.reason
            }
        }
        // Tiles were accepted but did not all reach the disk: the browser ran out of space after the fact.
        return if (store.finish(region.id)) null else OfflineRegionFailure.STORAGE_FULL
    }

    private sealed interface Stop {
        data object RegionFull : Stop
        class Failed(val reason: OfflineRegionFailure) : Stop
    }

    private suspend fun fetchLevel(id: String, source: OfflineTileSource, tiles: List<TileKey>, workers: Int): Stop? {
        val queue = Channel<TileKey>(Channel.UNLIMITED)
        tiles.forEach { queue.trySend(it) }
        queue.close()
        var stop: Stop? = null
        coroutineScope {
            repeat(min(workers, MAX_WORKERS)) {
                launch {
                    for (key in queue) {
                        if (stop != null) break
                        val failure = fetchTile(id, source, key)
                        if (failure != null) {
                            // The first reason wins; the others stop at their next tile.
                            if (stop == null) stop = failure
                            break
                        }
                        download = download?.let { it.copy(done = it.done + 1) }
                    }
                }
            }
        }
        return stop
    }

    private suspend fun fetchTile(id: String, source: OfflineTileSource, key: TileKey): Stop? {
        repeat(ATTEMPTS) { attempt ->
            // Terms are checked for every request: they can end during a long download.
            val terms = source.permitted(now()) ?: return Stop.Failed(OfflineRegionFailure.NOT_PERMITTED)
            val result = try {
                terms.fetcher.fetch(key)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                TileFetchResult.Transient
            }
            when (result) {
                // Anything that is not a map image must not be saved as one.
                is TileFetchResult.Ok -> if (result.bytes.size <= MAX_TILE_BYTES && pngDimensions(result.bytes) != null) {
                    return when (store.putTile(id, key, result.bytes)) {
                        TileWrite.STORED -> null
                        TileWrite.REGION_FULL -> Stop.RegionFull
                        TileWrite.STORAGE_FULL -> Stop.Failed(OfflineRegionFailure.STORAGE_FULL)
                        TileWrite.GONE -> Stop.Failed(OfflineRegionFailure.INTERRUPTED)
                    }
                }
                is TileFetchResult.Denied -> {
                    denied += source.id
                    return Stop.Failed(OfflineRegionFailure.NOT_PERMITTED)
                }
                TileFetchResult.Transient -> Unit
            }
            if (attempt < ATTEMPTS - 1) delay(RETRY_MS shl attempt)
        }
        return Stop.Failed(OfflineRegionFailure.INTERRUPTED)
    }

    private suspend fun remove(id: String) {
        store.delete(id)
        failures = failures - id
        refresh()
    }

    private suspend fun refresh() {
        regions = store.list()
    }

    private companion object {
        const val ATTEMPTS = 3
        const val RETRY_MS = 1_000L
        const val MAX_WORKERS = 4
    }
}

/** Test and browser evidence only: a source that generates its tiles locally. */
internal val LocalSyntheticRegionSource = staticCompositionLocalOf<OfflineTileSource?> { null }

/**
 * Process-wide holder, so a download survives leaving Explore. Nothing is opened until a source with reviewed
 * terms exists and a map asks for it.
 */
internal object OfflineRegionsRuntime {
    private val lock = Mutex()
    private var current: Pair<String, OfflineRegions>? = null

    suspend fun forAccount(account: String, sources: List<OfflineTileSource>): OfflineRegions? = lock.withLock {
        current?.let { (owner, regions) ->
            if (owner == account) return@withLock regions
            // The store erases the previous account's areas when it opens for another one.
            regions.close()
            current = null
        }
        val storage = OfflineStorageProvider.mapRegionStorage() ?: return@withLock null
        val clock = { Clock.System.now() }
        val store = OfflineRegionStore(storage, account, Dispatchers.Default, { clock().toEpochMilliseconds() })
        val regions = OfflineRegions(store, sources, MainScope(), clock, Dispatchers.Default)
        regions.open()
        // Everything saved is gone when no source is left; do not open the store again next time.
        if (regions.source() == null && regions.regions.isEmpty()) OfflineStorageProvider.mapRegionsUsed = false
        current = account to regions
        regions
    }

    /** Account erasure: removes saved areas even if no map was opened in this run. */
    suspend fun erase() = lock.withLock {
        val open = current?.second
        current = null
        if (open != null) {
            open.erase()
        } else if (OfflineStorageProvider.mapRegionsUsed) {
            val storage = checkNotNull(OfflineStorageProvider.mapRegionStorage()) { "Map region storage is unavailable" }
            OfflineRegionStore(storage, "", Dispatchers.Default, { 0L }).deleteAll()
        }
        OfflineStorageProvider.mapRegionsUsed = false
    }
}

/** The signed-in account whose regions a map may show; null (demo, tests) keeps the feature off. */
internal val LocalOfflineRegionAccount = staticCompositionLocalOf<String?> { null }

/** Null until ready, and always null while no reviewed source allows saved areas. */
@Composable
internal fun rememberOfflineRegions(): OfflineRegions? {
    val account = LocalOfflineRegionAccount.current ?: return null
    val synthetic = LocalSyntheticRegionSource.current
    val sources = remember(synthetic) { synthetic?.let(::listOf) ?: OfflineTileSources.reviewed }
    var regions by remember(account, sources) { mutableStateOf<OfflineRegions?>(null) }
    LaunchedEffect(account, sources) {
        // A source withdrawn by an update still needs one opening, which removes what was saved from it.
        if (sources.any { it.permitted(Clock.System.now()) != null } || OfflineStorageProvider.mapRegionsUsed) {
            // Storage trouble must not take the map down; the Atlas needs none of this.
            regions = try {
                OfflineRegionsRuntime.forAccount(account, sources)
            } catch (error: Throwable) {
                if (error is CancellationException || error is Error) throw error
                null
            }
        }
    }
    return regions
}
