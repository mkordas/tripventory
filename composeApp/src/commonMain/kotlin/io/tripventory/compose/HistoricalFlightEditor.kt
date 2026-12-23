package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.common.userFacingError
import io.tripventory.shared.api.FlightCorrectionRequestDto
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.flight.FlightTimePrecision
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/**
 * Compact inline editor for untimed historical flights (`DATE_ONLY`, `MONTH`, `YEAR`; TV-1141).
 * Lets the traveller refine precision, date/month/year, optional flight number, and carrier without
 * fabricating a day or clock time.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HistoricalFlightEditor(
    flight: SavedFlightOption,
    api: FlightApi,
    strings: UiStrings,
    onUpdated: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var editing by remember(flight.id) { mutableStateOf(false) }
    var precision by remember(flight.id, flight.rowVersion) {
        mutableStateOf(
            when (flight.timePrecision) {
                "MONTH" -> FlightTimePrecision.MONTH
                "YEAR" -> FlightTimePrecision.YEAR
                else -> FlightTimePrecision.DATE_ONLY
            }
        )
    }
    var depDate by remember(flight.id, flight.rowVersion) {
        mutableStateOf(flight.scheduledDepartureLocal?.take(10).orEmpty())
    }
    var arrDate by remember(flight.id, flight.rowVersion) {
        mutableStateOf(flight.scheduledArrivalLocal?.take(10).orEmpty())
    }
    var depMonth by remember(flight.id, flight.rowVersion) {
        // A YEAR span starts on January 1 for storage only. It is not evidence of January.
        mutableStateOf(
            if (flight.timePrecision == "YEAR") ""
            else (flight.departureSpanStart ?: flight.scheduledDepartureLocal)?.take(7).orEmpty()
        )
    }
    var depYear by remember(flight.id, flight.rowVersion) {
        mutableStateOf((flight.departureSpanStart ?: flight.scheduledDepartureLocal)?.take(4).orEmpty())
    }
    var number by remember(flight.id, flight.rowVersion) { mutableStateOf(flight.flightNumber) }
    var carrier by remember(flight.id, flight.rowVersion) { mutableStateOf(flight.carrierCode.orEmpty()) }
    var saving by remember(flight.id) { mutableStateOf(false) }
    var error by remember(flight.id) { mutableStateOf<String?>(null) }

    if (!editing) {
        OutlinedButton(
            onClick = { editing = true; error = null },
            modifier = Modifier.testTag("flight-detail-edit-historical")
        ) {
            Text(strings.text(UiTextAviation.FLIGHTD_BOOKING_EDIT))
        }
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().testTag("flight-historical-editor")) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(
                Triple(FlightTimePrecision.DATE_ONLY, UiTextAviation.MF_PRECISION_DAY, "historical-edit-precision-day"),
                Triple(FlightTimePrecision.MONTH, UiTextAviation.MF_PRECISION_MONTH, "historical-edit-precision-month"),
                Triple(FlightTimePrecision.YEAR, UiTextAviation.MF_PRECISION_YEAR, "historical-edit-precision-year"),
            ).forEach { (option, labelKey, tag) ->
                FilterChip(
                    selected = precision == option,
                    onClick = { precision = option; error = null },
                    label = { Text(strings.text(labelKey)) },
                    modifier = Modifier.testTag(tag)
                )
            }
        }
        when (precision) {
            FlightTimePrecision.DATE_ONLY -> {
                StepDateField(depDate, { depDate = it }, strings.text(UiTextAviation.MF_DEPARTURE_DATE), "historical-edit-dep-date", allowFuture = false, optional = false)
                StepDateField(arrDate, { arrDate = it }, strings.text(UiTextAviation.MF_ARRIVAL_DATE), "historical-edit-arr-date", allowFuture = false, optional = false)
            }
            FlightTimePrecision.MONTH -> {
                StepMonthField(depMonth, { depMonth = it }, strings.text(UiTextAviation.MF_DEPARTURE_MONTH), "historical-edit-dep-month")
            }
            FlightTimePrecision.YEAR -> {
                StepYearField(depYear, { depYear = it }, strings.text(UiTextAviation.MF_DEPARTURE_YEAR), "historical-edit-dep-year")
            }
            FlightTimePrecision.EXACT_INSTANT -> Unit
        }
        OutlinedTextField(
            value = number, onValueChange = { number = it }, singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("historical-edit-number"),
            label = { Text(strings.text(UiTextAviation.MF_FLIGHT_NUMBER)) },
            supportingText = { Text(strings.text(UiTextAviation.MF_NUMBER_OPTIONAL)) }
        )
        OutlinedTextField(
            value = carrier, onValueChange = { carrier = it }, singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("historical-edit-carrier"),
            label = { Text(strings.text(UiTextAviation.MF_CARRIER)) }
        )
        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("historical-edit-error"))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = !saving,
                onClick = {
                    val request = buildHistoricalCorrectionRequest(flight.rowVersion, precision, depDate, arrDate, depMonth, depYear, number, carrier)
                    if (request == null) {
                        error = strings.text(UiTextAviation.MF_P_PERIOD_FORMAT)
                        return@Button
                    }
                    saving = true
                    error = null
                    scope.launch {
                        runCatching { api.correctFlight(flight.id, request) }
                            .onSuccess { editing = false; onUpdated() }
                            .onFailure { error = userFacingError(it, strings.text(UiText.GENERIC_ERROR)).message }
                        saving = false
                    }
                },
                modifier = Modifier.testTag("historical-edit-save")
            ) { Text(strings.text(UiTextAviation.FLIGHTD_SAVE)) }
            TextButton(onClick = { editing = false; error = null }, modifier = Modifier.testTag("historical-edit-cancel")) {
                Text(strings.text(UiTextAviation.FLIGHTD_CLOSE))
            }
        }
    }
}

internal fun buildHistoricalCorrectionRequest(
    expectedVersion: Long,
    precision: FlightTimePrecision,
    depDate: String,
    arrDate: String,
    depMonth: String,
    depYear: String,
    flightNumber: String,
    carrierCode: String,
): FlightCorrectionRequestDto? = when (precision) {
    FlightTimePrecision.DATE_ONLY -> {
        val dep = runCatching { LocalDate.parse(depDate.trim()) }.getOrNull() ?: return null
        val arr = runCatching { LocalDate.parse(arrDate.trim().ifBlank { depDate.trim() }) }.getOrNull() ?: return null
        FlightCorrectionRequestDto(
            expectedVersion = expectedVersion,
            timePrecision = FlightTimePrecision.DATE_ONLY.name,
            departureDate = dep.toString(),
            arrivalDate = arr.toString(),
            flightNumber = flightNumber.trim(),
            carrierCode = carrierCode.trim(),
        )
    }
    FlightTimePrecision.MONTH -> {
        val parts = depMonth.trim().split('-')
        val year = parts.getOrNull(0)?.toIntOrNull()?.takeIf { it in 1900..2200 } ?: return null
        val month = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..12 } ?: return null
        val start = LocalDate(year, month, 1)
        val end = start.plus(1, DateTimeUnit.MONTH).plus(-1, DateTimeUnit.DAY)
        FlightCorrectionRequestDto(
            expectedVersion = expectedVersion,
            timePrecision = FlightTimePrecision.MONTH.name,
            departureSpanStart = start.toString(),
            departureSpanEnd = end.toString(),
            flightNumber = flightNumber.trim(),
            carrierCode = carrierCode.trim(),
        )
    }
    FlightTimePrecision.YEAR -> {
        val year = depYear.trim().toIntOrNull()?.takeIf { it in 1900..2200 } ?: return null
        FlightCorrectionRequestDto(
            expectedVersion = expectedVersion,
            timePrecision = FlightTimePrecision.YEAR.name,
            departureSpanStart = LocalDate(year, 1, 1).toString(),
            departureSpanEnd = LocalDate(year, 12, 31).toString(),
            flightNumber = flightNumber.trim(),
            carrierCode = carrierCode.trim(),
        )
    }
    FlightTimePrecision.EXACT_INSTANT -> null
}
