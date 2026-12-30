package io.tripventory.compose.flight.share

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.FlightAction
import io.tripventory.compose.FlightApi
import io.tripventory.compose.FlightQuickAction
import io.tripventory.compose.LocalDemoPrivateActionsBlocked
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextAviation
import io.tripventory.compose.platformCopyText
import io.tripventory.compose.platformCopyTextConfirmed
import io.tripventory.compose.rememberSaveTextFile
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.ShareableFlightLegDto
import io.tripventory.shared.domain.FlightCalendarFile
import io.tripventory.shared.domain.FlightShareFacts
import io.tripventory.shared.domain.FlightShareText
import io.tripventory.shared.domain.SavedFlightOption
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.time.Clock

/** Extracted actions row for FlightDetailPage so the host stays well under the 64 KB static-data limit. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FlightActionsRow(
    flight: SavedFlightOption,
    origin: String,
    destination: String,
    departureLocal: String?,
    arrivalLocal: String?,
    airports: Map<String, AirportSnapshotEntryDto>,
    api: FlightApi,
    strings: UiStrings,
    onRemoved: () -> Unit,
    onCancel: (SavedFlightOption) -> Unit,
    flightShareApi: FlightShareApi? = null,
) {
    val scope = rememberCoroutineScope()
    val demoRestricted = LocalDemoPrivateActionsBlocked.current
    var notice by remember(flight.id) { mutableStateOf<String?>(null) }
    var shareOpen by remember(flight.id) { mutableStateOf(false) }
    val routeCopy = listOf(origin, destination).takeIf { codes ->
        codes.all { code -> code.length == 3 && code.all { it in 'A'..'Z' } }
    }?.joinToString(" → ")
    var routeCopyBusy by remember(flight.id, routeCopy) { mutableStateOf(false) }
    var routeCopyResult by remember(flight.id, routeCopy) { mutableStateOf<Boolean?>(null) }
    val saveFile = rememberSaveTextFile()
    @Suppress("DEPRECATION")
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var confirmRemove by remember(flight.id) { mutableStateOf(false) }
    suspend fun facts(includeBooking: Boolean = false) = FlightShareFacts(
        flightId = flight.id,
        flightNumber = flight.flightNumber,
        originIata = origin,
        destinationIata = destination,
        originName = airports[origin]?.let { "${it.cityName ?: it.name}" },
        destinationName = airports[destination]?.let { listOfNotNull(it.cityName ?: it.name, it.countryName).joinToString(", ") },
        departureLocal = when (flight.timePrecision) {
            "MONTH" -> flight.departureSpanStart?.take(7).orEmpty()
            "YEAR" -> flight.departureSpanStart?.take(4).orEmpty()
            else -> departureLocal.orEmpty()
        },
        arrivalLocal = if (flight.isCoarseHistorical) "" else arrivalLocal.orEmpty(),
        departureInstantUtc = flight.scheduledDepartureInstant.orEmpty(),
        arrivalInstantUtc = flight.scheduledArrivalInstant.orEmpty(),
        bookingCode = if (includeBooking) runCatching { api.flightBooking(flight.id) }.getOrNull() else null,
    )
    notice?.let { Text(it, color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("flight-detail-notice")) }
    if (!demoRestricted) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FlightQuickAction(Icons.Filled.Share, strings.text("flightd.quick_share"), onClick = { shareOpen = true }, modifier = Modifier.weight(1f).testTag("flight-detail-share"))
        if (routeCopy != null) {
            FlightQuickAction(
                TripventoryIcons.Route,
                strings.text(UiTextAviation.FLIGHTD_COPY_ROUTE),
                enabled = !routeCopyBusy,
                modifier = Modifier.weight(1f).testTag("flight-detail-copy-route"),
                onClick = {
                    if (!routeCopyBusy) {
                        routeCopyBusy = true
                        routeCopyResult = null
                        scope.launch(start = CoroutineStart.UNDISPATCHED) {
                            try {
                                routeCopyResult = platformCopyTextConfirmed(routeCopy)
                                    ?: runCatching { clipboard.setText(androidx.compose.ui.text.AnnotatedString(routeCopy)); true }.getOrDefault(false)
                            } finally {
                                routeCopyBusy = false
                            }
                        }
                    }
                },
            )
        }
        if (!flight.isCoarseHistorical) {
            FlightQuickAction(Icons.Filled.DateRange, strings.text("flightd.quick_calendar"), onClick = {
                scope.launch {
                    val ics = if (flight.dateOnly) {
                        FlightCalendarFile.buildDateOnly(facts(includeBooking = false), Clock.System.now())
                    } else FlightCalendarFile.build(facts(includeBooking = true))
                    val filename = if (flight.dateOnly || flight.flightNumber.isBlank()) "tripventory-flight.ics" else "${flight.flightNumber}.ics"
                    notice = if (ics != null && saveFile(filename, "text/calendar", ics)) strings.text(UiTextAviation.FLIGHTD_CALENDAR_SAVED)
                    else strings.text(UiTextAviation.FLIGHTD_CALENDAR_UNAVAILABLE)
                }
            }, modifier = Modifier.weight(1f).testTag("flight-detail-calendar"))
        }
    }
    routeCopyResult?.let { copied ->
        Text(
            strings.text(if (copied) UiTextAviation.FLIGHTD_ROUTE_COPIED else UiTextAviation.FLIGHTD_ROUTE_COPY_FAILED),
            color = if (copied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            modifier = Modifier.testTag("flight-detail-copy-route-result").semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!flight.dateOnly && flight.status !in setOf("CANCELLED", "COMPLETED", "DIVERTED")) {
            FlightAction(Icons.Filled.Close, { onCancel(flight) }, Modifier.testTag("flight-detail-cancel"), danger = true) {
                Text(strings.text(UiText.MARK_CANCELLED))
            }
        }
        FlightAction(Icons.Filled.Delete, { confirmRemove = true }, Modifier.testTag("flight-detail-remove"), danger = true) {
            Text(strings.text(UiTextAviation.FLIGHTD_REMOVE))
        }
    }
    if (!demoRestricted && shareOpen && flightShareApi != null) {
        val fallbackLeg = ShareableFlightLegDto(
            flightId = flight.id,
            flightNumber = flight.flightNumber,
            airlineCode = flight.carrierCode,
            originIata = origin,
            destinationIata = destination,
            originCity = airports[origin]?.let { it.cityName ?: it.name },
            destinationCity = airports[destination]?.let { it.cityName ?: it.name },
            scheduledDepartureLocal = departureLocal,
            scheduledArrivalLocal = arrivalLocal,
            departureZone = flight.departureZone,
            arrivalZone = flight.arrivalZone,
            scheduledDepartureUtc = flight.scheduledDepartureInstant,
            scheduledArrivalUtc = flight.scheduledArrivalInstant,
            dateOnly = flight.dateOnly,
            status = flight.status,
            originLat = airports[origin]?.latitude,
            originLon = airports[origin]?.longitude,
            destLat = airports[destination]?.latitude,
            destLon = airports[destination]?.longitude,
        )
        FlightShareSheet(flight.id, fallbackLeg, flightShareApi, strings, onDismiss = { shareOpen = false })
    } else if (!demoRestricted && shareOpen) {
        // Safe text fallback when no share API client is supplied — zero booking code fetch.
        val safeText = FlightShareText.build(
            FlightShareFacts(
                flightId = flight.id,
                flightNumber = flight.flightNumber,
                originIata = origin,
                destinationIata = destination,
                originName = airports[origin]?.let { it.cityName ?: it.name },
                destinationName = airports[destination]?.let { it.cityName ?: it.name },
                departureLocal = departureLocal.orEmpty(),
                arrivalLocal = arrivalLocal.orEmpty(),
                departureInstantUtc = flight.scheduledDepartureInstant.orEmpty(),
                arrivalInstantUtc = flight.scheduledArrivalInstant.orEmpty(),
                bookingCode = null,
            )
        )
        DisableSelection {
            AlertDialog(
                onDismissRequest = { shareOpen = false },
                title = { Text(strings.text(UiTextAviation.FLIGHTD_SHARE_TITLE)) },
                text = { SelectionContainer { Text(safeText, modifier = Modifier.testTag("flight-detail-share-text")) } },
                confirmButton = {
                    TextButton(
                        onClick = {
                            scope.launch { if (platformCopyText(safeText)) notice = strings.text(UiTextAviation.FLIGHTD_COPIED) }
                            shareOpen = false
                        },
                        modifier = Modifier.testTag("flight-detail-share-copy"),
                    ) { Text(strings.text(UiTextAviation.FLIGHTD_SHARE)) }
                },
                dismissButton = { TextButton(onClick = { shareOpen = false }) { Text(strings.text(UiTextAviation.FLIGHTD_CLOSE)) } },
            )
        }
    }
    if (confirmRemove) {
        DisableSelection {
            AlertDialog(
                onDismissRequest = { confirmRemove = false },
                title = { Text(strings.text(UiTextAviation.FLIGHTD_REMOVE_TITLE)) },
                text = { Text(strings.text(UiTextAviation.FLIGHTD_REMOVE_BODY)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            confirmRemove = false
                            scope.launch { runCatching { api.removeFlight(flight.id) }.onSuccess { onRemoved() }.onFailure { notice = strings.text(UiText.GENERIC_ERROR) } }
                        },
                        modifier = Modifier.testTag("flight-detail-remove-confirm"),
                    ) { Text(strings.text(UiTextAviation.FLIGHTD_REMOVE_CONFIRM)) }
                },
                dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text(strings.text(UiTextAviation.FLIGHTD_KEEP)) } },
            )
        }
    }
}
