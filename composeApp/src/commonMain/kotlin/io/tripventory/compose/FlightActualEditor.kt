package io.tripventory.compose

import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.flight.ManualFlightPlanner
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import kotlinx.datetime.*
import kotlin.time.Duration.Companion.days

@Composable
internal fun FlightActualEditor(
    flight: SavedFlightOption, strings: UiStrings, onComplete: (SavedFlightOption, FlightCompletionInput) -> Unit,
    airports: Map<String, AirportSnapshotEntryDto>, catalogue: AirportOfflineCatalogue,
) {
    if (flight.status == "CANCELLED") return
    val focus = LocalFocusManager.current
    var editing by remember(flight.id, flight.rowVersion) { mutableStateOf(false) }
    FlightAction(if (editing) Icons.Filled.Close else Icons.Filled.Edit,
        { focus.clearFocus(force = true); editing = !editing }, Modifier.fillMaxWidth().testTag("flight-actual-toggle")) {
        Text(strings.text(when {
            editing -> UiTextAviation.ACTUAL_DETAILS_CLOSE
            flight.actualDepartureLocal != null -> UiTextAviation.ACTUAL_DETAILS_EDIT
            else -> UiTextAviation.ACTUAL_DETAILS_OPEN
        }))
    }
    if (!editing) return
    var aircraft by remember { mutableStateOf(flight.actualAircraftRegistration.orEmpty()) }
    var diverted by remember { mutableStateOf(flight.status == "DIVERTED") }
    val original = airports[flight.actualDestinationIata]
    var alternate by remember(original) { mutableStateOf(original) }
    val scheduled = flight.scheduledDestinationIata ?: flight.destinationIata
    val zone = if (!diverted) flight.actualArrivalZone ?: flight.arrivalZone else alternate?.timeZoneId
        ?: flight.actualArrivalZone?.takeIf { alternate != null && alternate == original }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (flight.status != "COMPLETED" && flight.status != "DIVERTED") {
            FilterChip(selected = diverted, onClick = { focus.clearFocus(force = true); diverted = !diverted },
                label = { Text(strings.text("flightd.diversion")) }, leadingIcon = { Icon(TripventoryIcons.Route, null) },
                modifier = Modifier.testTag("flight-actual-diversion"))
        }
        if (diverted) {
            LocalAirportPicker(strings.text(UiTextAviation.MF_DESTINATION), alternate, { alternate = it }, catalogue, "flight-actual-destination")
            if (alternate != null && alternate?.iataCode == scheduled) {
                Text(strings.text("flightd.other_airport"), color = MaterialTheme.colorScheme.error)
            }
        }
        val departure = ActualMoment(
            flight.actualDepartureLocal ?: flight.scheduledDepartureLocal, flight.actualDepartureOffset,
            flight.actualDepartureZone ?: flight.departureZone, flight.originIata, true, strings,
        )
        val arrival = ActualMoment(
            flight.actualArrivalLocal ?: flight.scheduledArrivalLocal?.let { scheduledTime ->
                val future = flight.scheduledArrivalInstant?.let { runCatching { kotlin.time.Instant.parse(it) }.getOrNull() }
                    ?.let { it > kotlin.time.Clock.System.now() } == true
                if (future) scheduledTime.take(10) else scheduledTime
            }, flight.actualArrivalOffset.takeIf { alternate == original },
            zone, if (diverted) alternate?.iataCode else scheduled, false, strings,
        )
        val ordered = departure != null && arrival != null && arrival.instant > departure.instant
        if (!ordered && departure != null && arrival != null) {
            Text(strings.text(UiTextAviation.MF_P_ORDER), color = MaterialTheme.colorScheme.error)
        }
        OutlinedTextField(aircraft, { aircraft = it.uppercase() }, singleLine = true,
            leadingIcon = { Icon(TripventoryIcons.Flight, null) }, shape = MaterialTheme.shapes.medium,
            label = { Text(strings.text(UiText.AIRCRAFT_OPTIONAL)) }, modifier = Modifier.fillMaxWidth().testTag("flight-actual-registration"))
        Button(
            onClick = {
                focus.clearFocus(force = true)
                if (departure != null && arrival != null && zone != null) {
                    onComplete(flight, FlightCompletionInput(departure.local, departure.offset.toString(), arrival.local,
                        arrival.offset.toString(), aircraft.trim(), if (diverted) alternate?.iataCode.orEmpty() else "", zone))
                }
            },
            enabled = ordered && (!diverted || alternate != null && alternate?.iataCode != scheduled),
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("flight-actual-save"),
        ) { Text(strings.text(if (diverted) UiText.SAVE_DIVERTED else UiText.SAVE_COMPLETED)) }
    }
}

private data class MomentChoice(val local: String, val offset: UtcOffset) {
    val instant = LocalDateTime.parse(local).toInstant(offset)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActualMoment(
    initial: String?, initialOffset: String?, zoneId: String?, code: String?, departure: Boolean, strings: UiStrings,
): MomentChoice? {
    val tag = if (departure) "flight-actual-departure" else "flight-actual-arrival"
    val label = strings.text(if (departure) UiTextAviation.FLIGHT_DETAIL_DEPARTURE else UiTextAviation.FLIGHT_DETAIL_ARRIVAL)
    var date by remember { mutableStateOf(initial.orEmpty().take(10)) }
    var time by remember { mutableStateOf(initial.orEmpty().substringAfter('T', "")) }
    val local = if (time.length == 5) date + "T" + time + ":00" else date + "T" + time
    val offsets = remember(local, zoneId) {
        val wall = runCatching { LocalDateTime.parse(local) }.getOrNull()
        if (wall == null || zoneId == null) null else actualFlightOffsets(wall, zoneId)
    }
    var selected by remember(local, zoneId, initialOffset) {
        mutableStateOf(offsets?.singleOrNull() ?: offsets?.firstOrNull { it.toString() == initialOffset })
    }
    var choosing by remember { mutableStateOf(false) }
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FlightLocalTimePicker(label, code, tag, "$tag-local", time, choosing, { choosing = it }, { time = it })
            StepDateField(date, { date = it }, strings.text(if (departure) UiTextAviation.MF_DEPARTURE_DATE else UiTextAviation.MF_ARRIVAL_DATE),
                "$tag-date", optional = false)
            when {
                offsets == null && code != null && time.isNotEmpty() && date.isNotEmpty() -> Text(strings.text(UiTextAviation.MF_P_ZONE, label), color = MaterialTheme.colorScheme.error)
                offsets?.isEmpty() == true -> Text(strings.text(UiTextAviation.MF_P_NONEXISTENT, label), color = MaterialTheme.colorScheme.error)
                offsets != null && offsets.size > 1 -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    offsets.forEach { offset ->
                        FilterChip(selected == offset, { selected = offset }, { Text("UTC$offset") })
                    }
                }
            }
        }
    }
    return if (choosing) null else selected?.let { MomentChoice(local, it) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FlightLocalTimePicker(
    label: String, code: String?, tag: String, buttonTag: String, time: String,
    choosing: Boolean, onChoosing: (Boolean) -> Unit, onTime: (String) -> Unit
) {
    val focus = LocalFocusManager.current
    var hour by remember { mutableStateOf<Int?>(null) }
    var tens by remember { mutableStateOf<Int?>(null) }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Column(Modifier.align(Alignment.CenterVertically)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            code?.let { Text(it, style = MaterialTheme.typography.titleLarge) }
        }
        // The global app SelectionContainer must not select the clock's numerals instead of activating its button.
        DisableSelection {
            FilledTonalButton(onClick = { focus.clearFocus(force = true); onChoosing(!choosing); hour = null; tens = null },
                modifier = Modifier.heightIn(min = 48.dp).testTag(buttonTag)) {
                Icon(TripventoryIcons.Schedule, null, Modifier.size(18.dp))
                val displayTime = time.take(5)
                Text(
                    displayTime.ifEmpty { "--:--" },
                    Modifier.padding(start = 8.dp),
                    style = MaterialTheme.typography.titleLarge,
                    letterSpacing = if (displayTime.isEmpty()) 2.sp else 0.sp
                )
            }
        }
    }
    if (choosing) {
        val parts = clockParts(time.take(5))
        val minutes = hour != null
        val step = if (!minutes) "hour" else if (tens == null) "tens" else "minute"
        Text(if (minutes) formatClock(hour ?: 0, 0).take(3) + (tens?.toString() ?: "–") + "–" else "––:" + time.take(5).takeLast(2).ifEmpty { "––" },
            style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        DisableSelection {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                repeat(if (!minutes) 24 else if (tens == null) 6 else 10) { digit ->
                    val n = if (minutes) (tens?.let { it * 10 + digit } ?: (digit * 10)) else digit
                    val active = n == (if (minutes) parts?.second else parts?.first)
                    TextButton(onClick = {
                        focus.clearFocus(force = true)
                        if (minutes && tens == null) {
                            tens = digit
                        } else if (minutes) {
                            onTime(formatClock(hour ?: 0, n))
                            onChoosing(false)
                        } else {
                            hour = n
                        }
                    }, modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("$tag-$step-$n"),
                        contentPadding = PaddingValues(4.dp),
                        colors = ButtonDefaults.textButtonColors(containerColor = if (active) MaterialTheme.colorScheme.primaryContainer
                            else androidx.compose.ui.graphics.Color.Transparent)) {
                        Text(if (step == "tens") "$digit–" else n.toString().padStart(2, '0'))
                    }
                }
            }
        }
    }
}

/** Browser builds resolve IANA zones through Intl. Round-trip each candidate to reject gaps and retain both repeated hours. */
internal fun actualFlightOffsets(local: LocalDateTime, zoneId: String): List<UtcOffset>? {
    val zone = runCatching { TimeZone.of(zoneId) }.getOrNull()
    if (zone != null) return ManualFlightPlanner.validOffsets(local, zone)
    val guess = local.toInstant(UtcOffset.ZERO)
    val before = airportOffsetAt(guess - 1.days, zoneId) ?: return null
    val after = airportOffsetAt(guess + 1.days, zoneId) ?: return null
    return listOf(before, after).distinct().filter { airportOffsetAt(local.toInstant(it), zoneId) == it }
        .sortedByDescending { it.totalSeconds }
}
