package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.shared.domain.SavedFlightOption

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
                // The scheduled arrival belongs to the original airport even if the diversion target is missing.
                if (flight.status == "DIVERTED" && !header.actual) {
                    FlightHeaderTimes(flight.actualDepartureLocal, flight.actualArrivalLocal, true, null)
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
        // Quoting alone does not stop spreadsheets from evaluating formulas.
        val first = value.firstOrNull { !it.isWhitespace() && it != '\uFEFF' }
        val safe = if (first != null && first in "=+-@") "'$value" else value
        return if (safe.any { it in ",\"\r\n" }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
    }
}

@Composable
internal fun FlightCsvExportAction(
    flights: List<SavedFlightOption>,
    availability: FlightHistoryAvailability,
    strings: UiStrings,
) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }, enabled = availability.hasKnownTotal,
        modifier = Modifier.testTag("open-flight-export")) {
        Text(strings.text("flight.export.action"))
    }
    if (!open) return
    val save = rememberSaveBinaryFile()
    var failed by remember(flights) { mutableStateOf(false) }
    val counts = remember(flights) { FlightCsvFormat.entries.associateWith { flights.count(it::includes) } }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(strings.text("flight.export.title")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!availability.hasKnownTotal) {
                    Text(strings.text("flight.list.partial"))
                } else if (counts.values.all { it == 0 }) {
                    Text(strings.text("flight.export.empty"))
                } else {
                    if (availability == FlightHistoryAvailability.CACHED) Text(strings.text("flight.list.cached"))
                    for ((format, count) in counts) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedButton(
                                onClick = {
                                    val saved = runCatching {
                                        save("tripventory-${format.slug}.csv", "text/csv", format.render(flights).encodeToByteArray(), false)
                                    }.getOrDefault(false)
                                    if (saved) open = false else failed = true
                                },
                                enabled = count > 0,
                                modifier = Modifier.fillMaxWidth().testTag("flight-export-${format.slug}")
                            ) { Text("${format.label} · ${flightHistoryCountText(strings, count)}") }
                            Text(strings.text("flight.export.${format.slug}"), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (failed) Text(strings.text("explore.export_failed"), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { open = false }) { Text(strings.text(UiTextAviation.FLIGHTD_CLOSE)) }
        }
    )
}
