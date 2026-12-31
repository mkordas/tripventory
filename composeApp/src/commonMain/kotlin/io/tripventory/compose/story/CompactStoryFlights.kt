package io.tripventory.compose.story

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextAviation
import io.tripventory.compose.rememberToday
import io.tripventory.shared.api.StoryFlightDraftDto
import io.tripventory.shared.api.StoryMissingFlightDto
import io.tripventory.shared.flight.needsTimes
import io.tripventory.shared.flight.storyFlightNumber

internal fun UiStrings.flightMonthDay(value: String): String {
    val month = value.substringBefore('-').toIntOrNull() ?: return value
    val day = value.substringAfter('-').toIntOrNull() ?: return value
    return "$day ${monthName(month)}"
}

private const val ADD_FLIGHT = "new-flight"

internal fun UiStrings.flightSaveLabel(count: Int): String = text(
    when {
        count == 1 -> UiTextStory.FLIGHT_SAVE_ONE
        language.code == "pl" && count % 10 in 2..4 && count % 100 !in 12..14 -> UiTextStory.FLIGHT_SAVE_FEW
        else -> UiTextStory.FLIGHT_SAVE_MANY
    }, count
)

@Composable
internal fun MissingFlightPanel(
    missing: List<StoryMissingFlightDto>, editor: String?, enabled: Boolean, onEditor: (String?) -> Unit,
    onAdd: (StoryFlightDraftDto, StoryMissingFlightDto?) -> Unit, onEditTranscript: () -> Unit, onToggleMissing: (String) -> Unit
) {
    val strings = LocalUiStrings.current
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, TripventorySemanticColors.warning),
        modifier = Modifier.fillMaxWidth().testTag("story-missing-flights")
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(strings.text(UiTextStory.FLIGHT_MISSING), color = TripventorySemanticColors.warning,
                style = MaterialTheme.typography.titleSmall)
            val focus = LocalFocusManager.current
            TextButton(
                onClick = { focus.clearFocus(force = true); onEditTranscript() },
                enabled = enabled, modifier = Modifier.testTag("story-review-edit-text")
            ) { Text(strings.text(UiTextStory.REVIEW_EDIT_TEXT)) }
            missing.forEachIndexed { index, route ->
                key(route.clientKey) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(route.origin, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium)
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(18.dp))
                        Text(route.destination, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium)
                    }
                    route.departureDate?.let { Text(if (it.length == 5) strings.flightMonthDay(it) else strings.date(it), style = MaterialTheme.typography.bodyMedium) }
                    if (!route.skipped) {
                        Text(strings.text(if (route.reason == "CONFIRM_ROUTE") UiTextStory.FLIGHT_VERIFY_ROUTE else UiTextStory.FLIGHT_PICK))
                        AddFlight(route, index, editor, enabled, onEditor) { onAdd(it, route) }
                    }
                    TextButton(onClick = { onToggleMissing(route.clientKey) }, enabled = enabled && editor == null,
                        modifier = Modifier.testTag("story-skip-${route.clientKey}")) {
                        Text(strings.text(if (route.skipped) UiTextStory.REVIEW_RESTORE else UiTextStory.REVIEW_SKIP))
                    }
                }
            }
        }
    }
}

@Composable
private fun AddFlight(
    missing: StoryMissingFlightDto?, index: Int, editor: String?, enabled: Boolean, onEditor: (String?) -> Unit,
    onAdd: (StoryFlightDraftDto) -> Unit
) {
    if (LocalStoryAirports.current == null) return
    val strings = LocalUiStrings.current
    val id = missing?.let { "missing-${it.clientKey}" } ?: ADD_FLIGHT
    if (editor == id) {
        var proposed by remember(id) { mutableStateOf<StoryFlightDraftDto?>(null) }
        val draft = repairDraft("manual-$index", missing?.departureDate, rememberToday().toString())
        StoryFlightEditor(
            draft,
            onApply = {
                if (missing == null) {
                    onEditor(null)
                    onAdd(it)
                } else proposed = it
            },
            onCancel = { onEditor(null) })
        if (missing != null) proposed?.let { replacement ->
            val route = listOfNotNull(
                "${missing.origin} – ${missing.destination}", missing.departureDate?.let { if (it.length == 5) strings.flightMonthDay(it) else strings.date(it) }
            ).joinToString(" · ")
            AlertDialog(
                onDismissRequest = { proposed = null },
                title = { Text(strings.text(UiTextStory.FLIGHT_CONFIRM, route)) },
                text = {
                    Text("${replacement.originIata} – ${replacement.destinationIata} · " +
                        when (replacement.timePrecision) {
                            "YEAR" -> replacement.knownYear.toString()
                            "MONTH" -> requireNotNull(replacement.departureDate).take(7)
                            else -> strings.date(requireNotNull(replacement.departureDate))
                        })
                },
                confirmButton = {
                    TextButton(onClick = { onEditor(null); onAdd(replacement) }, enabled = enabled) {
                        Text(strings.text(UiTextStory.FLIGHT_ADD))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { proposed = null }) { Text(strings.text(UiTextStory.FLIGHT_DETAILS)) }
                }
            )
        }
    } else {
        TextButton(
            onClick = { onEditor(id) }, enabled = enabled && editor == null,
            modifier = Modifier.heightIn(min = 48.dp).testTag("story-add-flight-$index")
        ) {
            Icon(Icons.Default.Add, null)
            Text(strings.text(UiTextStory.FLIGHT_ADD), Modifier.padding(start = 6.dp))
        }
    }
}

@Composable
internal fun CompactStoryFlights(
    flights: List<StoryFlightDraftDto>, editor: String?, enabled: Boolean, allowAdd: Boolean,
    onEditor: (String?) -> Unit, onToggle: (String) -> Unit, onUpdate: (StoryFlightDraftDto) -> Unit,
    onAdd: (StoryFlightDraftDto) -> Unit
) {
    val strings = LocalUiStrings.current
    val split = flights.roundTripSplit()
    val scheme = MaterialTheme.colorScheme
    val dates = flights.map { flight ->
        when {
            flight.knownMonthDay != null -> strings.flightMonthDay(requireNotNull(flight.knownMonthDay))
            flight.invalidFlightDate -> null
            flight.knownYear != null -> flight.knownYear.toString()
            flight.timePrecision == "MONTH" -> flight.departureDate?.take(7)
            else -> flight.departureDate?.let(strings::date)
        } ?: strings.text(UiTextStory.EDITOR_UNKNOWN)
    }
    Column(
        Modifier.fillMaxWidth().testTag("story-standalone-records"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        flights.forEachIndexed { index, flight ->
            if (dates[index] != dates.getOrNull(index - 1)) {
                val direction = when {
                    split == null -> null
                    index == 0 -> strings.text(UiTextStory.FLIGHT_OUTBOUND)
                    else -> strings.text(UiTextStory.LEG_RETURN)
                }
                Text(listOfNotNull(direction, dates[index]).joinToString("  ·  "),
                    style = MaterialTheme.typography.titleSmall, color = scheme.primary,
                    modifier = Modifier.padding(vertical = 6.dp).semantics { heading() })
            }
            key(flight.clientKey) {
                FlightRow(flight, editor, enabled, onEditor, onToggle, onUpdate)
            }
        }
        if (allowAdd) AddFlight(null, 0, editor, enabled, onEditor, onAdd)
    }
}

@Composable
private fun FlightRow(
    flight: StoryFlightDraftDto, editor: String?, enabled: Boolean, onEditor: (String?) -> Unit,
    onToggle: (String) -> Unit, onUpdate: (StoryFlightDraftDto) -> Unit
) {
    val strings = LocalUiStrings.current
    val scheme = MaterialTheme.colorScheme
    val key = flight.clientKey
    val editing = editor == key
    val focus = LocalFocusManager.current
    val route = listOfNotNull(
        flight.originIata ?: flight.originLabel, flight.destinationIata ?: flight.destinationLabel
    ).joinToString(" → ")
    val toggle = strings.text(if (flight.included) UiTextStory.REVIEW_REMOVE else UiTextStory.REVIEW_RESTORE)
    val needsTimes = flight.included && flight.needsTimes
    val warning = needsTimes || (flight.included && flight.invalidFlightDate) || flight.needsAirportChoice
    Surface(
        shape = RoundedCornerShape(16.dp), color = scheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, if (warning) TripventorySemanticColors.warning else scheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().testTag("story-flight-card-$key")
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Checkbox(checked = flight.included, enabled = enabled && editor == null,
                    onCheckedChange = { focus.clearFocus(force = true); onToggle(key) },
                    modifier = Modifier.size(48.dp).testTag("story-toggle-flight-$key")
                        .semantics { contentDescription = "$toggle $route" })
                val endpoints = Modifier.weight(1f).alpha(if (flight.included) 1f else 0.55f)
                if (LocalDensity.current.fontScale > 1.4f) {
                    Column(endpoints) {
                        Airport(Modifier.fillMaxWidth(), flight.originAirportId, flight.originIata, flight.originLabel)
                        Icon(TripventoryIcons.Flight, null, tint = scheme.primary, modifier = Modifier.size(18.dp).rotate(180f))
                        Airport(Modifier.fillMaxWidth(), flight.destinationAirportId, flight.destinationIata, flight.destinationLabel)
                    }
                } else Row(endpoints,
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Airport(Modifier.weight(1f), flight.originAirportId, flight.originIata, flight.originLabel)
                    Icon(TripventoryIcons.Flight, null, tint = scheme.primary, modifier = Modifier.size(18.dp).rotate(90f))
                    Airport(Modifier.weight(1f), flight.destinationAirportId, flight.destinationIata, flight.destinationLabel)
                }
                if (!editing && flight.included) {
                    IconButton(onClick = { onEditor(key) }, enabled = enabled && editor == null,
                        modifier = Modifier.size(48.dp).testTag("story-edit-flight-$key")) {
                        Icon(Icons.Default.Edit, strings.text(UiTextStory.FLIGHT_DETAILS) + " " + route, tint = scheme.primary)
                    }
                }
            }
            val info = listOfNotNull(
                storyFlightNumber(flight.flightNumber),
                listOfNotNull(flight.departureTime, flight.arrivalTime).takeIf { it.size == 2 }?.joinToString("–"),
                strings.text(UiTextStory.FLIGHT_PLANNED).takeIf { flight.status == "PLANNED" }
            )
            if (info.isNotEmpty()) Text(info.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            if (flight.included && flight.invalidFlightDate && !editing) {
                Text(strings.text(UiTextAviation.MF_P_DATE_MISSING, strings.text(UiTextAviation.MF_DEPARTURE_DATE)),
                    style = MaterialTheme.typography.labelMedium, color = TripventorySemanticColors.warning)
            }
            if (flight.needsAirportChoice && !editing) Text(strings.text(UiTextStory.FLIGHT_PICK),
                style = MaterialTheme.typography.labelMedium, color = TripventorySemanticColors.warning)
            if (needsTimes && !editing) Text(strings.text(UiTextStory.FLIGHT_ADD_TIMES),
                style = MaterialTheme.typography.labelMedium, color = TripventorySemanticColors.warning)
            if (editing) StoryFlightEditor(flight,
                onApply = { onEditor(null); onUpdate(it) }, onCancel = { onEditor(null) })
        }
    }
}

@Composable
private fun Airport(modifier: Modifier, id: String?, code: String?, label: String?) {
    val catalogue = LocalStoryAirports.current
    val city by produceState<String?>(null, catalogue, id, code) {
        value = null
        if (catalogue != null && code != null && id != null) {
            value = catalogue.search(code).firstOrNull { it.geoEntityId == id }?.cityName
        }
    }
    Column(modifier.padding(vertical = 4.dp)) {
        Text(code ?: label ?: LocalUiStrings.current.text(UiTextStory.EDITOR_UNKNOWN),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        (city ?: label)?.takeIf { code != null && it != code }?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
