package io.tripventory.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.departureMillis
import kotlin.time.Clock
import kotlinx.coroutines.delay
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.common.EmptyState
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.common.RetryState
import io.tripventory.compose.common.ScreenStateKind
import io.tripventory.compose.common.ScreenStateNotice
import io.tripventory.compose.common.UserFacingError
import io.tripventory.compose.common.resolveScreenState
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.AddFlightEvent.*
import io.tripventory.shared.domain.AddFlightState
import io.tripventory.shared.domain.FlightNumberInput
import io.tripventory.shared.domain.FlightSearchPhase
import io.tripventory.shared.domain.SavedFlightFilter
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.offline.OfflineReadCache

/** Stack text-heavy controls instead of squeezing them at accessibility font scales. */
internal fun flightHistoryControlsInline(widthDp: Float, fontScale: Float): Boolean =
    widthDp / fontScale.coerceAtLeast(1f) >= 260f

internal fun flightHistoryStateKind(flightCount: Int, availability: FlightHistoryAvailability): ScreenStateKind =
    resolveScreenState(
        count = flightCount.takeIf { it > 0 || availability.hasKnownTotal },
        loading = availability == FlightHistoryAvailability.LOADING,
        error = if (availability == FlightHistoryAvailability.UNAVAILABLE) UserFacingError("") else null,
        offline = availability == FlightHistoryAvailability.CACHED,
    )

internal fun flightHistoryCountKey(count: Int, languageCode: String): String = when {
    count == 1 -> UiTextAviation.FLIGHT_COUNT_ONE
    languageCode == "pl" && count % 10 in 2..4 && count % 100 !in 12..14 -> UiTextAviation.FLIGHT_COUNT_FEW
    else -> UiTextAviation.FLIGHT_COUNT_MANY
}

internal fun flightHistoryCountText(strings: UiStrings, count: Int): String =
    strings.text(flightHistoryCountKey(count, strings.language.code), count)

/** A non-ready history may still contain rows; its recovery notice is independent of content. */
internal fun flightHistoryNoticeKey(availability: FlightHistoryAvailability): String? = when (availability) {
    FlightHistoryAvailability.CACHED -> "flight.list.cached"
    FlightHistoryAvailability.PARTIAL -> "flight.list.partial"
    FlightHistoryAvailability.UNAVAILABLE -> "flight.list.unavailable"
    FlightHistoryAvailability.LOADING, FlightHistoryAvailability.READY -> null
}

/** The root Flights screen is a history first; capture and airport tools are explicit actions. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FlightHistoryHeader(
    flights: List<SavedFlightOption>,
    availabilityState: State<FlightHistoryAvailability>,
    editing: Boolean,
    toolsOpen: Boolean,
    strings: UiStrings,
    onRetry: () -> Unit,
    onAddOrClose: () -> Unit,
    onImport: () -> Unit,
    onTools: () -> Unit,
    toolsFocusRequester: FocusRequester,
    firstRecordFocusRequester: FocusRequester?,
    onToolsFocusAttached: (Boolean) -> Unit,
    onPreview: (() -> Unit)? = null,
) {
    // Observe the canonical state inside this lazy item's composition. Do not rely on
    // an ancestor's captured enum being replaced when the displayed rows are unchanged.
    val availability by availabilityState
    DisposableEffect(availability) {
        if (platformIsDevEnvironment()) println("TV_HISTORY_STAGE UI_HEADER_" + availability.name)
        onDispose {}
    }
    val notifyToolsFocus by rememberUpdatedState(onToolsFocusAttached)
    DisposableEffect(toolsFocusRequester) {
        notifyToolsFocus(true)
        onDispose { notifyToolsFocus(false) }
    }
    val airports = remember(flights) { SavedFlightFilter.airports(flights).count { it.isNotBlank() } }
    Column(Modifier.fillMaxWidth().testTag("flight-history-header"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // Rechecking shown flights reserves the same compact summary line, preventing filter jumps.
        val checking = availability == FlightHistoryAvailability.LOADING && flights.isNotEmpty()
        val total: @Composable (Modifier) -> Unit = { modifier ->
            Text(if (availability.hasKnownTotal) flightHistoryCountText(strings, flights.size) else "—", modifier = modifier.testTag("flight-history-total"),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (availability.hasKnownTotal || checking) Box {
                Text(strings.text("flight.list.summary", airports), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = if (checking) Modifier.alpha(0f).clearAndSetSemantics {} else Modifier)
                if (checking) LinearProgressIndicator(Modifier.align(Alignment.CenterStart).width(96.dp).testTag("flight-history-availability")
                    .semantics { liveRegion = LiveRegionMode.Polite; contentDescription = strings.text(UiText.STATE_LOADING) })
            }
        }
        val capture: @Composable () -> Unit = {
            Button(onClick = onAddOrClose, modifier = Modifier.testTag(if (editing) "close-flight-editor" else "open-flight-editor")) {
                Text(strings.text(if (editing) UiTextAviation.FLIGHTD_CLOSE else UiTextAviation.FLIGHT_ADD))
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (flightHistoryControlsInline(maxWidth.value, LocalDensity.current.fontScale)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) { total(Modifier) }
                    capture()
                }
            } else {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    total(Modifier.fillMaxWidth())
                    capture()
                }
            }
        }
        when (availability) {
            FlightHistoryAvailability.CACHED, FlightHistoryAvailability.PARTIAL -> {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ScreenStateNotice(
                        message = strings.text(requireNotNull(flightHistoryNoticeKey(availability))),
                        tag = "flight-history-availability",
                    )
                    TextButton(onClick = onRetry, modifier = Modifier.testTag("flight-history-retry")) {
                        Text(strings.text(UiText.STATE_RETRY))
                    }
                }
            }
            FlightHistoryAvailability.UNAVAILABLE -> RetryState(
                error = UserFacingError(strings.text(requireNotNull(flightHistoryNoticeKey(availability)))),
                onRetry = onRetry,
                tag = "flight-history-availability",
                actionTag = "flight-history-retry",
                quiet = true,
            )
            FlightHistoryAvailability.LOADING -> if (!checking) LoadingState(tag = "flight-history-availability")
            FlightHistoryAvailability.READY -> Unit
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (onPreview != null) {
                TextButton(onClick = onPreview, modifier = Modifier.testTag("flight-plans-open")) {
                    Text(strings.text("flight.plans.open"))
                }
            }
            TextButton(onClick = onImport, modifier = Modifier.testTag("open-flight-import")) {
                Text(strings.text(UiTextAviation.IMPORT_FLIGHTS))
            }
            var toolsFocused by remember { mutableStateOf(false) }
            Box(Modifier.testTag("flight-airport-tools")) {
                TextButton(
                    onClick = onTools,
                    modifier = Modifier.focusRequester(toolsFocusRequester)
                        .focusProperties {
                            if (toolsOpen && firstRecordFocusRequester != null) next = firstRecordFocusRequester
                        }
                        .onFocusChanged { toolsFocused = it.isFocused }
                        // Like the Records tiles themselves, bridge browser keyboard
                        // traversal across adjacent lazy items. Focus properties alone
                        // can let Tab skip the first record and dispose the whole grid.
                        // Preserve the usual traversal when closed or when no target is attached.
                        .onPreviewKeyEvent { event ->
                            if (!toolsOpen || event.type != KeyEventType.KeyDown || event.key != Key.Tab ||
                                event.isShiftPressed || event.isCtrlPressed || event.isMetaPressed || event.isAltPressed
                            ) return@onPreviewKeyEvent false
                            val first = firstRecordFocusRequester ?: return@onPreviewKeyEvent false
                            try {
                                first.requestFocus(FocusDirection.Next)
                            } catch (_: IllegalStateException) {
                                false
                            }
                        }
                        .testTag(if (toolsFocused) "flight-airport-tools-focused" else "flight-airport-tools-action")
                ) {
                    Text(strings.text(if (toolsOpen) UiTextAviation.FLIGHTD_CLOSE else "flight.list.airport_tools"))
                }
            }
        }
    }
}

/** Group by actual local departure month, falling back to the recorded scheduled date; never invent a date. */
internal fun flightHistoryMonth(flight: SavedFlightOption): String? = when (flight.timePrecision) {
    "YEAR" -> flight.departureSpanStart?.take(4)?.takeIf { it.length == 4 && (it.toIntOrNull() ?: 0) in 1..9999 }
    "MONTH" -> flight.departureSpanStart?.take(7)?.takeIf {
        it.length == 7 && it[4] == '-' && (it.take(4).toIntOrNull() ?: 0) in 1..9999 &&
            (it.takeLast(2).toIntOrNull() ?: 0) in 1..12
    }
    else -> (flight.actualDepartureLocal ?: flight.scheduledDepartureLocal)?.take(7)?.takeIf {
        it.length == 7 && it[4] == '-' && (it.take(4).toIntOrNull() ?: 0) in 1..9999 &&
            (it.takeLast(2).toIntOrNull() ?: 0) in 1..12
    }
}

internal data class FlightHistoryProjection(
    val matchingCount: Int,
    val upcoming: List<SavedFlightOption>,
    val monthGroups: List<Map.Entry<String?, List<SavedFlightOption>>>,
)

internal fun projectFlightHistory(
    flights: List<SavedFlightOption>,
    filter: SavedFlightFilter,
    nowMillis: Long = Clock.System.now().toEpochMilliseconds(),
    countryOf: (String) -> String?,
): FlightHistoryProjection {
    val shown = filter.apply(flights, countryOf)
    // Compare instants before grouping by local month (a connection can cross the date line).
    val departures = shown.associate { it.id to it.departureMillis() }
    val (upcoming, history) = shown.partition {
        it.status == "PLANNED" && !it.dateOnly && it.timePrecision == "EXACT_INSTANT" &&
            (departures[it.id] ?: Long.MIN_VALUE) > nowMillis
    }
    return FlightHistoryProjection(
        shown.size,
        upcoming.sortedBy { departures[it.id] },
        history.groupBy(::flightHistoryMonth).entries.sortedByDescending { it.key.orEmpty() },
    )
}

internal class FlightHistory(
    val projection: FlightHistoryProjection,
    val connections: Map<String, FlightConnection>,
)

@Composable
internal fun rememberFlightHistory(
    route: AppRoute,
    flights: List<SavedFlightOption>,
    filter: SavedFlightFilter,
    airports: Map<String, AirportSnapshotEntryDto>,
): FlightHistory? {
    if (route != AppRoute.Flights) return null
    // Connections need the complete itinerary even if a filter hides the adjacent leg.
    val connections = remember(flights, airports) { flightConnections(flights, airports) }
    val projection = rememberFlightHistoryProjection(flights, filter, airports)
    return remember(projection, connections) { FlightHistory(projection, connections) }
}

@Composable
internal fun rememberFlightHistoryProjection(
    flights: List<SavedFlightOption>,
    filter: SavedFlightFilter,
    airports: Map<String, AirportSnapshotEntryDto>,
): FlightHistoryProjection {
    // A catalogue refresh can affect membership only for a country filter.
    val countries = if (filter.country != null) airports else emptyMap()
    var now by remember(flights, filter, countries) { mutableStateOf(Clock.System.now().toEpochMilliseconds()) }
    val projection = remember(flights, filter, countries, now) {
        projectFlightHistory(flights, filter, now) { countries[it]?.countryName }
    }
    val next = projection.upcoming.firstOrNull()?.departureMillis()
    LaunchedEffect(next, now) {
        if (next != null) {
            delay((next - Clock.System.now().toEpochMilliseconds()).coerceIn(0L, Int.MAX_VALUE.toLong()))
            now = Clock.System.now().toEpochMilliseconds()
        }
    }
    return projection
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlightPeriods(
    projection: FlightHistoryProjection,
    strings: UiStrings,
    past: Boolean,
    onPeriod: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val inline = flightHistoryControlsInline(maxWidth.value, LocalDensity.current.fontScale)
        FlowRow(
            modifier = Modifier.fillMaxWidth().selectableGroup()
                .background(colors.surfaceContainerLow, RoundedCornerShape(16.dp)).padding(4.dp),
            maxItemsInEachRow = if (inline) 2 else 1,
        ) {
            for (history in listOf(false, true)) {
                val selected = history == past
                val key = if (history) "flight.list.history" else "flight.list.upcoming"
                val count = if (history) projection.matchingCount - projection.upcoming.size else projection.upcoming.size
                Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                    .then(if (selected) Modifier.background(colors.primaryContainer) else Modifier)
                    .selectable(selected, role = Role.Tab, onClick = {
                        focus.clearFocus(force = true)
                        onPeriod(history)
                    })
                    .testTag(if (history) "flight-period-history" else "flight-period-upcoming")
                    .heightIn(min = 48.dp).padding(horizontal = 4.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center) {
                    Text("${strings.text(key)}  $count", textAlign = TextAlign.Center,
                        color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                }
            }
        }
    }
}

internal fun LazyListScope.flightHistoryItems(
    flights: List<SavedFlightOption>,
    availability: FlightHistoryAvailability,
    airports: Map<String, AirportSnapshotEntryDto>,
    filter: SavedFlightFilter,
    history: FlightHistory,
    strings: UiStrings,
    readCache: OfflineReadCache,
    past: Boolean,
    onPeriod: (Boolean) -> Unit,
    onFilter: (SavedFlightFilter) -> Unit,
    onOpen: (String) -> Unit
) {
    if (flights.isEmpty()) {
        if (flightHistoryStateKind(flights.size, availability) == ScreenStateKind.EMPTY) {
            item("flight-history-empty") {
                Box(Modifier.testTag("flight-history-empty")) { EmptyState() }
            }
        }
        return
    }
    val projection = history.projection
    item("flight-history-filters") { FlightListFilterBar(flights, filter, airports, strings, onFilter) }
    if (filter.hasActiveFilters) {
        item("flight-history-filter-count") {
            Text(if (projection.matchingCount == 0) strings.text(UiTextAviation.FLIGHT_TIMELINE_EMPTY_FILTERED)
            else strings.text(UiTextAviation.FLIGHT_TIMELINE_COUNT_SUMMARY, projection.matchingCount, flights.size),
                style = MaterialTheme.typography.labelMedium)
        }
    }
    fun LazyListScope.flightCards(entries: List<SavedFlightOption>) {
        items(entries, key = { it.id }) { flight ->
            FlightListItem(flight, airports, strings, featured = !filter.hasActiveFilters && flight.id == projection.upcoming.firstOrNull()?.id) { onOpen(flight.id) }
            history.connections[flight.id]?.let { FlightConnectionNotice(it, readCache, strings) }
        }
    }
    if (projection.upcoming.isNotEmpty() && projection.monthGroups.isNotEmpty()) {
        item("flight-periods") { FlightPeriods(projection, strings, past, onPeriod) }
    }
    if (projection.upcoming.isNotEmpty() && (!past || projection.monthGroups.isEmpty())) {
        flightCards(projection.upcoming)
        return
    }
    if (projection.monthGroups.any { (_, entries) -> entries.any { it.firstTimeCountries.isNotEmpty() } }) {
        item("flight-history-first-recorded-legend") {
            Text(strings.text(UiTextWorld.ROAD_NEW_LEGEND), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.testTag("flight-history-first-recorded-legend"))
        }
    }
    projection.monthGroups.forEach { (month, entries) ->
        item("flight-month-${month ?: "unknown"}") {
            val label = when {
                month == null -> strings.text(UiText.UNKNOWN_DATE)
                month.length == 4 -> month
                else -> "${strings.monthName(month.takeLast(2).toInt())} ${month.take(4)}"
            }
            Text(label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("flight-month-${month ?: "unknown"}"))
        }
        flightCards(entries)
    }
}

@Composable
internal fun FlightCaptureForm(
    state: AddFlightState,
    controller: AppSessionController,
    expandedLayout: Boolean,
    strings: UiStrings,
    requestFocus: Boolean,
    onFocusHandled: () -> Unit
) {
    val numberMode = FlightNumberInput.isFlightNumber(state.originInput)
    val showDestination = !numberMode && (state.originInput.isNotBlank() || state.selectedOrigin != null)
    val onOriginChange = controller::onOriginChanged
    val onDestinationChange = controller::onDestinationChanged
    val onDateChange = controller::onDepartureDateChanged
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val originFocus = remember { FocusRequester() }
    var originFocused by remember { mutableStateOf(false) }
    LaunchedEffect(requestFocus, expandedLayout) {
        if (!requestFocus) return@LaunchedEffect
        // The dismissed quick-capture sheet may still restore its owner's focus.
        // Wait for the field to be attached, and confirm the focus survives a frame
        // before consuming the handoff. Bound the attempts to avoid stealing focus later.
        repeat(12) {
            withFrameNanos { }
            if (!originFocused) originFocus.requestFocus()
            withFrameNanos { }
            if (originFocused) {
                withFrameNanos { }
                if (originFocused) {
                    onFocusHandled()
                    return@LaunchedEffect
                }
            }
        }
        onFocusHandled()
    }
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp).then(
                if (originFocused && !requestFocus) Modifier.testTag("flight-origin-focus-ready") else Modifier
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(strings.text(UiTextAviation.FLIGHT_ADD), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            if (expandedLayout) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = state.originInput,
                        onValueChange = onOriginChange,
                        modifier = Modifier.weight(1f).focusRequester(originFocus)
                            .onFocusChanged { originFocused = it.isFocused }.testTag("origin-airport-field"),
                        label = { Text(strings.text(UiText.ORIGIN_AIRPORT)) },
                        placeholder = { Text(strings.text(UiTextAviation.FLIGHT_ORIGIN_SEARCH)) },
                        singleLine = true
                    )
                    AnimatedVisibility(
                        visible = showDestination,
                        modifier = Modifier.weight(1f)
                    ) {
                        OutlinedTextField(
                            value = state.destinationInput,
                            onValueChange = onDestinationChange,
                            modifier = Modifier.fillMaxWidth().testTag("destination-airport-field"),
                            label = { Text(strings.text(UiText.DESTINATION_AIRPORT)) },
                            placeholder = { Text(strings.text(UiTextAviation.AIRPORT_SEARCH)) },
                            singleLine = true
                        )
                    }
                }
            } else {
                OutlinedTextField(
                    value = state.originInput,
                    onValueChange = onOriginChange,
                    modifier = Modifier.fillMaxWidth().focusRequester(originFocus)
                            .onFocusChanged { originFocused = it.isFocused }.testTag("origin-airport-field"),
                    label = { Text(strings.text(UiText.ORIGIN_AIRPORT)) },
                    placeholder = { Text(strings.text(UiTextAviation.FLIGHT_ORIGIN_SEARCH)) },
                    singleLine = true
                )
                AnimatedVisibility(visible = showDestination) {
                    OutlinedTextField(
                        value = state.destinationInput,
                        onValueChange = onDestinationChange,
                        modifier = Modifier.fillMaxWidth().testTag("destination-airport-field"),
                        label = { Text(strings.text(UiText.DESTINATION_AIRPORT)) },
                        placeholder = { Text(strings.text(UiTextAviation.AIRPORT_SEARCH)) },
                        singleLine = true
                    )
                }
            }
            if (!numberMode && state.selectedOrigin != null && state.selectedDestination != null) {
                ReverseRouteButton(strings, "flight-reverse-route") {
                    focus.clearFocus(force = true)
                    controller.reverseRoute()
                }
            }
            StepDateField(
                value = state.departureDate, onValueChange = onDateChange, label = strings.text(UiText.DEPARTURE_DATE),
                tag = "departure-date-field", allowFuture = true, optional = false
            )
            if (numberMode) Text(strings.text(UiTextAviation.FLIGHT_NUMBER_MODE_HINT), style = MaterialTheme.typography.bodySmall)
            if (state.originOptions.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    state.originOptions.forEach { airport ->
                        AirportSuggestion(airport) { controller.dispatch(OriginSelected(airport)) }
                    }
                }
            }
            if (state.destinationOptions.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    state.destinationOptions.forEach { airport ->
                        AirportSuggestion(airport) { controller.dispatch(DestinationSelected(airport)) }
                    }
                }
            }
            if (state.phase == FlightSearchPhase.SEARCHING) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}
