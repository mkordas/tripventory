package io.tripventory.compose

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.FlightDetailField
import io.tripventory.shared.domain.FlightDetailMoment
import io.tripventory.shared.domain.FlightDetailRow
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.domain.flightDetailRows
import io.tripventory.shared.domain.formatUtcOffset
import kotlin.time.Instant

/** Scheduled versus actual values. Provenance is available separately in the panel header. */
@Composable
fun FlightDetailSummary(
    flight: SavedFlightOption, strings: UiStrings, modifier: Modifier = Modifier, namesLoaded: Boolean = false,
    airports: Map<String, AirportSnapshotEntryDto> = emptyMap(),
) {
    val allRows = flightDetailRows(flight)
    val rows = allRows.filter { it.field != FlightDetailField.AIRCRAFT }
    val aircraft = allRows.firstOrNull {
        it.field == FlightDetailField.AIRCRAFT && (!it.scheduledText.isNullOrBlank() || !it.actualText.isNullOrBlank())
    }
    val referenceDate = flightHeaderTimes(flight).departure?.substringBefore('T')
    val showActualColumn = rows.any { it.showActual }
    val scheduledOnly = (flight.status == "PLANNED" || flight.status == "SCHEDULED" || flight.status == "CANCELLED") &&
        rows.size == 2 && rows.all { !it.hasActual && it.scheduledMoment?.localDateTime?.contains('T') == true }
    BoxWithConstraints(modifier.fillMaxWidth().testTag("flight-detail-${flight.id}")) {
        val wide = maxWidth >= 480.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        Column(verticalArrangement = Arrangement.spacedBy(if (wide) 10.dp else 12.dp)) {
            if (scheduledOnly) {
                ScheduledItinerary(flight, rows, strings, airports)
            } else if (wide) {
                Row(Modifier.fillMaxWidth().testTag("flight-detail-comparison-headings"), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Reserve the first column for the row label, then show the comparison headings just once.
                    Spacer(Modifier.weight(0.65f))
                    Text(strings.text(UiTextAviation.FLIGHT_DETAIL_SCHEDULED), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                    if (showActualColumn) Text(strings.text(UiTextAviation.FLIGHT_DETAIL_ACTUAL), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                }
            }
            if (!scheduledOnly) rows.forEachIndexed { index, row ->
                if (index > 0 || wide) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                FlightDetailRowView(flight.id, row, strings, wide, referenceDate, showActualColumn)
            }
            aircraft?.let {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                FlightAircraftFacts(flight.id, it, strings, namesLoaded)
            }
        }
    }
}

/** A single local schedule. Partial, completed and diverted flights keep the comparison below. */
@Composable
private fun ScheduledItinerary(
    flight: SavedFlightOption, rows: List<FlightDetailRow>, strings: UiStrings,
    airports: Map<String, AirportSnapshotEntryDto>,
) {
    val colors = MaterialTheme.colorScheme
    val mouse = platformSupportsMouseTextSelection()
    Column(Modifier.fillMaxWidth().testTag("flight-detail-schedule")) {
        Text(strings.text(UiTextAviation.FLIGHT_DETAIL_SCHEDULED), style = MaterialTheme.typography.labelLarge,
            color = colors.primary, modifier = Modifier.testTag("flight-detail-comparison-headings"))
        rows.forEach { row ->
            val departure = row.field == FlightDetailField.DEPARTURE
            val moment = requireNotNull(row.scheduledMoment)
            val airport = if (departure) flight.originIata else flight.scheduledDestinationIata ?: flight.destinationIata
            val value = timeOf(moment.localDateTime)
            BoxWithConstraints(
                Modifier.fillMaxWidth().testTag("flight-detail-${row.field.name.lowercase()}-${flight.id}")
                    .drawBehind {
                        val x = if (layoutDirection == LayoutDirection.Ltr) 7.dp.toPx() else size.width - 7.dp.toPx()
                        val node = Offset(x, 22.dp.toPx())
                        drawLine(colors.primary.copy(alpha = 0.42f), node,
                            Offset(x, if (departure) size.height else 0f), 1.5.dp.toPx())
                        drawCircle(colors.primary, 5.dp.toPx(), node)
                        if (departure) drawCircle(colors.surfaceContainerLow, 3.dp.toPx(), node)
                    }
                    .padding(start = 24.dp, top = 10.dp, bottom = 10.dp)
            ) {
                val stacked = maxWidth < 250.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
                @Composable
                fun Station(modifier: Modifier) {
                    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(strings.text(row.field.labelKey()), style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurfaceVariant)
                        if (!airport.isNullOrBlank()) Text(airport, style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold)
                        airport?.let { airports[it]?.name }?.takeIf { it.isNotBlank() && it != airport }?.let { name ->
                            Text(name, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                                modifier = Modifier.testTag("flight-schedule-airport-${row.field.name.lowercase()}"))
                        }
                    }
                }
                @Composable
                fun Clock(modifier: Modifier) {
                    Column(modifier, horizontalAlignment = if (stacked) Alignment.Start else Alignment.End) {
                        val timeStyle = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold)
                        if (mouse) {
                            val stamp = strings.dateTime(moment.localDateTime)
                            val stampStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                            if (departure) Text(stamp, style = stampStyle)
                            else DisableSelection { SelectableArrival(stamp, stampStyle) }
                        } else if (departure) {
                            Text(value, style = timeStyle, modifier = Modifier.heightIn(min = 48.dp).wrapContentHeight())
                        } else {
                            HoldFlightCode(
                                "${moment.localDateTime.replace('T', ' ')} (${moment.zoneId})", strings,
                                UiTextAviation.FLIGHTD_COPY_SCHEDULED_ARRIVAL, "flight-detail-copy-scheduled-arrival",
                            ) { action -> Text(value, style = timeStyle, modifier = Modifier.heightIn(min = 48.dp).then(action)) }
                        }
                        if (!mouse) {
                            Text(strings.date(moment.localDateTime.substringBefore('T')),
                                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                    }
                }
                if (stacked) {
                    Column {
                        Station(Modifier.fillMaxWidth())
                        Clock(Modifier.fillMaxWidth())
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top) {
                        Station(Modifier.weight(if (mouse) 1f else 1.45f))
                        Clock(Modifier.weight(1f))
                    }
                }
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
    val scheduledArrival = row.scheduledMoment.takeIf { row.field == FlightDetailField.ARRIVAL }
    // Only distinguish individual offsets here if the scheduled and actual clocks differ in basis.
    val scheduledBasis = row.scheduledMoment?.offsetLabel()
    val actualBasis = row.actualMoment?.offsetLabel()
    val compareOffsets = row.showActual && scheduledBasis != null && actualBasis != null && scheduledBasis != actualBasis
    val scheduledOffset = if (compareOffsets) scheduledBasis else null
    val actualOffset = if (compareOffsets) actualBasis else null
    if (wide) {
        Row(Modifier.fillMaxWidth().testTag(tag), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            Text(strings.text(row.field.labelKey()), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(0.65f))
            ScheduledValueColumn(null, scheduled, scheduledArrival, strings, Modifier.weight(1f), scheduledOffset)
            if (row.showActual) ValueColumn(null, actual, strings, Modifier.weight(1f), actual = true, detail = actualOffset)
            else if (showActualColumn) Spacer(Modifier.weight(1f))
        }
        return
    }
    Column(Modifier.fillMaxWidth().testTag(tag), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (row.field == FlightDetailField.DEPARTURE || row.field == FlightDetailField.ARRIVAL) {
                val angle = if (row.field == FlightDetailField.DEPARTURE) 55f else 125f
                Icon(TripventoryIcons.Flight, contentDescription = null, tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp).rotate(angle))
            }
            Text(strings.text(row.field.labelKey()), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val sideBySide = maxWidth >= 280.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            FlowRow(
                Modifier.fillMaxWidth(),
                maxItemsInEachRow = if (sideBySide) 2 else 1,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ScheduledValueColumn(
                    strings.text(UiTextAviation.FLIGHT_DETAIL_SCHEDULED), scheduled, scheduledArrival,
                    strings, Modifier.weight(1f), scheduledOffset,
                )
                if (row.showActual) {
                    ValueColumn(strings.text(UiTextAviation.FLIGHT_DETAIL_ACTUAL), actual, strings, Modifier.weight(1f), actual = true, detail = actualOffset)
                }
            }
        }
    }
}

private fun FlightDetailMoment.offsetLabel(): String? {
    val offset = utcOffset ?: return null
    return runCatching { formatUtcOffset(kotlinx.datetime.UtcOffset.parse(offset).totalSeconds / 60) }.getOrNull()
}

@Composable
private fun ScheduledValueColumn(
    label: String?, value: String?, arrival: FlightDetailMoment?, strings: UiStrings, modifier: Modifier, zone: String?,
) {
    if (arrival == null || value == null) {
        ValueColumn(label, value, strings, modifier, detail = zone)
        return
    }
    if (platformSupportsMouseTextSelection()) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            label?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            // Keep the surrounding page selection from claiming a drag inside this field.
            DisableSelection { SelectableArrival(value) }
            zone?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        return
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        label?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        val payload = "${arrival.localDateTime.replace('T', ' ')} (${arrival.zoneId})"
        HoldFlightCode(
            payload, strings, UiTextAviation.FLIGHTD_COPY_SCHEDULED_ARRIVAL, "flight-detail-copy-scheduled-arrival",
        ) { action ->
            ValueColumn(null, value, strings, Modifier, detail = zone, valueModifier = action)
        }
    }
}

/** Wasm draws text on a canvas. Keep a real selection range and copy only the highlighted substring. */
@Composable
private fun SelectableArrival(value: String, style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodyMedium) {
    var field by remember(value) { mutableStateOf(TextFieldValue(value)) }
    val focus = remember { FocusRequester() }
    var layout by remember(value) { mutableStateOf<TextLayoutResult?>(null) }
    BasicTextField(
        value = field,
        onTextLayout = { layout = it },
        onValueChange = { field = it },
        readOnly = true,
        textStyle = style.copy(color = MaterialTheme.colorScheme.onSurface),
        modifier = Modifier
            .testTag(if (field.selection.collapsed) "flight-detail-select-scheduled-arrival" else "flight-detail-arrival-selected")
            .focusRequester(focus)
            .pointerInput(value) {
                awaitEachGesture {
                    val down = awaitFirstDown(pass = PointerEventPass.Initial)
                    if (down.type != PointerType.Mouse || !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                    val text = layout ?: return@awaitEachGesture
                    val anchor = text.getOffsetForPosition(down.position)
                    var dragging = false
                    while (true) {
                        val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                        val end = text.getOffsetForPosition(change.position)
                        if (!dragging && end != anchor) {
                            focus.requestFocus()
                            dragging = true
                        }
                        if (dragging) {
                            change.consume()
                            field = field.copy(selection = TextRange(anchor, end))
                        }
                        if (!change.pressed) break
                    }
                }
            }
            .onPreviewKeyEvent { event ->
                val range = field.selection
                if (event.type == KeyEventType.KeyDown && event.key == Key.C &&
                    (event.isCtrlPressed || event.isMetaPressed) && !range.collapsed
                ) {
                    platformCopyText(value.substring(range.min, range.max))
                } else false
            }
    )
}

/** Aircraft type and registration are independent attributes, not scheduled/actual alternatives. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlightAircraftFacts(flightId: String, row: FlightDetailRow, strings: UiStrings, namesLoaded: Boolean) {
    val type = row.scheduledText?.let { code ->
        val name = if (namesLoaded) FlightReferenceNames.aircraftName(code) else null
        if (name.isNullOrBlank() || name == code) code else "$name ($code)"
    }
    Column(Modifier.fillMaxWidth().testTag("flight-detail-aircraft-$flightId"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(strings.text(UiTextAviation.FLIGHT_DETAIL_AIRCRAFT), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val sideBySide = maxWidth >= 280.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = if (sideBySide) 2 else 1, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ValueColumn(strings.text(UiTextAviation.FLIGHTD_PLANE_TYPE), type, strings, Modifier.weight(1f))
                if (row.showActual) {
                    val label = strings.text(UiTextAviation.FLIGHTD_PLANE_REGISTRATION)
                    val registration = row.actualText?.trim()?.takeIf(String::isNotEmpty)
                    if (registration == null) {
                        ValueColumn(label, null, strings, Modifier.weight(1f), actual = true)
                    } else {
                        FlightAircraftRegistrationCopyRow(registration, strings, Modifier.weight(1f), tagSuffix = "-comparison") { value, action ->
                            ValueColumn(label, value, strings, Modifier, actual = true, valueModifier = action)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ValueColumn(label: String?, value: String?, strings: UiStrings, modifier: Modifier, actual: Boolean = false, detail: String? = null, valueModifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        label?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Text(
            value ?: strings.text(UiTextAviation.FLIGHT_DETAIL_NOT_RECORDED),
            modifier = valueModifier,
            style = if (detail != null && value != null) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
            fontWeight = if (actual && value != null) FontWeight.Bold else FontWeight.Normal,
            color = when {
                value == null -> MaterialTheme.colorScheme.onSurfaceVariant
                actual && detail != null -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurface
            }
        )
        detail?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** One optional disclosure for the full detail screen, never a repeated badge on the values. */
@Composable
internal fun FlightDetailProvenance(flight: SavedFlightOption, strings: UiStrings) {
    if (flight.dateOnly || flight.status == "CANCELLED") return
    val sourcedRows = flightDetailRows(flight).filter { it.showActual && it.hasActual && it.source != null }
    if (sourcedRows.isEmpty() && flight.manualCorrectionAt == null) return
    var open by remember(flight.id, flight.rowVersion) { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    IconButton(onClick = {
        focus.clearFocus(force = true)
        open = true
    }, modifier = Modifier.testTag("flight-detail-source-info")) {
        Icon(StatIcons.Info, contentDescription = strings.text(UiTextAviation.FLIGHT_DETAIL_PROVENANCE),
            modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (open) {
        // Match the airport dialogs: selection must not intercept modal button clicks on web.
        DisableSelection {
            AlertDialog(
                onDismissRequest = { open = false },
                title = { Text(strings.text(UiTextAviation.FLIGHT_DETAIL_PROVENANCE)) },
                text = {
                    Column(
                        Modifier.fillMaxWidth().testTag("flight-detail-source-dialog").verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        sourcedRows.forEach { row ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(strings.text(if (row.field == FlightDetailField.AIRCRAFT) UiTextAviation.FLIGHTD_PLANE_REGISTRATION else row.field.labelKey()),
                                    style = MaterialTheme.typography.titleSmall)
                                Text(strings.flightSourceLabel(requireNotNull(row.source)), style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        flight.manualCorrectionAt?.let {
                            if (sourcedRows.isNotEmpty()) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Text(strings.text(UiTextAviation.FLIGHT_DETAIL_CORRECTED_AT, strings.dateTime(utcWallClock(it))),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("flight-detail-corrected-${flight.id}"))
                        }
                    }
                },
                confirmButton = {
                    val dialogFocus = LocalFocusManager.current
                    TextButton(onClick = {
                        dialogFocus.clearFocus(force = true)
                        open = false
                    }, modifier = Modifier.testTag("flight-detail-source-close")) { Text(strings.text(UiTextAviation.FLIGHTD_CLOSE)) }
                }
            )
        }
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
    "USER_LIVE_LANDED" -> UiTextAviation.FLIGHT_SOURCE_USER_LIVE_LANDED
    else -> null
}

/** Normalizes any ISO-8601 instant (Z or offset form) to a UTC wall-clock string; unparseable input is shown as received. */
private fun utcWallClock(instant: String): String =
    runCatching { Instant.parse(instant).toString().removeSuffix("Z").substringBefore('.') }.getOrDefault(instant)
