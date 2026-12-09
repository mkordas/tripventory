package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.domain.FlightDetailField
import io.tripventory.shared.domain.FlightDetailMoment
import io.tripventory.shared.domain.FlightDetailRow
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.domain.flightDetailRows
import kotlin.time.Instant

/** Scheduled versus actual values with the source of every actual value. */
@Composable
fun FlightDetailSummary(flight: SavedFlightOption, strings: UiStrings, modifier: Modifier = Modifier) {
    val rows = flightDetailRows(flight)
    Column(modifier.fillMaxWidth().testTag("flight-detail-${flight.id}"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEach { row -> FlightDetailRowView(flight.id, row, strings) }
        flight.manualCorrectionAt?.let {
            Text(
                strings.text(UiTextAviation.FLIGHT_DETAIL_CORRECTED_AT, strings.dateTime(utcWallClock(it))),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("flight-detail-corrected-${flight.id}")
            )
        }
    }
}

@Composable
private fun FlightDetailRowView(flightId: String, row: FlightDetailRow, strings: UiStrings) {
    val tag = "flight-detail-${row.field.name.lowercase()}-$flightId"
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp).testTag(tag)) {
        Text(strings.text(row.field.labelKey()), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ValueColumn(strings.text(UiTextAviation.FLIGHT_DETAIL_SCHEDULED), row.scheduledMoment?.format(strings) ?: row.scheduledText, strings, Modifier.weight(1f))
            if (row.showActual) {
                ValueColumn(strings.text(UiTextAviation.FLIGHT_DETAIL_ACTUAL), row.actualMoment?.format(strings) ?: row.actualText, strings, Modifier.weight(1f))
            }
        }
        row.source?.let { source ->
            Text(
                strings.text(UiTextAviation.FLIGHT_DETAIL_SOURCE, sourceKey(source)?.let(strings::text) ?: source),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ValueColumn(label: String, value: String?, strings: UiStrings, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value ?: strings.text(UiTextAviation.FLIGHT_DETAIL_NOT_RECORDED),
            style = MaterialTheme.typography.bodyMedium,
            color = if (value == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
        )
    }
}

private fun FlightDetailMoment.format(strings: UiStrings) = "${strings.dateTime(localDateTime)} $zoneId"

private fun FlightDetailField.labelKey() = when (this) {
    FlightDetailField.DEPARTURE -> UiTextAviation.FLIGHT_DETAIL_DEPARTURE
    FlightDetailField.ARRIVAL -> UiTextAviation.FLIGHT_DETAIL_ARRIVAL
    FlightDetailField.AIRCRAFT -> UiTextAviation.FLIGHT_DETAIL_AIRCRAFT
    FlightDetailField.DESTINATION -> UiTextAviation.FLIGHT_DETAIL_DESTINATION
}

private fun sourceKey(source: String): String? = when (source) {
    "PROVIDER" -> UiTextAviation.FLIGHT_SOURCE_PROVIDER
    "CSV_IMPORT" -> UiTextAviation.FLIGHT_SOURCE_CSV_IMPORT
    "MANUAL_USER" -> UiTextAviation.FLIGHT_SOURCE_MANUAL_USER
    else -> null
}

/** Normalizes any ISO-8601 instant (Z or offset form) to a UTC wall-clock string; unparseable input is shown as received. */
private fun utcWallClock(instant: String): String =
    runCatching { Instant.parse(instant).toString().removeSuffix("Z").substringBefore('.') }.getOrDefault(instant)
