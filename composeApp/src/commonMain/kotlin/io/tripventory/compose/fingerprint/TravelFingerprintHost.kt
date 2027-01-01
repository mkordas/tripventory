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
import io.tripventory.compose.story.StoryScope
import io.tripventory.shared.api.TravelFingerprintDto
import io.tripventory.shared.api.TravelFingerprintCacheDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.PrivateReadRevocations
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.time.Clock

/** One for each account and session, above the screens, so the Overview and the full view share data, artwork and state. */
@Stable
internal class TravelFingerprintHost(
    private val cache: OfflineReadCache,
    private val ownerCurrent: () -> Boolean = { true },
    var navigate: (AppRoute) -> Unit = {},
) {
    private var sourceValue: TravelFingerprintDto? by mutableStateOf(null)
    private var pieceValue: TravelFingerprint? by mutableStateOf(null)
    private var authorizedStamp: PrivateReadRevocations? by mutableStateOf(null)
    val source: TravelFingerprintDto? get() = sourceValue.takeIf { payloadCurrent() }
    // A previous piece may contain a removed country or corrected private dates. A
    // fresh authoritative response retires it immediately, not after geometry rebuild.
    val piece: TravelFingerprint? get() = pieceValue?.takeIf { payloadCurrent() && it.source === sourceValue }
    var loading by mutableStateOf(true)
        private set
    var failed by mutableStateOf(false)
        private set
    /** Set while an older copy is on screen. */
    var savedCopyFrom: String? by mutableStateOf(null)
        private set
    private var sourceFetchedAt: String? = null
    /** An older server that does not know the fingerprint: then there is nothing to show and nothing to explain. */
    var unsupported by mutableStateOf(false)
        private set
    var pendingEdits by mutableStateOf(false)
    private var newsValue: FingerprintNews? by mutableStateOf(null)
    val news: FingerprintNews? get() = newsValue.takeIf { payloadCurrent() }
    /** News of this session that a small bar may offer anywhere in the app; it is offered once and taken back when the news are shown. */
    private var offerValue: FingerprintNews? by mutableStateOf(null)
    private var offersEnabled by mutableStateOf(true)
    val offer: FingerprintNews? get() = offerValue.takeIf { offersEnabled && payloadCurrent() }
    /** Shown news stay on screen until the person leaves, and can be watched again. */
    private var latestValue: FingerprintNews? by mutableStateOf(null)
    val latest: FingerprintNews? get() = latestValue.takeIf { payloadCurrent() }
    var reloads by mutableIntStateOf(0)
        private set

    private val ledger = FingerprintLedgerStore(cache)
    val view = FingerprintViewState(0)

    fun retry() { reloads++ }

    /** Starts a waiting reveal. It is recorded as seen first, so nothing can show it a second time by itself. */
    suspend fun reveal(reducedMotion: Boolean) {
        val waiting = news ?: return
        val wanted = piece ?: return
        fun current() = piece === wanted && news == waiting && canExport(wanted)
        val shown = ledger.shown(waiting, ::current)
        if (!current()) return
        newsValue = null
        offerValue = null
        if (shown) {
            latestValue = waiting
            if (!reducedMotion) replay()
        }
    }

    fun withdrawOffer() { offerValue = null }

    fun watchNews(enabled: Boolean) {
        offersEnabled = enabled
        if (!enabled) withdrawOffer()
    }

    fun replay() {
        val shown = latest ?: return
        piece?.performance(shown)?.let(view::perform)
    }

    private val key = OfflineReadCache.KEY_TRAVEL_FINGERPRINT

    internal fun payloadCurrent(observed: PrivateReadRevocations = cache.privateReadRevocations.value): Boolean =
        ownerCurrent() && !cache.privateReadDenied(key) && authorizedStamp?.let {
            it.currentFor(observed, key) && it.currentFor(cache.privateReadRevocations.value, key)
        } == true

    fun canExport(wanted: TravelFingerprint): Boolean =
        payloadCurrent() && pieceValue === wanted && wanted.source === sourceValue

    /** Rendering observes revocations directly; a cancelled effect is not the privacy boundary. */
    @Composable
    fun observeAuthorization(): Boolean {
        val denials by cache.privateReadDenials.collectAsState()
        val revocations by cache.privateReadRevocations.collectAsState()
        return key !in denials && payloadCurrent(revocations)
    }

    fun clear() {
        authorizedStamp = null
        sourceValue = null; pieceValue = null; newsValue = null; offerValue = null; latestValue = null
        sourceFetchedAt = null; savedCopyFrom = null; loading = false; failed = true; unsupported = false
        view.focusOn(-1); view.seek(1f); view.reset()
    }

    fun dropRevokedPayload() {
        if (authorizedStamp != null && !payloadCurrent()) clear()
    }

    /** True only when this observation received and published fresh authorized history. */
    suspend fun load(api: TravelDataApi, disconnected: Boolean): Boolean {
        if (!ownerCurrent()) { clear(); return false }
        val initial = cache.privateReadRevocations.value
        if (!payloadCurrent(initial)) clear()
        // Never attach a newer authorization stamp to an older unversioned copy after a refusal or erasure.
        if (source == null && !cache.privateReadDenied(key) && initial.accountEpoch == 0L && key !in initial.scopes) {
            val cached = cache.load(key, TravelFingerprintCacheDto.serializer())
            if (cached != null && ownerCurrent() && initial.currentFor(cache.privateReadRevocations.value, key) && !cache.privateReadDenied(key)) {
                authorizedStamp = initial
                sourceValue = cached.result
                sourceFetchedAt = cached.fetchedAt
                savedCopyFrom = cached.fetchedAt
            }
        }
        failed = false
        if (disconnected) {
            savedCopyFrom = sourceFetchedAt.takeIf { source != null }
            loading = false; failed = source == null
            return false
        }
        loading = true
        val attempt = cache.beginPrivateRead(key)
        fun current() = ownerCurrent() && cache.currentPrivateRead(key, attempt) && initial.currentFor(cache.privateReadRevocations.value, key)
        val response = cancellableRunCatching { api.travelFingerprint() }
        val error = response.exceptionOrNull()
        val rejected = isAuthoritativeDenial(error)
        if (rejected) {
            withContext(NonCancellable) {
                if (current()) cache.resolvePrivateRead(key, attempt, false, listOf(key))
            }
            currentCoroutineContext().ensureActive()
            if (cache.privateReadDenied(key)) clear()
            return false
        }
        currentCoroutineContext().ensureActive()
        if (!current()) return false
        val fresh = response.getOrNull()
        if (fresh != null) {
            // The server has already disproved the old representation. Hide it before
            // the source/ledger receipt can suspend, including from an in-flight export.
            // Retain pieceValue privately only to restore a still-present selection.
            if (sourceValue != fresh) {
                sourceValue = null
                sourceFetchedAt = null
                savedCopyFrom = null
            }
            val payload = TravelFingerprintCacheDto(Clock.System.now().toString(), fresh)
            if (!cache.grantTravelFingerprint(attempt, payload, ::current)) {
                if (cache.privateReadDenied(key)) clear()
                else if (current()) { loading = false; failed = true }
                return false
            }
            currentCoroutineContext().ensureActive()
            if (!current() || cache.privateReadDenied(key)) return false
            // Only a fresh authorized answer can hold news. The denial recovery retires older ledger bytes.
            val waiting = ledger.waiting()
            val nextNews = ledger.observe(fresh, Clock.System.todayIn(TimeZone.currentSystemDefault())) {
                current() && !cache.privateReadDenied(key)
            }
            currentCoroutineContext().ensureActive()
            if (!current() || cache.privateReadDenied(key)) return false
            authorizedStamp = cache.privateReadRevocations.value
            newsValue = nextNews
            offerValue = if (!offersEnabled) null else if (nextNews != waiting) nextNews else offer?.takeIf { it == nextNews }
            // Identical history needs neither a new piece nor a momentary blank artwork.
            sourceValue = sourceValue?.takeIf { it == fresh } ?: fresh
            sourceFetchedAt = payload.fetchedAt; savedCopyFrom = null; loading = false; unsupported = false
            return true
        }
        savedCopyFrom = sourceFetchedAt.takeIf { source != null }
        unsupported = source == null && (error == null || (error as? io.tripventory.compose.ApiCallException)?.statusCode == 404)
        loading = false
        failed = true
        return false
    }

    /** Builds the artwork for [source] away from the frame. An obsolete piece is never shown. */
    suspend fun build(strings: UiStrings) {
        val wanted = source ?: return
        if (piece?.source === wanted && piece?.countries?.isNotEmpty() == true && built == strings.language.code) return
        TerritoryNames.ensureLoaded(strings.language)
        val rings = FingerprintRings.load()
        val made = withContext(Dispatchers.Default) { TravelFingerprint.of(wanted, rings, strings) }
        currentCoroutineContext().ensureActive()
        if (source !== wanted || !payloadCurrent()) return
        val selected = pieceValue?.countries?.getOrNull(view.focus)?.facts?.geoEntityId
        if (pieceValue?.source !== wanted) view.endPerformance()
        built = strings.language.code
        pieceValue = made
        view.setClock(made.evenClock, made.size)
        view.focusOn(selected?.let(made::indexOf) ?: -1)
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
    pendingEdits: Boolean, refreshKey: Any?, owner: StoryScope? = null,
): TravelFingerprintHost {
    val host = remember(accountNamespace, readCache, api, owner) {
        TravelFingerprintHost(readCache, ownerCurrent = { owner?.current() != false })
    }
    val readApi = remember(api, owner) { if (owner == null) api else owner.reviewApi(api) }
    host.pendingEdits = pendingEdits
    host.watchNews(watching)
    val disconnected by OfflineMode.disconnected.collectAsState()
    val denied by readCache.privateReadDenials.collectAsState()
    val revocations by readCache.privateReadRevocations.collectAsState()
    val checked = remember(host) { arrayOf(refreshKey) }
    LaunchedEffect(host, enabled, watching, refreshKey, disconnected, host.reloads) {
        val scopedApi = readApi ?: run { host.clear(); return@LaunchedEffect }
        if (enabled) {
            if (host.load(scopedApi, disconnected)) checked[0] = refreshKey
        } else if (watching && !disconnected && !pendingEdits && checked[0] != refreshKey) {
            // An import changes several things in a row; one question afterwards is enough.
            // A disconnected or failed read did not check this mutation: retry on reconnect.
            delay(1200)
            if (host.load(scopedApi, disconnected = false)) checked[0] = refreshKey
        }
    }
    val wanted = enabled || host.offer != null
    LaunchedEffect(host, host.source, strings, wanted) { if (wanted) host.build(strings) }
    LaunchedEffect(host, denied, revocations) {
        host.dropRevokedPayload()
    }
    return host
}
