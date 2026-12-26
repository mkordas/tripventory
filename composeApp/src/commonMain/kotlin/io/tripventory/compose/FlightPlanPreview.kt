package io.tripventory.compose

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.common.ScreenStateNotice
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.DashboardSummaryDto
import io.tripventory.shared.api.FlightPotentialDto
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.offline.PendingMutation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val MAX_PLANS = 8

internal class FlightPlanPreview(history: List<SavedFlightOption>) {
    val plans = history.filter { it.status == "PLANNED" }.sortedWith(
        compareBy<SavedFlightOption> {
            it.scheduledDepartureInstant ?: it.scheduledDepartureLocal ?: it.departureSpanStart ?: "\uffff"
        }.thenBy { it.id },
    )
    private val byId = plans.associateBy { it.id }
    var open by mutableStateOf(false)
    var selected by mutableStateOf<Map<String, Long>>(emptyMap())
        private set
    class Request(val versions: Map<String, Long>)
    var request by mutableStateOf<Request?>(null)
        private set
    var result by mutableStateOf<FlightPotentialDto?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun edit() {
        request = null
        result = null
        error = null
    }

    fun close() {
        edit()
        selected = emptyMap()
        open = false
    }

    fun toggle(id: String) {
        val flight = byId[id] ?: return
        if (id !in selected && selected.size == MAX_PLANS) return
        edit()
        selected = if (id in selected) selected - id else selected + (id to flight.rowVersion)
    }

    fun submit() {
        if (selected.isEmpty() || request != null || result != null) return
        error = null
        request = Request(selected)
    }

    fun finish(sent: Request, response: FlightPotentialDto?, failure: Throwable?) {
        if (request !== sent) return
        request = null
        val first = sent.versions.entries.first()
        if (response != null && isCurrentFlightPotential(response, first.key, first.value)) {
            result = response
        } else {
            error = when {
                response != null || (failure as? ApiCallException)?.statusCode == 404 -> "flight.plans.stale"
                (failure as? ApiCallException)?.statusCode == 409 -> "flight.plans.conflict"
                else -> "flight.plans.unavailable"
            }
        }
    }
}

@Composable
internal fun rememberFlightPlanPreview(
    account: String, api: FlightApi, history: List<SavedFlightOption>,
    summary: DashboardSummaryDto?, visitRevision: Int, pending: List<PendingMutation>,
): FlightPlanPreview? {
    val preview = remember(account, api, history, summary, visitRevision, pending) { FlightPlanPreview(history) }
    val request = preview.request
    LaunchedEffect(preview, request) {
        if (request != null) {
            val reply = cancellableRunCatching { api.flightPlanPotential(request.versions) }
            currentCoroutineContext().ensureActive()
            preview.finish(request, reply.getOrNull(), reply.exceptionOrNull())
        }
    }
    return preview.takeIf { it.plans.isNotEmpty() }
}

internal fun LazyListScope.flightPlanItems(
    preview: FlightPlanPreview,
    strings: UiStrings,
    airports: Map<String, AirportSnapshotEntryDto>,
    wide: Boolean,
    refresh: () -> Unit,
) {
    item("flight-plan-controls") { FlightPlanControls(preview, strings, refresh) }
    val result = preview.result
    if (result != null) {
        item("flight-plan-result") { PlanProgress(result, strings, airports) }
        return
    }
    items(preview.plans, key = { "plan-${it.id}" }) { flight ->
        val checked = flight.id in preview.selected
        PlanChoice(flight, strings, checked, checked || preview.selected.size < MAX_PLANS, wide) {
            preview.toggle(flight.id)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FlightPlanControls(preview: FlightPlanPreview, strings: UiStrings, refresh: () -> Unit) {
    val focus = LocalFocusManager.current
    val showing = preview.result != null
    Column(Modifier.fillMaxWidth().testTag("flight-plans-controls"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(strings.text(if (showing) "flight.plans.result" else "flight.plans.title"),
                Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold)
            TextButton({ focus.clearFocus(force = true); preview.close() }, Modifier.testTag("flight-plans-close")) {
                Text(strings.text(UiTextAviation.FLIGHTD_CLOSE))
            }
        }
        Text(strings.text("flight.plans.hint"), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (showing) {
            Text(preview.plans.filter { it.id in preview.selected }.joinToString("  ·  ") { it.routeLabel },
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            OutlinedButton({ focus.clearFocus(force = true); preview.edit() }, Modifier.testTag("flight-plans-edit")) {
                Text(strings.text("flight.plans.edit"))
            }
        } else {
            preview.error?.let { ScreenStateNotice(strings.text(it), tag = "flight-plans-error") }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(
                    onClick = { focus.clearFocus(force = true); preview.submit() },
                    enabled = preview.selected.isNotEmpty() && preview.request == null,
                    modifier = Modifier.testTag("flight-plans-submit"),
                ) {
                    Text(strings.text(if (preview.error == "flight.plans.unavailable") UiText.STATE_RETRY else "flight.plans.submit"))
                }
                Text(strings.text("flight.plans.count", preview.selected.size, MAX_PLANS),
                    Modifier.align(Alignment.CenterVertically).testTag("flight-plans-count"),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                if (preview.error == "flight.plans.stale" || preview.error == "flight.plans.conflict") {
                    TextButton({ focus.clearFocus(force = true); preview.close(); refresh() }, Modifier.testTag("flight-plans-refresh")) {
                        Text(strings.text("flight.plans.refresh"))
                    }
                }
            }
            if (preview.request != null) LoadingState(tag = "flight-plans-loading")
        }
    }
}

@Composable
internal fun PlanChoice(
    flight: SavedFlightOption, strings: UiStrings, checked: Boolean, enabled: Boolean, wide: Boolean, toggle: () -> Unit,
) {
    val departure = flight.actualDepartureLocal ?: flight.scheduledDepartureLocal
    val details = listOf(
        flightDateHeader(strings, departure, flight.timePrecision, flight.departureSpanStart),
        timeOf(departure), flight.flightNumber,
    ).filter { it.isNotBlank() }.joinToString(" · ")
    val colors = MaterialTheme.colorScheme
    val ink = when {
        !enabled -> colors.onSurfaceVariant.copy(alpha = 0.6f)
        checked -> colors.onSecondaryContainer
        else -> colors.onSurface
    }
    Surface(shape = MaterialTheme.shapes.medium,
        color = if (checked) colors.secondaryContainer else colors.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.testTag("flight-plan-${flight.id}").toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = { toggle() })
            .padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val route: @Composable () -> Unit = {
                Text(flight.routeLabel, color = ink, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            if (wide && LocalDensity.current.fontScale <= 1.3f) {
                route()
                Text(details, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = ink)
            } else {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    route()
                    Text(details, style = MaterialTheme.typography.bodyMedium, color = ink)
                }
            }
            Checkbox(checked, onCheckedChange = null, enabled = enabled)
        }
    }
}

@Composable
private fun PlanProgress(
    result: FlightPotentialDto, strings: UiStrings, airports: Map<String, AirportSnapshotEntryDto>,
) {
    val fallback = remember(result, airports) {
        val missing = result.variants.flatMap { it.airports }.filter { it.iataCode.isNullOrBlank() || it.name.isNullOrBlank() }
            .mapTo(mutableSetOf()) { it.airportId }
        if (missing.isEmpty()) emptyMap() else airports.values.filter { it.geoEntityId in missing }.associateBy { it.geoEntityId }
    }
    Column(Modifier.fillMaxWidth().testTag("flight-plans-result"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        result.variants.forEach { variant ->
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(flightPotentialAssumptionText(variant.assumption, strings), color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelLarge)
            val rows = flightPotentialRows(variant)
            if (rows.isEmpty()) Text(strings.text("flight.plans.unchanged"))
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (maxWidth.value / LocalDensity.current.fontScale >= 680 && rows.size > 1) {
                    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        rows.forEach { row ->
                            Column(Modifier.weight(1f)) { FlightPotentialRowView(row, strings, fallback) }
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        rows.forEach { row -> FlightPotentialRowView(row, strings, fallback) }
                    }
                }
            }
            if (variant.truncated) ScreenStateNotice(strings.text(UiTextAviation.FLIGHTD_POTENTIAL_TRUNCATED))
        }
    }
}
