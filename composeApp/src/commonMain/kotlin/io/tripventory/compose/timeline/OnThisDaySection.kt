package io.tripventory.compose.timeline

import androidx.compose.runtime.collectAsState
import io.tripventory.compose.OfflineMode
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
    refreshKey: Int = 0, showIndependentFailure: Boolean = true, featured: Boolean = false
) {
    var today by remember { mutableStateOf(Clock.System.todayIn(TimeZone.currentSystemDefault()).toString()) }
    LaunchedEffect(Unit) {
        while (true) {
            today = Clock.System.todayIn(TimeZone.currentSystemDefault()).toString()
            delay(15_000)
        }
    }
    // Cancel old requests and reset state on date, API or account-cache changes.
    key(today, api, readCache) {
        AnniversaryContent(api, today, readCache, onOpen, memory, refreshKey, showIndependentFailure, featured)
    }
}

private const val PAGE_SIZE = 8

@Composable
private fun AnniversaryContent(
    api: LogbookApi, today: String, readCache: OfflineReadCache?, onOpen: ((AppRoute) -> Unit)?,
    memory: LogbookMemoryNavigation, refreshKey: Int, showIndependentFailure: Boolean, featured: Boolean
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var state by remember { mutableStateOf(if (memory.memoryDate == today) memory.memories else OnThisDayState()) }
    LaunchedEffect(state) { memory.memoryDate = today; memory.memories = state }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var cached by remember { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }

    LaunchedEffect(attempt, refreshKey) {
        busy = true
        failed = false
        try {
            val page = api.onThisDay(today, limit = maxOf(PAGE_SIZE, state.entries.size.coerceAtMost(100)))
            if (page.date == today) {
                state = OnThisDayState(expanded = state.expanded).withPage(page, append = false)
                readCache?.save(OfflineReadCache.KEY_ON_THIS_DAY, OnThisDayPageDto.serializer(), page)
                cached = false
            } else {
                failed = true
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (failure is ApiCallException && failure.statusCode in setOf(401, 403)) {
                readCache?.remove(OfflineReadCache.KEY_ON_THIS_DAY)
                state = OnThisDayState()
                cached = false
            }
            val offline = isRetryableForOffline(failure) && failure !is UnsupportedOperationException
            val saved = if (offline) readCache?.load(OfflineReadCache.KEY_ON_THIS_DAY, OnThisDayPageDto.serializer())?.takeIf { it.date == today } else null
            // A saved first page that had more results is incomplete: prefer the full list derived from the local caches.
            val local = if (saved != null && saved.nextCursor == null) saved
                else if (offline && readCache != null) offlineAnniversaries(readCache, today) ?: saved?.copy(nextCursor = null) else null
            if (local != null) {
                state = OnThisDayState(expanded = state.expanded).withPage(local, append = false)
                cached = true
            } else {
                state = OnThisDayState()
                cached = false
            }
            failed = true
        } finally {
            busy = false
        }
    }
    // Cached memories stay visible, but the timeline owns the first-page retry until it has loaded.
    // Offline the banner explains the failed refresh, and a retry has nothing to reach.
    val showFailure = failed && showIndependentFailure && !OfflineMode.disconnected.collectAsState().value
    if (!state.visible && !showFailure) return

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
            if (cached) Text(strings.text(UiTextWorld.LOGBOOK_TODAY_CACHED), style = MaterialTheme.typography.bodySmall)
            if (state.expanded) {
                LazyColumn(
                    state = memory.memoriesScroll,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp).testTag("logbook-on-this-day-expanded"),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(state.shown, key = { it.activityId }) { entry ->
                        val route = memoryRoute(entry)
                        OnThisDayRow(entry, if (onOpen != null && route != null) ({ onOpen(route) }) else null, featured)
                    }
                }
            } else {
                state.shown.forEach { entry ->
                    key(entry.activityId) {
                        val route = memoryRoute(entry)
                        OnThisDayRow(entry, if (onOpen != null && route != null) ({ onOpen(route) }) else null, featured)
                    }
                }
            }
            if (state.canExpand) {
                TextButton(onClick = { focus.clearFocus(force = true); state = state.expand() }, modifier = Modifier.testTag("logbook-on-this-day-more")) {
                    Text(strings.text(UiTextWorld.LOGBOOK_TODAY_MORE))
                }
            }
            if (state.canLoadMore && !cached) {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        val cursor = state.nextCursor ?: return@TextButton
                        busy = true
                        failed = false
                        scope.launch {
                            try {
                                val page = api.onThisDay(today, cursor, PAGE_SIZE)
                                if (page.date == today && state.nextCursor == cursor) state = state.withPage(page, append = true)
                                else failed = true
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                if (failure is ApiCallException && failure.statusCode in setOf(401, 403)) {
                                    readCache?.remove(OfflineReadCache.KEY_ON_THIS_DAY)
                                    state = OnThisDayState()
                                    cached = false
                                }
                                failed = true
                            } finally {
                                busy = false
                            }
                        }
                    },
                    modifier = Modifier.testTag("logbook-on-this-day-load-more")
                ) { Text(strings.text(UiTextWorld.LOGBOOK_LOAD_MORE)) }
            }
            if (state.expanded) {
                TextButton(onClick = { focus.clearFocus(force = true); state = state.collapse() }, modifier = Modifier.testTag("logbook-on-this-day-less")) { Text(strings.text(UiTextWorld.LOGBOOK_TODAY_LESS)) }
            }
            if (showFailure) {
                Text(strings.text(UiTextWorld.LOGBOOK_TODAY_FAILED), style = MaterialTheme.typography.bodySmall)
                if (!state.canLoadMore || cached) {
                    TextButton(enabled = !busy, onClick = { focus.clearFocus(force = true); attempt++ }, modifier = Modifier.testTag("logbook-on-this-day-retry")) {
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
