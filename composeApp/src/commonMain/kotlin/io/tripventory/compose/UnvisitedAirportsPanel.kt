package io.tripventory.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import io.tripventory.compose.story.LocalStoryScope
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.common.LoadingState
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.FlightMomentInputDto
import io.tripventory.shared.api.ManualFlightDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.api.VisitEpisodeDto
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import io.tripventory.shared.offline.PrivateReadRevocations
import kotlin.coroutines.coroutineContext
import io.tripventory.shared.domain.parseInstantMillis
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.offline.MutationState
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.PendingMutation
import io.tripventory.shared.offline.airports.AirportIataAliases
import io.tripventory.shared.offline.airports.AirportCollection
import io.tripventory.shared.offline.airports.AirportCounters
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.airports.FlightEndpoints
import io.tripventory.shared.offline.airports.UnvisitedAirportRanking
import io.tripventory.shared.offline.airports.VisitedAirports
import io.tripventory.shared.offline.airports.displayRarity
import io.tripventory.shared.offline.streamOf
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.toInstant
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Keep the Overview route host focused on routing; the stable lazy item owns its existing account fence. */
internal fun LazyListScope.unvisitedAirportsItem(
    catalogue: AirportOfflineCatalogue,
    readCache: OfflineReadCache,
    outbox: OfflineOutbox,
    strings: UiStrings,
    refreshKey: Any?,
    historyAvailability: FlightHistoryAvailability,
    flightHistoryAllowed: Boolean,
    currentSavedFlights: List<SavedFlightOption>,
    travelDataApi: TravelDataApi,
    accountNamespace: String,
    googleAuthProvider: GoogleAuthProvider?,
    googleAccountState: MutableState<GoogleAccount?>,
    onRetryHistory: () -> Unit,
    timelineReader: UnvisitedTimelineReader,
) {
    item(key = "unvisited-airports") {
        UnvisitedAirportsPanel(
            catalogue, readCache, outbox, strings, refreshKey,
            historyAvailability = historyAvailability,
            flightHistoryAllowed = flightHistoryAllowed,
            currentSavedFlights = currentSavedFlights,
            travelDataApi = travelDataApi,
            historyAccountNamespace = accountNamespace.takeIf { googleAuthProvider != null },
            currentHistoryAccount = {
                googleAuthProvider?.currentAccountOrNull()?.takeIf {
                    googleAccountState.value?.subject == it.subject
                }
            },
            onRetryHistory = onRetryHistory,
            timelineReader = timelineReader,
        )
    }
}

/** A route-owned request survives lazy ranking recomputations, but never a route/account/API change. */
@Composable
internal fun rememberUnvisitedTimelineReader(
    cache: OfflineReadCache, api: TravelDataApi, account: String, active: Boolean,
    googleAuthProvider: GoogleAuthProvider?, googleAccountState: MutableState<GoogleAccount?>,
): UnvisitedTimelineReader {
    val login = LocalStoryScope.current
    return key(cache, api, account, active, googleAuthProvider, login) {
        val scope = rememberCoroutineScope()
        remember {
            val scopedApi = if (login == null) api else login.reviewApi(api)
            val ownedFetch: (suspend () -> List<VisitTimelineEntryDto>?)? =
                if (googleAuthProvider == null) null else ({ scopedApi?.listVisitTimeline() })
            UnvisitedTimelineReader(cache, scope, ownedFetch = ownedFetch,
                sessionCurrent = { login?.current() ?: (googleAuthProvider == null) }) {
                val accountFence = captureAirportHistoryOwnerFence(account.takeIf { googleAuthProvider != null }) {
                    googleAuthProvider?.currentAccountOrNull()?.takeIf { googleAccountState.value?.subject == it.subject }
                }
                val current: () -> Boolean = { accountFence() && (login?.current() ?: (googleAuthProvider == null)) }
                current
            }
        }
    }
}

/**
 * The ranking's catalogue, cached history and outbox may all change while its one
 * timeline read is in flight. They must not cancel that read and start another one
 * before its authoritative refusal is recorded. Admission is on the UI dispatcher;
 * the independent request belongs to the surrounding route, not a lazy item.
 */
internal class UnvisitedTimelineReader(
    private val cache: OfflineReadCache,
    private val scope: CoroutineScope,
    private val ownedFetch: (suspend () -> List<VisitTimelineEntryDto>?)? = null,
    private val sessionCurrent: () -> Boolean = { true },
    private val captureOwner: () -> (() -> Boolean) = { { true } },
) {
    private var request: Deferred<PrivateHistoryProjection<List<VisitTimelineEntryDto>>?>? = null
    private var requestRetry: Any? = null
    // Successful hydration is not a revocation. A derived airport record that
    // read the still-missing timeline must nevertheless recompute after admission.
    private val _admittedRevision = MutableStateFlow(0L)
    val admittedRevision = _admittedRevision.asStateFlow()

    suspend fun read(
        stamp: PrivateReadRevocations,
        scopes: List<String>,
        retry: Any?,
        sameOwner: () -> Boolean,
        connected: () -> Boolean = { !OfflineMode.disconnected.value },
        fetch: suspend () -> List<VisitTimelineEntryDto>,
    ): PrivateHistoryProjection<List<VisitTimelineEntryDto>>? =
        readInternal(stamp, scopes, retry, sameOwner, connected, false, fetch)

    /** Overview consumers share the same route-owned admission; only the explicit ranking action can retry a refusal. */
    suspend fun readAutomatic(
        stamp: PrivateReadRevocations,
        refreshExisting: Boolean = false,
        connected: () -> Boolean = { !OfflineMode.disconnected.value },
        fetch: suspend () -> List<VisitTimelineEntryDto>,
    ): PrivateHistoryProjection<List<VisitTimelineEntryDto>>? =
        readInternal(stamp, listOf(OfflineReadCache.KEY_VISIT_TIMELINE), null, captureOwner(), connected, refreshExisting, fetch)

    private suspend fun readInternal(
        stamp: PrivateReadRevocations,
        scopes: List<String>,
        retry: Any?,
        sameOwner: () -> Boolean,
        connected: () -> Boolean,
        refreshExisting: Boolean,
        fetch: suspend () -> List<VisitTimelineEntryDto>,
    ): PrivateHistoryProjection<List<VisitTimelineEntryDto>>? {
        val key = OfflineReadCache.KEY_VISIT_TIMELINE
        fun ownerCurrent() = sessionCurrent() && sameOwner()
        fun current() = ownerCurrent() && scopes.all { stamp.currentFor(cache.privateReadRevocations.value, it) }
        suspend fun awaitCurrent(read: Deferred<PrivateHistoryProjection<List<VisitTimelineEntryDto>>?>): PrivateHistoryProjection<List<VisitTimelineEntryDto>>? {
            val result = read.await()
            coroutineContext.ensureActive()
            return result.takeIf { current() }
        }
        while (true) {
            coroutineContext.ensureActive()
            if (!current() || !connected()) return null
            val previous = request
            if (previous != null && !previous.isCompleted) {
                if (retry == null || requestRetry === retry) return awaitCurrent(previous)
                // An explicit new action waits for the earlier refusal to finish persisting;
                // it does not supersede that attempt or reuse its rejected response.
                previous.await()
                continue
            }
            if (retry != null && requestRetry === retry) return null
            val denied = cache.privateReadDenied(key)
            if ((denied && retry == null) || scopes.any { it != key && cache.privateReadDenied(it) }) return null
            if (!denied && !refreshExisting && (cache.load(key, ListSerializer(VisitTimelineEntryDto.serializer())) != null ||
                    cache.load(OfflineReadCache.KEY_VISITS, ListSerializer(VisitEpisodeDto.serializer())) != null)) return null

            val next = scope.async(start = CoroutineStart.LAZY) {
                if (!current() || !connected()) return@async null
                val attempt = cache.beginPrivateRead(key)
                val result = cancellableRunCatching { if (ownedFetch == null) fetch() else ownedFetch.invoke() }
                if (isAuthoritativeDenial(result.exceptionOrNull())) {
                    // A received definitive refusal is valid for this exact owner/attempt
                    // even if an unrelated flight projection changed or a waiter disappeared.
                    withContext(NonCancellable) {
                        if (ownerCurrent() && stamp.accountEpoch == cache.privateReadRevocations.value.accountEpoch &&
                            cache.currentPrivateRead(key, attempt)) {
                            cache.resolvePrivateRead(key, attempt, false, listOf(key, OfflineReadCache.KEY_VISITS))
                        }
                    }
                    return@async null
                }
                coroutineContext.ensureActive()
                if (!current() || !cache.currentPrivateRead(key, attempt)) return@async null
                val fresh = result.getOrNull() ?: return@async null
                val granted = cancellableRunCatching { cache.grantVisitTimeline(attempt, fresh, ::ownerCurrent) }.getOrDefault(false)
                coroutineContext.ensureActive()
                if (!granted || !current() || !cache.currentPrivateRead(key, attempt)) return@async null
                _admittedRevision.update { it + 1 }
                PrivateHistoryProjection(cache, stamp, fresh)
            }
            requestRetry = retry
            request = next
            next.start()
            return awaitCurrent(next)
        }
    }
}

internal enum class UnvisitedHistoryGate { LOADING, ALLOWED, DENIED, INCOMPLETE }

/** Combine controller availability, session access and persisted denial so loading never flashes incomplete and denial always fails closed. */
internal fun unvisitedHistoryGate(
    historyAvailability: FlightHistoryAvailability,
    flightHistoryAllowed: Boolean,
    flightHistoryDenied: Boolean,
): UnvisitedHistoryGate = when {
    flightHistoryDenied -> UnvisitedHistoryGate.DENIED
    historyAvailability == FlightHistoryAvailability.LOADING -> UnvisitedHistoryGate.LOADING
    !historyAvailability.hasKnownTotal -> UnvisitedHistoryGate.INCOMPLETE
    !flightHistoryAllowed -> UnvisitedHistoryGate.LOADING
    else -> UnvisitedHistoryGate.ALLOWED
}

/**
 * The largest airports the user has not visited yet. Everything comes from the on-device airport copy, the offline read
 * cache and the pending queue, so it works without a connection and a flight or visit queued offline counts at once.
 */
@Composable
internal fun UnvisitedAirportsPanel(
    catalogue: AirportOfflineCatalogue,
    readCache: OfflineReadCache,
    outbox: OfflineOutbox,
    strings: UiStrings,
    refreshKey: Any? = null,
    historyAvailability: FlightHistoryAvailability,
    flightHistoryAllowed: Boolean,
    currentSavedFlights: List<SavedFlightOption>,
    travelDataApi: TravelDataApi,
    historyAccountNamespace: String?,
    currentHistoryAccount: () -> GoogleAccount?,
    onRetryHistory: () -> Unit,
    timelineReader: UnvisitedTimelineReader,
) {
    val login = LocalStoryScope.current
    fun ownerCurrent() = login?.current() != false
    val revision by catalogue.revision.collectAsState()
    var limit by rememberSaveable(readCache) { mutableStateOf(PREVIEW_SIZE) }
    var retry by remember(timelineReader) { mutableStateOf<Any?>(null) }
    val scopes = privateAirportHistoryKeys + OfflineReadCache.KEY_FLIGHT_BRIEFING_HISTORY_SCOPE
    val privateFrame = privateHistoryFrame(readCache, scopes)
    val disconnected by OfflineMode.disconnected.collectAsState()
    val flightHistoryDenied = privateFlightProjectionKeys.any(readCache::privateReadDenied) ||
        readCache.privateReadDenied(OfflineReadCache.KEY_FLIGHT_BRIEFING_HISTORY_SCOPE) || briefingHistoryWasDenied(readCache)
    val flightGate = unvisitedHistoryGate(historyAvailability, flightHistoryAllowed, flightHistoryDenied)
    val historyGate = if (privateFrame.denied) UnvisitedHistoryGate.DENIED else flightGate
    var ranking by remember(catalogue, readCache, outbox, historyAccountNamespace, login) {
        mutableStateOf<PrivateHistoryProjection<AirportRankingSnapshot>?>(null)
    }
    var figuresLoaded by remember(catalogue, readCache, outbox, historyAccountNamespace, login) { mutableStateOf(false) }
    var hasFigures by remember(catalogue, readCache, outbox, historyAccountNamespace, login) { mutableStateOf(false) }
    val travelRevision = LocalOfflineCopyStatus.current?.worldmarkRevision
    LaunchedEffect(
        catalogue, revision, readCache, outbox, refreshKey, travelRevision, historyAvailability,
        flightHistoryAllowed, flightGate, currentSavedFlights, travelDataApi, retry,
        privateFrame.key, privateFrame.denied, disconnected, historyAccountNamespace, login, timelineReader
    ) {
        val sameOwner = captureAirportHistoryOwnerFence(historyAccountNamespace, currentHistoryAccount)
        val stamp = readCache.privateReadRevocations.value
        fun currentOwner() = ownerCurrent() && sameOwner() && scopes.all {
            stamp.currentFor(readCache.privateReadRevocations.value, it)
        }
        if (!currentOwner()) return@LaunchedEffect
        val airports = catalogue.all()
        coroutineContext.ensureActive()
        if (!currentOwner()) return@LaunchedEffect
        val figuresAvailable = airports.any { (it.annualPassengers ?: 0L) > 0L }
        hasFigures = figuresAvailable
        figuresLoaded = true
        if (!figuresAvailable || flightGate != UnvisitedHistoryGate.ALLOWED ||
            scopes.filterNot { it == OfflineReadCache.KEY_VISIT_TIMELINE }.any(readCache::privateReadDenied)) {
            ranking = null
            return@LaunchedEffect
        }
        val timelineKey = OfflineReadCache.KEY_VISIT_TIMELINE
        val timelineDenied = readCache.privateReadDenied(timelineKey)
        if (timelineDenied && (disconnected || retry == null)) {
            ranking = null
            return@LaunchedEffect
        }
        // The account-scoped controller's rows remain authoritative for READY and CACHED.
        var snapshot = loadAirportFactSnapshot(readCache, outbox, currentSavedFlights = currentSavedFlights,
            allowCachedVisits = !timelineDenied)
        coroutineContext.ensureActive()
        if (!currentOwner()) return@LaunchedEffect
        // Explicit Retry may reauthorize the rejected timeline; never publish an old cache or
        // repeatedly retry an authoritative rejection just because its generation changed.
        if (!snapshot.visitsKnown && !disconnected && !OfflineMode.disconnected.value) {
            val onlineTimeline = timelineReader.read(stamp, scopes, retry, sameOwner) {
                travelDataApi.listVisitTimeline()
            }?.visible(readCache, scopes)
            coroutineContext.ensureActive()
            if (!currentOwner()) return@LaunchedEffect
            if (readCache.privateReadDenied(timelineKey)) {
                ranking = null
                return@LaunchedEffect
            }
            // Another waiter may already have populated the cache; never keep the
            // pre-request unknown snapshot after a joined or freshly completed read.
            snapshot = loadAirportFactSnapshot(readCache, outbox, onlineTimeline, currentSavedFlights)
        }
        coroutineContext.ensureActive()
        if (!currentOwner()) return@LaunchedEffect
        val complete = snapshot.complete && hasCompleteRankingEndpoints(airports, snapshot.flights)
        val next = PrivateHistoryProjection(readCache, stamp, AirportRankingSnapshot(
            if (complete) UnvisitedAirportRanking.top(airports,
                VisitedAirports.ids(airports, snapshot.flights, snapshot.visits), UnvisitedAirportRanking.MAX_LIMIT)
            else emptyList(),
            complete,
        ))
        if (next.visible(readCache, scopes) != null) ranking = next
    }
    val visible = ranking?.takeIf { ownerCurrent() }?.visible(readCache, scopes)
    val rows = visible?.rows
    val historyKnown = visible?.complete == true
    val visibleRows = rows?.takeIf {
        figuresLoaded && hasFigures && historyGate == UnvisitedHistoryGate.ALLOWED && historyKnown
    }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().testTag("unvisited-airports"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        var showMethod by rememberSaveable { mutableStateOf(false) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(strings.text(UiTextAviation.UV_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (!visibleRows.isNullOrEmpty()) {
                    Text(strings.text(UiTextAviation.FLIGHTD_BRIEFING_PASSENGER_LABEL),
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
            IconButton(onClick = { showMethod = !showMethod }, modifier = Modifier.testTag("unvisited-method")) {
                Icon(Icons.Default.Info, strings.text(UiTextSightAchievements.DETAILS),
                    tint = if (showMethod) colors.primary else colors.onSurfaceVariant)
            }
        }
        if (showMethod) Text(strings.text(UiTextAviation.UV_INTRO), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        if (!figuresLoaded) {
            LoadingState(tag = "overview-unvisited-airports-loading")
            return@Column
        }
        if (!hasFigures) {
            Text(strings.text(UiTextAviation.UV_NO_DATA),
                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            return@Column
        }
        if (historyGate == UnvisitedHistoryGate.LOADING) {
            LoadingState(tag = "overview-unvisited-airports-loading")
            return@Column
        }
        if (historyGate != UnvisitedHistoryGate.ALLOWED) {
            Text(strings.text(UiTextAviation.UV_HISTORY_INCOMPLETE),
                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            TextButton(onClick = {
                if (ownerCurrent()) {
                    if (!readCache.privateReadDenied(OfflineReadCache.KEY_VISIT_TIMELINE) || flightGate != UnvisitedHistoryGate.ALLOWED)
                        onRetryHistory()
                    retry = Any()
                }
            }, modifier = Modifier.testTag("unvisited-history-retry")) {
                Text(strings.text(UiText.STATE_RETRY))
            }
            return@Column
        }
        if (rows == null) {
            LoadingState(tag = "overview-unvisited-airports-loading")
            return@Column
        }
        if (!historyKnown) {
            Text(strings.text(UiTextAviation.UV_HISTORY_INCOMPLETE),
                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            TextButton(onClick = { if (ownerCurrent()) { onRetryHistory(); retry = Any() } }, modifier = Modifier.testTag("unvisited-history-retry")) {
                Text(strings.text(UiText.STATE_RETRY))
            }
            return@Column
        }
        if (rows.isEmpty()) {
            Text(strings.text(UiTextAviation.UV_ALL_VISITED),
                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            return@Column
        }
        var selection by remember(readCache, privateFrame.key, rows, login) { mutableStateOf<AirportSnapshotEntryDto?>(null) }
        selection?.let { airport ->
            AirportChipDialog(airport.iataCode, mapOf(airport.iataCode to airport), strings) { selection = null }
        }
        if (limit > PREVIEW_SIZE) {
            TextButton(onClick = { limit = PREVIEW_SIZE }, modifier = Modifier.testTag("unvisited-collapse")) {
                Text(strings.text(UiTextWorld.OVERVIEW_FLAGS_SHOW_LESS))
            }
        }
        val peak = requireNotNull(rows.first().annualPassengers)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            val gallery = maxWidth >= 768.dp * scale
            val stacked = maxWidth < 304.dp * scale
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val columns = if (gallery) PREVIEW_SIZE else 1
                rows.take(limit).chunked(columns).forEachIndexed { line, group ->
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        group.forEachIndexed { offset, airport ->
                            RankedAirport(
                                airport, line * columns + offset + 1, peak, gallery || stacked,
                                Modifier.weight(1f).fillMaxHeight()
                            ) { if (ownerCurrent() && ranking?.visible(readCache, scopes)?.rows?.contains(airport) == true) selection = airport }
                        }
                        repeat(columns - group.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        if (rows.size > PREVIEW_SIZE) {
            val next = when {
                limit >= rows.size -> PREVIEW_SIZE
                limit == PREVIEW_SIZE -> minOf(rows.size, UnvisitedAirportRanking.DEFAULT_LIMIT)
                else -> rows.size
            }
            TextButton(onClick = { limit = next }, modifier = Modifier.align(Alignment.CenterHorizontally).testTag("unvisited-toggle")) {
                Text(if (next == PREVIEW_SIZE) strings.text(UiTextWorld.OVERVIEW_FLAGS_SHOW_LESS)
                    else strings.text(UiTextAviation.UV_SHOW_TOP, next))
            }
        }
    }
}

private const val PREVIEW_SIZE = 3

@Composable
private fun RankedAirport(
    airport: AirportSnapshotEntryDto,
    rank: Int,
    peak: Long,
    stacked: Boolean,
    modifier: Modifier,
    onOpen: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val passengers = requireNotNull(airport.annualPassengers)
    val accent = if (rank == 1) colors.tertiary else colors.primary
    Surface(
        onClick = onOpen, modifier = modifier.testTag("unvisited-rank-$rank"),
        shape = RoundedCornerShape(16.dp), color = colors.surfaceContainer
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(rank.toString().padStart(2, '0'), style = type.labelLarge, color = accent)
                Text(airport.iataCode, style = type.titleLarge, fontWeight = FontWeight.Bold,
                    modifier = Modifier.background(accent.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp), color = accent)
                if (stacked) Spacer(Modifier.weight(1f))
                else AirportLocation(airport, Modifier.weight(1f))
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
            }
            if (stacked) AirportLocation(airport, Modifier.fillMaxWidth())
            Spacer(Modifier.weight(1f))
            Text(groupDigits(passengers) + (airport.passengersYear?.let { "  ·  $it" } ?: ""),
                style = type.titleSmall, fontWeight = FontWeight.SemiBold)
            if (airport.displayRarity().explanation?.name.isEstimatedRarityExplanation()) AirportEstimateLabel()
            Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)).background(colors.surfaceContainerHighest)) {
                Box(Modifier.fillMaxWidth(passengers.toFloat() / peak).fillMaxHeight().background(accent))
            }
        }
    }
}

@Composable
private fun AirportLocation(airport: AirportSnapshotEntryDto, modifier: Modifier) {
    Column(modifier) {
        Text(airport.cityName?.takeIf { it.isNotBlank() } ?: airport.name, style = MaterialTheme.typography.titleSmall)
        airport.countryName?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Airports the user counts as visited: synced and still-queued completed flights plus airport visits (never city/country visits). */
internal suspend fun loadVisitedAirportIds(airports: List<AirportSnapshotEntryDto>, readCache: OfflineReadCache, outbox: OfflineOutbox): Set<String> {
    val (flights, visits) = loadAirportFacts(readCache, outbox)
    return VisitedAirports.ids(airports, flights, visits)
}

/** The personal take-off / stay / transit / ground counters per airport, from the same sources as [loadVisitedAirportIds]. */
internal suspend fun loadAirportCounters(airports: List<AirportSnapshotEntryDto>, readCache: OfflineReadCache, outbox: OfflineOutbox): Map<String, AirportCounters> {
    val (flights, visits) = loadAirportFacts(readCache, outbox)
    return AirportCollection.counters(airports, flights, visits)
}

/** A lazy result is valid only for the authenticated session that started it, not just its subject. */
internal fun captureAirportHistoryOwnerFence(expectedSubject: String?, currentAccount: () -> GoogleAccount?): () -> Boolean {
    if (expectedSubject == null) return { true } // unauthenticated local/preview account
    val captured = currentAccount()
    return { captured?.subject == expectedSubject && currentAccount() === captured }
}

internal data class AirportRankingSnapshot(
    val rows: List<AirportSnapshotEntryDto>,
    val complete: Boolean,
)

/** Check coverage against the same catalogue used by VisitedAirports.ids and the ranking. */
internal fun hasCompleteRankingEndpoints(airports: List<AirportSnapshotEntryDto>, flights: List<FlightEndpoints>): Boolean {
    val byCode = airports.groupBy { it.iataCode.uppercase() }
    fun resolved(raw: String?): Boolean {
        val code = raw?.trim()?.uppercase()?.takeIf { it.isNotEmpty() } ?: return false
        val matches = byCode[code].orEmpty()
        val alias = AirportIataAliases.target(code)
        // VisitedAirports excludes every exact match for a reused code. A valid IATA
        // absent from this snapshot cannot be a candidate in this ranking either.
        if (alias == null) return matches.isNotEmpty() || (code.length == 3 && code.all { it in 'A'..'Z' })
        val canonical = airports.singleOrNull { alias.matches(it.iataCode, it.icaoCode, it.lifecycleStatus) } ?: return false
        // An approved commercial alias cannot override a conflicting exact code.
        return matches.all { it.geoEntityId == canonical.geoEntityId } &&
            byCode[canonical.iataCode].orEmpty().all { it.geoEntityId == canonical.geoEntityId }
    }
    return flights.filter { it.status == "COMPLETED" || it.status == "DIVERTED" }.all {
        resolved(it.originIata) && resolved(if (it.status == "DIVERTED") it.actualDestinationIata
            else it.actualDestinationIata ?: it.destinationIata)
    }
}

internal data class AirportFactSnapshot(
    val flights: List<FlightEndpoints>,
    val visits: List<String>,
    val timedKnown: Boolean,
    val historicalKnown: Boolean,
    val visitsKnown: Boolean,
    val pendingRestoresKnown: Boolean = true,
) {
    val complete: Boolean get() = timedKnown && historicalKnown && visitsKnown && pendingRestoresKnown
}

internal suspend fun loadAirportFacts(readCache: OfflineReadCache, outbox: OfflineOutbox): Pair<List<FlightEndpoints>, List<String>> =
    loadAirportFactSnapshot(readCache, outbox).let { it.flights to it.visits }

internal suspend fun loadAirportFactSnapshot(
    readCache: OfflineReadCache, outbox: OfflineOutbox,
    onlineTimeline: List<VisitTimelineEntryDto>? = null,
    currentSavedFlights: List<SavedFlightOption>? = null,
    allowCachedVisits: Boolean = true,
): AirportFactSnapshot {
    val flights = if (currentSavedFlights == null) readCache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer())) else null
    val dateOnly = if (currentSavedFlights == null) readCache.load(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer())) else null
    val visitsAuthorized = !readCache.privateReadDenied(OfflineReadCache.KEY_VISIT_TIMELINE)
    val timeline = if (!visitsAuthorized) null else onlineTimeline
        ?: if (allowCachedVisits) readCache.load(OfflineReadCache.KEY_VISIT_TIMELINE, ListSerializer(VisitTimelineEntryDto.serializer())) else null
    val legacy = if (visitsAuthorized && allowCachedVisits && timeline == null)
        readCache.load(OfflineReadCache.KEY_VISITS, ListSerializer(VisitEpisodeDto.serializer())) else null
    val pending = outbox.pending()
    val visits = airportVisitFacts(timeline, legacy, pending)
    val activityIds = (currentSavedFlights?.map { it.id } ?: (flights.orEmpty().map { it.id } + dateOnly.orEmpty().map { it.id })) +
        (timeline?.map { it.activityId } ?: legacy.orEmpty().map { it.activityId })
    val active = projectableAirportMutations(pending)
    val queuedIds = active.filter { it.mutationType == "VISIT_CREATE" || it.mutationType == "FLIGHT_MANUAL_CREATE" }
        .map { it.clientMutationId }
    val restoresKnown = (activityIds + queuedIds).toSet().containsAll(airportActivityChanges(active).restored)
    val projectedFlights = if (currentSavedFlights != null) airportFlightFactsFromSaved(currentSavedFlights, pending)
        else airportFlightFacts(flights.orEmpty(), dateOnly.orEmpty(), pending)
    return AirportFactSnapshot(projectedFlights, visits, currentSavedFlights != null || flights != null,
        currentSavedFlights != null || dateOnly != null, timeline != null || legacy != null, restoresKnown)
}

internal fun projectableAirportMutations(pending: List<PendingMutation>): List<PendingMutation> {
    val blocked = pending.filter { it.state == MutationState.CONFLICT }.map(::streamOf).toSet()
    return pending.filter { streamOf(it) !in blocked }
}

/** Remove an activity only while its final queued deletion is active; a restore re-exposes known evidence. */
private data class AirportActivityChanges(val removed: Set<String>, val restored: Set<String>)

private fun airportActivityChanges(active: List<PendingMutation>): AirportActivityChanges {
    val removed = mutableSetOf<String>()
    val restored = mutableSetOf<String>()
    for (mutation in active) {
        val key = when (mutation.mutationType) {
            "ACTIVITY_SOFT_DELETE" -> "activitySoftDelete"
            "ACTIVITY_RESTORE" -> "activityRestore"
            else -> continue
        }
        val id = runCatching {
            Json.parseToJsonElement(mutation.payloadJson).jsonObject[key]?.jsonObject
                ?.get("activityId")?.jsonPrimitive?.content
        }.getOrNull() ?: continue
        if (key == "activitySoftDelete") {
            removed += id
            restored -= id
        } else {
            removed -= id
            restored += id
        }
    }
    return AirportActivityChanges(removed, restored)
}

internal fun airportVisitFacts(
    timeline: List<VisitTimelineEntryDto>?,
    legacy: List<VisitEpisodeDto>?,
    pending: List<PendingMutation>,
): List<String> {
    val active = projectableAirportMutations(pending)
    val removed = airportActivityChanges(active).removed
    val visits = timeline?.filter { it.eventType == "VISIT" && it.source != "DERIVED_PROPAGATION" && it.activityId !in removed }
        ?.map { it.geoEntityId }
        ?: legacy?.filter { it.source != "DERIVED_PROPAGATION" && it.activityId !in removed }?.map { it.geoEntityId }
    val queuedVisits = active.filter { it.mutationType == "VISIT_CREATE" && it.clientMutationId !in removed }
        .mapNotNull { runCatching { Json.decodeFromString<VisitCreateOfflinePayload>(it.payloadJson).visit.geoEntityId }.getOrNull() }
    return visits.orEmpty() + queuedVisits
}

private data class AirportFlightRow(val id: String, val version: Long, val historical: Boolean, val endpoints: FlightEndpoints)

/** Cache callers still use DTOs; both sources share one version-aware projector. */
internal fun airportFlightFacts(
    flights: List<FlightActivityDto>,
    dateOnly: List<DateOnlyFlightDto>,
    pending: List<PendingMutation>,
): List<FlightEndpoints> = projectAirportFlightRows(
    flights.map { f ->
        AirportFlightRow(f.id, f.rowVersion, false, FlightEndpoints(
            f.status, f.flight.originIata, f.flight.destinationIata, f.actualDestinationIata,
            departureUtcMillis = parseInstantMillis((f.actualDeparture ?: f.flight.scheduledDeparture).instantUtc),
            arrivalUtcMillis = parseInstantMillis((f.actualArrival ?: f.flight.scheduledArrival).instantUtc),
        ))
    } + dateOnly.map { f ->
        AirportFlightRow(f.id, f.rowVersion, true, FlightEndpoints(f.status, f.originIata, f.destinationIata, f.actualDestinationIata))
    }, pending,
)

/** Use the controller's current account-scoped rows rather than a potentially stale disk generation. */
internal fun airportFlightFactsFromSaved(saved: List<SavedFlightOption>, pending: List<PendingMutation>): List<FlightEndpoints> {
    fun actualMillis(local: String?, offset: String?, scheduled: String?): Long? =
        if (local == null) scheduled?.let(::parseInstantMillis)
        else runCatching { LocalDateTime.parse(local).toInstant(UtcOffset.parse(requireNotNull(offset))).toEpochMilliseconds() }.getOrNull()
    val rows = saved.map { f ->
        AirportFlightRow(f.id, f.rowVersion, f.dateOnly, FlightEndpoints(
            f.status, f.originIata.orEmpty(), f.destinationIata.orEmpty(), f.actualDestinationIata,
            departureUtcMillis = if (f.dateOnly) null else actualMillis(f.actualDepartureLocal, f.actualDepartureOffset, f.scheduledDepartureInstant),
            arrivalUtcMillis = if (f.dateOnly) null else actualMillis(f.actualArrivalLocal, f.actualArrivalOffset, f.scheduledArrivalInstant),
        ))
    }
    return projectAirportFlightRows(rows, pending)
}

/** Replaces cached flight facts rather than counting a queued correction as a second flight. */
private fun projectAirportFlightRows(rows: List<AirportFlightRow>, pending: List<PendingMutation>): List<FlightEndpoints> {
    val active = projectableAirportMutations(pending)
    val removed = airportActivityChanges(active).removed
    val winners = mutableMapOf<String, AirportFlightRow>()
    for (row in rows) {
        if (row.id in removed) continue
        val prev = winners[row.id]
        // A newer historical row replaces timed cache data; on a tie, retain exact instants.
        if (prev != null && (prev.version > row.version ||
                (prev.version == row.version && (!prev.historical || row.historical)))) continue
        winners[row.id] = row
    }
    val byId = winners.mapValues { it.value.endpoints }.toMutableMap()
    // Timed completion/cancellation is never projected over a winning untimed record.
    val versions = winners.filterValues { !it.historical }.mapValues { it.value.version }.toMutableMap()
    applyAirportCorrections(active, byId, versions)
    val queuedFlights = queuedManualFlights(active.filterNot { it.clientMutationId in removed })
        .map { FlightEndpoints(it.status, it.originIata, it.destinationIata) }
    return byId.values.toList() + queuedFlights
}

internal fun queuedManualFlights(active: List<PendingMutation>): List<ManualFlightDto> =
    active.filter { it.mutationType == "FLIGHT_MANUAL_CREATE" }
        .mapNotNull { runCatching { Json.decodeFromString<ManualFlightOfflinePayload>(it.payloadJson).manualFlight }.getOrNull() }

/** Share optimistic endpoint validation with the ledger, including the corrected local departure year. */
internal fun applyAirportCorrections(
    active: List<PendingMutation>,
    byId: MutableMap<String, FlightEndpoints>,
    versions: MutableMap<String, Long>,
    onDeparture: (String, String) -> Unit = { _, _ -> },
) {
    fun FlightMomentInputDto.millis(): Long? =
        runCatching { LocalDateTime.parse(localDateTime).toInstant(UtcOffset.parse(utcOffset)).toEpochMilliseconds() }.getOrNull()
    for (mutation in active.filter { it.mutationType == "FLIGHT_MANUAL_CORRECTION" }) {
        val payload = runCatching { Json.decodeFromString<FlightCorrectionSyncPayload>(mutation.payloadJson) }.getOrNull() ?: continue
        val current = byId[payload.flightId] ?: continue
        val correction = payload.flightCorrection
        if (versions[payload.flightId] != correction.expectedVersion) continue
        val status = correction.status ?: current.status
        // Match the server's terminal-state and paired-actual-time contract. A rejected
        // or stale optimistic command must not award airport visits.
        if (status != current.status && current.status in setOf("COMPLETED", "DIVERTED", "CANCELLED")) continue
        if ((correction.actualDeparture == null) != (correction.actualArrival == null)) continue
        val departure = correction.actualDeparture?.millis()
        val arrival = correction.actualArrival?.millis()
        if ((correction.actualDeparture != null && departure == null) || (correction.actualArrival != null && arrival == null)) continue
        if (departure != null && arrival != null && (departure >= arrival || status !in setOf("COMPLETED", "DIVERTED"))) continue
        if (status == "DIVERTED" && (correction.actualDestinationIata ?: current.actualDestinationIata).let { it.isNullOrBlank() || it.equals(current.destinationIata, ignoreCase = true) }) continue
        if (status != "DIVERTED" && correction.actualDestinationIata != null) continue
        byId[payload.flightId] = current.copy(
            status = status,
            actualDestinationIata = if (status == "DIVERTED") correction.actualDestinationIata ?: current.actualDestinationIata else null,
            departureUtcMillis = departure ?: current.departureUtcMillis,
            arrivalUtcMillis = arrival ?: current.arrivalUtcMillis
        )
        versions[payload.flightId] = correction.expectedVersion + 1
        correction.actualDeparture?.let { onDeparture(payload.flightId, it.localDateTime) }
    }
}

internal fun groupDigits(value: Long): String = value.toString().reversed().chunked(3).joinToString(" ").reversed()
