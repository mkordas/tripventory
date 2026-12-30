@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package io.tripventory.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.FlightDetailTimesDto
import io.tripventory.shared.api.FlightMedianDto
import io.tripventory.shared.api.FlightStationDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun StationStrip(data: FlightDetailTimesDto, strings: UiStrings) {
    val departure = data.departure
    val arrival = data.arrival
    if (departure == null && arrival == null) return
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("flight-provider-stations")) {
        val spacing = Arrangement.spacedBy(8.dp)
        if (departure != null && arrival != null && maxWidth >= 400.dp * LocalDensity.current.fontScale) {
            Row(horizontalArrangement = spacing) {
                Station(departure, true, strings, Modifier.weight(1f))
                Station(arrival, false, strings, Modifier.weight(1f))
            }
        } else {
            Column(verticalArrangement = spacing) {
                departure?.let { Station(it, true, strings, Modifier.fillMaxWidth()) }
                arrival?.let { Station(it, false, strings, Modifier.fillMaxWidth()) }
            }
        }
    }
}

@Composable
private fun Station(station: FlightStationDto, outbound: Boolean, strings: UiStrings, modifier: Modifier) {
    val accent = if (outbound) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary
    Column(modifier.background(accent.copy(alpha = 0.08f), MaterialTheme.shapes.small).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(TripventoryIcons.Flight, null, Modifier.size(18.dp).rotate(if (outbound) 55f else 125f), tint = accent)
            val direction = if (outbound) UiTextAviation.FLIGHT_DETAIL_DEPARTURE else UiTextAviation.FLIGHT_DETAIL_ARRIVAL
            // Reserve the code's measured text and feedback width, including at 200% text.
            Box(Modifier.width(48.dp * maxOf(1f, LocalDensity.current.fontScale))) {
                HoldFlightCode(station.iata, strings, UiTextAviation.AIRPORT_COPY_IATA,
                    if (outbound) "flight-provider-copy-departure-iata" else "flight-provider-copy-arrival-iata") { gesture ->
                    Text(station.iata, modifier = gesture.fillMaxWidth().padding(horizontal = 4.dp),
                        style = MaterialTheme.typography.labelLarge, color = accent)
                }
            }
            Text(strings.text(direction), modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = accent)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            station.checkIn?.let { Fact(strings.text(UiTextBriefing.DESK), it) }
            station.terminal?.let { Fact(strings.text(UiTextAviation.AIRPORT_TERMINAL), it) }
            station.gate?.let { Fact(strings.text(UiTextAviation.AIRPORT_GATE), it) }
            station.belt?.let { Fact(strings.text(UiTextBriefing.BELT), it) }
        }
    }
}

private data class CopyFactAction(val strings: UiStrings, val action: String, val tag: String)

@Composable
private fun Fact(label: String, value: String, copy: CopyFactAction? = null) {
    Column(Modifier.widthIn(max = 104.dp * LocalDensity.current.fontScale)) {
        Text(label, modifier = Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (copy != null) {
            HoldFlightCode(value, copy.strings, copy.action, copy.tag) { gesture ->
                Text(value, modifier = gesture.fillMaxWidth(), style = MaterialTheme.typography.titleMedium)
            }
        } else {
            Text(value, modifier = Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
internal fun AircraftBriefing(data: FlightDetailTimesDto, strings: UiStrings) {
    if (data.aircraftModel != null || data.registration != null || data.modeS != null || data.photo != null) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            data.aircraftModel?.let { Fact(strings.text(UiTextAviation.FLIGHT_DETAIL_AIRCRAFT), it) }
            data.registration?.let {
                Fact(strings.text(UiTextAviation.FLIGHTD_PLANE_REGISTRATION), it,
                    CopyFactAction(strings, UiTextAviation.FLIGHTD_PLANE_COPY_REGISTRATION, "flight-provider-copy-registration"))
            }
            data.modeS?.let { Fact("Mode S", it, CopyFactAction(strings, UiTextBriefing.COPY_MODE_S, "flight-provider-copy-mode-s")) }
        }
        data.photo?.takeIf { it.page.startsWith("https://commons.wikimedia.org/wiki/File:") }?.let { photo ->
            val handler = LocalUriHandler.current
            var failed by remember(photo) { mutableStateOf(false) }
            Column {
                TextButton(onClick = {
                    failed = runCatching { handler.openUri(photo.page) }.isFailure
                }) { Text(strings.text(UiTextBriefing.PHOTO) + " ↗") }
                Text("${photo.author} · ${photo.license} · Wikimedia Commons", style = MaterialTheme.typography.bodySmall)
                if (failed) Text(photo.page, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    data.filedRoute?.let { route ->
        var expanded by remember(route) { mutableStateOf(false) }
        TextButton(onClick = { expanded = !expanded }, modifier = Modifier.testTag("flight-filed-route")) {
            Text(strings.text(UiTextBriefing.ROUTE) + if (expanded) "  −" else "  +", modifier = Modifier.fillMaxWidth())
        }
        if (expanded) Text(route, Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.shapes.small).padding(12.dp), style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
    }
}

@Composable
internal fun FlightPunctuality(strings: UiStrings, load: suspend () -> List<FlightMedianDto>?) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<FlightMedianDto>?>(null) }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    if (results == null) {
        OutlinedButton(enabled = !loading, modifier = Modifier.testTag("flight-delay-history"), onClick = {
            loading = true
            failed = false
            scope.launch {
                try {
                    results = load()
                    failed = results == null
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    failed = true
                } finally {
                    loading = false
                }
            }
        }) { Text(strings.text(if (loading) UiText.STATE_LOADING else UiTextBriefing.HISTORY)) }
        if (failed) Text(strings.text(UiTextBriefing.ERROR), style = MaterialTheme.typography.bodySmall)
    } else if (results.isNullOrEmpty()) {
        Text(strings.text(UiTextBriefing.EMPTY), style = MaterialTheme.typography.bodySmall)
    } else {
        Column(Modifier.testTag("flight-delay-result"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(strings.text(UiTextBriefing.MEDIAN), modifier = Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleSmall)
            results.orEmpty().forEach { row ->
                val direction = if (row.departure) UiTextAviation.FLIGHT_DETAIL_DEPARTURE else UiTextAviation.FLIGHT_DETAIL_ARRIVAL
                val signed = if (row.minutes > 0) "+${row.minutes}" else row.minutes.toString()
                Column {
                    Text("${row.airport} · ${strings.text(direction)}   $signed min", modifier = Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleMedium)
                    Text("${row.fromUtc} – ${row.toUtc} UTC · n = ${row.sample}", modifier = Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

private object UiTextBriefing {
    const val COPY_MODE_S = "flight.briefing_copy_mode_s"
    const val ERROR = "flight.briefing_error"
    const val DESK = "flight.briefing_desk"
    const val BELT = "flight.briefing_belt"
    const val PHOTO = "flight.briefing_photo"
    const val ROUTE = "flight.briefing_route"
    const val HISTORY = "flight.briefing_history"
    const val EMPTY = "flight.briefing_empty"
    const val MEDIAN = "flight.briefing_median"
}
