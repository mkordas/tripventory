package io.tripventory.compose

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.*
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.domain.parseInstantMillis
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

@Composable
internal fun PulseSettings(
    flight: SavedFlightOption, strings: UiStrings, session: FlightPulseSession,
    deadlines: List<PulseDeadlineDto>?, valid: Boolean,
) {
    val api = session.api ?: return
    val epoch = session.accessEpoch
    val state = session.states[flight.id]
    val scope = rememberCoroutineScope()
    var busy by remember(epoch) { mutableStateOf(false) }
    var failed by remember(epoch) { mutableStateOf(false) }
    var attempt by remember(epoch) { mutableIntStateOf(0) }
    var pages by remember(epoch) { mutableStateOf<List<PulseChangeDto>>(emptyList()) }
    var more by remember(epoch) { mutableStateOf(false) }
    suspend fun sync(request: PulseSaveDto? = null, before: Long? = null) {
        if (busy || session.accessEpoch != epoch) return
        busy = true
        failed = false
        try {
            if (request != null && request.preferences.reminderHours.isNotEmpty() &&
                request.preferences.reminderHours != state?.preferences?.reminderHours) {
                check(NativePulsePlans.requestPermission())
            }
            if (request?.preferences?.alerts == true && state?.preferences?.alerts != true) {
                check(FlightPulseDevice.subscribe(api, strings.language.code))
            }
            if (session.accessEpoch != epoch) return
            val result = checkNotNull(if (request == null) api.pulseDetail(flight.id, before) else api.savePulse(flight.id, request))
            if (session.accessEpoch != epoch) return
            check(result.segmentVersion == flight.rowVersion && result.flightId == flight.id)
            session.applyState(flight, result)
            if (request != null) session.saved++
            pages = if (before == null) result.history else (pages + result.history).distinctBy { it.id }
            more = result.more
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        } finally { busy = false }
    }
    LaunchedEffect(attempt) { sync() }
    if (failed) {
        Text(strings.text(UiTextAviation.PULSE_ERROR), color = MaterialTheme.colorScheme.error)
        TextButton(onClick = { attempt++ }) { Text(strings.text(UiTextEntity.RETRY)) }
    }
    if (state == null) return
    var p by remember(state.revision) { mutableStateOf(state.preferences) }
    val start = flight.scheduledDepartureInstant?.let(::parseInstantMillis)
    val next = if (deadlines != null) emptyList() else session.history.filter { other ->
        val t = other.scheduledDepartureInstant?.let(::parseInstantMillis)
        start != null && t != null && other.status == "PLANNED" && t > start && t - start <= 172800000L
    }.sortedBy { it.scheduledDepartureInstant }
    if (deadlines == null) {
        if (!state.monitoringAvailable) Text(strings.text(UiTextAviation.PULSE_UNAVAILABLE_WATCH))
        if (!state.deliveryAvailable || !FlightPulseDevice.supported) Text(strings.text(UiTextAviation.PULSE_UNAVAILABLE_PUSH))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(p.enabled, { p = p.copy(enabled = !p.enabled, alerts = false) },
                { Text(strings.text(UiTextAviation.PULSE_MONITOR)) }, enabled = p.enabled || state.monitoringAvailable,
                modifier = Modifier.testTag("pulse-watch"))
            if (p.enabled && (state.deliveryAvailable && FlightPulseDevice.supported || p.alerts)) {
                FilterChip(p.alerts, { p = p.copy(alerts = !p.alerts) }, { Text(strings.text(UiTextAviation.PULSE_PUSH)) })
                FilterChip(p.collection, { p = p.copy(collection = !p.collection) }, { Text(strings.text(UiTextAviation.PULSE_COLLECTION)) })
                FilterChip(p.quietStart != null, {
                    p = if (p.quietStart == null) p.copy(quietStart = 22, quietEnd = 7) else p.copy(quietStart = null, quietEnd = null)
                }, { Text(strings.text(UiTextAviation.PULSE_QUIET) + " 22–07 · " + flight.departureZone) })
            }
        }
        if (NativePulsePlans.supported) {
            Text(strings.text(UiTextAviation.PULSE_REMIND), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(24,12,1).forEach { hours ->
                    val on = hours in p.reminderHours
                    FilterChip(on, {
                        p = p.copy(reminderHours = if (on) p.reminderHours - hours else p.reminderHours + hours)
                    }, { Text("T−$hours h") }, modifier = Modifier.testTag("pulse-remind-$hours"))
                }
            }
        }
        if (p.alerts || p.reminderHours.isNotEmpty()) {
            FilterChip(p.disclose, { p = p.copy(disclose = !p.disclose) }, { Text(strings.text(UiTextAviation.PULSE_DISCLOSE)) })
        }
        if (next.isNotEmpty() || p.onwardId != null) {
            Text(strings.text(UiTextAviation.PULSE_ONWARD), style = MaterialTheme.typography.titleSmall)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (p.onwardId != null && next.none { it.id == p.onwardId }) {
                FilterChip(true, { p = p.copy(onwardId = null, ticket = "UNKNOWN", baggage = "UNKNOWN") },
                    { Text(strings.text(UiTextAviation.PULSE_UNKNOWN) + " ×") })
            }
            next.forEach { other ->
                FilterChip(p.onwardId == other.id, { p = p.copy(onwardId = other.id.takeUnless { p.onwardId == it },
                    ticket = "UNKNOWN", baggage = "UNKNOWN") },
                    { Text(other.flightNumber + " · " + other.originIata + " → " + other.destinationIata + " · " + other.scheduledDepartureLocal.orEmpty()) })
            }
        }
        if (p.onwardId != null) {
            ChoiceRow(strings, p.ticket, listOf("UNKNOWN" to UiTextAviation.PULSE_UNKNOWN, "SAME" to UiTextAviation.PULSE_SAME,
                "SEPARATE" to UiTextAviation.PULSE_SEPARATE, "SELF" to UiTextAviation.PULSE_SELF)) { p = p.copy(ticket = it) }
            ChoiceRow(strings, p.baggage, listOf("UNKNOWN" to UiTextAviation.PULSE_UNKNOWN, "CABIN" to UiTextAviation.PULSE_CABIN,
                "CHECKED" to UiTextAviation.PULSE_CHECKED, "RECHECK" to UiTextAviation.PULSE_RECHECK)) { p = p.copy(baggage = it) }
        }
    }
    val candidate = if (deadlines == null) p else state.preferences.copy(deadlines = deadlines)
    val editable = deadlines != null || state.monitoringAvailable || NativePulsePlans.supported ||
        p.enabled || p.onwardId != null || p != state.preferences || next.isNotEmpty()
    if (editable) Button(enabled = valid && !busy && candidate != state.preferences, modifier = Modifier.testTag("pulse-save"),
        onClick = { scope.launch { sync(PulseSaveDto(state.segmentVersion, state.revision, candidate)) } }) {
        Text(strings.text(UiTextAviation.PULSE_STORE))
    }
    if (deadlines == null && pages.isNotEmpty()) {
        Text(strings.text(UiTextAviation.PULSE_HISTORY) + " · AeroDataBox · " + flight.departureZone)
        pages.forEach { event ->
            val label = when (event.field) {
                "GATE" -> UiTextAviation.AIRPORT_GATE
                "TERMINAL" -> UiTextAviation.AIRPORT_TERMINAL
                "TAIL" -> UiTextAviation.FLIGHTD_PLANE_REGISTRATION
                "DEPARTURE" -> UiTextAviation.FLIGHT_DETAIL_DEPARTURE
                "ARRIVAL" -> UiTextAviation.FLIGHT_DETAIL_ARRIVAL
                "FORECAST" -> UiTextAviation.PULSE_FORECAST
                "STATUS" -> UiTextAviation.PULSE_STATUS
                else -> UiTextAviation.PULSE_BELT
            }
            val at = runCatching { Instant.parse(event.at).toLocalDateTime(TimeZone.of(flight.departureZone))
                .toString().take(16).replace('T', ' ') }.getOrNull() ?: (event.at.take(16) + " UTC")
            fun format(raw: String?): String = when {
                raw == null -> "—"
                event.field == "STATUS" -> pulseStatus(raw, strings)
                event.field == "FORECAST" -> raw.toLongOrNull()?.let { pulseTime(it, flight.departureZone) } ?: "—"
                else -> raw
            }
            Text("$at · ${strings.text(label)} · ${format(event.before)} → ${format(event.after)}")
        }
        if (more) TextButton(enabled = !busy, onClick = { scope.launch { sync(before = pages.last().id) } }) {
            Text(strings.text(UiTextAirportContacts.MORE))
        }
    }
}

@Composable
private fun ChoiceRow(strings: UiStrings, selected: String, choices: List<Pair<String, String>>, select: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        choices.forEach { (value, label) ->
            FilterChip(selected == value, { select(value) }, { Text(strings.text(label)) })
        }
    }
}
