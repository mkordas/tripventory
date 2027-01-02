package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.domain.parseInstantMillis
import io.tripventory.shared.domain.plannedConnectionLeg
import io.tripventory.shared.flight.PulseDeadline
import io.tripventory.shared.flight.PulsePath
import io.tripventory.shared.flight.PulseMargin
import io.tripventory.shared.flight.PulseRisk
import io.tripventory.shared.flight.PulseWindow
import io.tripventory.shared.flight.limitingMargin
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toInstant

internal data class DeadlineInput(
    val date: String = "", val time: String = "", val minimum: String = "", val maximum: String = "",
)

// Reject skipped and repeated local times. No device-zone fallback.
internal fun pulseDeadlineInstant(date: String, time: String, zoneId: String): Long? = runCatching {
    val local = LocalDateTime.parse("${date}T$time")
    actualFlightOffsets(local, zoneId)?.singleOrNull()?.let { local.toInstant(it).toEpochMilliseconds() }
}.getOrNull()

internal val pulseDeadlineLabels = mapOf(
    PulseDeadline.GATE to UiTextAviation.AIRPORT_GATE, PulseDeadline.CHECK_IN to UiTextAviation.PULSE_CHECKIN,
    PulseDeadline.BAG_DROP to UiTextAviation.PULSE_BAG, PulseDeadline.CAR to UiTextAviation.PULSE_CAR,
    PulseDeadline.HOTEL to UiTextAviation.PULSE_HOTEL, PulseDeadline.TRAIN to UiText.MODE_TRAIN,
    PulseDeadline.BUS to UiText.MODE_BUS, PulseDeadline.FERRY to UiText.MODE_FERRY,
    PulseDeadline.TRANSFER to UiTextAviation.PULSE_TRANSFER,
)

internal val PulseDeadline.beforeDeparture: Boolean
    get() = this == PulseDeadline.GATE || this == PulseDeadline.CHECK_IN || this == PulseDeadline.BAG_DROP

internal fun SavedFlightOption.deadlineZone(kind: PulseDeadline) =
    if (kind.beforeDeparture) departureZone else arrivalZone

// Gate, bag drop and check-in belong to the segment being viewed. Its arrival and
// the provider's revised departure never move those absolute cutoffs.
internal fun deadlineMargin(
    now: Long, arrival: Long?, paths: List<PulsePath>,
): PulseMargin? = paths.mapNotNull { path ->
    val start = if (path.kind.beforeDeparture) now else arrival ?: return@mapNotNull null
    limitingMargin(PulseWindow.exact(start), listOf(path))
}.minWithOrNull(compareBy({ it.risk }, { it.minutes.first }, { it.kind }))

@Composable
internal fun FlightPulseDeadline(flight: SavedFlightOption, strings: UiStrings) {
    if (flight.status != "PLANNED" || flight.dateOnly || flight.actualArrivalLocal != null) return
    val suspended = LocalPulseSession.current?.states?.get(flight.id)?.suspended == true
    val plan = flight.scheduledArrivalInstant?.let(::parseInstantMillis)
    val focus = LocalFocusManager.current
    val session = LocalPulseSession.current
    var alerts by remember(session, flight.id, flight.rowVersion) { mutableStateOf(false) }
    var open by remember(session, flight.id, flight.rowVersion) { mutableStateOf(false) }
    if (session?.api != null) {
        TextButton(onClick = { focus.clearFocus(force = true); open = false; alerts = !alerts },
            modifier = Modifier.testTag("pulse-alerts")) { Text(strings.text(UiTextAviation.PULSE_ALERTS)) }
        if (alerts) FlightDetailPanel(Modifier.testTag("pulse-alerts-panel")) {
            PulseSettings(flight, strings, session, null, true)
        }
    }
    TextButton(onClick = { focus.clearFocus(force = true); alerts = false; open = !open }, modifier = Modifier.testTag("pulse-impact")) {
        Text(strings.text(UiTextAviation.PULSE_IMPACT))
    }
    if (!open || suspended) return
    val saved = session?.states?.get(flight.id)
    val inputs = remember(session, flight.id, flight.rowVersion, saved?.revision) {
        mutableStateMapOf<PulseDeadline, DeadlineInput>().apply {
            saved?.preferences?.deadlines?.forEach { d ->
                put(PulseDeadline.valueOf(d.kind), DeadlineInput(d.date, d.time, d.minimum.toString(), d.maximum.toString()))
            }
        }
    }
    var kind by remember(flight.id) { mutableStateOf(PulseDeadline.GATE) }
    val input = inputs[kind] ?: DeadlineInput()
    val now = impactClock(session)
    val departure = flight.plannedConnectionLeg()?.departureUtcMillis
    val revised = if (LocalOffline.current) null else session?.get(flight)?.arrivalForImpact(now)
        ?.takeIf { departure != null && it > departure }
    val zone = flight.deadlineZone(kind)
    val paths = inputs.mapNotNull { (type, fields) ->
        val stop = pulseDeadlineInstant(fields.date, fields.time, flight.deadlineZone(type)) ?: return@mapNotNull null
        val low = fields.minimum.toIntOrNull() ?: return@mapNotNull null
        val high = fields.maximum.toIntOrNull() ?: return@mapNotNull null
        PulsePath(type, PulseWindow.exact(stop), low..high)
    }
    val margin = if (paths.size == inputs.size && paths.all { it.totalMinutes?.isEmpty() == false }) {
        deadlineMargin(now, revised ?: plan, paths)
    } else null
    FlightDetailPanel(Modifier.testTag("pulse-deadlines")) {
        Text(strings.text(UiTextAviation.PULSE_SCOPE, zone), style = MaterialTheme.typography.bodySmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            pulseDeadlineLabels.forEach { (type, label) ->
                FilterChip(selected = type == kind, onClick = { focus.clearFocus(force = true); kind = type },
                    label = { Text(strings.text(label)) }, modifier = Modifier.testTag("pulse-kind-${type.name}"))
            }
        }
        androidx.compose.runtime.key(kind) {
            PulseDeadlineFields(
                input, strings.text(pulseDeadlineLabels.getValue(kind)), zone, strings,
                onChange = { value -> if (value.date.isBlank()) inputs.remove(kind) else inputs[kind] = value },
            )
        }
        if (margin != null) {
            val source = when {
                margin.kind.beforeDeparture -> strings.text(UiTextCountryProfile.TIME_NOW)
                revised != null -> "AeroDataBox"
                else -> strings.text(UiTextAviation.FLIGHT_DETAIL_SCHEDULED)
            }
            PulseMarginNotice(margin, source, strings, "pulse-margin")
        }

        if (session != null) {
            val deadlines = inputs.map { (type, d) ->
                io.tripventory.shared.api.PulseDeadlineDto(type.name, d.date, d.time, flight.deadlineZone(type),
                    d.minimum.toIntOrNull() ?: -1, d.maximum.toIntOrNull() ?: -1)
            }
            PulseSettings(flight, strings, session, deadlines, inputs.isEmpty() || margin != null)
        }
    }
}

/** Width accounts for text scale: the two columns are used only when both inputs
 * can be read comfortably, with every field stacked on narrow and large-text phones. */
@Composable
internal fun PulseDeadlineFields(
    input: DeadlineInput, label: String, zone: String, strings: UiStrings, onChange: (DeadlineInput) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth >= 760.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PulseFieldPair(wide && input.date.isNotEmpty(), firstWeight = 2f, first = { modifier ->
                StepDateField(input.date, { onChange(input.copy(date = it)) }, label, "pulse-date", modifier = modifier,
                    allowFuture = true)
            }, second = if (input.date.isEmpty()) null else { modifier ->
                Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(strings.text(UiTextAviation.AIRPORT_PASSPORT_CLOCK), Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                    CompactTimeField(input.time, "$label · $zone", "pulse-time",
                        input.time.isNotEmpty() && pulseDeadlineInstant(input.date, input.time, zone) == null,
                        minimumHeight = 48.dp, fillWidth = true) {
                        onChange(input.copy(time = it))
                    }
                }
            })
            if (input.date.isNotEmpty()) {
                PulseFieldPair(wide, first = { modifier ->
                    PulseEffortField(true, input, strings, modifier, onChange)
                }, second = { modifier ->
                    PulseEffortField(false, input, strings, modifier, onChange)
                })
            }
        }
    }
}

@Composable
private fun PulseFieldPair(
    wide: Boolean, firstWeight: Float = 1f,
    first: @Composable (Modifier) -> Unit, second: (@Composable (Modifier) -> Unit)?,
) {
    if (wide && second != null) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.Top) {
            first(Modifier.weight(firstWeight))
            second(Modifier.weight(1f))
        }
    } else {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            first(Modifier.fillMaxWidth())
            second?.invoke(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun PulseEffortField(
    minimum: Boolean, input: DeadlineInput, strings: UiStrings, modifier: Modifier, onChange: (DeadlineInput) -> Unit,
) {
    val label = strings.text(if (minimum) UiTextAviation.PULSE_MIN else UiTextAviation.PULSE_MAX)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // A wrapping external label retains the complete translated meaning at 200%.
        Text(label, Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
        OutlinedTextField(
            value = if (minimum) input.minimum else input.maximum,
            onValueChange = { value ->
                if (value.length <= 4 && value.all { it in '0'..'9' }) {
                    onChange(if (minimum) input.copy(minimum = value) else input.copy(maximum = value))
                }
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .testTag("pulse-effort-$minimum").semantics { contentDescription = label },
            isError = !minimum && (input.maximum.toIntOrNull() ?: Int.MAX_VALUE) < (input.minimum.toIntOrNull() ?: 0),
        )
    }
}

@Composable
private fun PulseMarginNotice(margin: PulseMargin, source: String, strings: UiStrings, tag: String) {
    val colors = MaterialTheme.colorScheme
    val semantic = TripventorySemanticColors
    val (container, text, border) = when (margin.risk) {
        PulseRisk.MISSED_LIKELY -> Triple(colors.errorContainer, colors.onErrorContainer, colors.error)
        PulseRisk.HIGH, PulseRisk.TIGHT -> Triple(semantic.warningContainer, semantic.onWarningContainer, semantic.warning)
        PulseRisk.COMFORTABLE -> Triple(colors.primaryContainer, colors.onPrimaryContainer, colors.primary)
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = container, contentColor = text,
        border = BorderStroke(1.dp, border.copy(alpha = 0.6f)),
    ) {
        Text(strings.text(UiTextAviation.PULSE_MARGIN, strings.text(pulseDeadlineLabels.getValue(margin.kind)),
            margin.minutes.first, margin.minutes.last, source), style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(12.dp).testTag(tag))
    }
}

internal fun connectionDeadlineMargin(
    arrival: Long, paths: List<io.tripventory.shared.api.PulseDeadlineDto>, zone: String, baggage: String,
): PulseMargin? {
    val steps = paths.mapNotNull { item ->
        val kind = PulseDeadline.entries.find { it.name == item.kind } ?: return@mapNotNull null
        if (!kind.beforeDeparture || item.zone != zone || kind == PulseDeadline.BAG_DROP && baggage == "CABIN")
            return@mapNotNull null
        val at = pulseDeadlineInstant(item.date, item.time, zone) ?: return@mapNotNull null
        PulsePath(kind, PulseWindow.exact(at), item.minimum..item.maximum)
    }
    return limitingMargin(PulseWindow.exact(arrival), steps)
}

@Composable
internal fun PulseOnward(flight: SavedFlightOption, strings: UiStrings, open: ((String) -> Unit)?) {
    val session = LocalPulseSession.current ?: return
    if (session.states[flight.id]?.suspended == true) return
    val plan = session.states[flight.id]?.preferences ?: return
    val to = plan.onwardId ?: return
    if (session.states[to]?.suspended == true) return
    val next = session.history.firstOrNull { it.id == to && it.status == "PLANNED" } ?: return
    if (flight.status != "PLANNED" || flight.actualArrivalLocal != null) return
    val now = impactClock(session)
    val estimate = if (LocalOffline.current) null else session[flight]?.arrivalForImpact(now)
    val arrival = estimate ?: flight.scheduledArrivalInstant?.let(::parseInstantMillis) ?: return
    val margin = connectionDeadlineMargin(arrival, session.states[to]?.preferences?.deadlines.orEmpty(),
        next.departureZone, plan.baggage)
    if (margin != null) {
        PulseMarginNotice(margin, if (estimate == null) strings.text(UiTextAviation.FLIGHT_DETAIL_SCHEDULED)
            else "AeroDataBox", strings, "pulse-onward-margin")
    }
    if (open != null) TextButton(onClick = { open(to) }, modifier = Modifier.testTag("pulse-onward")) {
        Text(strings.text(UiTextAviation.PULSE_ONWARD) + " · " + next.flightNumber + " · " + next.originIata + " → " + next.destinationIata)
    }
}
