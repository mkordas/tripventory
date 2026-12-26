package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.story.*
import io.tripventory.shared.api.*
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.TravelMode
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import io.tripventory.shared.telemetry.FunnelTelemetryController
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.io.encoding.Base64

private val exchangeFormats = linkedMapOf(
    "tvx" to "TVX JSON", "zip" to "CSV ZIP", "csv" to "CSV",
    "gpx" to "GPX", "geojson" to "GeoJSON", "kml" to "KML", "kmz" to "KMZ",
    "openflights" to "OpenFlights", "flightmemory" to "FlightMemory", "ics" to "iCalendar"
)

internal fun ExchangePreview.selectedJourneys(): List<StoryJourneyDraftDto> = journeys.mapNotNull { j ->
    val visits = j.visits.filter { it.included }
    if (visits.isEmpty() && j.flights.isEmpty() && j.legs.isEmpty()) return@mapNotNull null
    val excluded = j.visits.filterNot { it.included }.map { it.clientKey }.toSet()
    j.copy(visits = visits.map { it.copy(candidates = emptyList()) },
        orderEdges = j.orderEdges.filterNot { it.beforeKey in excluded || it.afterKey in excluded })
}

internal fun exchangeOrderEdgeLabels(journey: StoryJourneyDraftDto, strings: UiStrings): List<String> {
    if (journey.orderMode != "PARTIAL") return emptyList()
    val named = buildMap {
        journey.visits.filter { it.included }.forEach { v ->
            put(v.clientKey, v.displayName ?: v.rawMention)
        }
        journey.legs.forEach { leg ->
            val mode = localizedTravelMode(strings, TravelMode.fromStoryApi(leg.travelMode))
            val direction = when (leg.direction.uppercase()) {
                "OUTBOUND" -> strings.text(UiTextStory.LEG_OUTBOUND)
                "RETURN" -> strings.text(UiTextStory.LEG_RETURN)
                "INTERNAL" -> strings.text(UiTextStory.LEG_ONWARD)
                else -> null
            }
            val period = leg.time?.let { formatStoryPeriod(it, strings) }?.takeIf { it.isNotBlank() }
            put(leg.clientKey, listOfNotNull(mode, direction, period).joinToString(" · "))
        }
        journey.flights.forEach { flight ->
            val route = if (!flight.originIata.isNullOrBlank() && !flight.destinationIata.isNullOrBlank()) {
                "${flight.originIata} → ${flight.destinationIata}"
            } else {
                flight.flightNumber?.takeIf { it.isNotBlank() } ?: flight.clientKey
            }
            put(flight.clientKey, listOfNotNull(route, flight.flightNumber?.takeIf { it.isNotBlank() && it != route }).joinToString(" · "))
        }
    }
    return journey.orderEdges.mapNotNull { edge ->
        val before = named[edge.beforeKey] ?: return@mapNotNull null
        val after = named[edge.afterKey] ?: return@mapNotNull null
        "$before → $after"
    }
}

@Composable
internal fun PastTripsRouteContent(
    roadTripApi: RoadTripApi,
    travelDataApi: TravelDataApi,
    storyApi: StoryApi,
    flightApi: FlightApi,
    airportDirectoryApi: AirportDirectoryApi,
    locationRecorder: DeviceLocationRecorder?,
    offlineOutbox: OfflineOutbox,
    placeCatalogue: PlaceOfflineCatalogue,
    airportCatalogue: AirportOfflineCatalogue,
    airportsByIata: Map<String, AirportSnapshotEntryDto>,
    strings: UiStrings,
    languageTag: String,
    accountNamespace: String,
    funnelTelemetry: FunnelTelemetryController,
    exchangeState: TripExchangeState,
    editTripId: String?,
    prefillStops: List<PlaceDto>?,
    quickCapture: Boolean,
    onEditHandled: () -> Unit,
    onPrefillHandled: () -> Unit,
    onQuickCaptureHandled: () -> Unit,
    navigate: (AppRoute) -> Unit,
    onChanged: () -> Unit,
    onSync: suspend () -> Unit
) {
    RoadTripPanel(
        roadTripApi, travelDataApi, locationRecorder, offlineOutbox, languageTag = languageTag, accountNamespace = accountNamespace,
        onOpenTrip = { navigate(AppRoute.RoadTripDetail(it)) }, editTripId = editTripId, onEditHandled = onEditHandled,
        prefillStops = prefillStops, onPrefillHandled = onPrefillHandled,
        placeCatalogue = placeCatalogue, airportCatalogue = airportCatalogue,
        airportDirectory = airportDirectoryApi,
        toolbar = { primaryAction ->
            key(accountNamespace) {
                TripExchangeCard(storyApi, exchangeState) {
                    exchangeState.savedRevision++
                    onChanged()
                }
                RoadTripGpxImportPanel(
                    api = roadTripApi, travelDataApi = travelDataApi, strings = strings,
                    onCreated = { navigate(AppRoute.RoadTripDetail(it)) },
                    onLandmarksSaved = onChanged,
                    flightApi = flightApi, airports = airportsByIata,
                    onOpenEntity = { navigate(AppRoute.EntityCard(it)) }, onOpenLogbook = { navigate(AppRoute.Logbook) },
                    accountNamespace = accountNamespace, funnelTelemetry = funnelTelemetry, primaryAction = primaryAction
                )
            }
        },
        quickCapture = quickCapture,
        onQuickCaptureHandled = onQuickCaptureHandled,
        flushOfflineQueue = onSync
    )
}

@Composable
internal fun PastTripsSavedJourneysSection(
    storyApi: StoryApi,
    accountNamespace: String,
    exchangeRevision: Int,
    onOpenJourney: (String) -> Unit
) {
    key(accountNamespace, exchangeRevision) {
        SavedJourneysCard(storyApi, onOpenJourney)
    }
}

@Stable
internal class TripExchangeState {
    var expanded by mutableStateOf(false)
    var exporting by mutableStateOf(false)
    var format by mutableStateOf("tvx")
    var busy by mutableStateOf(false)
    var message by mutableStateOf<String?>(null)
    var error by mutableStateOf(false)
    var preview by mutableStateOf<ExchangePreview?>(null)
    var passenger by mutableStateOf(false)
    var page by mutableStateOf(0)
    var fileName by mutableStateOf("")
    var savedRevision by mutableStateOf(0)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TripExchangeCard(api: StoryApi, state: TripExchangeState, onSaved: () -> Unit) = with(state) {
    val strings = LocalUiStrings.current
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val scope = rememberCoroutineScope()
    val save = rememberSaveBinaryFile()
    val chipColors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = colors.primary,
        selectedLabelColor = colors.onPrimary
    )
    fun runAction(block: suspend () -> Unit) {
        if (busy || !scope.isActive) return
        busy = true
        message = null
        error = false
        scope.launch {
            try {
                runCatchingCancellable { block() }.onFailure {
                    error = true
                    message = if (exporting) "export_error" else if (preview == null) "read_error" else "save_error"
                }
            } finally { busy = false }
        }
    }
    val pick = rememberOpenTextFile(
        listOf("json","csv","zip","gpx","geojson","kml","kmz","fit","tcx","ics","xml"),
        maxBytes = 8388608L, asBase64 = true
    ) { picked ->
        if (picked != null && !exporting && expanded) runAction {
            require(!picked.tooLarge)
            preview = api.previewExchange(ExchangeFile(picked.name,picked.content))
            fileName = picked.name
            page = 0
            passenger = false
        }
    }
    val review = preview
    Surface(shape = RoundedCornerShape(22.dp),color = colors.surface,
        border = BorderStroke(1.dp,colors.outlineVariant),
        modifier = Modifier.fillMaxWidth().testTag("trip-exchange")) {
        Column {
            Surface(onClick = { expanded = !expanded }, enabled = !busy, color = colors.primaryContainer.copy(alpha = .38f),
                modifier = Modifier.fillMaxWidth().testTag("exchange-toggle")) {
                Row(Modifier.padding(16.dp),verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(42.dp).background(colors.primary,CircleShape),contentAlignment = Alignment.Center) {
                        Text("⇅",style = type.headlineSmall,color = colors.onPrimary)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(strings.text("exchange.title"),style = type.titleMedium,fontWeight = FontWeight.Bold)
                        if (!expanded || review != null) Text(if (review == null) "TVX  ·  CSV  ·  GPX  ·  Google Timeline" else fileName,
                            style = type.bodySmall,color = colors.onSurfaceVariant)
                    }
                    Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,null)
                }
            }
            if (expanded) Column(Modifier.padding(16.dp),verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (review == null) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(false,true).forEach { export ->
                            val key = if (export) "export" else "import"
                            FilterChip(colors = chipColors, selected = exporting == export, enabled = !busy,
                                onClick = { exporting = export; message = null },
                                label = { Text(strings.text("exchange.$key")) },modifier = Modifier.testTag("exchange-$key"))
                        }
                    }
                    if (exporting) {
                        HorizontalDivider()
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            exchangeFormats.forEach { (id,label) ->
                                FilterChip(colors = chipColors, selected = format == id,enabled = !busy,
                                    onClick = { format = id; message = null },label = { Text(label) },
                                    modifier = Modifier.testTag("exchange-format-$id"))
                            }
                        }
                        val hint = when (format) {
                            "tvx" -> "full"
                            "csv" -> "visits"
                            "zip" -> "tables"
                            "flightmemory","openflights" -> "flights"
                            "ics" -> "calendar"
                            "gpx" -> "gps"
                            else -> "map"
                        }
                        Surface(color = colors.surfaceVariant.copy(alpha = .44f),shape = RoundedCornerShape(14.dp)) {
                            Text(strings.text("exchange.$hint"),style = type.bodyMedium,color = colors.onSurfaceVariant,
                                modifier = Modifier.fillMaxWidth().padding(12.dp).testTag("exchange-export-hint"))
                        }
                        Button(modifier = Modifier.fillMaxWidth().testTag("exchange-download"),enabled = !busy,onClick = {
                            runAction {
                                val file = api.exportExchange(format)
                                // Cancelled/declined save dialogs return false; do not show a misleading export error.
                                if (!save(file.name,file.mime,Base64.decode(file.base64),false)) return@runAction
                            }
                        }) { Text(strings.text("exchange.download",exchangeFormats.getValue(format))) }
                    } else {
                        Text(strings.text("exchange.hint"),style = type.bodyMedium)
                        Text("TVX JSON · CSV · ZIP · GPX · GeoJSON · KML / KMZ · Google Timeline · Polarsteps · OpenFlights · FlightMemory · FIT / TCX · ICS",
                            style = type.bodySmall,color = colors.onSurfaceVariant)
                        Button(onClick = pick, enabled = !busy, modifier = Modifier.fillMaxWidth().testTag("exchange-pick")) {
                            Text(strings.text("exchange.pick"))
                        }
                    }
                } else {
                    val selected = remember(review) { review.selectedJourneys() }
                    val unresolved = selected.sumOf { j ->
                        j.visits.count { it.needsResolution || it.geoEntityId == null } +
                            j.flights.count { it.originAirportId == null || it.destinationAirportId == null }
                    }
                    val flights = selected.sumOf { it.flights.size }
                    Text(strings.text("exchange.summary",selected.size,selected.sumOf { it.visits.size },flights),
                        style = type.titleSmall,color = colors.primary)
                    val j = review.journeys[page]
                    if (review.journeys.size > 1) FlowRow {
                        TextButton(onClick = { page-- },enabled = page > 0 && !busy) { Text(strings.text("wrapped.prev")) }
                        Text("${page+1} / ${review.journeys.size}",style = type.labelLarge)
                        TextButton(onClick = { page++ },enabled = page < review.journeys.lastIndex && !busy) { Text(strings.text("wrapped.next")) }
                    }
                    Text(j.title,style = type.titleLarge)
                    Text(strings.text(when (j.orderMode) {
                        "ORDERED" -> UiTextStory.EDITOR_ORDER_ORDERED
                        "PARTIAL" -> UiTextStory.EDITOR_ORDER_PARTIAL
                        else -> UiTextStory.EDITOR_ORDER_UNKNOWN
                    }),style = type.labelLarge,color = colors.onSurfaceVariant)
                    val journeyPeriod = formatStoryPeriod(j.time,strings)
                    if (journeyPeriod.isNotEmpty()) Text(journeyPeriod,style = type.bodyMedium)
                    MultimodalTransportStages(j.legs,j.originLabel,j.returnLabel)
                    val relations = exchangeOrderEdgeLabels(j, strings)
                    if (relations.isNotEmpty()) {
                        Text(strings.text(UiTextStory.PARTIAL_KNOWN_SEQUENCE),style = type.labelLarge)
                        Text(relations.joinToString("\n"),style = type.bodyMedium, modifier = Modifier.testTag("exchange-order-edges"))
                    }
                    j.visits.forEach { v ->
                        fun update(next: StoryVisitDraftDto) {
                            preview = review.copy(journeys = review.journeys.mapIndexed { idx, current ->
                                if (idx != page) current else j.copy(visits = j.visits.map { if (it == v) next else it })
                            })
                        }
                        HorizontalDivider()
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth().toggleable(
                                value = v.included,
                                enabled = !busy,
                                role = Role.Checkbox,
                                onValueChange = { update(v.copy(included = it)) }
                            ).padding(vertical = 8.dp)
                        ) {
                            Checkbox(checked = v.included,onCheckedChange = null,enabled = !busy)
                            Column(Modifier.weight(1f)) {
                                Text(v.displayName ?: v.rawMention,style = type.titleSmall)
                                val period = formatStoryPeriod(v.time,strings)
                                if (period.isNotBlank()) Text(period,style = type.bodySmall,color = colors.onSurfaceVariant)
                            }
                        }
                        if (v.included && v.candidates.isNotEmpty() && (v.candidates.size > 1 || v.needsResolution)) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                v.candidates.forEach { place ->
                                    FilterChip(colors = chipColors, selected = v.geoEntityId == place.geoEntityId,enabled = !busy,
                                        label = { Text(listOfNotNull(place.displayName,place.countryCode).joinToString(" · ")) },
                                        onClick = { update(v.copy(geoEntityId = place.geoEntityId,entityType = place.entityType,
                                            displayName = place.displayName,needsResolution = false)) })
                                }
                            }
                        }
                    }
                    j.flights.forEachIndexed { flightIdx, f ->
                        fun updateFlight(next: StoryFlightDraftDto) {
                            preview = review.copy(journeys = review.journeys.mapIndexed { idx, current ->
                                if (idx != page) current else j.copy(flights = j.flights.mapIndexed { i, it -> if (i == flightIdx) next else it })
                            })
                        }
                        val period = f.departureDate.orEmpty().take(when (f.timePrecision) {
                            "YEAR" -> 4
                            "MONTH" -> 7
                            else -> 10
                        })
                        Text("${f.originIata} → ${f.destinationIata}   ${f.flightNumber.orEmpty()}   $period")
                        if (f.originOptions.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                f.originOptions.forEach { option ->
                                    FilterChip(colors = chipColors, selected = f.originAirportId == option.id, enabled = !busy,
                                        label = { Text("${option.code} · ${option.name}") },
                                        modifier = Modifier.testTag("exchange-flight-origin-${option.code}"),
                                        onClick = { updateFlight(f.copy(originAirportId = option.id)) })
                                }
                            }
                        }
                        if (f.destinationOptions.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                f.destinationOptions.forEach { option ->
                                    FilterChip(colors = chipColors, selected = f.destinationAirportId == option.id, enabled = !busy,
                                        label = { Text("${option.code} · ${option.name}") },
                                        modifier = Modifier.testTag("exchange-flight-dest-${option.code}"),
                                        onClick = { updateFlight(f.copy(destinationAirportId = option.id)) })
                                }
                            }
                        }
                    }
                    if (flights > 0) Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth().toggleable(
                            value = passenger,
                            enabled = !busy,
                            role = Role.Checkbox,
                            onValueChange = { passenger = it }
                        ).padding(vertical = 8.dp)
                    ) {
                        Checkbox(checked = passenger,onCheckedChange = null,enabled = !busy)
                        Text(strings.text("exchange.passenger"))
                    }
                    if (unresolved > 0) Text(strings.text("exchange.resolve",unresolved),color = colors.error)
                    Button(enabled = !busy && selected.isNotEmpty() && unresolved == 0 && (flights == 0 || passenger),
                        modifier = Modifier.fillMaxWidth().testTag("exchange-confirm"),onClick = {
                            runAction {
                                val (independent,grouped) = selected.partition { it.clientKey.startsWith("standalone-") }
                                val result = api.commit(StoryCommitRequestDto(review.operationId,journeys = grouped,
                                    standaloneVisits = independent.flatMap { it.visits },
                                    standaloneFlights = independent.flatMap { it.flights },
                                    passengerNameMatches = passenger.takeIf { flights > 0 }))
                                preview = null
                                message = if (result.replayed) "replayed" else "saved"
                                onSaved()
                            }
                        }) { Text(strings.text("exchange.confirm")) }
                    TextButton(onClick = { preview = null; message = null },enabled = !busy) { Text(strings.text(UiText.COMMON_CANCEL)) }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                message?.let { Text(strings.text("exchange.$it"),color = if (error) colors.error else colors.primary) }
            }
        }
    }
}
