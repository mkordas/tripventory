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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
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

    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().testTag("offline-capture"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Card(
            shape = MaterialTheme.shapes.extraLarge,
            colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLow)
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(shape = MaterialTheme.shapes.large, color = colors.primaryContainer) {
                        Icon(TripventoryIcons.Flight, null, Modifier.padding(12.dp).size(24.dp))
                    }
                    Text(strings.text(UiTextAviation.MF_TITLE), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
                Text(strings.text(UiTextAviation.MF_INTRO), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                notice?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("offline-capture-notice")) }
                if (available == true) {
                    ManualFlightForm(catalogue, onSaveFlight, api)
                } else {
                    Text(strings.text(UiTextAviation.MF_NO_CATALOGUE), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
        }
        if (available == true) {
            Surface(shape = MaterialTheme.shapes.extraLarge, color = colors.surfaceContainerLow) {
                AirportVisitForm(catalogue, onSaveAirportVisit)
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
    var activePrecision by remember { mutableStateOf(FlightTimePrecision.EXACT_INSTANT) }
    var carrier by remember { mutableStateOf("") }
    var choosingClock by remember { mutableStateOf<FlightEnd?>(null) }
    var showProblems by remember { mutableStateOf(false) }

    fun local(date: String, time: String) = if (date.isBlank() || time.isBlank()) "" else "${date}T$time"
    val dateOnly = activePrecision != FlightTimePrecision.EXACT_INSTANT
    val showDays = !dateOnly || activePrecision == FlightTimePrecision.DATE_ONLY
    val focus = LocalFocusManager.current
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

    Column(Modifier.fillMaxWidth().testTag("manual-flight-form"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().testTag("manual-flight-precision-selector")
        ) {
            listOf(
                Triple(FlightTimePrecision.EXACT_INSTANT, UiTextAviation.MF_PRECISION_TIME, "time"),
                Triple(FlightTimePrecision.DATE_ONLY, UiTextAviation.MF_PRECISION_DAY, "day"),
                Triple(FlightTimePrecision.MONTH, UiTextAviation.MF_PRECISION_MONTH, "month"),
                Triple(FlightTimePrecision.YEAR, UiTextAviation.MF_PRECISION_YEAR, "year")
            ).forEach { (precision, labelKey, suffix) ->
                FilterChip(
                    selected = activePrecision == precision,
                    onClick = {
                        focus.clearFocus(force = true)
                        choosingClock = null
                        activePrecision = precision
                        showProblems = false
                    },
                    shape = RoundedCornerShape(50),
                    label = { Text(strings.text(labelKey)) },
                    modifier = Modifier.testTag("manual-flight-precision-$suffix")
                )
            }
        }
        CaptureField(number, { number = it }, strings.text(UiTextAviation.MF_FLIGHT_NUMBER), "manual-flight-number")
        if (dateOnly) {
            Text(strings.text(UiTextAviation.MF_NUMBER_OPTIONAL), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            CaptureField(carrier, { carrier = it }, strings.text(UiTextAviation.MF_CARRIER), "manual-flight-carrier")
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 680.dp
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val panel = if (wide) Modifier.weight(1f) else Modifier.fillMaxWidth()
                FlightEndpoint(true, origin, { origin = it; depOffset = "" }, catalogue, panel) {
                    if (showDays) {
                        StepDateField(depDate, { depDate = it; depOffset = "" }, strings.text(UiTextAviation.MF_DEPARTURE_DATE),
                            "manual-departure-date", allowFuture = !dateOnly, optional = false, compact = true)
                    }
                    if (!dateOnly) {
                        LocalClock(FlightEnd.DEPARTURE, depTime, { depTime = it; depOffset = "" }, problems, depOffset,
                            choosingClock == FlightEnd.DEPARTURE, { choosingClock = if (it) FlightEnd.DEPARTURE else null }) { depOffset = it }
                    }
                }
                FlightEndpoint(false, destination, { destination = it; arrOffset = "" }, catalogue, panel) {
                    if (showDays) {
                        StepDateField(arrDate, { arrDate = it; arrOffset = "" }, strings.text(UiTextAviation.MF_ARRIVAL_DATE),
                            "manual-arrival-date", allowFuture = !dateOnly, optional = false, compact = true)
                    }
                    if (!dateOnly) {
                        LocalClock(FlightEnd.ARRIVAL, arrTime, { arrTime = it; arrOffset = "" }, problems, arrOffset,
                            choosingClock == FlightEnd.ARRIVAL, { choosingClock = if (it) FlightEnd.ARRIVAL else null }) { arrOffset = it }
                    }
                }
            }
        }
        when (activePrecision) {
            FlightTimePrecision.MONTH -> StepMonthField(depMonth, { depMonth = it }, strings.text(UiTextAviation.MF_DEPARTURE_MONTH), "manual-departure-month")
            FlightTimePrecision.YEAR -> StepYearField(depYear, { depYear = it }, strings.text(UiTextAviation.MF_DEPARTURE_YEAR), "manual-departure-year")
            else -> Unit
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
                    focus.clearFocus(force = true)
                    onSave(plan.flight)
                    number = ""; carrier = ""; origin = null; destination = null
                    depDate = ""; depTime = ""; arrDate = ""; arrTime = ""; depOffset = ""; arrOffset = ""
                    depMonth = ""; depYear = ""
                    showProblems = false
                } else showProblems = true
            },
            enabled = choosingClock == null,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("manual-flight-save")
        ) { Text(strings.text(UiTextAviation.MF_SAVE)) }
    }
}

@Composable
private fun FlightEndpoint(
    departure: Boolean, airport: AirportSnapshotEntryDto?, onSelect: (AirportSnapshotEntryDto?) -> Unit,
    catalogue: AirportOfflineCatalogue, modifier: Modifier, schedule: @Composable () -> Unit
) {
    val strings = LocalUiStrings.current
    val colors = MaterialTheme.colorScheme
    val accent = if (departure) colors.primary else colors.tertiary
    Surface(modifier = modifier, shape = MaterialTheme.shapes.large, color = colors.surfaceContainer) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(if (departure) StatIcons.FlightTakeoff else StatIcons.FlightLand, null, tint = accent)
                Text(strings.text(if (departure) UiTextAviation.MF_END_DEPARTURE else UiTextAviation.MF_END_ARRIVAL),
                    style = MaterialTheme.typography.titleMedium, color = accent)
            }
            LocalAirportPicker(
                strings.text(if (departure) UiTextAviation.MF_ORIGIN else UiTextAviation.MF_DESTINATION),
                airport, onSelect, catalogue, if (departure) "manual-origin" else "manual-destination"
            )
            schedule()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LocalClock(
    end: FlightEnd, time: String, onChange: (String) -> Unit, problems: List<ManualFlightProblem>,
    offset: String, choosing: Boolean, onChoosing: (Boolean) -> Unit, onOffset: (String) -> Unit
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val departure = end == FlightEnd.DEPARTURE
    val tag = if (departure) "manual-departure" else "manual-arrival"
    val label = strings.text(if (departure) UiTextAviation.MF_DEPARTURE_TIME else UiTextAviation.MF_ARRIVAL_TIME)
    FlightLocalTimePicker(label, null, tag, "$tag-time", time, choosing, onChoosing, onChange)
    val choices = problems.filterIsInstance<ManualFlightProblem.TimeAmbiguous>().firstOrNull { it.end == end }?.offsets.orEmpty()
    if (choices.isNotEmpty() || offset.isNotEmpty()) {
        Text(strings.text(UiTextAviation.MF_OFFSET), style = MaterialTheme.typography.labelMedium)
        FlowRow(Modifier.testTag("$tag-offset"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            choices.ifEmpty { listOf(offset) }.forEach { value ->
                FilterChip(selected = offset == value, onClick = {
                    focus.clearFocus(force = true)
                    onOffset(if (offset == value) "" else value)
                }, label = { Text("UTC$value") })
            }
        }
    }
}

@Composable
private fun CaptureField(
    value: String, change: (String) -> Unit, label: String, tag: String, searchHint: String? = null
) {
    val fill = MaterialTheme.colorScheme.surfaceContainerHigh
    TextField(
        value, change, singleLine = true, modifier = Modifier.fillMaxWidth().testTag(tag),
        shape = MaterialTheme.shapes.medium,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = fill, unfocusedContainerColor = fill,
            unfocusedIndicatorColor = Color.Transparent
        ),
        leadingIcon = { Icon(if (searchHint == null) TripventoryIcons.Flight else Icons.Default.Search, null) },
        label = { Text(label) },
        placeholder = if (searchHint == null) null else ({ Text(searchHint) })
    )
}

@Composable
private fun AirportVisitForm(catalogue: AirportOfflineCatalogue, onSave: (AirportSnapshotEntryDto, String) -> Unit) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var airport by remember { mutableStateOf<AirportSnapshotEntryDto?>(null) }
    var date by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(16.dp).testTag("airport-visit-form")) {
        Text(strings.text(UiTextAviation.MF_VISIT_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(strings.text(UiTextAviation.MF_VISIT_INTRO), style = MaterialTheme.typography.bodySmall)
        LocalAirportPicker(strings.text(UiTextAviation.MF_VISIT_PICK), airport, { airport = it }, catalogue, "visit-airport")
        StepDateField(date, { date = it }, strings.text(UiTextAviation.MF_VISIT_DATE), "airport-visit-date", optional = false, compact = true)
        Button(
            onClick = { airport?.let { focus.clearFocus(force = true); onSave(it, date); airport = null; date = "" } },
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
    var matches by remember(query, selected, catalogue) { mutableStateOf<List<AirportSnapshotEntryDto>?>(null) }
    LaunchedEffect(query, selected, catalogue) {
        if (selected == null && query.trim().length >= 2) {
            delay(120)
            matches = catalogue.search(query.trim(), 6)
        }
    }
    if (selected != null) {
        Row(Modifier.fillMaxWidth().testTag("$tag-selected"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                AirportSummary(strings, selected)
            }
            TextButton(onClick = { focus.clearFocus(force = true); onSelected(null); query = "" }) { Text(strings.text(UiTextAviation.MF_CLEAR)) }
        }
    } else {
        CaptureField(query, { query = it }, label, tag, strings.text(UiTextAviation.MF_SEARCH_HINT))
        matches?.forEach { airport ->
            Surface(
                onClick = { focus.clearFocus(force = true); query = ""; onSelected(airport) },
                shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth().testTag("$tag-result-${airport.iataCode}")
            ) {
                Column(Modifier.padding(12.dp)) { AirportSummary(strings, airport) }
            }
        }
        if (matches?.isEmpty() == true) {
            Text(strings.text(UiTextAviation.MF_NO_MATCH), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun AirportSummary(strings: UiStrings, airport: AirportSnapshotEntryDto) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(airport.iataCode, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        val place = listOfNotNull(airport.cityName, airport.countryName).joinToString(" · ")
        if (place.isNotBlank()) Text(place, style = MaterialTheme.typography.labelLarge)
    }
    Text(airportTitle(strings, airport), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Airports that are no longer active stay selectable (old flights get imported) but are labelled. */
private fun airportTitle(strings: UiStrings, airport: AirportSnapshotEntryDto): String {
    val base = airport.name
    return if (airport.lifecycleStatus.equals("ACTIVE", ignoreCase = true)) base
    else "$base · ${localizedAirportLifecycleStatus(strings, airport.lifecycleStatus)}"
}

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
