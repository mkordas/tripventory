package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.ManualFlightDto
import io.tripventory.shared.flight.FlightEnd
import io.tripventory.shared.flight.FlightTimePrecision
import io.tripventory.shared.flight.ManualFlightDraft
import io.tripventory.shared.flight.ManualFlightPlan
import io.tripventory.shared.flight.ManualFlightPlanner
import io.tripventory.shared.flight.ManualFlightProblem
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import kotlinx.coroutines.delay
import kotlin.time.Clock

/**
 * Offline capture of flights and airport visits. Everything here works from the on-device airport copy and the local
 * queue; nothing waits for the network, so it stays fast on a weak connection. Syncing is the caller's job.
 */
@Composable
internal fun OfflineAirportCapturePanel(
    catalogue: AirportOfflineCatalogue,
    notice: String?,
    onSaveFlight: (ManualFlightDto) -> Unit,
    onSaveAirportVisit: (AirportSnapshotEntryDto, String) -> Unit,
    api: FlightApi? = null
) {
    val strings = LocalUiStrings.current
    var available by remember(catalogue) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(catalogue, available) {
        if (available != true) {
            available = catalogue.isAvailable()
            if (available != true) { delay(3_000); available = null }
        }
    }

    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth().testTag("offline-capture")
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(strings.text(UiTextAviation.MF_TITLE), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(strings.text(UiTextAviation.MF_INTRO), style = MaterialTheme.typography.bodyMedium)
            notice?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("offline-capture-notice")) }
            if (available == true) {
                ManualFlightForm(catalogue, onSaveFlight, api)
                AirportVisitForm(catalogue, onSaveAirportVisit)
            } else {
                Text(strings.text(UiTextAviation.MF_NO_CATALOGUE), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ManualFlightForm(catalogue: AirportOfflineCatalogue, onSave: (ManualFlightDto) -> Unit, api: FlightApi?) {
    val strings = LocalUiStrings.current
    var number by remember { mutableStateOf("") }
    var origin by remember { mutableStateOf<AirportSnapshotEntryDto?>(null) }
    var destination by remember { mutableStateOf<AirportSnapshotEntryDto?>(null) }
    var depDate by remember { mutableStateOf("") }
    var depTime by remember { mutableStateOf("") }
    var arrDate by remember { mutableStateOf("") }
    var arrTime by remember { mutableStateOf("") }
    var depOffset by remember { mutableStateOf("") }
    var arrOffset by remember { mutableStateOf("") }
    var depMonth by remember { mutableStateOf("") }
    var depYear by remember { mutableStateOf("") }
    var dateOnly by remember { mutableStateOf(false) }
    var historicalPrecision by remember { mutableStateOf(FlightTimePrecision.DATE_ONLY) }
    var carrier by remember { mutableStateOf("") }
    var showProblems by remember { mutableStateOf(false) }

    fun local(date: String, time: String) = if (date.isBlank() || time.isBlank()) "" else "${date}T${padHour(time.trim())}"
    val activePrecision = if (dateOnly) historicalPrecision else FlightTimePrecision.EXACT_INSTANT
    val plan = ManualFlightPlanner.plan(
        when (activePrecision) {
            FlightTimePrecision.EXACT_INSTANT -> ManualFlightDraft(number, origin, destination, local(depDate, depTime), local(arrDate, arrTime), depOffset.ifBlank { null }, arrOffset.ifBlank { null })
            FlightTimePrecision.DATE_ONLY -> ManualFlightDraft(number, origin, destination, depDate.trim(), arrDate.trim(), timePrecision = FlightTimePrecision.DATE_ONLY, carrierCode = carrier.ifBlank { null })
            FlightTimePrecision.MONTH -> ManualFlightDraft(number, origin, destination, depMonth.trim(), "", timePrecision = FlightTimePrecision.MONTH, carrierCode = carrier.ifBlank { null })
            FlightTimePrecision.YEAR -> ManualFlightDraft(number, origin, destination, depYear.trim(), "", timePrecision = FlightTimePrecision.YEAR, carrierCode = carrier.ifBlank { null })
        },
        Clock.System.now()
    )
    val problems = (plan as? ManualFlightPlan.Invalid)?.problems.orEmpty()

    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("manual-flight-form")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(strings.text(UiTextAviation.MF_DATE_ONLY), modifier = Modifier.weight(1f))
            Switch(
                checked = dateOnly,
                onCheckedChange = {
                    dateOnly = it
                    if (!it) historicalPrecision = FlightTimePrecision.DATE_ONLY
                    depTime = ""; arrTime = ""; depOffset = ""; arrOffset = ""; showProblems = false
                },
                modifier = Modifier.testTag("manual-flight-date-only")
            )
        }
        if (dateOnly) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.fillMaxWidth().testTag("manual-flight-precision-selector")
            ) {
                listOf(
                    Triple(FlightTimePrecision.DATE_ONLY, UiTextAviation.MF_PRECISION_DAY, "manual-flight-precision-day"),
                    Triple(FlightTimePrecision.MONTH, UiTextAviation.MF_PRECISION_MONTH, "manual-flight-precision-month"),
                    Triple(FlightTimePrecision.YEAR, UiTextAviation.MF_PRECISION_YEAR, "manual-flight-precision-year"),
                ).forEach { (precision, labelKey, tag) ->
                    FilterChip(
                        selected = historicalPrecision == precision,
                        onClick = { historicalPrecision = precision; showProblems = false },
                        label = { Text(strings.text(labelKey)) },
                        modifier = Modifier.testTag(tag)
                    )
                }
            }
        }
        OutlinedTextField(
            value = number, onValueChange = { number = it }, singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("manual-flight-number"),
            label = { Text(strings.text(UiTextAviation.MF_FLIGHT_NUMBER)) },
            supportingText = if (dateOnly) ({ Text(strings.text(UiTextAviation.MF_NUMBER_OPTIONAL)) }) else null
        )
        if (dateOnly) {
            OutlinedTextField(
                value = carrier, onValueChange = { carrier = it }, singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("manual-flight-carrier"),
                label = { Text(strings.text(UiTextAviation.MF_CARRIER)) }
            )
        }
        LocalAirportPicker(strings.text(UiTextAviation.MF_ORIGIN), origin, { origin = it }, catalogue, "manual-origin")
        LocalAirportPicker(strings.text(UiTextAviation.MF_DESTINATION), destination, { destination = it }, catalogue, "manual-destination")
        when (activePrecision) {
            FlightTimePrecision.EXACT_INSTANT -> {
                StepDateField(depDate, { depDate = it }, strings.text(UiTextAviation.MF_DEPARTURE_DATE), "manual-departure-date", allowFuture = true, optional = false)
                OutlinedTextField(depTime, { depTime = it }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("manual-departure-time"), label = { Text(strings.text(UiTextAviation.MF_DEPARTURE_TIME)) })
                StepDateField(arrDate, { arrDate = it }, strings.text(UiTextAviation.MF_ARRIVAL_DATE), "manual-arrival-date", allowFuture = true, optional = false)
                OutlinedTextField(arrTime, { arrTime = it }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("manual-arrival-time"), label = { Text(strings.text(UiTextAviation.MF_ARRIVAL_TIME)) })
            }
            FlightTimePrecision.DATE_ONLY -> {
                StepDateField(depDate, { depDate = it }, strings.text(UiTextAviation.MF_DEPARTURE_DATE), "manual-departure-date", allowFuture = false, optional = false)
                StepDateField(arrDate, { arrDate = it }, strings.text(UiTextAviation.MF_ARRIVAL_DATE), "manual-arrival-date", allowFuture = false, optional = false)
            }
            FlightTimePrecision.MONTH -> {
                StepMonthField(depMonth, { depMonth = it }, strings.text(UiTextAviation.MF_DEPARTURE_MONTH), "manual-departure-month")
            }
            FlightTimePrecision.YEAR -> {
                StepYearField(depYear, { depYear = it }, strings.text(UiTextAviation.MF_DEPARTURE_YEAR), "manual-departure-year")
            }
        }
        if (!dateOnly && (problems.any { it is ManualFlightProblem.TimeAmbiguous && it.end == FlightEnd.DEPARTURE } || depOffset.isNotBlank())) {
            OutlinedTextField(depOffset, { depOffset = it }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("manual-departure-offset"), label = { Text("${strings.text(UiTextAviation.MF_END_DEPARTURE)}: ${strings.text(UiTextAviation.MF_OFFSET)}") })
        }
        if (!dateOnly && (problems.any { it is ManualFlightProblem.TimeAmbiguous && it.end == FlightEnd.ARRIVAL } || arrOffset.isNotBlank())) {
            OutlinedTextField(arrOffset, { arrOffset = it }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("manual-arrival-offset"), label = { Text("${strings.text(UiTextAviation.MF_END_ARRIVAL)}: ${strings.text(UiTextAviation.MF_OFFSET)}") })
        }
        if (plan is ManualFlightPlan.Ready) {
            Text(
                strings.text(if (plan.flight.status == "COMPLETED") UiTextAviation.MF_STATUS_COMPLETED else UiTextAviation.MF_STATUS_PLANNED),
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("manual-flight-status")
            )
            ManualFlightQualityWarningsBanner(plan.qualityWarnings, strings)
        }
        if (plan is ManualFlightPlan.Ready && api != null) FlightCountryImpactCard(plan.flight, api, strings)
        if (showProblems) {
            problems.forEach { problem ->
                Text(
                    problemText(strings, problem, depDate.isBlank() || (!dateOnly && depTime.isBlank()), arrDate.isBlank() || (!dateOnly && arrTime.isBlank())),
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("manual-flight-problem")
                )
            }
        }
        Button(
            onClick = {
                if (plan is ManualFlightPlan.Ready) {
                    onSave(plan.flight)
                    number = ""; carrier = ""; origin = null; destination = null
                    depDate = ""; depTime = ""; arrDate = ""; arrTime = ""; depOffset = ""; arrOffset = ""
                    depMonth = ""; depYear = ""
                    showProblems = false
                } else showProblems = true
            },
            modifier = Modifier.fillMaxWidth().testTag("manual-flight-save")
        ) { Text(strings.text(UiTextAviation.MF_SAVE)) }
    }
}

@Composable
private fun AirportVisitForm(catalogue: AirportOfflineCatalogue, onSave: (AirportSnapshotEntryDto, String) -> Unit) {
    val strings = LocalUiStrings.current
    var airport by remember { mutableStateOf<AirportSnapshotEntryDto?>(null) }
    var date by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("airport-visit-form")) {
        Text(strings.text(UiTextAviation.MF_VISIT_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(strings.text(UiTextAviation.MF_VISIT_INTRO), style = MaterialTheme.typography.bodySmall)
        LocalAirportPicker(strings.text(UiTextAviation.MF_VISIT_PICK), airport, { airport = it }, catalogue, "visit-airport")
        StepDateField(date, { date = it }, strings.text(UiTextAviation.MF_VISIT_DATE), "airport-visit-date", optional = false)
        Button(
            onClick = { airport?.let { onSave(it, date); airport = null; date = "" } },
            enabled = airport != null && date.isNotBlank(),
            modifier = Modifier.fillMaxWidth().testTag("airport-visit-save")
        ) { Text(strings.text(UiTextAviation.MF_VISIT_SAVE)) }
    }
}

@Composable
internal fun LocalAirportPicker(
    label: String,
    selected: AirportSnapshotEntryDto?,
    onSelected: (AirportSnapshotEntryDto?) -> Unit,
    catalogue: AirportOfflineCatalogue,
    tag: String
) {
    val strings = LocalUiStrings.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf(emptyList<AirportSnapshotEntryDto>()) }
    LaunchedEffect(query, selected) {
        results = if (selected != null || query.trim().length < 2) emptyList() else { delay(120); catalogue.search(query.trim(), 6) }
    }
    if (selected != null) {
        Row(Modifier.fillMaxWidth().testTag("$tag-selected"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelSmall)
                Text(airportTitle(strings, selected), fontWeight = FontWeight.SemiBold)
            }
            TextButton(onClick = { focus.clearFocus(force = true); onSelected(null); query = "" }) { Text(strings.text(UiTextAviation.MF_CLEAR)) }
        }
    } else {
        OutlinedTextField(
            value = query, onValueChange = { query = it }, singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag(tag), label = { Text(label) },
            placeholder = { Text(strings.text(UiTextAviation.MF_SEARCH_HINT)) }
        )
        results.forEach { airport ->
            TextButton(onClick = { focus.clearFocus(force = true); onSelected(airport) }, modifier = Modifier.fillMaxWidth().testTag("$tag-result-${airport.iataCode}")) {
                Column(Modifier.fillMaxWidth()) {
                    Text(airportTitle(strings, airport), fontWeight = FontWeight.SemiBold)
                    Text(
                        listOfNotNull(airport.cityName, airport.countryName).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        if (query.trim().length >= 2 && results.isEmpty()) {
            Text(strings.text(UiTextAviation.MF_NO_MATCH), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Airports that are no longer active stay selectable (old flights get imported) but are labelled. */
private fun airportTitle(strings: UiStrings, airport: AirportSnapshotEntryDto): String {
    val base = "${airport.iataCode} · ${airport.name}"
    return if (airport.lifecycleStatus.equals("ACTIVE", ignoreCase = true)) base
    else "$base · ${localizedAirportLifecycleStatus(strings, airport.lifecycleStatus)}"
}

private fun padHour(time: String) = if (Regex("\\d:\\d\\d").matches(time)) "0$time" else time

private fun endLabel(strings: UiStrings, end: FlightEnd) =
    strings.text(if (end == FlightEnd.DEPARTURE) UiTextAviation.MF_END_DEPARTURE else UiTextAviation.MF_END_ARRIVAL)

internal fun problemText(strings: UiStrings, problem: ManualFlightProblem, departureBlank: Boolean = false, arrivalBlank: Boolean = false): String = when (problem) {
    ManualFlightProblem.FlightNumberInvalid -> strings.text(UiTextAviation.MF_P_NUMBER)
    ManualFlightProblem.OriginMissing -> strings.text(UiTextAviation.MF_P_ORIGIN)
    ManualFlightProblem.DestinationMissing -> strings.text(UiTextAviation.MF_P_DESTINATION)
    ManualFlightProblem.SameAirport -> strings.text(UiTextAviation.MF_P_SAME)
    is ManualFlightProblem.ZoneUnknown -> strings.text(UiTextAviation.MF_P_ZONE, endLabel(strings, problem.end))
    is ManualFlightProblem.TimeFormat -> {
        val blank = if (problem.end == FlightEnd.DEPARTURE) departureBlank else arrivalBlank
        strings.text(if (blank) UiTextAviation.MF_P_MISSING else UiTextAviation.MF_P_FORMAT, endLabel(strings, problem.end))
    }
    is ManualFlightProblem.TimeDoesNotExist -> strings.text(UiTextAviation.MF_P_NONEXISTENT, endLabel(strings, problem.end))
    is ManualFlightProblem.TimeAmbiguous -> strings.text(UiTextAviation.MF_P_AMBIGUOUS, endLabel(strings, problem.end), problem.offsets.joinToString(" / "))
    is ManualFlightProblem.OffsetInvalid -> strings.text(UiTextAviation.MF_P_OFFSET, endLabel(strings, problem.end))
    ManualFlightProblem.ArrivalNotAfterDeparture -> strings.text(UiTextAviation.MF_P_ORDER)
    ManualFlightProblem.TooLong -> strings.text(UiTextAviation.MF_P_LONG)
    is ManualFlightProblem.DateFormat -> {
        val blank = if (problem.end == FlightEnd.DEPARTURE) departureBlank else arrivalBlank
        strings.text(if (blank) UiTextAviation.MF_P_DATE_MISSING else UiTextAviation.MF_P_FORMAT, endLabel(strings, problem.end))
    }
    ManualFlightProblem.DateInFuture -> strings.text(UiTextAviation.MF_P_DATE_FUTURE)
    ManualFlightProblem.DatesTooFarApart -> strings.text(UiTextAviation.MF_P_DATES_APART)
    ManualFlightProblem.PeriodFormat -> strings.text(UiTextAviation.MF_P_PERIOD_FORMAT)
    ManualFlightProblem.PeriodInFuture -> strings.text(UiTextAviation.MF_P_PERIOD_FUTURE)
    ManualFlightProblem.CarrierInvalid -> strings.text(UiTextAviation.MF_P_CARRIER)
}
