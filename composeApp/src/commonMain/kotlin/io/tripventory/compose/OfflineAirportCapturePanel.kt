package io.tripventory.compose

import io.tripventory.compose.map.TerritoryNames
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.DateRange
import io.tripventory.compose.explore.WhenPick
import io.tripventory.compose.explore.WhenPicker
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
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.runtime.rememberCoroutineScope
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
import kotlinx.coroutines.launch
import kotlin.time.Clock

/**
 * Offline capture of flights. Everything here works from the on-device airport copy and the local
 * queue; nothing waits for the network, so it stays fast on a weak connection. Syncing is the caller's job.
 */
@Composable
internal fun OfflineAirportCapturePanel(
    catalogue: AirportOfflineCatalogue,
    notice: String?,
    newFlightMutationId: () -> String,
    onSaveFlight: suspend (ManualFlightDto, String) -> Boolean,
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
            modifier = Modifier.testTag("manual-flight-card"),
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
                    ManualFlightForm(catalogue, newFlightMutationId, onSaveFlight, api)
                } else {
                    Text(strings.text(UiTextAviation.MF_NO_CATALOGUE), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
        }
    }
}

internal class ManualFlightSubmission(private val newId: () -> String) {
    data class Attempt(val flight: ManualFlightDto, val id: String)
    private var retry: Attempt? = null
    fun attempt(flight: ManualFlightDto): Attempt =
        retry?.takeIf { it.flight.copy(status = flight.status) == flight } ?: Attempt(flight, newId()).also { retry = it }

    // Retain a failed attempt for safe retry. Never clear a different draft edited while saving.
    fun complete(attempt: Attempt, durable: Boolean, unchanged: Boolean): Boolean {
        if (retry != attempt || !durable) return false
        retry = null
        return unchanged
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ManualFlightForm(
    catalogue: AirportOfflineCatalogue, newMutationId: () -> String,
    onSave: suspend (ManualFlightDto, String) -> Boolean, api: FlightApi?
) {
    val strings = LocalUiStrings.current
    var number by remember { mutableStateOf("") }
    var excludeFromSharing by remember { mutableStateOf(false) }
    var origin by remember { mutableStateOf<AirportSnapshotEntryDto?>(null) }
    var destination by remember { mutableStateOf<AirportSnapshotEntryDto?>(null) }
    var departure by remember { mutableStateOf(WhenPick()) }
    var editingDay by remember { mutableStateOf(false) }
    val depDate = departure.start?.toString().orEmpty()
    var depTime by remember { mutableStateOf("") }
    var arrDate by remember { mutableStateOf("") }
    var arrTime by remember { mutableStateOf("") }
    var depOffset by remember { mutableStateOf("") }
    var arrOffset by remember { mutableStateOf("") }
    var carrier by remember { mutableStateOf("") }
    // The way back for the flight saved last, offered until another airport is picked.
    var returnRoute by remember { mutableStateOf<Pair<AirportSnapshotEntryDto, AirportSnapshotEntryDto>?>(null) }
    var choosingClock by remember { mutableStateOf<FlightEnd?>(null) }
    var showProblems by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val submission = remember { ManualFlightSubmission(newMutationId) }

    fun local(date: String, time: String) = if (date.isBlank() || time.isBlank()) "" else "${date}T$time"
    val focus = LocalFocusManager.current
    val hasTimes = depTime.isNotBlank() || arrTime.isNotBlank()
    fun clearTimes() {
        choosingClock = null
        depTime = ""; arrTime = ""; depOffset = ""; arrOffset = ""
    }
    fun draftFromCurrentInputs(): ManualFlightDraft? {
        val date = departure.start?.toString().orEmpty()
        val withTimes = depTime.isNotBlank() || arrTime.isNotBlank()
        return when {
            departure.year == null -> null
            departure.month == null -> ManualFlightDraft(number, origin, destination, departure.year.toString(), "",
                timePrecision = FlightTimePrecision.YEAR, carrierCode = carrier.ifBlank { null })
            departure.day == null -> ManualFlightDraft(number, origin, destination,
                "${departure.year}-${departure.month.toString().padStart(2, '0')}", "",
                timePrecision = FlightTimePrecision.MONTH, carrierCode = carrier.ifBlank { null })
            !withTimes -> ManualFlightDraft(number, origin, destination, date, arrDate,
                timePrecision = FlightTimePrecision.DATE_ONLY, carrierCode = carrier.ifBlank { null })
            else -> ManualFlightDraft(number, origin, destination, local(date, depTime), local(arrDate, arrTime),
                depOffset.ifBlank { null }, arrOffset.ifBlank { null })
        }
    }
    val draft = draftFromCurrentInputs()
    val plan = draft?.let { ManualFlightPlanner.plan(it, Clock.System.now()) }
    val problems = (plan as? ManualFlightPlan.Invalid)?.problems.orEmpty()

    Column(Modifier.fillMaxWidth().testTag("manual-flight-form"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 680.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val panel = if (wide) Modifier.weight(1f) else Modifier.fillMaxWidth()
                FlightEndpoint(true, origin, { origin = it; depOffset = ""; returnRoute = null }, catalogue, panel)
                FlightEndpoint(false, destination, { destination = it; arrOffset = ""; returnRoute = null }, catalogue, panel)
            }
        }
        if (origin != null && destination != null) {
            ReverseRouteButton(strings, "manual-reverse-route") {
                focus.clearFocus(force = true)
                origin = destination.also { destination = origin }
                depOffset = ""; arrOffset = ""
            }
        }
        returnRoute?.let { (from, to) ->
            DisableSelection {
                FilledTonalButton(
                    onClick = {
                        focus.clearFocus(force = true)
                        origin = from; destination = to; returnRoute = null
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("manual-return-flight")
                ) { Text(strings.text(UiTextAviation.MF_RETURN_FLIGHT, from.iataCode, to.iataCode)) }
            }
        }
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                @Composable
                fun departureHeading() {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.DateRange, null, tint = MaterialTheme.colorScheme.primary)
                        Text(strings.text(UiTextAviation.MF_WHEN), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        if (depDate.isNotEmpty()) {
                            TextButton(onClick = {
                                focus.clearFocus(force = true)
                                editingDay = !editingDay
                                choosingClock = null
                            }, modifier = Modifier.testTag("manual-departure-date")) {
                                Text(if (editingDay) strings.text(UiText.COMMON_OK) else strings.date(depDate) + " ▾")
                            }
                        }
                    }
                }
                @Composable
                fun collapsedDepartureDateField() {
                    val colors = MaterialTheme.colorScheme
                    DisableSelection {
                        Surface(
                            onClick = {
                                focus.clearFocus(force = true)
                                editingDay = true
                                choosingClock = null
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = Color.Transparent,
                            border = BorderStroke(1.dp, colors.outline),
                            modifier = Modifier.fillMaxWidth().testTag("manual-departure-date")
                        ) {
                            Row(
                                Modifier.heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    Text(strings.text(UiTextAviation.MF_WHEN), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                                    Text(strings.date(depDate), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                                }
                                Icon(Icons.Default.DateRange, contentDescription = null, tint = colors.onSurfaceVariant)
                            }
                        }
                    }
                }
                @Composable
                fun departureClock() {
                    LocalClock(FlightEnd.DEPARTURE, depTime, { depTime = it; depOffset = "" }, problems, depOffset,
                        choosingClock == FlightEnd.DEPARTURE, { choosingClock = if (it) FlightEnd.DEPARTURE else null }) { depOffset = it }
                }
                @Composable
                fun arrivalFields() {
                    if (arrDate.isEmpty()) {
                        FilterChip(selected = false, onClick = {
                            focus.clearFocus(force = true)
                            arrDate = depDate
                        }, label = { Text(strings.text(UiTextAviation.MF_SAME_DAY)) }, modifier = Modifier.testTag("manual-arrival-same-day"))
                    }
                    StepDateField(arrDate, { next ->
                        arrDate = next
                        arrOffset = ""
                        if (next.isEmpty()) {
                            arrTime = ""
                            if (choosingClock == FlightEnd.ARRIVAL) choosingClock = null
                        }
                    }, strings.text(UiTextAviation.MF_ARRIVAL_DATE),
                        "manual-arrival-date", allowFuture = true, optional = false, compact = false)
                    if (arrDate.isNotEmpty()) {
                        LocalClock(FlightEnd.ARRIVAL, arrTime, { arrTime = it; arrOffset = "" }, problems, arrOffset,
                            choosingClock == FlightEnd.ARRIVAL, { choosingClock = if (it) FlightEnd.ARRIVAL else null }) { arrOffset = it }
                    }
                }
                if (depDate.isEmpty() || editingDay) {
                    departureHeading()
                    Text(strings.text(UiTextAviation.MF_WHEN_HINT), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    WhenPicker(departure, { next ->
                        if (next.start != departure.start) {
                            arrDate = ""
                            clearTimes()
                        }
                        departure = next
                        editingDay = false
                        showProblems = false
                    }, latestSelectable(rememberToday(), allowFuture = true), "manual-departure-date",
                        showToday = false, showEnd = false)
                } else {
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        // Match the two airport cards above. At larger font scales the
                        // single-column layout is still available without clipping.
                        val wide = maxWidth >= 680.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
                        if (wide) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp),
                                verticalAlignment = Alignment.Top) {
                                Column(Modifier.weight(1f).testTag("manual-departure-moment"),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    collapsedDepartureDateField()
                                    departureClock()
                                }
                                Column(Modifier.weight(1f).testTag("manual-arrival-moment"),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    arrivalFields()
                                }
                            }
                        } else {
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                collapsedDepartureDateField()
                                departureClock()
                                arrivalFields()
                            }
                        }
                    }
                    if (hasTimes) {
                        TextButton(onClick = {
                            focus.clearFocus(force = true)
                            clearTimes()
                            showProblems = false
                        }, modifier = Modifier.testTag("manual-clear-times")) { Text(strings.text(UiTextAviation.MF_CLEAR_TIMES)) }
                    }
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 680.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val field = if (wide) Modifier.weight(1f) else Modifier.fillMaxWidth()
                CaptureField(number, { number = it }, strings.text(UiTextAviation.MF_FLIGHT_NUMBER),
                    "manual-flight-number", modifier = field)
                if (!hasTimes && (number.isBlank() || carrier.isNotBlank())) {
                    CaptureField(carrier, { carrier = it }, strings.text(UiTextAviation.MF_CARRIER),
                        "manual-flight-carrier", modifier = field)
                }
            }
        }
        if (!hasTimes && number.isBlank()) {
            Text(strings.text(UiTextAviation.MF_NUMBER_OPTIONAL), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (plan is ManualFlightPlan.Ready) {
            Text(
                strings.text(if (plan.flight.status == "COMPLETED") UiTextAviation.MF_STATUS_COMPLETED else UiTextAviation.MF_STATUS_PLANNED),
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("manual-flight-status")
            )
            ManualFlightQualityWarningsBanner(plan.qualityWarnings, strings)
            if (plan.flight.status == "PLANNED") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(
                        checked = excludeFromSharing,
                        onCheckedChange = { excludeFromSharing = it },
                        enabled = !saving,
                        modifier = Modifier.testTag("manual-flight-private"),
                    )
                    Text(
                        strings.text(io.tripventory.compose.flight.share.UiTextFlyTogether.PRIVATE_FLIGHT),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        if (plan is ManualFlightPlan.Ready && api != null) FlightCountryImpactCard(plan.flight, api, strings)
        if (showProblems) {
            problems.forEach { problem ->
                Text(
                    problemText(strings, problem, depDate.isBlank() || (hasTimes && depTime.isBlank()), arrDate.isBlank() || (hasTimes && arrTime.isBlank())),
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("manual-flight-problem")
                )
            }
        }
        if (saveFailed) {
            Text(strings.text(UiTextAviation.MF_SAVE_FAILED), color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("manual-flight-save-failed"))
        }
        // A single real tap on Save must activate it, not select its label in the app-wide SelectionContainer.
        DisableSelection {
            Button(
                onClick = {
                    if (!saving && plan is ManualFlightPlan.Ready) {
                        focus.clearFocus(force = true)
                        val attempt = submission.attempt(plan.flight.copy(
                            excludeFromRecurringSharing = excludeFromSharing && plan.flight.status == "PLANNED",
                        ))
                        val submittedDraft = draft
                        saving = true
                        saveFailed = false
                        scope.launch {
                            try {
                                val durable = onSave(attempt.flight, attempt.id)
                                saveFailed = !durable
                                if (submission.complete(attempt, durable, draftFromCurrentInputs() == submittedDraft && !editingDay && choosingClock == null)) {
                                    returnRoute = destination?.let { from -> origin?.let { to -> from to to } }
                                    number = ""; carrier = ""; origin = null; destination = null
                                    excludeFromSharing = false
                                    departure = WhenPick(); editingDay = false; arrDate = ""
                                    clearTimes()
                                    showProblems = false
                                }
                            } finally {
                                saving = false
                            }
                        }
                    } else if (!saving) showProblems = true
                },
                enabled = !saving && draft != null && choosingClock == null && !editingDay,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("manual-flight-save")
            ) { Text(strings.text(if (saving) UiText.SAVING else UiTextAviation.MF_SAVE)) }
        }
    }
}

@Composable
internal fun ReverseRouteButton(strings: UiStrings, tag: String, onClick: () -> Unit) {
    // As with Save, a single real tap must activate it, not select the label.
    DisableSelection {
        TextButton(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp).testTag(tag)) {
            Text("⇅ " + strings.text(UiTextAviation.MF_REVERSE_ROUTE))
        }
    }
}

@Composable
private fun FlightEndpoint(
    departure: Boolean, airport: AirportSnapshotEntryDto?, onSelect: (AirportSnapshotEntryDto?) -> Unit,
    catalogue: AirportOfflineCatalogue, modifier: Modifier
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
    value: String, change: (String) -> Unit, label: String, tag: String, searchHint: String? = null,
    modifier: Modifier = Modifier.fillMaxWidth()
) {
    val fill = MaterialTheme.colorScheme.surfaceContainerHigh
    TextField(
        value, change, singleLine = true, modifier = modifier.testTag(tag),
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
        val place = listOfNotNull(airport.cityName, airport.countryName?.let { TerritoryNames.localize(it, strings.language) }).joinToString(" · ")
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
