package io.tripventory.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.TextButton
import io.tripventory.shared.domain.parseInstantMillis
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.tripventory.compose.flight.journey.UiTextFlightJourney
import io.tripventory.shared.api.FlightDetailTimesDto
import io.tripventory.shared.domain.SavedFlightOption
import kotlinx.coroutines.CancellationException

/** Supplement the user's record without changing its provenance, timeline or correction editor. */
@Composable
internal fun FlightProviderTimes(
    flight: SavedFlightOption,
    api: FlightApi,
    strings: UiStrings,
    canRead: () -> Boolean,
) {
    if (flight.isCoarseHistorical || flight.flightNumber.isBlank() ||
        flight.status !in setOf("PLANNED", "COMPLETED")) return
    androidx.compose.runtime.key(api, flight.id, flight.rowVersion) {
        val scope = rememberCoroutineScope()
        val session = LocalPulseSession.current
        var times by remember { mutableStateOf<FlightDetailTimesDto?>(null) }
        var loading by remember { mutableStateOf(false) }
        var unavailable by remember { mutableStateOf(false) }
        var changes by remember { mutableStateOf(emptyList<String>()) }
        val now = pulseClock()
        val data = times
        val received = data?.receivedAtUtc?.let(::parseInstantMillis)
        val age = received?.let { (now - it).coerceAtLeast(0) / 60_000 }
        Column(Modifier.fillMaxWidth()) {
            if (flight.status == "PLANNED" && changes.isNotEmpty() && !unavailable && age != null && age < 5) {
                Text(strings.text(UiTextAviation.PULSE_GATE, changes.first().substringAfter(" · ")),
                    modifier = Modifier.testTag("pulse-gate"), style = MaterialTheme.typography.headlineSmall,
                    color = TripventorySemanticColors.warning)
            }
            val caption = when {
                unavailable -> strings.text(UiTextAviation.PULSE_UNAVAILABLE)
                age != null -> strings.text(UiTextAviation.PULSE_AGE, age)
                else -> strings.text(UiTextAviation.PULSE_MANUAL)
            }
            Text(caption, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(enabled = !loading, modifier = Modifier.testTag("pulse-refresh"), onClick = {
                if (loading || !canRead()) return@TextButton
                loading = true
                scope.launch {
                    try {
                        val next = api.refreshDetailTimes(flight.id)?.takeIf { it.scheduledDeparture != null }
                        if (!canRead()) return@launch
                        session?.record(flight, next)
                        unavailable = next == null
                        val stamp = next?.receivedAtUtc?.let(::parseInstantMillis)
                        if (next != null && (received == null || stamp != null && stamp > received)) {
                            val before = data?.departure?.gate
                            val after = next.departure?.gate
                            if (before != null && after != null && before != after && stamp != null) {
                                val local = next.receivedAtUtc.orEmpty().take(16).replace('T', ' ')
                                changes = (listOf("$local UTC · $before → $after") + changes).take(12)
                            } else if (after == null) changes = emptyList()
                            times = next
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        session?.record(flight, null)
                        unavailable = true
                    } finally {
                        loading = false
                    }
                }
            }) { Text(strings.text(UiTextAviation.PULSE_REFRESH)) }
            if (changes.isNotEmpty()) {
                var expanded by remember { mutableStateOf(false) }
                TextButton(onClick = { expanded = !expanded }, modifier = Modifier.testTag("pulse-history")) {
                    Text(strings.text(UiTextAviation.PULSE_HISTORY))
                }
                if (expanded) changes.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
        }
        if (data == null || unavailable || age != null && age >= 5) return@key
        FlightProviderTimePanel(data, strings) {
            if (!canRead()) null else api.flightMedians(flight.id)?.takeIf { canRead() && it.delaysAvailable }?.delays
        }
    }
}

@Composable
internal fun FlightProviderTimePanel(
    data: FlightDetailTimesDto,
    strings: UiStrings,
    loadMedians: suspend () -> List<io.tripventory.shared.api.FlightMedianDto>? = { emptyList() },
) {
    val scheduled = data.scheduledDeparture ?: return
    FlightDetailPanel(modifier = Modifier.testTag("flight-provider-times"), title = "AeroDataBox", icon = TripventoryIcons.Schedule) {
        StationStrip(data, strings)
        Text(strings.text(UiTextAviation.FLIGHT_PROVIDER_LOCAL), modifier = Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall)
        ProviderTimeLine(strings.text(UiTextAviation.FLIGHT_DETAIL_SCHEDULED), scheduled, data.scheduledArrival)
        ProviderTimeLine(strings.text(UiTextFlightJourney.SOURCE_ESTIMATED), data.revisedDeparture, data.revisedArrival)
        ProviderTimeLine(strings.text(UiTextAviation.FLIGHT_PROVIDER_RUNWAY), data.runwayDeparture, data.runwayArrival)
        AircraftBriefing(data, strings)
        if (data.delaysAvailable) FlightPunctuality(strings, loadMedians)
    }
}

@Composable
private fun ProviderTimeLine(label: String, departure: String?, arrival: String?) {
    if (departure == null && arrival == null) return
    Column {
        Text(label, modifier = Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(providerTimePair(departure, arrival), modifier = Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleSmall)
    }
}

internal fun providerTimePair(departure: String?, arrival: String?): String {
    fun local(value: String?) = value?.take(16)?.replace('T', ' ') ?: "—"
    return "${local(departure)} → ${local(arrival)}"
}
