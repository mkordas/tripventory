package io.tripventory.compose.timeline

import io.tripventory.compose.isAuthoritativeDenial
import io.tripventory.compose.LocalOffline
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import io.tripventory.compose.LocalOfflineCopyStatus
import io.tripventory.compose.wrapped.journeyActivities
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.IconButton
import androidx.compose.material3.FilledTonalIconButton
import io.tripventory.compose.UiTextQuickCapture
import androidx.compose.material3.Icon
import androidx.compose.material3.CardDefaults
import androidx.compose.ui.platform.LocalFocusManager
import io.tripventory.compose.StatIcons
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
import io.tripventory.compose.TripArt
import io.tripventory.compose.TripGlyph
import io.tripventory.compose.TripChevron
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import io.tripventory.compose.common.ScreenStateKind
import io.tripventory.compose.common.UserFacingError
import io.tripventory.compose.common.resolveScreenState
import io.tripventory.compose.common.userFacingError
import io.tripventory.compose.UiTextWorld
import io.tripventory.shared.api.LogbookEntryDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** The logbook has its own persistent, non-overlay chrome; the add and settings actions remain accessible while scrolling. */
@Composable
internal fun LogbookHeader(
    onBack: () -> Unit,
    onCapture: () -> Unit,
    onSettings: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    Row(
        modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).testTag("logbook-header"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        IconButton(onClick = onBack, modifier = Modifier.testTag("logbook-back")) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.text(UiTextWorld.LOGBOOK_BACK))
        }
        Text(
            strings.text(UiTextWorld.LOGBOOK_TITLE),
            modifier = Modifier.weight(1f).testTag("logbook-title"),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        FilledTonalIconButton(onClick = onCapture, modifier = Modifier.testTag("global-quick-capture")) {
            Icon(Icons.Default.Add, contentDescription = strings.text(UiTextQuickCapture.TITLE))
        }
        if (onSettings != null) {
            IconButton(onClick = onSettings, modifier = Modifier.testTag("navigation-options")) {
                Icon(Icons.Default.Settings, contentDescription = strings.text(UiText.SETTINGS_TITLE))
            }
        }
    }
}

/** Keep the route adapter out of App.kt and reset private state when the account cache changes. */
@Composable
internal fun LogbookRoutePanel(api: LogbookApi, readCache: OfflineReadCache, memory: LogbookMemoryNavigation, navigate: (AppRoute) -> Unit, accountNamespace: String) {
    val login = (api as? KtorLogbookApi)?.memoryLoginGenerations?.collectAsState()?.value
    key(readCache, api, accountNamespace, login) {
        val boundApi = remember(api, accountNamespace, login) {
            if (api is KtorLogbookApi) api.forMemoryAccount(accountNamespace, login) else api
        }
        LifeLogbookPanel(boundApi,
            onWrapUp = { from, to -> navigate(AppRoute.WrappedJourney(from, to)) },
            readCache = readCache, onOpenMemory = navigate, memory = memory)
    }
}

/** Life Logbook (`#/trips?view=logbook`): flights, trips and visits newest first, with an Era scrubber of cumulative years. */
@Composable
internal fun LifeLogbookPanel(api: LogbookApi, onWrapUp: ((from: String, to: String) -> Unit)? = null, readCache: OfflineReadCache? = null, onOpenMemory: ((AppRoute) -> Unit)? = null, memory: LogbookMemoryNavigation = remember { LogbookMemoryNavigation() }) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var state by memory::logbookState
    // Revocations invalidate the displayed page synchronously, including the
    // derived copy when one of its independently authorized sources is retired.
    val denials = readCache?.privateReadDenials?.collectAsState()?.value.orEmpty()
    val revocations = readCache?.privateReadRevocations?.collectAsState()?.value
    val admitted = readCache == null || state.currentFor(readCache)
    val shownState = if (admitted) state else state.retireRead()
    var error by remember { mutableStateOf<UserFacingError?>(null) }
    var loadingMore by remember { mutableStateOf(false) }
    var appendJob by remember { mutableStateOf<Job?>(null) }
    var attempt by remember { mutableStateOf(0) }
    var generation by remember { mutableStateOf(0) }
    var memoryInUse by remember(api) { mutableStateOf(false) }
    var wrapExpanded by remember { mutableStateOf(false) }
    var selection by remember(state.year, wrapExpanded) { mutableStateOf<WrapSelection?>(null) }
    val range = selection?.range
    val revision = if (wrapExpanded) LocalOfflineCopyStatus.current?.journeyRevision else null
    val cached = remember(readCache, wrapExpanded, revision) {
        if (wrapExpanded) readCache?.journeyActivities().orEmpty() else emptyMap()
    }
    val eligible = remember(cached, shownState.entries) {
        shownState.entries.selectableActivities(cached)
    }
    val included = remember(range, eligible) {
        if (range == null) emptySet() else eligible.filterValues { range.contains(it) }.keys
    }

    fun resetAppend() {
        generation++
        appendJob?.cancel()
        appendJob = null
        loadingMore = false
    }

    fun retryFirstPage() {
        resetAppend()
        error = null
        state = state.copy(loaded = false)
        attempt++
    }

    val offline = LocalOffline.current
    // No automatic retry solely because a denial arrived. A source revocation
    // retires the old derived view; a later real read may reconstruct a new one.
    LaunchedEffect(denials, revocations) {
        if (readCache != null && !state.currentFor(readCache)) {
            resetAppend()
            state = state.retireRead()
            wrapExpanded = false
            if (error == null) error = userFacingError(kotlinx.io.IOException("Saved logbook retired"), strings.text(UiText.GENERIC_ERROR))
        }
    }
    LaunchedEffect(state.year, attempt, offline) {
        if (state.loaded && admitted && (offline || !state.fromCopy)) return@LaunchedEffect
        val read = readCache?.beginPrivateRead(LOGBOOK_READ_SCOPE)
        val stamp = readCache?.privateReadRevocations?.value
        fun current() = readCache == null || (read != null && stamp != null &&
            readCache.currentPrivateRead(LOGBOOK_READ_SCOPE, read) &&
            stamp.currentFor(readCache.privateReadRevocations.value, LOGBOOK_READ_SCOPE))
        try {
            val page = api.page(null, state.year, limit = maxOf(30, state.entries.size.coerceAtMost(100)))
            currentCoroutineContext().ensureActive()
            if (!current()) return@LaunchedEffect
            if (readCache != null && read != null && !readCache.resolvePrivateRead(LOGBOOK_READ_SCOPE, read, true,
                    LOGBOOK_COPY_SOURCES, grantCurrent = ::current)) return@LaunchedEffect
            currentCoroutineContext().ensureActive()
            if (!current()) return@LaunchedEffect
            state = state.withPage(page, append = false).copy(readStamp = readCache?.privateReadRevocations?.value)
            error = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            currentCoroutineContext().ensureActive()
            if (!current()) return@LaunchedEffect
            if (isAuthoritativeDenial(failure)) {
                resetAppend()
                state = state.retireRead()
                wrapExpanded = false
                if (readCache != null && read != null) readCache.resolvePrivateRead(LOGBOOK_READ_SCOPE, read, false, LOGBOOK_COPY_SOURCES)
            } else if (logbookCopyTransportFailure(failure) && readCache != null && current()) {
                val copy = offlineLogbook(readCache, state.year)
                if (copy != null) {
                    state = state.withPage(copy, append = false).copy(fromCopy = true, readStamp = readCache.privateReadRevocations.value)
                    error = null
                    return@LaunchedEffect
                }
            }
            error = userFacingError(failure, strings.text(UiText.GENERIC_ERROR))
            state = if (state.fromCopy) state.retireRead() else state.copy(loaded = false)
        }
    }

    Column(Modifier.fillMaxWidth().testTag("logbook-panel"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(strings.text(UiTextWorld.LOGBOOK_SUBTITLE), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (api is KtorLogbookApi && !wrapExpanded) PrivateMemories(api) { memoryInUse = it }
        if (onWrapUp != null && (shownState.loaded || shownState.entries.isNotEmpty())) {
            DisableSelection {
                androidx.compose.material3.FilledTonalButton(
                    onClick = { focus.clearFocus(force = true); wrapExpanded = !wrapExpanded },
                    enabled = !memoryInUse,
                    modifier = Modifier.fillMaxWidth().testTag("logbook-wrap-toggle")
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TripGlyph(TripArt.Wrapped)
                        Text(strings.text(UiTextWorld.LOGBOOK_WRAP_UP), modifier = Modifier.weight(1f).padding(start = 8.dp))
                        TripChevron(wrapExpanded)
                    }
                }
            }
            if (wrapExpanded) {
                Column(Modifier.fillMaxWidth().testTag("logbook-wrap-range"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(strings.text(UiTextWorld.WRAP_HINT), style = MaterialTheme.typography.bodyMedium)
                    if (range != null) {
                        val dates = listOf(range.start, range.end).distinct().joinToString(" – ") { strings.date(it.toString()) }
                        Text(dates, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                        Text(strings.text(UiText.SELECTED, included.size), style = MaterialTheme.typography.labelLarge)
                    }
                    Button(
                        onClick = {
                            focus.clearFocus(force = true)
                            if (range != null && included.size >= 2) onWrapUp(range.start.toString(), range.end.toString())
                        },
                        enabled = included.size >= 2, modifier = Modifier.testTag("logbook-wrap-go")
                    ) { Text(strings.text(UiTextWorld.LOGBOOK_WRAP_UP_GO)) }
                    if (range != null) io.tripventory.compose.wrapped.MotionShareAction(
                        visible = included.size >= 2,
                        labelKey = io.tripventory.compose.wrapped.MotionShareLabels.JOURNEY,
                        testTag = "logbook-share-video",
                        launch = io.tripventory.compose.wrapped.periodStory(range.start.toString(), range.end.toString()),
                    )
                }
            }
        }
        if (!wrapExpanded) {
            OnThisDaySection(api, readCache, onOpenMemory, memory,
                refreshKey = attempt, showIndependentFailure = shownState.loaded, featured = true)
        }
        if (shownState.eras.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()).testTag("logbook-eras"), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                shownState.eras.forEach { era ->
                    FilterChip(selected = state.year == era.year, onClick = { focus.clearFocus(force = true); error = null; resetAppend(); state = state.selectYear(era.year) }, label = { Text("${era.year} · ${era.cumulativeItems}") })
                }
            }
            val shown = shownState.year?.let { y -> shownState.eras.firstOrNull { it.year == y } }
            if (shown != null) Text(strings.text(UiTextWorld.LOGBOOK_ERA_TOTAL, shown.year, shown.items), style = MaterialTheme.typography.labelMedium)
        }
        // A failed first page is a retryable error, never an empty logbook (TV-403).
        when (resolveScreenState(count = if (shownState.loaded || shownState.entries.isNotEmpty()) shownState.entries.size else null, loading = !shownState.loaded && error == null, error = error)) {
            ScreenStateKind.LOADING -> LoadingState()
            ScreenStateKind.ERROR -> error?.let {
                ErrorBanner(
                    it.copy(message = listOfNotNull(
                        it.message.takeUnless { message -> message == strings.text(UiText.GENERIC_ERROR) },
                        strings.text(UiTextWorld.LOGBOOK_ERROR_HELP)
                    ).joinToString("\n\n")),
                    quiet = true,
                    onRetry = ::retryFirstPage,
                    heading = strings.text(UiTextWorld.LOGBOOK_ERROR_TITLE),
                    retryLabel = strings.text(UiTextWorld.LOGBOOK_ERROR_RELOAD)
                )
            }
            ScreenStateKind.EMPTY -> Text(strings.text(UiTextWorld.LOGBOOK_EMPTY), modifier = Modifier.testTag("logbook-empty"))
            else -> error?.let { ErrorBanner(it, quiet = true, onRetry = if (shownState.loaded) null else ::retryFirstPage) }
        }
        Column(Modifier.fillMaxWidth().testTag("logbook-timeline")) {
            shownState.entries.forEachIndexed { index, entry ->
                key(entry.activityId) {
                    LogbookTimelineItem(first = index == 0, last = index == shownState.entries.lastIndex) {
                        val span = eligible[entry.activityId]
                        if (wrapExpanded) {
                            LogbookRow(entry, onOpen = span?.let { day ->
                                {
                                    focus.clearFocus(force = true)
                                    val previous = selection
                                    selection = if (previous == null) WrapSelection(day) else previous.select(day)
                                }
                            }, selected = entry.activityId in included)
                        } else LogbookRow(entry, logbookRoute(entry)?.takeIf { onOpenMemory != null }?.let { route -> { onOpenMemory?.invoke(route) } })
                    }
                }
            }
        }
        if (shownState.canLoadMore) {
            Button(
                enabled = !loadingMore,
                onClick = {
                    val cursor = state.nextCursor ?: return@Button
                    val forYear = state.year
                    val forGeneration = generation
                    if (readCache != null && !state.currentFor(readCache)) return@Button
                    val read = readCache?.beginPrivateRead(LOGBOOK_READ_SCOPE)
                    val stamp = readCache?.privateReadRevocations?.value
                    fun current() = readCache == null || (read != null && stamp != null &&
                        readCache.currentPrivateRead(LOGBOOK_READ_SCOPE, read) &&
                        stamp.currentFor(readCache.privateReadRevocations.value, LOGBOOK_READ_SCOPE))
                    loadingMore = true
                    appendJob = scope.launch {
                        try {
                            val page = api.page(cursor, forYear)
                            currentCoroutineContext().ensureActive()
                            if (current() && generation == forGeneration && state.year == forYear && state.nextCursor == cursor &&
                                (readCache == null || state.currentFor(readCache))) {
                                state = state.withPage(page, append = true)
                                error = null
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            currentCoroutineContext().ensureActive()
                            if (current() && generation == forGeneration && state.year == forYear && state.nextCursor == cursor) {
                                if (isAuthoritativeDenial(failure)) {
                                    state = state.retireRead()
                                    wrapExpanded = false
                                    if (readCache != null && read != null) readCache.resolvePrivateRead(LOGBOOK_READ_SCOPE, read, false, LOGBOOK_COPY_SOURCES)
                                }
                                error = userFacingError(failure, strings.text(UiText.GENERIC_ERROR))
                            }
                        } finally {
                            if (generation == forGeneration) loadingMore = false
                        }
                    }
                },
                modifier = Modifier.testTag("logbook-load-more")
            ) { Text(strings.text(UiTextWorld.LOGBOOK_LOAD_MORE)) }
        }
    }
}

@Composable
internal fun LogbookRow(entry: LogbookEntryDto, onOpen: (() -> Unit)?, selected: Boolean? = null) {
    val strings = LocalUiStrings.current
    val kind = strings.text(when (entry.kind) { "FLIGHT" -> UiTextWorld.LOGBOOK_KIND_FLIGHT; "TRIP" -> UiTextWorld.LOGBOOK_KIND_TRIP; else -> UiTextWorld.LOGBOOK_KIND_VISIT })
    val date = when {
        entry.occurredOn == null -> strings.text(UiTextWorld.ROAD_UNDATED)
        entry.datePrecision == "MONTH" -> {
            val month = entry.occurredOn!!.drop(5).take(2).toIntOrNull()?.takeIf { it in 1..12 }
            if (month != null) "${strings.monthName(month)} ${entry.occurredOn!!.take(4)}" else entry.occurredOn!!
        }
        entry.datePrecision == "YEAR" -> entry.occurredOn!!.take(4)
        else -> listOfNotNull(entry.occurredOn, entry.endsOn?.takeIf { it != entry.occurredOn }).joinToString(" – ") { strings.date(it) }
    }.ifBlank { strings.text(UiTextWorld.ROAD_UNDATED) }
    val content: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(when (entry.kind) {
                "FLIGHT" -> StatIcons.FlightTakeoff
                "TRIP" -> StatIcons.Navigation
                else -> StatIcons.Place
            }, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (entry.kind == "FLIGHT") {
                    Text(listOfNotNull(kind, entry.subtitle?.takeIf { it.isNotBlank() }).joinToString(" · "),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LogbookFlightRoute(entry.title)
                    Text(date, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Text(kind, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(entry.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(date, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (entry.relations.isNotEmpty()) {
                    Text(
                        strings.text(UiTextWorld.LOGBOOK_LINKED, entry.relations.joinToString { it.relatedTitle ?: it.relatedKind }),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.testTag("logbook-links")
                    )
                }
            }
            if (selected != null && onOpen != null) {
                androidx.compose.material3.Checkbox(checked = selected, onCheckedChange = null)
            } else if (onOpen != null) Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
        }
    }
    val modifier = Modifier.fillMaxWidth().testTag("logbook-entry")
        .then(if (selected != null && onOpen != null) Modifier.semantics { this.selected = selected } else Modifier)
    // One whole-row button (no nested targets); a row whose record id is unknown stays readable but is not a button.
    val colors = CardDefaults.cardColors(containerColor = if (selected == true) MaterialTheme.colorScheme.secondaryContainer
        else MaterialTheme.colorScheme.surfaceContainer)
    if (onOpen == null) Card(modifier, colors = colors) { content() }
    else Card(onClick = onOpen, modifier = modifier, colors = colors) { content() }
}

/** The record a Logbook row opens; null when the row carries no usable id (never guessed from names). */
internal fun logbookRoute(entry: LogbookEntryDto): AppRoute? = when (entry.kind) {
    "FLIGHT" -> AppRoute.FlightDetail(entry.activityId)
    "TRIP" -> entry.targetId?.let { AppRoute.RoadTripDetail(it) }
    "VISIT" -> entry.geoEntityId?.let { AppRoute.EntityCard(it) }
    else -> null
}
