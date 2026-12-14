package io.tripventory.compose.timeline

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiText
import io.tripventory.compose.common.ErrorBanner
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.common.RetryState
import io.tripventory.compose.common.ScreenStateKind
import io.tripventory.compose.common.UserFacingError
import io.tripventory.compose.common.resolveScreenState
import io.tripventory.compose.common.userFacingError
import io.tripventory.compose.UiTextWorld
import io.tripventory.shared.api.LogbookEntryDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Keep the route adapter out of App.kt and reset private state when the account cache changes. */
@Composable
internal fun LogbookRoutePanel(api: LogbookApi, readCache: OfflineReadCache, memory: LogbookMemoryNavigation, navigate: (AppRoute) -> Unit) {
    key(readCache, api) {
        LifeLogbookPanel(api, onBack = { navigate(AppRoute.RoadTrips) },
            onWrapUp = { from, to -> navigate(AppRoute.WrappedJourney(from, to)) },
            readCache = readCache, onOpenMemory = navigate, memory = memory)
    }
}

/** Life Logbook (`#/trips?view=logbook`): flights, trips and visits newest first, with an Era scrubber of cumulative years. */
@Composable
internal fun LifeLogbookPanel(api: LogbookApi, onBack: () -> Unit, onWrapUp: ((from: String, to: String) -> Unit)? = null, readCache: OfflineReadCache? = null, onOpenMemory: ((AppRoute) -> Unit)? = null, memory: LogbookMemoryNavigation = remember { LogbookMemoryNavigation() }) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    var state by memory::logbookState
    var error by remember { mutableStateOf<UserFacingError?>(null) }
    var loadingMore by remember { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }

    LaunchedEffect(state.year, attempt) {
        if (state.loaded) return@LaunchedEffect
        try {
            val page = api.page(null, state.year, limit = maxOf(30, state.entries.size.coerceAtMost(100)))
            state = state.withPage(page, append = false)
            error = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = userFacingError(failure, strings.text(UiText.GENERIC_ERROR))
            state = state.copy(loaded = true)
        }
    }

    Column(Modifier.fillMaxWidth().testTag("logbook-panel"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(strings.text(UiTextWorld.LOGBOOK_TITLE), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            TextButton(onClick = onBack, modifier = Modifier.testTag("logbook-back")) { Text(strings.text(UiTextWorld.LOGBOOK_BACK)) }
        }
        Text(strings.text(UiTextWorld.LOGBOOK_SUBTITLE), style = MaterialTheme.typography.bodySmall)
        OnThisDaySection(api, readCache, onOpenMemory, memory)
        if (onWrapUp != null) {
            var from by remember { mutableStateOf("") }
            var to by remember { mutableStateOf("") }
            io.tripventory.compose.StepDateRangeField(from, to, { f, t -> from = f; to = t }, strings.text(UiTextWorld.LOGBOOK_WRAP_UP), "logbook-wrap-range", Modifier.fillMaxWidth())
            if (from.isNotBlank()) {
                Button(onClick = { onWrapUp(from, to.ifBlank { from }) }, modifier = Modifier.testTag("logbook-wrap-go")) { Text(strings.text(UiTextWorld.LOGBOOK_WRAP_UP_GO)) }
            }
        }
        if (state.eras.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()).testTag("logbook-eras"), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                state.eras.forEach { era ->
                    FilterChip(selected = state.year == era.year, onClick = { state = state.selectYear(era.year) }, label = { Text("${era.year} · ${era.cumulativeItems}") })
                }
            }
            val shown = state.year?.let { y -> state.eras.firstOrNull { it.year == y } }
            if (shown != null) Text(strings.text(UiTextWorld.LOGBOOK_ERA_TOTAL, shown.year, shown.items), style = MaterialTheme.typography.labelMedium)
        }
        // A failed first page is a retryable error, never an empty logbook (TV-403).
        when (resolveScreenState(count = if (state.loaded || state.entries.isNotEmpty()) state.entries.size else null, loading = !state.loaded, error = error)) {
            ScreenStateKind.LOADING -> LoadingState()
            ScreenStateKind.ERROR -> error?.let { RetryState(it, onRetry = { error = null; state = state.copy(loaded = false); attempt++ }) }
            ScreenStateKind.EMPTY -> Text(strings.text(UiTextWorld.LOGBOOK_EMPTY), modifier = Modifier.testTag("logbook-empty"))
            else -> error?.let { ErrorBanner(it) }
        }
        state.entries.forEach { entry -> key(entry.activityId) { LogbookRow(entry, logbookRoute(entry)?.takeIf { onOpenMemory != null }?.let { route -> { onOpenMemory?.invoke(route) } }) } }
        if (state.canLoadMore) {
            Button(
                enabled = !loadingMore,
                onClick = {
                    val cursor = state.nextCursor ?: return@Button
                    val forYear = state.year
                    loadingMore = true
                    scope.launch {
                        runCatching { api.page(cursor, forYear) }
                            // Ignore a page that belongs to a year the user has since left.
                            .onSuccess { if (state.year == forYear && state.nextCursor == cursor) { state = state.withPage(it, append = true); error = null } }
                            .onFailure { error = userFacingError(it, strings.text(UiText.GENERIC_ERROR)) }
                        loadingMore = false
                    }
                },
                modifier = Modifier.testTag("logbook-load-more")
            ) { Text(strings.text(UiTextWorld.LOGBOOK_LOAD_MORE)) }
        }
    }
}

@Composable
private fun LogbookRow(entry: LogbookEntryDto, onOpen: (() -> Unit)?) {
    val strings = LocalUiStrings.current
    val kind = strings.text(when (entry.kind) { "FLIGHT" -> UiTextWorld.LOGBOOK_KIND_FLIGHT; "TRIP" -> UiTextWorld.LOGBOOK_KIND_TRIP; else -> UiTextWorld.LOGBOOK_KIND_VISIT })
    val date = listOfNotNull(entry.occurredOn, entry.endsOn?.takeIf { it != entry.occurredOn }).joinToString(" – ").ifBlank { strings.text(UiTextWorld.ROAD_UNDATED) }
    val content: @Composable () -> Unit = {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("$kind · ${entry.title}", fontWeight = FontWeight.SemiBold)
                Text(listOfNotNull(date, entry.subtitle?.takeIf { entry.kind == "FLIGHT" }).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                if (entry.relations.isNotEmpty()) {
                    Text(
                        strings.text(UiTextWorld.LOGBOOK_LINKED, entry.relations.joinToString { it.relatedTitle ?: it.relatedKind }),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.testTag("logbook-links")
                    )
                }
            }
            if (onOpen != null) Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
        }
    }
    val modifier = Modifier.fillMaxWidth().testTag("logbook-entry")
    // One whole-row button (no nested targets); a row whose record id is unknown stays readable but is not a button.
    if (onOpen == null) Card(modifier) { content() } else Card(onClick = onOpen, modifier = modifier) { content() }
}

/** The record a Logbook row opens; null when the row carries no usable id (never guessed from names). */
internal fun logbookRoute(entry: LogbookEntryDto): AppRoute? = when (entry.kind) {
    "FLIGHT" -> AppRoute.FlightDetail(entry.activityId)
    "TRIP" -> entry.targetId?.let { AppRoute.RoadTripDetail(it) }
    "VISIT" -> entry.geoEntityId?.let { AppRoute.EntityCard(it) }
    else -> null
}
