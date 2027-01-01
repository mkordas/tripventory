package io.tripventory.compose.story

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.FlightLocalTimePicker
import io.tripventory.compose.LocalAirportPicker
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StepDateField
import io.tripventory.compose.StepYearField
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextAviation
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.rememberToday
import io.tripventory.shared.api.AirportOptionDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.StoryFlightDraftDto
import io.tripventory.shared.flight.StoryFlightEdit
import io.tripventory.shared.flight.applyEdit
import io.tripventory.shared.flight.needsTimes
import io.tripventory.shared.flight.storyFlightNumber

/** Airport search for the flight editor; absent where the host has no offline catalogue. */
internal val LocalStoryAirports = staticCompositionLocalOf<AirportOfflineCatalogue?> { null }

private val FLIGHT_NUMBER = Regex("[A-Z0-9]{2,3}\\d{1,4}[A-Z]?")

/** Zero counts are noise: a story with only flights reads "Flights: 4". */
internal fun storyReviewSummary(strings: UiStrings, journeys: Int, visits: Int, flights: Int): String {
    val parts = strings.text(UiTextStory.REVIEW_SUMMARY, journeys, visits, flights).split(" · ")
    val counts = listOf(journeys, visits, flights)
    return parts.filterIndexed { index, _ -> counts.getOrNull(index) != 0 }.joinToString(" · ")
}

/** Server details are English; show only localized text. */
internal fun storySaveError(error: Exception, transient: Boolean): String =
    if (!transient && error is ApiCallException && error.statusCode == 409) UiTextStory.REVIEW_SAVE_CONFLICT else ""

/** Flight strip card: route, what is known, and edit/remove actions. Editing happens inline. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StoryFlightCard(
    flight: StoryFlightDraftDto,
    onToggleIncluded: (() -> Unit)? = null,
    onUpdate: ((StoryFlightDraftDto) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    val scheme = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    var editing by remember { mutableStateOf(false) }
    val needsTimes = flight.included && flight.needsTimes
    val warn = needsTimes || (flight.included && flight.invalidFlightDate) || flight.needsAirportChoice || flight.needsPassengerConfirmation
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = scheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, if (warn) TripventorySemanticColors.warning.copy(alpha = 0.6f) else scheme.outlineVariant),
        modifier = modifier.fillMaxWidth().testTag("story-flight-card-${flight.clientKey}")
    ) {
        Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().alpha(if (flight.included) 1f else 0.5f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier.size(40.dp).background(scheme.primaryContainer, RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(TripventoryIcons.Flight, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(20.dp))
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val unknown = strings.text(UiTextStory.EDITOR_UNKNOWN)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(flight.originIata ?: flight.originLabel ?: unknown, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                        Text(flight.destinationIata ?: flight.destinationLabel ?: unknown, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    val date = flight.knownMonthDay?.let(strings::flightMonthDay) ?: if (flight.invalidFlightDate) unknown else flight.departureDate?.takeIf { flight.timePrecision == "DATE_ONLY" || flight.timePrecision == "EXACT_INSTANT" }
                        ?.let(strings::date)
                        ?: flight.knownYear?.toString()
                        ?: flight.departureDate?.take(7)
                        ?: unknown
                    val times = listOfNotNull(flight.departureTime, flight.arrivalTime).takeIf { it.size == 2 }?.joinToString("–")
                    Text(
                        listOfNotNull(
                            date,
                            times,
                            storyFlightNumber(flight.flightNumber),
                            strings.text(UiTextStory.FLIGHT_PLANNED).takeIf { flight.status == "PLANNED" }
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant
                    )
                }
            }
            if (flight.included && flight.invalidFlightDate && !editing) {
                Text(strings.text(UiTextAviation.MF_P_DATE_MISSING, strings.text(UiTextAviation.MF_DEPARTURE_DATE)),
                    style = MaterialTheme.typography.labelMedium, color = TripventorySemanticColors.warning)
            }
            if (flight.needsAirportChoice && !editing) {
                Text(
                    strings.text(UiTextStory.FLIGHT_PICK),
                    style = MaterialTheme.typography.labelMedium,
                    color = TripventorySemanticColors.warning,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
            if (needsTimes && !editing) {
                Text(
                    strings.text(UiTextStory.FLIGHT_ADD_TIMES),
                    style = MaterialTheme.typography.labelMedium,
                    color = TripventorySemanticColors.warning,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                if (onToggleIncluded != null) {
                    TextButton(
                        onClick = { focus.clearFocus(force = true); editing = false; onToggleIncluded() },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("story-toggle-flight-${flight.clientKey}")
                    ) {
                        Text(
                            strings.text(if (flight.included) UiTextStory.REVIEW_REMOVE else UiTextStory.REVIEW_RESTORE),
                            color = if (flight.included) scheme.onSurfaceVariant else scheme.primary
                        )
                    }
                }
                if (onUpdate != null && flight.included && !editing) {
                    FilledTonalButton(
                        onClick = { focus.clearFocus(force = true); editing = true },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("story-edit-flight-${flight.clientKey}")
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.padding(end = 8.dp).size(16.dp))
                        Text(strings.text(UiTextStory.FLIGHT_DETAILS))
                    }
                }
            }
            if (editing && onUpdate != null) {
                StoryFlightEditor(flight, onApply = { editing = false; onUpdate(it) }, onCancel = { editing = false })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StoryFlightEditor(flight: StoryFlightDraftDto, onApply: (StoryFlightDraftDto) -> Unit, onCancel: () -> Unit) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val today = rememberToday()
    val tag = "story-flight-${flight.clientKey}"
    val exactDate = flight.departureDate?.takeIf {
        !flight.invalidFlightDate && (flight.timePrecision == "DATE_ONLY" || flight.timePrecision == "EXACT_INSTANT")
    }
    var number by remember { mutableStateOf(storyFlightNumber(flight.flightNumber).orEmpty()) }
    var date by remember { mutableStateOf(exactDate.orEmpty()) }
    var departure by remember { mutableStateOf(flight.departureTime.orEmpty()) }
    var arrival by remember { mutableStateOf(flight.arrivalTime.orEmpty()) }
    var origin by remember { mutableStateOf(flight.originAirportId to flight.originIata) }
    var destination by remember { mutableStateOf(flight.destinationAirportId to flight.destinationIata) }

    val numberValid = number.isBlank() || FLIGHT_NUMBER.matches(number.filterNot(Char::isWhitespace).uppercase())
    val halfTimed = departure.isBlank() != arrival.isBlank()
    val sameAirport = origin.first != null && origin.first == destination.first

    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        StoryFlightAirport(strings.text(UiTextAviation.MF_ORIGIN), "$tag-origin", origin, flight.originOptions) { origin = it }
        StoryFlightAirport(strings.text(UiTextAviation.MF_DESTINATION), "$tag-destination", destination, flight.destinationOptions) { destination = it }
        var year by remember(flight.clientKey) { mutableStateOf("") }
        flight.knownMonthDay?.let { monthDay ->
            StepYearField(
                value = year,
                onValueChange = { year = it; date = completeFlightDate(it, monthDay).orEmpty() },
                label = strings.text(UiText.YEAR) + " · " + strings.flightMonthDay(monthDay),
                tag = "$tag-year"
            )
            if (year.isNotEmpty() && date.isEmpty()) {
                Text(strings.text(UiTextAviation.MF_P_DATE_MISSING, strings.text(UiTextAviation.MF_DEPARTURE_DATE)),
                    color = TripventorySemanticColors.warning)
            }
        }
        StepDateField(
            value = date, onValueChange = { date = it; year = "" }, label = strings.text(UiTextAviation.MF_DEPARTURE_DATE),
            tag = "$tag-date", allowFuture = true, optional = false
        )
        if (date.isNotBlank()) {
            StoryFlightClock(strings.text(UiTextAviation.MF_DEPARTURE_TIME), "$tag-departure", departure) { departure = it }
            StoryFlightClock(strings.text(UiTextAviation.MF_ARRIVAL_TIME), "$tag-arrival", arrival) { arrival = it }
        }
        OutlinedTextField(
            value = number,
            onValueChange = { number = it.take(12) },
            label = { Text(strings.text(UiTextAviation.MF_FLIGHT_NUMBER)) },
            isError = !numberValid,
            supportingText = if (numberValid) null else ({ Text(strings.text(UiTextAviation.MF_P_NUMBER)) }),
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("$tag-number")
        )
        val problem = when {
            sameAirport -> UiTextAviation.MF_P_SAME
            date.isNotBlank() && halfTimed -> UiTextStory.FLIGHT_BOTH_TIMES
            else -> null
        }
        problem?.let { Text(strings.text(it), style = MaterialTheme.typography.bodySmall, color = TripventorySemanticColors.warning) }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            TextButton(onClick = { focus.clearFocus(force = true); onCancel() }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(strings.text(UiText.COMMON_CANCEL))
            }
            Button(
                onClick = {
                    focus.clearFocus(force = true)
                    onApply(
                        flight.applyEdit(
                            StoryFlightEdit(
                                number, origin.first, origin.second, destination.first, destination.second,
                                date.ifBlank { null }, departure, arrival
                            ),
                            today.toString()
                        )
                    )
                },
                enabled = numberValid && problem == null && origin.first != null && destination.first != null &&
                    (date.isNotBlank() || (!flight.invalidFlightDate && (flight.timePrecision in setOf("YEAR", "MONTH") || flight.originAirportId != null || flight.needsAirportChoice))),
                modifier = Modifier.heightIn(min = 48.dp).testTag("$tag-apply")
            ) { Text(strings.text(UiText.COMMON_OK)) }
        }
    }
}

/** Another airport of the same city in one tap, or any airport through the offline search. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StoryFlightAirport(
    label: String,
    tag: String,
    selected: Pair<String?, String?>,
    options: List<AirportOptionDto>,
    onSelect: (Pair<String?, String?>) -> Unit
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val catalogue = LocalStoryAirports.current
    var searching by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<AirportSnapshotEntryDto?>(null) }
    LaunchedEffect(picked) {
        picked?.let { onSelect(it.geoEntityId to it.iataCode); searching = false; picked = null }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val choices: List<Pair<String?, String?>> =
                options.map { Pair<String?, String?>(it.id, it.code) }
            (if (selected.first == null || choices.any { it.first == selected.first }) choices else listOf(selected) + choices).forEach { choice ->
                FilterChip(
                    selected = choice.first == selected.first,
                    onClick = { focus.clearFocus(force = true); searching = false; onSelect(choice.first to choice.second) },
                    label = { Text(choice.second ?: strings.text(UiTextStory.EDITOR_UNKNOWN)) }
                )
            }
            if (catalogue != null) {
                TextButton(onClick = { focus.clearFocus(force = true); searching = !searching }, modifier = Modifier.testTag("$tag-change")) {
                    Text(strings.text(if (selected.first == null) UiTextStory.FLIGHT_PICK else UiTextStory.FLIGHT_OTHER_AIRPORT))
                }
            }
        }
        if (searching && catalogue != null) LocalAirportPicker(label, picked, { picked = it }, catalogue, tag)
    }
}

@Composable
private fun StoryFlightClock(label: String, tag: String, time: String, onTime: (String) -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    FlightLocalTimePicker(label, null, tag, "$tag-time", time, choosing, { choosing = it }, onTime)
}
