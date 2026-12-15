package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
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
fun FlightDetailSummary(flight: SavedFlightOption, strings: UiStrings, modifier: Modifier = Modifier, namesLoaded: Boolean = false) {
    val allRows = flightDetailRows(flight)
    val rows = allRows.filter { it.field != FlightDetailField.AIRCRAFT }
    val aircraft = allRows.firstOrNull { it.field == FlightDetailField.AIRCRAFT }
    val referenceDate = flightHeaderTimes(flight).departure?.substringBefore('T')
    val showActualColumn = rows.any { it.showActual }
    BoxWithConstraints(modifier.fillMaxWidth().testTag("flight-detail-${flight.id}")) {
        val wide = maxWidth >= 480.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        Column(verticalArrangement = Arrangement.spacedBy(if (wide) 10.dp else 12.dp)) {
            if (wide) {
                Row(Modifier.fillMaxWidth().testTag("flight-detail-comparison-headings"), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Reserve the first column for the row label, then show the comparison headings just once.
                    Spacer(Modifier.weight(0.65f))
                    Text(strings.text(UiTextAviation.FLIGHT_DETAIL_SCHEDULED), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                    if (showActualColumn) Text(strings.text(UiTextAviation.FLIGHT_DETAIL_ACTUAL), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                }
            }
            rows.forEachIndexed { index, row ->
                if (index > 0 || wide) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                FlightDetailRowView(flight.id, row, strings, wide, referenceDate, showActualColumn)
            }
            aircraft?.let {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                FlightAircraftFacts(flight.id, it, strings, namesLoaded)
            }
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
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlightDetailRowView(flightId: String, row: FlightDetailRow, strings: UiStrings, wide: Boolean, referenceDate: String?, showActualColumn: Boolean) {
    val tag = "flight-detail-${row.field.name.lowercase()}-$flightId"
    val scheduled = row.scheduledMoment?.format(strings, referenceDate) ?: row.scheduledText
    val actual = row.actualMoment?.format(strings, referenceDate) ?: row.actualText
    val source = row.source?.let { strings.flightSourceLabel(it) }
    if (wide) {
        Row(Modifier.fillMaxWidth().testTag(tag), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            Text(strings.text(row.field.labelKey()), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(0.65f))
            ValueColumn(null, scheduled, strings, Modifier.weight(1f), detail = row.scheduledMoment?.zoneId)
            if (row.showActual) ValueColumn(null, actual, strings, Modifier.weight(1f), actual = true, source = source, detail = row.actualMoment?.zoneId)
            else if (showActualColumn) Spacer(Modifier.weight(1f))
        }
        return
    }
    Column(Modifier.fillMaxWidth().testTag(tag), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(strings.text(row.field.labelKey()), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val sideBySide = maxWidth >= 280.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            FlowRow(
                Modifier.fillMaxWidth(),
                maxItemsInEachRow = if (sideBySide) 2 else 1,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ValueColumn(strings.text(UiTextAviation.FLIGHT_DETAIL_SCHEDULED), scheduled, strings, Modifier.weight(1f), detail = row.scheduledMoment?.zoneId)
                if (row.showActual) {
                    ValueColumn(strings.text(UiTextAviation.FLIGHT_DETAIL_ACTUAL), actual, strings, Modifier.weight(1f), actual = true, detail = row.actualMoment?.zoneId)
                }
            }
        }
        source?.let {
            Text(
                it,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** Aircraft type and registration are independent attributes, not scheduled/actual alternatives. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlightAircraftFacts(flightId: String, row: FlightDetailRow, strings: UiStrings, namesLoaded: Boolean) {
    val type = row.scheduledText?.let { code ->
        val name = if (namesLoaded) FlightReferenceNames.aircraftName(code) else null
        if (name.isNullOrBlank() || name == code) code else "$name ($code)"
    }
    val source = row.source?.let { strings.flightSourceLabel(it) }
    Column(Modifier.fillMaxWidth().testTag("flight-detail-aircraft-$flightId"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(strings.text(UiTextAviation.FLIGHT_DETAIL_AIRCRAFT), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        if (type.isNullOrBlank() && row.actualText.isNullOrBlank()) {
            Text(strings.text(UiTextAviation.FLIGHTD_PLANE_UNKNOWN), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("flight-aircraft-unrecorded"))
            return@Column
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val sideBySide = maxWidth >= 280.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = if (sideBySide) 2 else 1, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ValueColumn(strings.text(UiTextAviation.FLIGHTD_PLANE_TYPE), type, strings, Modifier.weight(1f))
                if (row.showActual) ValueColumn(strings.text(UiTextAviation.FLIGHTD_PLANE_REGISTRATION), row.actualText, strings, Modifier.weight(1f), actual = true, source = source)
            }
        }
    }
}

@Composable
private fun ValueColumn(label: String?, value: String?, strings: UiStrings, modifier: Modifier, actual: Boolean = false, source: String? = null, detail: String? = null) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        label?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Text(
            value ?: strings.text(UiTextAviation.FLIGHT_DETAIL_NOT_RECORDED),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (actual && value != null) FontWeight.SemiBold else FontWeight.Normal,
            color = if (value == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
        )
        detail?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        source?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

private fun FlightDetailMoment.format(strings: UiStrings, referenceDate: String?): String =
    if (localDateTime.substringBefore('T') == referenceDate) timeOf(localDateTime)
    else strings.dateTime(localDateTime)

private fun FlightDetailField.labelKey() = when (this) {
    FlightDetailField.DEPARTURE -> UiTextAviation.FLIGHT_DETAIL_DEPARTURE
    FlightDetailField.ARRIVAL -> UiTextAviation.FLIGHT_DETAIL_ARRIVAL
    FlightDetailField.AIRCRAFT -> UiTextAviation.FLIGHT_DETAIL_AIRCRAFT
    FlightDetailField.DESTINATION -> UiTextAviation.FLIGHT_DETAIL_DESTINATION
}

private fun UiStrings.flightSourceLabel(source: String): String =
    if (source == "MANUAL_USER") text(UiTextAviation.FLIGHT_SOURCE_MANUAL_USER)
    else text(UiTextAviation.FLIGHT_DETAIL_SOURCE, sourceKey(source)?.let { text(it) } ?: source)

private fun sourceKey(source: String): String? = when (source) {
    "PROVIDER" -> UiTextAviation.FLIGHT_SOURCE_PROVIDER
    "CSV_IMPORT" -> UiTextAviation.FLIGHT_SOURCE_CSV_IMPORT
    else -> null
}

/** Normalizes any ISO-8601 instant (Z or offset form) to a UTC wall-clock string; unparseable input is shown as received. */
private fun utcWallClock(instant: String): String =
    runCatching { Instant.parse(instant).toString().removeSuffix("Z").substringBefore('.') }.getOrDefault(instant)
