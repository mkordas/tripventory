package io.tripventory.compose.explore.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.map.WorldMapData
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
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
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.time.Clock
import kotlin.time.Instant

internal enum class OfflineRegionFailure {
    /** Connection lost or the file is unavailable. Saved tiles stay; the user can resume. */
    INTERRUPTED,

    /** An automatic download stopped because the device left Wi-Fi. It continues by itself. */
    WAITING_FOR_WIFI,
    STORAGE_FULL,

    /** The terms or the provider do not allow it. */
    NOT_PERMITTED,
}

/** Progress in bytes. [total] is 0 until the file's contents are known. */
internal data class OfflineDownload(val key: String, val done: Long, val total: Long)

/**
 * Downloads and keeps country maps for one account. State is confined to the UI dispatcher; storage runs
 * elsewhere. Countries download one after another and continue when the map screen closes.
 */
@Stable
internal class OfflineRegions(
    private val store: OfflineRegionStore,
    private val sources: List<OfflineTileSource>,
    private val scope: CoroutineScope,
    private val now: () -> Instant,
    private val background: CoroutineDispatcher,
    private val unmetered: () -> Boolean = ::onUnmeteredNetwork,
    private val automaticByDefault: Boolean = offlineTripsByDefault,
) {
    var regions: List<OfflineRegion> by mutableStateOf(emptyList())
        private set
    var download: OfflineDownload? by mutableStateOf(null)
        private set

    /** Country keys waiting for their turn. */
    var queued: List<String> by mutableStateOf(emptyList())
        private set

    /** By country key. */
    var failures: Map<String, OfflineRegionFailure> by mutableStateOf(emptyMap())
        private set

    /** Countries of upcoming flights, nearest first. */
    var trips: List<OfflineTrip> by mutableStateOf(emptyList())
        private set

    /** Whether maps for upcoming flights download by themselves. */
    var automatic: Boolean by mutableStateOf(automaticByDefault)
        private set

    private class Request(val key: String, val automatic: Boolean)

    private val waiting = ArrayDeque<Request>()
    private var running: Request? = null
    private var job: Job? = null
    private var declined: Set<String> = emptySet()
    private var keep: Set<String> = emptySet()

    /** Set when the provider refused in this session. A denied source is not asked again until restart. */
    private val denied = mutableSetOf<String>()

    val totalLimit: Long get() = store.totalLimit
    val usedBytes: Long get() = regions.sumOf { it.bytes }
    val busy: Boolean get() = download != null || queued.isNotEmpty()

    /** The source for new downloads, or null when no reviewed terms allow saving a map. */
    fun source(): OfflineTileSource? = sources.firstOrNull { it.permitted(now()) != null }

    /** Every country that can be downloaded now. */
    fun packs(): Map<String, OfflineCountryPack> = source()?.permitted(now())?.catalogue?.packs.orEmpty()

    /** What [pack] takes on this device, or null when not even its overview fits. */
    fun sizeOf(pack: OfflineCountryPack): Long? = detailOf(pack)?.let(pack::storedBytes)

    /** The finest zoom level of [pack] that this device keeps. */
    fun detailOf(pack: OfflineCountryPack): Int? = pack.detailFor(store.regionLimit)

    fun regionOf(key: String): OfflineRegion? = regions.firstOrNull { it.territoryKey == key }

    fun drawable(): List<OfflineRegion> = regions.filter(::isDrawable)

    fun isDrawable(region: OfflineRegion): Boolean {
        val at = now()
        return region.drawable(at.toEpochMilliseconds()) && sourceOf(region)?.permitted(at) != null
    }

    /** Withdrawn or changed terms, or a new edition, remove what was saved under the old ones. */
    suspend fun open() {
        store.open { sourceOf(it)?.permitted(now()) != null }
        store.choices().let {
            automatic = it.automatic ?: automaticByDefault
            declined = it.declined
        }
        refresh()
    }

    /** Drops maps that expired or lost their permission while the app was running. */
    suspend fun purge() {
        store.purge { sourceOf(it)?.permitted(now()) != null }
        refresh()
    }

    /** Downloads a country, or finishes or repairs what is there. Tiles that still verify are not fetched again. */
    fun start(key: String) {
        if (key in declined) decline(declined - key)
        enqueue(Request(key, automatic = false))
    }

    /** Takes a country out of the queue. An unfinished download is removed; a repair keeps the tiles it had. */
    fun cancel(key: String) {
        val request = running?.takeIf { it.key == key } ?: waiting.firstOrNull { it.key == key } ?: return
        if (request.automatic) decline(declined + key)
        if (waiting.remove(request)) {
            showQueue()
            return
        }
        stopThen {
            refresh()
            regionOf(key)?.takeIf { !it.finished }?.let { remove(it.id) }
        }
    }

    fun delete(key: String) {
        // Otherwise the next check would download it again for the same flight.
        if (trips.any { it.key == key }) decline(declined + key)
        waiting.removeAll { it.key == key }
        showQueue()
        val delete: suspend () -> Unit = { regionOf(key)?.let { remove(it.id) } }
        if (running?.key == key) stopThen(delete) else scope.launch { delete() }
    }

    /** Turns automatic downloads on or off. Off stops them; maps already saved stay. */
    fun automatic(on: Boolean) {
        automatic = on
        if (on) declined = emptySet()
        saveChoices()
        if (on) check() else {
            waiting.removeAll { it.automatic }
            showQueue()
            if (running?.automatic == true) stopThen {}
        }
    }

    /** The countries of upcoming flights changed. */
    fun follow(plan: OfflineTripPlan) {
        trips = plan.trips
        keep = plan.keep
        (declined intersect plan.trips.map { it.key }.toSet()).let { if (it != declined) decline(it) }
        check()
    }

    /** True while an upcoming country still has to be downloaded, for example because there is no Wi-Fi. */
    fun pendingTrips(): Boolean = wanted().isNotEmpty()

    /** Starts what upcoming flights need and removes automatic maps whose trip is over. */
    fun check() {
        if (source() == null) return
        scope.launch {
            for (region in regions) {
                if (region.automatic && region.territoryKey !in keep && region.territoryKey != running?.key) remove(region.id)
            }
            val wanted = wanted()
            if (wanted.isEmpty()) return@launch
            if (unmetered()) wanted.forEach { enqueue(Request(it, automatic = true)) }
            else failures = failures + wanted.associateWith { OfflineRegionFailure.WAITING_FOR_WIFI }
        }
    }

    /** Ends the running download and removes every saved tile from the device. */
    suspend fun erase() {
        close()
        withContext(NonCancellable) {
            store.deleteAll()
            declined = emptySet()
            automatic = automaticByDefault
            trips = emptyList()
            keep = emptySet()
            refresh()
        }
    }

    suspend fun close() {
        waiting.clear()
        showQueue()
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

    private fun wanted(): List<String> {
        if (!automatic) return emptyList()
        val packs = packs()
        return trips.map { it.key }.filter { key ->
            key in packs && key !in declined && regionOf(key)?.finished != true && key != running?.key &&
                waiting.none { it.key == key } &&
                // Trying again would end the same way until the user makes room.
                failures[key].let { it != OfflineRegionFailure.STORAGE_FULL && it != OfflineRegionFailure.NOT_PERMITTED }
        }
    }

    private fun decline(keys: Set<String>) {
        declined = keys
        saveChoices()
    }

    private fun saveChoices() {
        val value = OfflineTripChoices(automatic.takeIf { it != automaticByDefault }, declined)
        scope.launch { withContext(NonCancellable) { store.choose(value) } }
    }

    private fun sourceOf(region: OfflineRegion): OfflineTileSource? =
        sources.firstOrNull { it.id == region.sourceId && it.edition == region.edition }

    private fun enqueue(request: Request) {
        if (request.key == running?.key || waiting.any { it.key == request.key }) return
        failures = failures - request.key
        // A country asked for by hand does not wait behind the automatic ones.
        val at = if (request.automatic) waiting.size else waiting.indexOfFirst { it.automatic }.takeIf { it >= 0 } ?: waiting.size
        waiting.add(at, request)
        showQueue()
        pump()
    }

    private fun showQueue() { queued = waiting.map { it.key } }

    /** One coroutine works through the queue. Everything here runs on the UI dispatcher, so the checks cannot race. */
    private fun pump() {
        if (job?.isActive == true) return
        job = scope.launch {
            while (true) {
                val request = waiting.removeFirstOrNull() ?: break
                running = request
                download = OfflineDownload(request.key, 0, 0)
                showQueue()
                try {
                    val failure = run(request)
                    refresh()
                    if (failure != null) failures = failures + (request.key to failure)
                } finally {
                    running = null
                    download = null
                }
            }
        }
    }

    /** Stops the running download, lets [block] clean up and continues with the queue. */
    private fun stopThen(block: suspend () -> Unit) {
        val stopping = job
        scope.launch {
            stopping?.cancelAndJoin()
            withContext(NonCancellable) { block() }
            if (waiting.isNotEmpty()) pump()
        }
    }

    private suspend fun run(request: Request): OfflineRegionFailure? {
        purge() // a map that expired while paused has nothing worth finishing
        val saved = regionOf(request.key)
        if (saved != null && !request.automatic) store.keep(saved.id)
        if (saved?.state == OfflineRegionState.READY) return null
        val source = if (saved != null) sourceOf(saved) else source()
        val pack = source?.permitted(now())?.catalogue?.packs?.get(request.key)
        if (source == null || pack == null || source.id in denied) return OfflineRegionFailure.NOT_PERMITTED
        val head = when (val read = read(source, request, 0, pack.headBytes)) {
            is Read.Failed -> return read.reason
            is Read.Ok -> withContext(background) { OfflinePackHead.decode(read.bytes) } ?: return OfflineRegionFailure.INTERRUPTED
        }
        val region = saved ?: begin(source, pack, head, request) ?: return OfflineRegionFailure.STORAGE_FULL
        // The saved plan must still be the start of the file, or tiles would land in the wrong place.
        if (head.plan.through(region.runs.last().z).runs != region.runs) return OfflineRegionFailure.INTERRUPTED
        refresh()
        return fetch(source, request, region, head)
    }

    private suspend fun begin(
        source: OfflineTileSource, pack: OfflineCountryPack, head: OfflinePackHead, request: Request,
    ): OfflineRegion? {
        val terms = source.permitted(now()) ?: return null
        val zoom = pack.detailFor(store.regionLimit) ?: return null
        val plan = head.plan.through(zoom).takeIf { it.size in 1..MAX_OFFLINE_REGION_TILES } ?: return null
        val expiry = minOf(now() + terms.maxAge, terms.expiresAt).toEpochMilliseconds()
        return store.begin(source, plan, pack.key, request.automatic, expiry, pack.storedBytes(zoom))
    }

    private suspend fun fetch(
        source: OfflineTileSource, request: Request, region: OfflineRegion, head: OfflinePackHead,
    ): OfflineRegionFailure? {
        val batchBytes = source.permitted(now())?.batchBytes ?: return OfflineRegionFailure.NOT_PERMITTED
        val plan = TilePlan(region.runs)
        val keys = plan.keys()
        val missing = store.missing(region.id).map(plan::indexOf)
        val total = head.start(plan.size) - head.start(0)
        download = OfflineDownload(request.key, total - missing.sumOf { head.sizes[it].toLong() }, total)
        val queue = Channel<IntRange>(Channel.UNLIMITED)
        head.batches(missing, batchBytes).forEach { queue.trySend(it) }
        queue.close()
        var stop: OfflineRegionFailure? = null
        coroutineScope {
            repeat(WORKERS) {
                launch {
                    for (batch in queue) {
                        if (stop != null) break
                        val failure = fetchBatch(source, request, region.id, head, keys, batch)
                        // The first reason wins; the others stop at their next batch.
                        if (failure != null && stop == null) stop = failure
                    }
                }
            }
        }
        stop?.let { return it }
        // Tiles were accepted but did not all reach the disk: the browser ran out of space after the fact.
        return if (store.finish(region.id)) null else OfflineRegionFailure.STORAGE_FULL
    }

    private suspend fun fetchBatch(
        source: OfflineTileSource, request: Request, id: String, head: OfflinePackHead, keys: List<TileKey>, batch: IntRange,
    ): OfflineRegionFailure? {
        val from = head.start(batch.first)
        val bytes = when (val read = read(source, request, from, (head.start(batch.last + 1) - from).toInt())) {
            is Read.Failed -> return read.reason
            is Read.Ok -> read.bytes
        }
        for (index in batch) {
            val at = (head.start(index) - from).toInt()
            val tile = bytes.copyOfRange(at, at + head.sizes[index])
            // Anything that is not a map image must not be saved as one.
            if (pngDimensions(tile) == null) return OfflineRegionFailure.INTERRUPTED
            when (store.putTile(id, keys[index], tile)) {
                TileWrite.STORED -> download = download?.let { it.copy(done = it.done + tile.size) }
                TileWrite.STORAGE_FULL -> return OfflineRegionFailure.STORAGE_FULL
                TileWrite.GONE -> return OfflineRegionFailure.INTERRUPTED
            }
        }
        return null
    }

    private sealed interface Read {
        class Ok(val bytes: ByteArray) : Read
        class Failed(val reason: OfflineRegionFailure) : Read
    }

    private suspend fun read(source: OfflineTileSource, request: Request, from: Long, length: Int): Read {
        repeat(ATTEMPTS) { attempt ->
            // Terms and network are checked for every request: both can change during a long download.
            val terms = source.permitted(now()) ?: return Read.Failed(OfflineRegionFailure.NOT_PERMITTED)
            if (request.automatic && !unmetered()) return Read.Failed(OfflineRegionFailure.WAITING_FOR_WIFI)
            val result = try {
                terms.reader.read(request.key, from, length)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                TileFetchResult.Transient
            }
            when (result) {
                is TileFetchResult.Ok -> if (result.bytes.size == length) return Read.Ok(result.bytes)
                is TileFetchResult.Denied -> {
                    denied += source.id
                    return Read.Failed(OfflineRegionFailure.NOT_PERMITTED)
                }
                TileFetchResult.Transient -> Unit
            }
            if (attempt < ATTEMPTS - 1) delay(RETRY_MS shl attempt)
        }
        return Read.Failed(OfflineRegionFailure.INTERRUPTED)
    }

    private suspend fun remove(id: String) {
        val key = regions.firstOrNull { it.id == id }?.territoryKey
        store.delete(id)
        if (key != null) failures = failures - key
        refresh()
    }

    private suspend fun refresh() {
        regions = store.list()
    }

    private companion object {
        const val ATTEMPTS = 3
        const val RETRY_MS = 1_000L
        const val WORKERS = 3
    }
}

/** Test and browser evidence only: a source whose files are generated locally. */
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
            // The store erases the previous account's maps when it opens for another one.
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

    /** Account erasure: removes saved maps even if no map was opened in this run. */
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

/** Null until ready, and always null while no reviewed source allows saved maps. */
@Composable
internal fun rememberOfflineRegions(): OfflineRegions? {
    val account = LocalOfflineRegionAccount.current ?: return null
    val synthetic = LocalSyntheticRegionSource.current
    var regions by remember(account, synthetic) { mutableStateOf<OfflineRegions?>(null) }
    LaunchedEffect(account, synthetic) {
        val sources = synthetic?.let(::listOf) ?: OfflineTileSources.reviewed(
            runCatching { OfflineCountryCatalogue.bundled() }.onFailure { if (it is CancellationException) throw it }.getOrNull(),
        )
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

/**
 * Keeps maps ready for upcoming flights while the app is open. [flights] is null until the history is loaded:
 * an empty list would mean that every trip is over.
 */
@Composable
internal fun OfflineMapsForTrips(flights: List<SavedFlightOption>?, airports: AirportOfflineCatalogue, airportRevision: Any?) {
    val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
    val relevant = flights?.any { (it.scheduledDepartureLocal ?: "") >= today.toString() } == true
    // The store is not opened for travellers who never needed it.
    if (flights == null || !relevant && !OfflineStorageProvider.mapRegionsUsed) return
    val regions = rememberOfflineRegions() ?: return
    val disconnected by OfflineMode.disconnected.collectAsState()
    LaunchedEffect(regions, flights, airportRevision, disconnected, today) {
        delay(START_DELAY_MS) // the first screen goes first
        // This runs for the whole app: a country list that fails to load must not take it down.
        val plan = try {
            val known = airports.all()
            WorldMapData.ensureLoaded()
            if (known.isEmpty()) null else withContext(Dispatchers.Default) { offlineTrips(flights, today, airportCountries(known)) }
        } catch (error: Throwable) {
            if (error is CancellationException || error is Error) throw error
            null
        } ?: return@LaunchedEffect
        regions.follow(plan)
        // Wi-Fi can appear at any time; nothing is asked of the network while a trip is waiting for it.
        while (!disconnected) {
            delay(CHECK_INTERVAL_MS)
            if (regions.pendingTrips()) regions.check()
        }
    }
}

private const val START_DELAY_MS = 5_000L
private const val CHECK_INTERVAL_MS = 60_000L
