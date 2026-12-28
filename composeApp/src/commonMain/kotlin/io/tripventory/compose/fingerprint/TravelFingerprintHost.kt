package io.tripventory.compose.fingerprint

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiStrings
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.isAuthoritativeDenial
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.map.WorldMapRing
import io.tripventory.shared.api.TravelFingerprintDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlinx.serialization.Serializable
import kotlin.time.Clock

@Serializable
internal data class FingerprintCache(val fetchedAt: String, val result: TravelFingerprintDto)

/** One for each account and session, above the screens, so the Overview and the full view share data, artwork and state. */
@Stable
internal class TravelFingerprintHost(private val cache: OfflineReadCache, var navigate: (AppRoute) -> Unit = {}) {
    var source: TravelFingerprintDto? by mutableStateOf(null)
        private set
    var piece: TravelFingerprint? by mutableStateOf(null)
        private set
    var loading by mutableStateOf(true)
        private set
    var failed by mutableStateOf(false)
        private set
    /** Set while an older copy is on screen. */
    var savedCopyFrom: String? by mutableStateOf(null)
        private set
    /** An older server that does not know the fingerprint: then there is nothing to show and nothing to explain. */
    var unsupported by mutableStateOf(false)
        private set
    var pendingEdits by mutableStateOf(false)
    var news: FingerprintNews? by mutableStateOf(null)
        private set
    /** News of this session that a small bar may offer anywhere in the app; it is offered once and taken back when the news are shown. */
    var offer: FingerprintNews? by mutableStateOf(null)
        private set
    /** Shown news stay on screen until the person leaves, and can be watched again. */
    var latest: FingerprintNews? by mutableStateOf(null)
        private set
    var reloads by mutableIntStateOf(0)
        private set

    private val ledger = FingerprintLedgerStore(cache)
    val view = FingerprintViewState(0)

    fun retry() { reloads++ }

    /** Starts a waiting reveal. It is recorded as seen first, so nothing can show it a second time by itself. */
    fun reveal(reducedMotion: Boolean) {
        val waiting = news ?: return
        val piece = piece ?: return
        news = null
        offer = null
        if (!ledger.shown(waiting)) return
        latest = waiting
        if (!reducedMotion) replay()
    }

    fun withdrawOffer() { offer = null }

    fun replay() {
        val shown = latest ?: return
        piece?.performance(shown)?.let(view::perform)
    }

    private val key = OfflineReadCache.KEY_TRAVEL_FINGERPRINT

    fun clear() {
        source = null; piece = null; news = null; offer = null; latest = null; savedCopyFrom = null; loading = false; failed = true
    }

    suspend fun load(api: TravelDataApi, disconnected: Boolean) {
        val cached = if (cache.privateReadDenied(key)) null else cache.load(key, FingerprintCache.serializer())
        if (source == null && cached != null) { source = cached.result; savedCopyFrom = cached.fetchedAt }
        failed = false
        if (disconnected) { loading = false; failed = source == null; return }
        loading = true
        val attempt = cache.beginPrivateRead(key)
        val response = cancellableRunCatching { api.travelFingerprint() }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (!cache.currentPrivateRead(key, attempt)) return
        val fresh = response.getOrNull()
        if (fresh != null) {
            if (!cache.resolvePrivateRead(key, attempt, true, listOf(key))) return
            cache.save(key, FingerprintCache.serializer(), FingerprintCache(Clock.System.now().toString(), fresh))
            // Only an answer of the server for this account can hold news. Copies, retries and older answers never do.
            val waiting = ledger.waiting()
            news = ledger.observe(fresh, Clock.System.todayIn(TimeZone.currentSystemDefault()))
            offer = if (news != waiting) news else offer?.takeIf { it == news }
            source = fresh; savedCopyFrom = null; loading = false; unsupported = false
            return
        }
        val error = response.exceptionOrNull()
        val rejected = isAuthoritativeDenial(error)
        if (rejected && cache.resolvePrivateRead(key, attempt, false, listOf(key))) { cache.remove(key); clear() }
        unsupported = !rejected && source == null && (error == null || (error as? io.tripventory.compose.ApiCallException)?.statusCode == 404)
        loading = false
        failed = true
    }

    /** Builds the artwork for [source] away from the frame. The old one stays on screen meanwhile. */
    suspend fun build(strings: UiStrings) {
        val wanted = source ?: return
        if (piece?.source === wanted && piece?.countries?.isNotEmpty() == true && built == strings.language.code) return
        TerritoryNames.ensureLoaded(strings.language)
        val rings = FingerprintRings.load()
        val made = withContext(Dispatchers.Default) { TravelFingerprint.of(wanted, rings, strings) }
        built = strings.language.code
        piece = made
        view.setClock(made.evenClock, made.size)
    }

    private var built: String? = null
}

/** The outlines of the world, grouped once for the whole session. */
internal object FingerprintRings {
    private var byKey: Map<String, List<WorldMapRing>>? = null

    suspend fun load(): Map<String, List<WorldMapRing>> {
        byKey?.let { return it }
        // A missing map leaves plain circles; the countries, their order and their number stay right.
        val rings = cancellableRunCatching { WorldMapData.ensureLoaded(); WorldMapData.rings }.getOrNull().orEmpty()
        return withContext(Dispatchers.Default) { rings.groupBy { it.countryKey.uppercase() } }.also { if (it.isNotEmpty()) byKey = it }
    }
}

internal val LocalTravelFingerprint = staticCompositionLocalOf<TravelFingerprintHost?> { null }

/**
 * @param enabled the fingerprint can be on screen now.
 * @param watching away from it, a write is still checked for new countries, so that they can be offered at once.
 * @param refreshKey changes after every write that can change the counted countries.
 */
@Composable
internal fun rememberTravelFingerprint(
    api: TravelDataApi, readCache: OfflineReadCache, accountNamespace: String, strings: UiStrings, enabled: Boolean, watching: Boolean,
    pendingEdits: Boolean, refreshKey: Any?,
): TravelFingerprintHost {
    val host = remember(accountNamespace, readCache, api) { TravelFingerprintHost(readCache) }
    host.pendingEdits = pendingEdits
    val disconnected by OfflineMode.disconnected.collectAsState()
    val denied by readCache.privateReadDenials.collectAsState()
    val checked = remember(host) { arrayOf(refreshKey) }
    LaunchedEffect(host, enabled, watching, refreshKey, disconnected, host.reloads) {
        if (enabled) { checked[0] = refreshKey; host.load(api, disconnected) }
        else if (watching && !disconnected && !pendingEdits && checked[0] != refreshKey) {
            // An import changes several things in a row; one question afterwards is enough.
            delay(1200)
            checked[0] = refreshKey
            host.load(api, disconnected = false)
        }
    }
    val wanted = enabled || host.offer != null
    LaunchedEffect(host, host.source, strings, wanted) { if (wanted) host.build(strings) }
    LaunchedEffect(host, denied) { if (OfflineReadCache.KEY_TRAVEL_FINGERPRINT in denied) host.clear() }
    return host
}
