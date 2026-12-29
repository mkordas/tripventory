package io.tripventory.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.offline.OfflineReadCache

internal enum class FlightCsvFormat(val label: String, val slug: String, val header: String) {
    OPEN_FLIGHTS("OpenFlights", "openflights",
        "Date,From,To,Flight_Number,Airline,Distance,Duration,Seat,Seat_Type,Class,Reason,Plane,Registration,Trip,Note"),
    FR24("myFlightradar24", "myfr24", "Date,Flight number,From,To,Dep time,Arr time,Duration");

    fun includes(flight: SavedFlightOption): Boolean =
        (flight.status == "COMPLETED" || flight.status == "DIVERTED") &&
            (this == OPEN_FLIGHTS || !flight.isCoarseHistorical)

    fun render(flights: List<SavedFlightOption>): String = buildString {
        append(header).append("\r\n")
        for (flight in flights) {
            if (!includes(flight)) continue
            val times = flightHeaderTimes(flight).let { header ->
                // Export recorded clocks when present, without presenting the other endpoint's
                // scheduled time or a planned duration as a measured value. The display header
                // may use a complete scheduled pair for comparison; CSV has no basis column.
                val recordedClock = !flight.actualDepartureLocal.isNullOrBlank() ||
                    !flight.actualArrivalLocal.isNullOrBlank()
                if (!header.actual && !flight.dateOnly && (flight.status == "DIVERTED" || recordedClock)) {
                    FlightHeaderTimes(flight.actualDepartureLocal, flight.actualArrivalLocal, true, null)
                } else if (flight.status == "DIVERTED" && !header.actual) {
                    FlightHeaderTimes(null, null, true, null)
                } else header
            }
            val date = when (flight.timePrecision) {
                "YEAR" -> flight.departureSpanStart?.take(4)
                "MONTH" -> flight.departureSpanStart?.take(7)
                else -> (times.departure ?: flight.scheduledDepartureLocal)?.take(10)
            }
            val to = if (flight.status == "DIVERTED") flight.actualDestinationIata else flight.destinationIata
            val duration = times.duration?.minutes?.let { "${it / 60}:${(it % 60).toString().padStart(2, '0')}" }
            val fields = when (this@FlightCsvFormat) {
                OPEN_FLIGHTS -> listOf(date, flight.originIata, to, flight.flightNumber, flight.carrierCode, null,
                    duration, null, null, null, null, flight.aircraftTypeCode, flight.actualAircraftRegistration, null, null)
                FR24 -> listOf(date, flight.flightNumber, flight.originIata, to,
                    times.departure.clock(), times.arrival.clock(), duration)
            }
            append(fields.joinToString(",") { csvField(it.orEmpty()) }).append("\r\n")
        }
    }

    private fun String?.clock() = this?.substringAfter('T', "")?.take(5)

    private fun csvField(value: String): String {
        // Quoting alone does not stop spreadsheets from evaluating formulas; also guard bare tab/CR and NBSP/BOM prefixes.
        val first = value.firstOrNull { !it.isWhitespace() && it != '\uFEFF' && it != '\u00A0' }
        val dangerous = value.startsWith('\t') || value.startsWith('\r') || (first != null && first in "=+-@")
        val safe = if (dangerous) "'$value" else value
        return if (safe.any { it in ",\"\r\n" }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
    }
}

@Composable
internal fun FlightCsvExportAction(
    flights: List<SavedFlightOption>,
    availability: FlightHistoryAvailability,
    strings: UiStrings,
    readCache: OfflineReadCache,
    canExport: () -> Boolean,
) {
    if (io.tripventory.compose.LocalDemoPrivateActionsBlocked.current) return
    val privateFrame = privateHistoryFrame(readCache, privateFlightProjectionKeys + OfflineReadCache.KEY_FLIGHT_BRIEFING_HISTORY_SCOPE)
    val authorized = !privateFrame.denied && availability.hasKnownTotal && canExport()
    var open by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val position = remember { BringIntoViewRequester() }
    // Reclaim padding, not readable text size, when the user requests large text.
    val horizontalPadding = if (LocalDensity.current.fontScale >= 1.5f) 8.dp else 16.dp
    Column(
        Modifier.fillMaxWidth().bringIntoViewRequester(position).testTag("flight-export-disclosure-group")
            .background(MaterialTheme.colorScheme.surfaceContainerLow, MaterialTheme.shapes.large)
            .padding(horizontal = horizontalPadding, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        TextButton(
            onClick = {
                focus.clearFocus(force = true)
                open = !open
            },
            enabled = open || authorized,
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
            contentPadding = PaddingValues(vertical = 8.dp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("open-flight-export").semantics {
                stateDescription = strings.text(if (open) "experience.expanded" else "experience.collapsed")
            }
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(strings.text("flight.export.action"), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                TripChevron(open)
            }
        }
        if (open) {
            LaunchedEffect(Unit) {
                withFrameNanos { }
                position.bringIntoView()
            }
            val save = rememberSaveBinaryFile()
            var failed by remember(flights) { mutableStateOf(false) }
            val counts = remember(flights) { FlightCsvFormat.entries.associateWith { flights.count(it::includes) } }
            Column(
                modifier = Modifier.fillMaxWidth().testTag("flight-export-panel").padding(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(strings.text("flight.export.title"), Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleSmall)
                if (!authorized) {
                    Text(strings.text("flight.list.partial"), Modifier.fillMaxWidth())
                } else if (counts.values.all { it == 0 }) {
                    Text(strings.text("flight.export.empty"), Modifier.fillMaxWidth())
                } else {
                    if (availability == FlightHistoryAvailability.CACHED) Text(strings.text("flight.list.cached"), Modifier.fillMaxWidth())
                    val optionItem: @Composable (FlightCsvFormat, Int, Modifier) -> Unit = { format, count, itemModifier ->
                        Column(itemModifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedButton(
                                onClick = {
                                    if (!canExport()) {
                                        open = false
                                        return@OutlinedButton
                                    }
                                    val saved = runCatching {
                                        save("tripventory-${format.slug}.csv", "text/csv", format.render(flights).encodeToByteArray(), false)
                                    }.getOrDefault(false)
                                    failed = !saved
                                },
                                enabled = authorized && count > 0,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("flight-export-${format.slug}")
                            ) {
                                Text(
                                    "${format.label} · ${flightHistoryCountText(strings, count)}",
                                    modifier = Modifier.fillMaxWidth(),
                                    textAlign = TextAlign.Center,
                                )
                            }
                            Text(
                                strings.text("flight.export.${format.slug}"),
                                modifier = Modifier.fillMaxWidth(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val wide = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f) >= 600f
                        if (wide) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                for ((format, count) in counts) optionItem(format, count, Modifier.weight(1f))
                            }
                        } else {
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                for ((format, count) in counts) optionItem(format, count, Modifier.fillMaxWidth())
                            }
                        }
                    }
                    if (failed) Text(strings.text("explore.export_failed"), Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}
