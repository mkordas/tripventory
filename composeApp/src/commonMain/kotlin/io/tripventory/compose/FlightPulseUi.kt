package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.flight.nextPulseFlight
import io.tripventory.shared.flight.pulseOutcome
import kotlin.time.Clock
import kotlinx.coroutines.delay

internal val LocalPulseNow = androidx.compose.runtime.staticCompositionLocalOf<() -> Long> {
    { Clock.System.now().toEpochMilliseconds() }
}

@Composable
internal fun pulseClock(): Long {
    val clock = LocalPulseNow.current
    var now by remember { mutableLongStateOf(clock()) }
    LaunchedEffect(clock) {
        while (true) {
            delay(60_000L - now.mod(60_000L))
            now = clock()
        }
    }
    return maxOf(now, clock())
}

@Composable
internal fun NextPulseFlight(history: List<SavedFlightOption>, strings: UiStrings, open: (String) -> Unit) {
    val now = pulseClock()
    val flight = remember(history, now) { nextPulseFlight(history, now) } ?: return
    val local = flight.scheduledDepartureLocal ?: return
    val latest = LocalPulseSession.current?.get(flight)?.takeIf { it.fresh(now) }
    val gate = latest?.gate
    Card(onClick = { open(flight.id) }, modifier = Modifier.padding(bottom = 12.dp).widthIn(max = 640.dp).fillMaxWidth().testTag("pulse-next")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(listOf(flight.flightNumber, flight.routeLabel).filter(String::isNotBlank).joinToString(" · "),
                style = MaterialTheme.typography.titleLarge)
            Text(listOf(strings.text(UiTextAviation.FLIGHT_DETAIL_SCHEDULED), flightDateHeader(strings, local, flight.timePrecision, null),
                timeOf(local), flight.departureZone).joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
            if (gate != null) Text(strings.text(UiTextAviation.AIRPORT_GATE) + " " + gate + " · AeroDataBox",
                style = MaterialTheme.typography.titleMedium)
            if (gate == null && latest?.detail?.assignmentChanged == true) Text(strings.text("flight.radar_swap"))
            Text(strings.text(UiTextAviation.PULSE_OPEN), color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
internal fun FlightPulseSummary(flight: SavedFlightOption, history: List<SavedFlightOption>?, strings: UiStrings) {
    val outcome = remember(flight) { flight.pulseOutcome() }
    val reading = LocalPulseSession.current?.get(flight)
    val tail = if (reading != null && reading.fresh(pulseClock()) && !flight.disputes(reading.detail)) reading.registration?.trim()?.uppercase() else null
    // The existing potential card owns aircraft types and country previews.
    val preview = remember(history, tail) {
        history?.let { io.tripventory.shared.flight.newFleetTail(it, tail) }
    }
    if (history != null) PulseMilestones(flight, history, tail, strings)
    fun signed(minutes: Long) = if (minutes > 0) "+$minutes" else minutes.toString()
    if (outcome != null && (outcome.departureMinutes != 0L || outcome.arrivalMinutes != 0L)) {
        Column(Modifier.testTag("pulse-outcome"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(strings.text(UiTextAviation.PULSE_RESULT, signed(outcome.departureMinutes), signed(outcome.arrivalMinutes)),
                style = MaterialTheme.typography.titleMedium)
            if (outcome.recoveredMinutes > 0 && outcome.departureMinutes > 0) {
                Text(strings.text(UiTextAviation.PULSE_RECOVERED, outcome.recoveredMinutes),
                    color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
            }
        }
    } else if (preview != null) {
        Text(strings.text(UiTextAviation.PULSE_MODEL, preview), modifier = Modifier.testTag("pulse-model"),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary)
    }
}
