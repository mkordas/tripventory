package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.TextButton
import io.tripventory.shared.domain.parseInstantMillis
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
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
    val session = LocalPulseSession.current
    val accessEpoch = session?.accessEpoch
    androidx.compose.runtime.key(api, flight.id, flight.rowVersion, session, accessEpoch) {
        val scope = rememberCoroutineScope()
        val consent = session?.states?.get(flight.id)?.revision
        var times by remember(consent) { mutableStateOf<FlightDetailTimesDto?>(null) }
        val reading = session?.get(flight)
        val waiting = session?.pending(flight.id) == true
        var loading by remember { mutableStateOf(false) }
        var unavailable by remember(consent, reading?.received) { mutableStateOf(false) }
        val changes = reading?.changes.orEmpty()
        val now = pulseClock()
        val watched = session?.states?.get(flight.id)
        val clock = LocalPulseNow.current
        val data = times?.takeIf {
            if (watched?.preferences?.enabled == true) reading?.accepts(it) == true && reading.detail?.radar == it.radar
            else reading == null || reading.accepts(it)
        } ?: watched?.reading?.takeIf {
            !unavailable && reading?.fresh(now) == true && reading.accepts(it)
        }
        val received = (data?.observedAtUtc ?: data?.receivedAtUtc)?.let(::parseInstantMillis)
        val age = received?.takeIf { it <= now }?.let { (now - it) / 60_000 }
        val alert = reading?.alert(now)
        Column(Modifier.fillMaxWidth()) {
            if (age != null && age < 5 && !unavailable) data?.operationalStatus?.let {
                Text(pulseStatus(it, strings), style = MaterialTheme.typography.titleLarge)
            }
            if (data == null && alert == null && reading?.gate != null && reading.fresh(now)) {
                Text(strings.text(UiTextAviation.AIRPORT_GATE) + " " + reading.gate,
                    style = MaterialTheme.typography.titleLarge)
            }
            val caption = when {
                LocalOffline.current -> strings.text("flight.radar_offline")
                waiting -> strings.text("flight.radar_pending")
                flight.status == "PLANNED" && session?.failed(flight.id) == true || unavailable || data != null && flight.status == "PLANNED" && age == null -> strings.text(UiTextAviation.PULSE_UNAVAILABLE)
                reading != null && reading.fresh(now) && data == null ->
                    strings.text(UiTextAviation.PULSE_AGE, (now - reading.received) / 60_000)
                age != null -> strings.text(UiTextAviation.PULSE_AGE, age)
                watched?.preferences?.enabled == true && watched.monitoringAvailable -> strings.text(UiTextAviation.PULSE_ALERTS)
                else -> strings.text(UiTextAviation.PULSE_MANUAL)
            }
            if (alert != null && !unavailable) {
                PulseGateNotice(alert.description, caption, strings)
            } else {
                Text(caption, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(enabled = !loading && !waiting && !LocalOffline.current, modifier = Modifier.testTag("pulse-refresh"), onClick = {
                if (loading || !canRead()) return@TextButton
                if (flight.status == "PLANNED" && session?.batchFailed == true) {
                    session.retryBatch()
                    return@TextButton
                }
                loading = true
                scope.launch {
                    try {
                        val result = api.refreshDetailTimes(flight.id)
                        ensureActive()
                        if (!canRead() || session?.accessEpoch != accessEpoch) return@launch
                        if (session?.states?.get(flight.id)?.revision != consent) return@launch
                        val version = result?.segmentVersion
                        if (version != null && version != flight.rowVersion) {
                            if (version > flight.rowVersion) {
                                session?.record(flight, result)
                                times = null
                                unavailable = true
                            }
                            return@launch
                        }
                        if (result?.radarPending == true && session != null) {
                            session.manualPending(flight, result)
                            times = null
                            unavailable = false
                            return@launch
                        }
                        val next = result?.takeIf { it.scheduledDeparture != null }
                        val stamp = next?.receivedAtUtc?.let(::parseInstantMillis)
                        val at = clock()
                        val latest = listOfNotNull(received, reading?.received).maxOrNull()
                        if (stamp != null && latest != null && stamp < latest) return@launch
                        if (next != null && stamp != null && reading?.accepts(next) == false) return@launch
                        if (stamp != null && stamp == received && data != next) return@launch
                        unavailable = next == null || flight.status == "PLANNED" &&
                            (stamp == null || stamp > at || at - stamp >= 300_000)
                        if (unavailable) session?.fail(flight.id) else {
                            session?.record(flight, next)
                            times = next
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        ensureActive()
                        if (!canRead() || session?.accessEpoch != accessEpoch) return@launch
                        if (session?.states?.get(flight.id)?.revision != consent) return@launch
                        session?.fail(flight.id)
                        unavailable = true
                    } finally {
                        loading = false
                    }
                }
            }) { Text(strings.text(if (flight.status == "PLANNED" && session?.batchFailed == true) UiText.STATE_RETRY else UiTextAviation.PULSE_REFRESH)) }
            if (changes.isNotEmpty()) {
                var expanded by remember { mutableStateOf(false) }
                TextButton(onClick = { expanded = !expanded }, modifier = Modifier.testTag("pulse-history")) {
                    Text(strings.text(UiTextAviation.PULSE_HISTORY))
                }
                if (expanded) changes.forEach { Text("${it.utc} UTC · ${it.description} · AeroDataBox", style = MaterialTheme.typography.bodyMedium) }
            }
        }
        if (data != null && !unavailable && (flight.status != "PLANNED" || age != null && age < 5)) {
            val display = if (flight.disputes(data)) data.copy(registration = null, aircraftModel = null,
                photo = null, modeS = null) else data
            FlightProviderTimePanel(display, strings) {
                if (!canRead()) null else api.flightMedians(flight.id)?.takeIf { canRead() && it.delaysAvailable }?.delays
            }
        }
    }
}

/** A changed gate is an operational instruction, not a secondary heading. Keep retrieval
 * provenance inside the same announcement and leave airport screens as final authority. */
@Composable
internal fun PulseGateNotice(change: String, caption: String, strings: UiStrings) {
    val warning = TripventorySemanticColors
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("pulse-gate-notice"),
        shape = MaterialTheme.shapes.medium,
        color = warning.warningContainer,
        contentColor = warning.onWarningContainer,
        border = BorderStroke(1.dp, warning.warning.copy(alpha = 0.6f)),
    ) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top) {
            Icon(Icons.Filled.Warning, contentDescription = null, tint = warning.warning, modifier = Modifier.size(24.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(strings.text(UiTextAviation.PULSE_GATE, change), modifier = Modifier.fillMaxWidth()
                    .testTag("pulse-gate").semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.titleLarge)
                Text(caption, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall)
            }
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
