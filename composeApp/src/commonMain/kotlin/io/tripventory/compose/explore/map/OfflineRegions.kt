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
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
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

    /** Own relay asks us to wait. Keep all bytes; resume explicitly after its cooldown. */
    RELAY_PAUSED,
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
    private val onEpochRetired: () -> Unit = {},
    private val foreground: () -> Boolean = ::offlineMapInForeground,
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

    private class Request(val key: String, val automatic: Boolean, val receipt: String? = null)

    // Request authorization belongs to its original receipt, not a later re-enable.
    private fun admitted(request: Request): Boolean = current() && (!request.automatic ||
        automatic && choicesConfirmed && request.receipt == choiceReceipt && store.isChoiceCurrent(request.receipt))

    private val waiting = ArrayDeque<Request>()
    private var running: Request? = null
    private var job: Job? = null
    private val ownedJobs = mutableSetOf<Job>()
    private var stopEpochObserver: (() -> Unit)? = null
    internal var closed: Boolean by mutableStateOf(false)
        private set
    internal var epochReloadRequired: Boolean by mutableStateOf(false)
        private set
    // A user choice is only effective for automatic I/O after its durable receipt.
    // The generation prevents an older completion from authorizing a newer choice.
    private var choicesRevision = 0L
    private var choicesConfirmed = false
    private var choiceReceipt: String? = null
    internal var choicePersistenceFailed by mutableStateOf(false)
        private set
    private var choiceFailureKeys = emptySet<String>()
    private var declined: Set<String> = emptySet()
    private var keep: Set<String> = emptySet()

    /** Set when the provider refused in this session. A denied source is not asked again until restart. */
    private val denied = mutableSetOf<String>()

    val totalLimit: Long get() = store.totalLimit
    val usedBytes: Long get() = regions.sumOf { it.bytes }
    val busy: Boolean get() = download != null || queued.isNotEmpty()

    /** The source for new downloads, or null when no reviewed terms allow saving a map. */
    fun source(): OfflineTileSource? = if (!current()) null else sources.firstOrNull { it.permitted(now()) != null }

    /** Every country that can be downloaded now. */
    fun packs(): Map<String, OfflineCountryPack> = source()?.permitted(now())?.catalogue?.packs.orEmpty()

    /** What [pack] takes on this device, or null when not even its overview fits. */
    fun sizeOf(pack: OfflineCountryPack): Long? = detailOf(pack)?.let(pack::storedBytes)

    /** The finest zoom level of [pack] that this device keeps. */
    fun detailOf(pack: OfflineCountryPack): Int? = pack.detailFor(store.regionLimit)

    fun regionOf(key: String): OfflineRegion? = regions.firstOrNull { it.territoryKey == key }

    fun drawable(): List<OfflineRegion> = regions.filter(::isDrawable)

    fun isDrawable(region: OfflineRegion): Boolean {
        if (!current()) return false
        val at = now()
        return region.drawable(at.toEpochMilliseconds()) && sourceOf(region)?.permitted(at) != null
    }

    private fun current(): Boolean = !closed && store.isCurrent()

    /** Withdrawn or changed terms, or a new edition, remove what was saved under the old ones. */
    suspend fun open() {
        if (!current()) return
        store.open { sourceOf(it)?.permitted(now()) != null }
        stopEpochObserver = store.onRetired {
            epochReloadRequired = true
            onEpochRetired()
            retireUi()
        }
        if (!current()) { stopEpochObserver?.invoke(); stopEpochObserver = null; return }
        store.choices().let {
            automatic = it.automatic ?: automaticByDefault
            declined = it.declined
            choiceReceipt = it.receipt
            choicePersistenceFailed = it.receipt == null
        }
        choicesConfirmed = current() && store.isChoiceCurrent(choiceReceipt)
        if (!choicesConfirmed) {
            automatic = false
            choicePersistenceFailed = true
        }
        refresh()
    }

    /** Drops maps that expired or lost their permission while the app was running. */
    suspend fun purge() {
        if (!current()) return
        store.purge { sourceOf(it)?.permitted(now()) != null }
        refresh()
    }

    /** Downloads a country, or finishes or repairs what is there. Tiles that still verify are not fetched again. */
    fun start(key: String) {
        if (!current()) return
        if (key in declined) decline(declined - key)
        enqueue(Request(key, automatic = false))
    }

    /** Takes a country out of the queue. An unfinished download is removed; a repair keeps the tiles it had. */
    fun cancel(key: String) {
        if (!current()) return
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
        if (!current()) return
        // Otherwise the next check would download it again for the same flight.
        if (trips.any { it.key == key }) decline(declined + key)
        waiting.removeAll { it.key == key }
        showQueue()
        val delete: suspend () -> Unit = { regionOf(key)?.let { remove(it.id) } }
        if (running?.key == key) stopThen(delete) else launchOwned { delete() }
    }

    /** Turns automatic downloads on or off. Off stops them; maps already saved stay. */
    fun automatic(on: Boolean) {
        if (!current()) return
        automatic = on
        if (on) declined = emptySet()
        saveChoices()
        if (!on) {
            waiting.removeAll { it.automatic }
            showQueue()
            if (running?.automatic == true) stopThen {}
        }
    }

    /** The countries of upcoming flights changed. */
    fun follow(plan: OfflineTripPlan) {
        if (!current()) return
        trips = plan.trips
        keep = plan.keep
        (declined intersect plan.trips.map { it.key }.toSet()).let { if (it != declined) decline(it) }
        check()
    }

    /** True while an upcoming country still has to be downloaded, for example because there is no Wi-Fi. */
    fun pendingTrips(): Boolean =
        (current() && automatic && choicesConfirmed && !store.isChoiceCurrent(choiceReceipt)) || wanted().isNotEmpty()

    /** Starts what upcoming flights need and removes automatic maps whose trip is over. */
    fun check() {
        if (!current()) return
        if (automatic && choicesConfirmed && !store.isChoiceCurrent(choiceReceipt)) rejectChoice()
        if (!foreground() || source() == null) return
        launchOwned {
            for (region in regions) {
                if (region.automatic && region.territoryKey !in keep && region.territoryKey != running?.key) remove(region.id)
            }
            val wanted = wanted()
            if (wanted.isEmpty()) return@launchOwned
            if (unmetered()) wanted.forEach { enqueue(Request(it, automatic = true, receipt = choiceReceipt)) }
            else failures = failures + wanted.associateWith { OfflineRegionFailure.WAITING_FOR_WIFI }
        }
    }

    /** Revoke retained UI/worker handles first, then join every owned mutation before erasing. */
    suspend fun erase() = withContext(NonCancellable) {
        close()
        store.deleteAll()
    }

    private fun retireUi() {
        closed = true
        waiting.clear()
        queued = emptyList()
        trips = emptyList()
        keep = emptySet()
        regions = emptyList()
        failures = emptyMap()
        declined = emptySet()
        automatic = false
        choicesConfirmed = false
        choiceReceipt = null
        choicePersistenceFailed = false
        choiceFailureKeys = emptySet()
        stopEpochObserver?.invoke()
        stopEpochObserver = null
        ownedJobs.toList().forEach { it.cancel() }
    }

    suspend fun close() = withContext(NonCancellable) {
        retireUi()
        stopEpochObserver?.invoke()
        stopEpochObserver = null
        // Includes check, choice writes and detached stop/delete continuations, not only the pump.
        val jobs = ownedJobs.toList()
        jobs.forEach { it.cancel() }
        jobs.joinAll()
        ownedJobs.clear()
        running = null
        download = null
    }

    /** UI-dispatcher owned launch. Lazy admission records the job before even an immediate dispatcher runs it. */
    private fun launchOwned(block: suspend CoroutineScope.() -> Unit): Job {
        val child = scope.launch(start = CoroutineStart.LAZY) {
            try { if (current()) block() }
            finally { coroutineContext[Job]?.let(ownedJobs::remove) }
        }
        ownedJobs.add(child)
        child.start()
        return child
    }

    /** An intact saved tile, or null. A lost or altered tile marks its region so the user can repair it. */
    suspend fun readTile(region: OfflineRegion, key: TileKey): ByteArray? {
        if (!current()) return null
        store.readTile(region.id, key)?.let { return if (!current()) null else it }
        if (!current()) return null
        store.markDamaged(region.id)
        refresh()
        return null
    }

    suspend fun touch(region: OfflineRegion) { if (current()) store.touch(region.id) }

    private fun wanted(): List<String> {
        if (!current() || !automatic || !choicesConfirmed || !store.isChoiceCurrent(choiceReceipt)) return emptyList()
        val packs = packs()
        return trips.map { it.key }.filter { key ->
            key in packs && key !in declined && regionOf(key)?.finished != true && key != running?.key &&
                waiting.none { it.key == key } &&
                // Storage/permission failures require intervention. A relay pause
                // also requires explicit resume; periodic trip checks must not hammer it.
                failures[key].let { it != OfflineRegionFailure.STORAGE_FULL && it != OfflineRegionFailure.NOT_PERMITTED &&
                    it != OfflineRegionFailure.RELAY_PAUSED }
        }
    }

    private fun decline(keys: Set<String>) {
        declined = keys
        saveChoices()
    }

    private fun saveChoices() {
        val revision = ++choicesRevision
        choicesConfirmed = false
        choiceReceipt = null
        // Synchronous intent fence: even process death before the coroutine starts
        // cannot allow a prior blob receipt to authorize a superseding choice.
        val receipt = try {
            store.issueChoice()
        } catch (_: Exception) {
            rejectChoice()
            return
        }
        val value = OfflineTripChoices(automatic.takeIf { it != automaticByDefault }, declined, receipt)
        launchOwned {
            try {
                withContext(NonCancellable) {
                    if (current() && revision == choicesRevision) store.choose(value)
                }
                if (current() && revision == choicesRevision && store.isChoiceCurrent(receipt)) {
                    choiceReceipt = receipt
                    choicesConfirmed = true
                    choicePersistenceFailed = false
                    // A successful explicit retry also resolves the prior choice receipt
                    // error; actual tile quota failures stay blocked as before.
                    failures = failures.filterNot { (key, reason) ->
                        key in choiceFailureKeys && reason == OfflineRegionFailure.STORAGE_FULL
                    }
                    choiceFailureKeys = emptySet()
                    if (automatic) check()
                } else if (current() && revision == choicesRevision) rejectChoice()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (current() && revision == choicesRevision) rejectChoice()
            }
        }
    }

    private fun rejectChoice() {
        choicesConfirmed = false
        choiceReceipt = null
        choicePersistenceFailed = true
        automatic = false
        waiting.removeAll { it.automatic }
        showQueue()
        if (running?.automatic == true) stopThen {}
        choiceFailureKeys = choiceFailureKeys + trips.mapTo(mutableSetOf()) { it.key }
            .filterNotTo(mutableSetOf()) { failures[it] == OfflineRegionFailure.STORAGE_FULL }
        failures = failures + trips.associate { it.key to OfflineRegionFailure.STORAGE_FULL }
    }

    private fun sourceOf(region: OfflineRegion): OfflineTileSource? =
        sources.firstOrNull { it.id == region.sourceId && it.edition == region.edition }

    private fun enqueue(request: Request) {
        if (!admitted(request)) return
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
        if (!current()) return
        if (job?.isActive == true) return
        job = launchOwned {
            while (true) {
                val request = waiting.removeFirstOrNull() ?: break
                running = request
                download = OfflineDownload(request.key, 0, 0)
                showQueue()
                try {
                    val failure = run(request)
                    refresh()
                    if (!closed && failure != null && (!request.automatic || foreground())) {
                        failures = failures + (request.key to failure)
                    }
                } finally {
                    running = null
                    download = null
                }
            }
        }
    }

    /** Stops the running download, lets [block] clean up and continues with the queue. */
    private fun stopThen(block: suspend () -> Unit) {
        if (!current()) return
        val stopping = job
        launchOwned {
            stopping?.cancelAndJoin()
            withContext(NonCancellable) { if (current()) block() }
            if (current() && waiting.isNotEmpty()) pump()
        }
    }

    private suspend fun run(request: Request): OfflineRegionFailure? {
        if (request.automatic && !foreground()) return null
        purge() // a map that expired while paused has nothing worth finishing
        if (!admitted(request)) return OfflineRegionFailure.INTERRUPTED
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
        // Header decoding leaves the UI dispatcher; a superseded request cannot reserve space.
        if (!admitted(request)) return OfflineRegionFailure.INTERRUPTED
        val region = saved ?: begin(source, pack, head, request) ?:
            return if (admitted(request)) OfflineRegionFailure.STORAGE_FULL else OfflineRegionFailure.INTERRUPTED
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
        if (!admitted(request)) return null
        return store.begin(source, plan, pack.key, request.automatic, expiry, pack.storedBytes(zoom), request.receipt)
    }

    private suspend fun fetch(
        source: OfflineTileSource, request: Request, region: OfflineRegion, head: OfflinePackHead,
    ): OfflineRegionFailure? {
        val batchBytes = source.permitted(now())?.batchBytes ?: return OfflineRegionFailure.NOT_PERMITTED
        val plan = TilePlan(region.runs)
        val keys = plan.keys()
        val missing = store.missing(region.id).map(plan::indexOf)
        if (!admitted(request)) return OfflineRegionFailure.INTERRUPTED
        val missingSet = missing.toSet()
        val total = head.start(plan.size) - head.start(0)
        download = OfflineDownload(request.key, total - missing.sumOf { head.sizes[it].toLong() }, total)
        val queue = Channel<IntRange>(Channel.UNLIMITED)
        head.batches(missing, batchBytes).forEach { queue.trySend(it) }
        queue.close()
        var stop: OfflineRegionFailure? = null
        coroutineScope {
            // Verified published Range reads must recheck the transport/epoch after each transfer.
            // Synthetic fixtures may still exercise the legacy concurrent worker path.
            repeat(if (head.hashes.isEmpty()) WORKERS else 1) {
                launch {
                    for (batch in queue) {
                        if (stop != null) break
                        val failure = fetchBatch(source, request, region.id, head, keys, batch, missingSet)
                        // The first reason wins; the others stop at their next batch.
                        if (failure != null && stop == null) stop = failure
                    }
                }
            }
        }
        stop?.let { return it }
        // Tiles were accepted but did not all reach the disk: the browser ran out of space after the fact.
        if (!admitted(request)) return OfflineRegionFailure.INTERRUPTED
        return if (store.finish(region.id, request.receipt)) null
            else if (admitted(request)) OfflineRegionFailure.STORAGE_FULL else OfflineRegionFailure.INTERRUPTED
    }

    private suspend fun fetchBatch(
        source: OfflineTileSource, request: Request, id: String, head: OfflinePackHead, keys: List<TileKey>, batch: IntRange,
        missingSet: Set<Int>,
    ): OfflineRegionFailure? {
        val from = head.start(batch.first)
        val bytes = when (val read = read(source, request, from, (head.start(batch.last + 1) - from).toInt())) {
            is Read.Failed -> return read.reason
            is Read.Ok -> read.bytes
        }
        for (index in batch) {
            if (index !in missingSet) continue
            if (!current()) return OfflineRegionFailure.NOT_PERMITTED
            if (!admitted(request)) {
                return OfflineRegionFailure.INTERRUPTED
            }
            val at = (head.start(index) - from).toInt()
            val tile = bytes.copyOfRange(at, at + head.sizes[index])
            // Anything that is not a map image must not be saved as one.
            if (tileDimensions(tile) == null) return OfflineRegionFailure.INTERRUPTED
            when (store.putTile(id, keys[index], tile, request.receipt)) {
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
            if (!current()) return Read.Failed(OfflineRegionFailure.NOT_PERMITTED)
            // Terms and network are checked for every request: both can change during a long download.
            val terms = source.permitted(now()) ?: return Read.Failed(OfflineRegionFailure.NOT_PERMITTED)
            if (!admitted(request)) return Read.Failed(OfflineRegionFailure.INTERRUPTED)
            if (request.automatic && !foreground()) return Read.Failed(OfflineRegionFailure.INTERRUPTED)
            if (request.automatic && !unmetered()) return Read.Failed(OfflineRegionFailure.WAITING_FOR_WIFI)
            val result = try {
                terms.reader.read(request.key, from, length)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                TileFetchResult.Transient
            }
            when (result) {
                is TileFetchResult.Ok -> if (result.bytes.size == length) {
                    if (!admitted(request)) {
                        return Read.Failed(OfflineRegionFailure.INTERRUPTED)
                    }
                    return Read.Ok(result.bytes)
                }
                is TileFetchResult.Denied -> {
                    denied += source.id
                    return Read.Failed(OfflineRegionFailure.NOT_PERMITTED)
                }
                TileFetchResult.RelayPaused -> return Read.Failed(OfflineRegionFailure.RELAY_PAUSED)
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
        if (current()) {
            val updated = store.list()
            if (current()) regions = updated
        }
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
    private var boundaryKnown = false
    private var boundaryAccount: String? = null
    private var boundaryGeneration: Any? = null
    private var admitted = false
    private var eraseRequired = false
    internal var boundaryRevision by mutableStateOf(0L)
        private set
    internal var reloadRequired by mutableStateOf(false)
        private set

    private fun requireReload() {
        admitted = false
        if (!reloadRequired) {
            reloadRequired = true
            boundaryRevision++
        }
    }

    suspend fun forAccount(account: String, sources: List<OfflineTileSource>, generation: Any? = null): OfflineRegions? = lock.withLock {
        if (reloadRequired || OfflineStorageProvider.mapRegionStoreRetired) {
            requireReload()
            return@withLock null
        }
        if (!admitted || boundaryAccount != account || boundaryGeneration !== generation) return@withLock null
        current?.let { (owner, regions) ->
            if (owner == account && !regions.closed) return@withLock regions
            regions.erase()
            current = null
        }
        val storage = OfflineStorageProvider.mapRegionStorage() ?: return@withLock null
        if (!storage.isDedicatedStoreCurrent()) {
            requireReload()
            return@withLock null
        }
        if (sources.none { it.permitted(Clock.System.now()) != null } && !storage.hasDedicatedPrivateEntries()) {
            // On Web a persistent epoch is conservative cleanup evidence, not private content.
            return@withLock null
        }
        val clock = { Clock.System.now() }
        val store = OfflineRegionStore(storage, account, Dispatchers.Default, { clock().toEpochMilliseconds() })
        val regions = OfflineRegions(store, sources, MainScope(), clock, Dispatchers.Default,
            onEpochRetired = ::requireReload)
        try { regions.open() } catch (error: Throwable) {
            // The epoch may retire between the initial gate and observer registration.
            if (!storage.isDedicatedStoreCurrent()) requireReload()
            regions.close()
            throw error
        }
        if (regions.closed || !storage.isDedicatedStoreCurrent()) {
            if (!storage.isDedicatedStoreCurrent()) requireReload()
            regions.close()
            return@withLock null
        }
        if (regions.source() == null && regions.regions.isEmpty()) {
            // Even an empty index isn't proof unreachable generations and choices are gone.
            regions.erase()
            OfflineStorageProvider.mapRegionsUsed = false
            return@withLock null
        }
        current = account to regions
        regions
    }

    /** Authenticate the lifetime at app root, including sign-out without opening Explore. */
    suspend fun syncAccount(account: String?, generation: Any? = null) = lock.withLock {
        if (reloadRequired || OfflineStorageProvider.mapRegionStoreRetired) {
            // The browser must authenticate in a fresh document. A stale tab must not open or
            // erase the durable epoch now owned by a different session.
            requireReload()
            current?.second?.close()
            return@withLock
        }
        val changed = boundaryKnown && (boundaryAccount != account || boundaryGeneration !== generation)
        if (!changed && boundaryKnown && admitted) return@withLock
        if (!changed && boundaryKnown && account == null && !OfflineStorageProvider.mapRegionsUsed) return@withLock
        if (changed) eraseRequired = true
        boundaryKnown = true
        boundaryAccount = account
        boundaryGeneration = generation
        admitted = false
        boundaryRevision++
        try {
            withContext(NonCancellable) {
                current?.let { (owner, regions) ->
                    if (eraseRequired || owner != account || regions.closed) {
                        regions.erase()
                        current = null
                        OfflineStorageProvider.mapRegionsUsed = false
                    }
                }
                if (current == null && OfflineStorageProvider.mapRegionsUsed) {
                    val storage = checkNotNull(OfflineStorageProvider.mapRegionStorage()) { "Map region storage is unavailable" }
                    if (eraseRequired || account == null || storage.hasDedicatedPrivateEntries()) {
                        val store = OfflineRegionStore(storage, account.orEmpty(), Dispatchers.Default, { 0L })
                        if (eraseRequired || account == null || !store.belongsToOwner()) {
                            store.deleteAll()
                            OfflineStorageProvider.mapRegionsUsed = false
                        }
                    }
                }
                eraseRequired = false
                admitted = account != null
                boundaryRevision++
            }
        } catch (error: Throwable) {
            if (OfflineStorageProvider.mapRegionStoreRetired) requireReload()
            throw error
        }
    }

    /** Account erasure: the marker and closed handle remain until durable erase succeeds. */
    suspend fun erase() = lock.withLock {
        if (reloadRequired || OfflineStorageProvider.mapRegionStoreRetired) {
            requireReload()
            current?.second?.close()
            // Explicit erasure must not claim success when this handle cannot erase.
            error("Offline map session retired; sign in again and reload")
        }
        admitted = false
        eraseRequired = true
        boundaryRevision++
        try {
            withContext(NonCancellable) {
                val open = current?.second
                if (open != null) {
                    open.erase()
                    current = null
                } else if (OfflineStorageProvider.mapRegionsUsed) {
                    val storage = checkNotNull(OfflineStorageProvider.mapRegionStorage()) { "Map region storage is unavailable" }
                    OfflineRegionStore(storage, "", Dispatchers.Default, { 0L }).deleteAll()
                }
                OfflineStorageProvider.mapRegionsUsed = false
                eraseRequired = false
            }
        } catch (error: Throwable) {
            if (OfflineStorageProvider.mapRegionStoreRetired) requireReload()
            throw error
        }
    }
}

/** The signed-in account whose regions a map may show; null (demo, tests) keeps the feature off. */
internal val LocalOfflineRegionAccount = staticCompositionLocalOf<String?> { null }
internal val LocalOfflineRegionGeneration = staticCompositionLocalOf<Any?> { null }

/** Null until ready, and always null while no reviewed source allows saved maps. */
@Composable
internal fun rememberOfflineRegions(): OfflineRegions? {
    val account = LocalOfflineRegionAccount.current ?: return null
    val generation = LocalOfflineRegionGeneration.current
    val synthetic = LocalSyntheticRegionSource.current
    val revision = OfflineRegionsRuntime.boundaryRevision
    var regions by remember(account, generation, synthetic, revision) { mutableStateOf<OfflineRegions?>(null) }
    LaunchedEffect(account, generation, synthetic, revision) {
        val sources = synthetic?.let(::listOf) ?: OfflineTileSources.reviewed(
            runCatching { OfflineCountryCatalogue.bundled() }.onFailure { if (it is CancellationException) throw it }.getOrNull(),
        )
        // A source withdrawn by an update still needs one opening, which removes what was saved from it.
        if (sources.any { it.permitted(Clock.System.now()) != null } || OfflineStorageProvider.mapRegionsUsed) {
            // Storage trouble must not take the map down; the Atlas needs none of this.
            regions = try {
                OfflineRegionsRuntime.forAccount(account, sources, generation)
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
    val foreground = io.tripventory.compose.motion.rememberMotionAppLifecycle()
    LaunchedEffect(regions, flights, airportRevision, disconnected, today, foreground.current) {
        if (!foreground.current.inForeground) return@LaunchedEffect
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
