package io.tripventory.compose.timeline

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import io.tripventory.compose.story.LocalStoryScope
import io.tripventory.compose.AccessTokenProvider
import io.tripventory.compose.OfflineMode
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TripFlagRow
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.isRetryableForOffline
import io.tripventory.compose.UiTextWorld
import io.tripventory.shared.api.OnThisDayEntryDto
import io.tripventory.shared.api.OnThisDayPageDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.time.Clock

/** A bounded, private memory preview. Empty successful responses stay hidden. */
@Composable
fun OnThisDaySection(api: LogbookApi, readCache: OfflineReadCache? = null, onOpen: ((AppRoute) -> Unit)? = null) {
    OnThisDaySection(api, readCache, onOpen, remember { LogbookMemoryNavigation() })
}

@Composable
internal fun OnThisDaySection(
    api: LogbookApi, readCache: OfflineReadCache?, onOpen: ((AppRoute) -> Unit)?, memory: LogbookMemoryNavigation,
    refreshKey: Int = 0, refreshCurrent: () -> Int = { refreshKey }, showIndependentFailure: Boolean = true, featured: Boolean = false
) {
    var today by remember { mutableStateOf(Clock.System.todayIn(TimeZone.currentSystemDefault()).toString()) }
    LaunchedEffect(Unit) {
        while (true) {
            today = Clock.System.todayIn(TimeZone.currentSystemDefault()).toString()
            delay(15_000)
        }
    }
    // Cancel old requests and reset state on date, API or account-cache changes.
    val owner = LocalStoryScope.current
    key(today, api, readCache, owner) {
        AnniversaryContent(api, today, readCache, onOpen, memory, refreshKey, refreshCurrent, showIndependentFailure, featured)
    }
}

private const val PAGE_SIZE = 8

@Composable
private fun AnniversaryContent(
    api: LogbookApi, today: String, readCache: OfflineReadCache?, onOpen: ((AppRoute) -> Unit)?,
    memory: LogbookMemoryNavigation, refreshKey: Int, refreshCurrent: () -> Int, showIndependentFailure: Boolean, featured: Boolean
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val owner = LocalStoryScope.current
    val ownerAlive = remember { kotlinx.coroutines.flow.MutableStateFlow(true) }
    DisposableEffect(Unit) { onDispose { ownerAlive.value = false } }
    val accountEpoch = remember { readCache?.privateReadRevocations?.value?.accountEpoch }
    fun ownerCurrent() = owner?.current() != false && readCache?.privateReadRevocations?.value?.accountEpoch == accountEpoch
    fun dateCurrent() = Clock.System.todayIn(TimeZone.currentSystemDefault()).toString() == today
    val observedStamp = readCache?.privateReadRevocations?.collectAsState()?.value
    val observedDenials = readCache?.privateReadDenials?.collectAsState()?.value.orEmpty()
    val reader = LocalOnThisDayReader.current ?: remember(readCache, owner) { readCache?.let { OnThisDayReader(it, scope) } }
    var attempt by remember { mutableStateOf(0) }
    var consumedAttempt by remember { mutableStateOf(0) }
    fun requestIdentity() = refreshCurrent() to attempt
    var stateRequest by remember { mutableStateOf(requestIdentity()) }
    var stateStamp by remember { mutableStateOf(memory.memoryStamp) }
    var state by remember {
        mutableStateOf(memory.memories.takeIf { memory.memoryDate == today && ownerCurrent() &&
            onThisDayVisible(readCache, stateStamp) } ?: OnThisDayState())
    }
    fun visibleNow() = stateRequest == requestIdentity() && ownerAlive.value && ownerCurrent() && dateCurrent() && onThisDayVisible(readCache, stateStamp)
    val authorized = observedDenials.none { it in onThisDaySourceScopes || it == OfflineReadCache.KEY_ON_THIS_DAY } &&
        (observedStamp == null || stateStamp?.let { stamp -> (onThisDaySourceScopes + OfflineReadCache.KEY_ON_THIS_DAY).all { stamp.currentFor(observedStamp, it) } } == true) && visibleNow()
    val shownState = if (authorized) state else OnThisDayState()
    LaunchedEffect(state, stateStamp, authorized) {
        memory.memoryDate = today
        val live = authorized && visibleNow()
        memory.memories = if (live) shownState else OnThisDayState()
        memory.memoryStamp = if (live) stateStamp else null
    }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var cached by remember { mutableStateOf(false) }

    fun sourceCurrent(stamp: io.tripventory.shared.offline.PrivateReadRevocations?) =
        ownerAlive.value && ownerCurrent() && dateCurrent() && onThisDaySourceCurrent(readCache, stamp)

    suspend fun readPage(cursor: String?, limit: Int, explicit: Boolean, stamp: io.tripventory.shared.offline.PrivateReadRevocations?, request: Pair<Int, Int>): OnThisDayPageDto {
        fun current() = requestIdentity() == request && sourceCurrent(stamp)
        // The account-scoped transport must recheck the presentation after a suspended token/retry.
        val bound = if (owner == null) api else {
            val tokens = object : AccessTokenProvider {
                override suspend fun accessTokenOrNull(): String? {
                    if (!current()) throw CancellationException("Anniversary request retired")
                    if (OfflineMode.disconnected.value) throw kotlinx.io.IOException("Browser offline")
                    return owner.tokens.accessTokenOrNull().also {
                        if (!current()) throw CancellationException("Anniversary request retired")
                        if (OfflineMode.disconnected.value) throw kotlinx.io.IOException("Browser offline")
                    }
                }
                override suspend fun refreshAccessTokenAfterUnauthorized(failedToken: String?): String? {
                    if (!current()) throw CancellationException("Anniversary request retired")
                    if (OfflineMode.disconnected.value) throw kotlinx.io.IOException("Browser offline")
                    return owner.tokens.refreshAccessTokenAfterUnauthorized(failedToken).also {
                        if (!current()) throw CancellationException("Anniversary request retired")
                        if (OfflineMode.disconnected.value) throw kotlinx.io.IOException("Browser offline")
                    }
                }
            }
            (api as? KtorLogbookApi)?.forMarginNote(owner, tokens) ?: throw CancellationException("Anniversary login unavailable")
        }
        val fetch: suspend () -> OnThisDayPageDto = { bound.onThisDay(today, cursor, limit) }
        return reader?.read(today, cursor == null, persistFirstPage = cursor == null, explicitRetry = explicit,
            ownerCurrent = ::ownerCurrent, sourceCurrent = ::current, fetch = fetch) ?: fetch()
    }

    val sourceKey = observedStamp?.let { stamp ->
        listOf(stamp.accountEpoch, onThisDaySourceScopes.map { stamp.scopes[it] }, observedDenials.filter { it in onThisDaySourceScopes })
    }
    LaunchedEffect(attempt, refreshKey, sourceKey) {
        val stamp = readCache?.privateReadRevocations?.value
        val request = refreshKey to attempt
        fun current() = requestIdentity() == request && sourceCurrent(stamp)
        if (!current()) { if (requestIdentity() == request) busy = false; return@LaunchedEffect }
        val explicit = attempt != consumedAttempt
        consumedAttempt = attempt
        if (readCache?.privateReadDenied(OfflineReadCache.KEY_ON_THIS_DAY) == true && !explicit) {
            state = OnThisDayState(); cached = false; failed = true; busy = false
            return@LaunchedEffect
        }
        busy = true
        failed = false
        try {
            // Retain only the prior layout preference on a same-source refresh, not its visible evidence.
            val previousLayout = state.takeIf { onThisDayVisible(readCache, stateStamp) }
            val page = readPage(null, maxOf(PAGE_SIZE, (previousLayout?.entries?.size ?: 0).coerceAtMost(100)), explicit, stamp, request)
            currentCoroutineContext().ensureActive()
            if (!current()) return@LaunchedEffect
            if (page.date == today) {
                stateStamp = readCache?.privateReadRevocations?.value
                stateRequest = request
                state = OnThisDayState(expanded = previousLayout?.expanded == true).withPage(page, append = false)
                cached = false
            } else failed = true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (!current()) return@LaunchedEffect
            val offline = isRetryableForOffline(failure) && failure !is UnsupportedOperationException &&
                onThisDayVisible(readCache, stamp)
            val saved = if (offline) readCache?.load(OfflineReadCache.KEY_ON_THIS_DAY, OnThisDayPageDto.serializer())?.takeIf { it.date == today } else null
            val local = if (saved != null && saved.nextCursor == null) saved
                else if (offline && readCache != null) offlineAnniversaries(readCache, today) ?: saved?.copy(nextCursor = null) else null
            if (local != null && current() && onThisDayVisible(readCache, stamp)) {
                stateStamp = stamp
                stateRequest = request
                state = OnThisDayState(expanded = shownState.expanded).withPage(local, append = false)
                cached = true
            } else { state = OnThisDayState(); cached = false }
            failed = true
        } finally { if (requestIdentity() == request && sourceCurrent(stamp)) busy = false }
    }
    val showFailure = failed || OfflineReadCache.KEY_ON_THIS_DAY in observedDenials
    if (!shownState.visible && (!showFailure || !showIndependentFailure)) return

    Card(
        modifier = Modifier.fillMaxWidth().testTag("logbook-on-this-day"),
        colors = CardDefaults.cardColors(containerColor = if (featured) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer),
        border = if (featured) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = .28f)) else null
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.DateRange, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f)) {
                    Text(strings.text(UiTextWorld.LOGBOOK_TODAY_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(strings.date(today), style = MaterialTheme.typography.labelMedium)
                }
            }
            if (cached && authorized) Text(strings.text(UiTextWorld.LOGBOOK_TODAY_CACHED), style = MaterialTheme.typography.bodySmall)
            if (shownState.expanded) {
                LazyColumn(
                    state = memory.memoriesScroll,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp).testTag("logbook-on-this-day-expanded"),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(shownState.shown, key = { it.activityId }) { entry ->
                        val route = memoryRoute(entry)
                        OnThisDayRow(entry, if (onOpen != null && route != null) ({ if (visibleNow()) onOpen(route) }) else null, featured)
                    }
                }
            } else {
                shownState.shown.forEach { entry ->
                    key(entry.activityId) {
                        val route = memoryRoute(entry)
                        OnThisDayRow(entry, if (onOpen != null && route != null) ({ if (visibleNow()) onOpen(route) }) else null, featured)
                    }
                }
            }
            if (shownState.canExpand) {
                TextButton(onClick = { if (visibleNow()) { focus.clearFocus(force = true); if (visibleNow()) state = shownState.expand() } }, modifier = Modifier.testTag("logbook-on-this-day-more")) {
                    Text(strings.text(UiTextWorld.LOGBOOK_TODAY_MORE))
                }
            }
            if (shownState.canLoadMore && !cached) {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        if (!visibleNow()) return@TextButton
                        val cursor = shownState.nextCursor ?: return@TextButton
                        val stamp = readCache?.privateReadRevocations?.value
                        val request = requestIdentity()
                        busy = true
                        failed = false
                        scope.launch {
                            try {
                                val page = readPage(cursor, PAGE_SIZE, false, stamp, request)
                                currentCoroutineContext().ensureActive()
                                if (requestIdentity() == request && sourceCurrent(stamp) && visibleNow() && page.date == today && state.nextCursor == cursor) {
                                    stateStamp = readCache?.privateReadRevocations?.value
                                    state = state.withPage(page, append = true)
                                }
                                else if (requestIdentity() == request) failed = true
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                if (requestIdentity() != request || !sourceCurrent(stamp)) return@launch
                                if (failure is ApiCallException && failure.statusCode in setOf(401, 403)) {
                                    state = OnThisDayState()
                                    cached = false
                                }
                                failed = true
                            } finally {
                                if (requestIdentity() == request && sourceCurrent(stamp)) busy = false
                            }
                        }
                    },
                    modifier = Modifier.testTag("logbook-on-this-day-load-more")
                ) { Text(strings.text(UiTextWorld.LOGBOOK_LOAD_MORE)) }
            }
            if (shownState.expanded) {
                TextButton(onClick = { if (visibleNow()) { focus.clearFocus(force = true); if (visibleNow()) state = shownState.collapse() } }, modifier = Modifier.testTag("logbook-on-this-day-less")) { Text(strings.text(UiTextWorld.LOGBOOK_TODAY_LESS)) }
            }
            if (showFailure && showIndependentFailure) {
                Text(strings.text(UiTextWorld.LOGBOOK_TODAY_FAILED), style = MaterialTheme.typography.bodySmall)
                if (!shownState.canLoadMore || cached) {
                    TextButton(enabled = !busy, onClick = { if (ownerAlive.value && ownerCurrent() && dateCurrent()) { focus.clearFocus(force = true); if (ownerAlive.value && ownerCurrent() && dateCurrent()) attempt++ } }, modifier = Modifier.testTag("logbook-on-this-day-retry")) {
                        Text(strings.text(UiTextWorld.LOGBOOK_TODAY_RETRY))
                    }
                }
            }
        }
    }
}

@Composable
private fun OnThisDayRow(entry: OnThisDayEntryDto, onOpen: (() -> Unit)?, featured: Boolean) {
    val strings = LocalUiStrings.current
    val kind = strings.text(when (entry.kind) {
        "FLIGHT" -> UiTextWorld.LOGBOOK_KIND_FLIGHT
        "TRIP" -> UiTextWorld.LOGBOOK_KIND_TRIP
        else -> UiTextWorld.LOGBOOK_KIND_VISIT
    })
    val content: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.width(52.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (entry.kind == "VISIT" && (entry.artKey != null || entry.categoryCode != null)) {
                    PlaceArt(entry.artKey, CollectibleCategory.fromPlaceCode(entry.categoryCode), InkState.INKED, 40.dp, reducedMotion = true)
                } else {
                    Icon(when (entry.kind) {
                        "FLIGHT" -> StatIcons.FlightTakeoff
                        "TRIP" -> StatIcons.Navigation
                        else -> StatIcons.Place
                    }, contentDescription = null, modifier = Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
                }
                Text(entry.occurredOn.substringBefore('-'), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(strings.text(yearsAgoKey(entry.yearsAgo), entry.yearsAgo), style = MaterialTheme.typography.labelMedium)
                if (featured && entry.kind == "FLIGHT") LogbookFlightRoute(entry.title)
                else Text(entry.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(listOfNotNull(kind, entry.subtitle?.takeIf { it.isNotBlank() }).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                if (entry.countryFlags.isNotEmpty()) TripFlagRow(entry.countryFlags.take(3))
                if (entry.echoes.isNotEmpty()) {
                    val groups = entry.echoes.groupBy { it.sharedAirports }
                    for ((airports, echoes) in groups) {
                        val years = echoes.map { it.occurredOn.substringBefore('-') }.distinct().joinToString(", ")
                        val wording = when {
                            entry.kind == "FLIGHT" && airports != null -> strings.text(UiTextWorld.LOGBOOK_TODAY_AIRPORT_ECHO, airports, years)
                            entry.kind == "VISIT" -> strings.text(UiTextWorld.LOGBOOK_TODAY_VISIT_ECHO, years)
                            else -> strings.text(UiTextWorld.LOGBOOK_TODAY_ECHO, echoes.first().title, strings.text(yearsAgoKey(echoes.first().yearsAgo), echoes.first().yearsAgo))
                        }
                        Text(wording, style = MaterialTheme.typography.labelMedium, modifier = Modifier.testTag("logbook-on-this-day-echo"))
                    }
                    if (entry.echoCount > entry.echoes.size) Text(
                        strings.text(UiTextWorld.LOGBOOK_TODAY_ECHO_REMAINING, entry.echoCount - entry.echoes.size),
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
            if (onOpen != null) Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
        }
    }
    val modifier = Modifier.fillMaxWidth().testTag("logbook-on-this-day-entry")
    val colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    if (onOpen == null) Card(modifier, colors = colors) { content() }
    else Card(onClick = onOpen, modifier = modifier, colors = colors) { content() }
}

internal fun memoryRoute(entry: OnThisDayEntryDto): AppRoute? = when (entry.kind) {
    "FLIGHT" -> AppRoute.FlightDetail(entry.targetId ?: entry.activityId)
    "TRIP" -> entry.targetId?.let { AppRoute.RoadTripDetail(it) }
    "VISIT" -> (entry.geoEntityId ?: entry.targetId)?.let { AppRoute.EntityCard(it) }
    else -> null
}
