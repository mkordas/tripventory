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
import androidx.compose.ui.semantics.semantics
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
import io.tripventory.compose.timelinefilm.all
import kotlinx.coroutines.launch
import kotlin.io.encoding.Base64

private val exchangeFormats = linkedMapOf(
    "tvx" to "TVX JSON", "zip" to "CSV ZIP", "csv" to "CSV",
    "gpx" to "GPX", "geojson" to "GeoJSON", "kml" to "KML", "kmz" to "KMZ",
    "openflights" to "OpenFlights", "flightmemory" to "FlightMemory", "ics" to "iCalendar"
)

internal fun ExchangePreview.selectedJourneys(): List<StoryJourneyDraftDto> = journeys.filter { it.included }.mapNotNull { j ->
    val visits = j.visits.filter { it.included }
    val flights = j.flights.filter { it.included }
    if (visits.isEmpty() && flights.isEmpty() && j.legs.isEmpty()) return@mapNotNull null
    val all = j.visits.map { it.clientKey } + j.flights.map { it.clientKey } + j.legs.map { it.clientKey }
    val retained = (visits.map { it.clientKey } + flights.map { it.clientKey } + j.legs.map { it.clientKey }).toSet()
    j.copy(
        visits = visits.map { it.copy(candidates = emptyList()) },
        flights = flights.map { it.copy(originOptions = emptyList(), destinationOptions = emptyList(),
            portableFlight = it.portableFlight?.copy(actualDestinationOptions = emptyList(), arrivalDateOptions = emptyList())) },
        orderEdges = projectExchangeOrder(all, retained, j.orderEdges)
    )
}

/** Preserve known precedence across removed intermediate occurrences, never array order. */
internal fun projectExchangeOrder(
    all: List<String>,
    retained: Set<String>,
    edges: List<StoryOrderEdgeDto>,
): List<StoryOrderEdgeDto> {
    val nodes = all.toSet()
    require(nodes.size == all.size && retained.all { it in nodes })
    require(edges.size <= 10_000 && edges.all { it.beforeKey in nodes && it.afterKey in nodes })
    require(io.tripventory.shared.domain.story.OrderGraph.validate(all, edges.map {
        io.tripventory.shared.domain.story.OrderEdge(it.beforeKey, it.afterKey)
    }) is io.tripventory.shared.domain.story.OrderValidationResult.Valid)
    val outgoing = edges.groupBy { it.beforeKey }
    val projected = edges.filter { it.beforeKey in retained && it.afterKey in retained }.toMutableSet()
    for (before in all.filter { it in retained }) {
        val removedSuccessors = outgoing[before].orEmpty().filter { it.afterKey !in retained }
        if (removedSuccessors.isEmpty()) continue
        // Avoid adding redundant shortcuts already supported by retained direct edges.
        val known = mutableSetOf<String>()
        val directQueue = ArrayDeque<String>()
        outgoing[before].orEmpty().filter { it.afterKey in retained }.forEach { directQueue.addLast(it.afterKey) }
        while (directQueue.isNotEmpty()) {
            val current = directQueue.removeFirst()
            if (!known.add(current)) continue
            outgoing[current].orEmpty().filter { it.afterKey in retained }.forEach { directQueue.addLast(it.afterKey) }
        }
        val removedSeen = mutableSetOf<String>()
        val queue = ArrayDeque<String>()
        removedSuccessors.forEach { queue.addLast(it.afterKey) }
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (!removedSeen.add(current)) continue
            outgoing[current].orEmpty().forEach { next ->
                if (next.afterKey in retained) {
                    if (next.afterKey !in known) projected.add(StoryOrderEdgeDto(before, next.afterKey))
                    require(projected.size <= 10_000) { "Selected ordering exceeds 10,000 relations" }
                } else queue.addLast(next.afterKey)
            }
        }
    }
    return projected.toList()
}

internal fun StoryVisitDraftDto.selectExchangeCandidate(place: StoryCandidatePlaceDto): StoryVisitDraftDto {
    val changed = geoEntityId != place.geoEntityId
    // A selected physical side cannot be transferred to a different canonical place.
    require(!changed || (countrySideIds.isEmpty() && countrySideCodes.isEmpty()))
    return copy(
        geoEntityId = place.geoEntityId,
        entityType = place.entityType,
        displayName = place.displayName,
        countryCode = place.countryCode,
        countryName = place.countryName,
        flagEmoji = place.flagEmoji,
        isVisibleCity = place.isVisibleCity,
        artSlug = place.artSlug,
        needsResolution = false,
        countrySideIds = if (changed) emptyList() else countrySideIds,
        countrySideCodes = if (changed) emptyList() else countrySideCodes,
        alreadyInHistory = !changed && alreadyInHistory,
        possibleDuplicateOfVisitId = possibleDuplicateOfVisitId.takeUnless { changed },
        mappedFromCityId = mappedFromCityId.takeUnless { changed },
        mappedFromCityName = mappedFromCityName.takeUnless { changed },
        justTheTown = !changed && justTheTown,
    )
}

internal fun StoryFlightDraftDto.exchangeArrivalUnresolved(): Boolean =
    portableFlight?.arrivalDateNeedsReview == true && arrivalDate == null

internal fun StoryFlightDraftDto.exchangeAirportIdentityUnresolved(): Boolean =
    originAirportId == null || (!exchangeArrivalUnresolved() && destinationAirportId == null) ||
        (portableFlight?.let { it.actualDestinationCode != null && it.actualDestinationAirportId == null } == true)

internal fun StoryFlightDraftDto.exchangeEndpointUnresolved(): Boolean =
    exchangeArrivalUnresolved() || exchangeAirportIdentityUnresolved()

/** Arrival-day choices contain the date-specific airport identity; never reuse an old date's selection. */
internal fun StoryFlightDraftDto.selectExchangeArrivalDate(option: StoryFlightArrivalDateOptionDto): StoryFlightDraftDto {
    val facts = requireNotNull(portableFlight)
    require(facts.arrivalDateNeedsReview && option in facts.arrivalDateOptions)
    if (arrivalDate == option.date) return this
    return copy(
        arrivalDate = option.date,
        destinationIata = option.sourceDestinationCode,
        destinationAirportId = option.airportId,
        destinationOptions = option.airportOptions,
        destinationLabel = null,
        possibleDuplicateOfFlightId = null,
    )
}

private fun exchangeOrderNames(journey: StoryJourneyDraftDto, strings: UiStrings): Map<String, String> = buildMap {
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
        val from = leg.originLabel?.takeIf { it.isNotBlank() }
            ?: journey.originLabel?.takeIf { leg.direction == "OUTBOUND" && it.isNotBlank() }
        val to = leg.destinationLabel?.takeIf { it.isNotBlank() }
            ?: journey.returnLabel?.takeIf { leg.direction == "RETURN" && it.isNotBlank() }
        val endpoints = when {
            from != null && to != null -> "$from → $to"
            from != null -> strings.text(UiTextStory.HERO_FROM, from)
            to != null -> strings.text(UiTextStory.LEG_TO, to)
            else -> null
        }
        put(leg.clientKey, listOfNotNull(mode, direction, period, endpoints).joinToString(" · "))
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

internal fun exchangeOrderEdgeLabels(journey: StoryJourneyDraftDto, strings: UiStrings): List<String> {
    if (journey.orderMode != "PARTIAL") return emptyList()
    val named = exchangeOrderNames(journey, strings)
    return journey.orderEdges.mapNotNull { edge ->
        val before = named[edge.beforeKey] ?: return@mapNotNull null
        val after = named[edge.afterKey] ?: return@mapNotNull null
        "$before → $after"
    }
}

internal data class ExchangeOrderedVisitGroup(
    val before: StoryLegDraftDto,
    val after: StoryLegDraftDto,
    val beforeLabel: String,
    val afterLabel: String,
    val names: List<String>,
    val commonPeriod: String?,
)

/** Group only a complete two-anchor fan: every retained visit lies between the same two legs. */
internal fun exchangeOrderGroup(journey: StoryJourneyDraftDto, strings: UiStrings): ExchangeOrderedVisitGroup? {
    if (journey.orderMode != "PARTIAL" || journey.flights.isNotEmpty() || journey.legs.size != 2) return null
    if (journey.legs.any { it.originInferred || it.destinationInferred || it.originEditableGuess ||
            it.originSource in setOf("INFERRED_BASE", "SAVED_BASE") }) return null
    val visits = journey.visits.filter { it.included }
    if (visits.size < 2) return null
    val ids = visits.map { it.clientKey }.toSet()
    if (ids.size != visits.size) return null
    val edges = journey.orderEdges.toSet()
    val before = journey.legs.singleOrNull { leg ->
        ids.all { StoryOrderEdgeDto(leg.clientKey, it) in edges }
    } ?: return null
    val after = journey.legs.singleOrNull { leg ->
        ids.all { StoryOrderEdgeDto(it, leg.clientKey) in edges }
    } ?: return null
    if (before.clientKey == after.clientKey) return null
    val exact = ids.map { StoryOrderEdgeDto(before.clientKey, it) }.toSet() +
        ids.map { StoryOrderEdgeDto(it, after.clientKey) }.toSet()
    if (edges != exact) return null
    val names = exchangeOrderNames(journey, strings)
    return ExchangeOrderedVisitGroup(
        before, after, names.getValue(before.clientKey), names.getValue(after.clientKey),
        visits.map { names.getValue(it.clientKey) }.sortedBy { it.lowercase() },
        visits.map { formatStoryPeriod(it.time, strings) }.distinct().singleOrNull()?.takeIf { it.isNotBlank() }
    )
}

@Composable
private fun ExchangeOrderReview(group: ExchangeOrderedVisitGroup?, relations: List<String>, journeyKey: String) {
    if (relations.isEmpty()) return
    val strings = LocalUiStrings.current
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    var expanded by remember(journeyKey) { mutableStateOf(false) }
    if (group == null) {
        Text(strings.text("exchange.sequence_title"), style = type.labelLarge)
        Text(relations.joinToString("\n"), style = type.bodyMedium, modifier = Modifier.testTag("exchange-order-edges"))
        return
    }
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("exchange-order-card"),
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceContainerHigh,
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(strings.text("exchange.sequence_title"), style = type.labelLarge, fontWeight = FontWeight.SemiBold)
            Column(
                Modifier.fillMaxWidth().testTag("exchange-order-summary").semantics(mergeDescendants = true) { },
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TravelModeBadge(TravelMode.fromStoryApi(group.before.travelMode), size = 28)
                    Text(strings.text("exchange.before_visits", group.beforeLabel), style = type.bodyMedium)
                }
                Surface(shape = RoundedCornerShape(10.dp), color = colors.primaryContainer.copy(alpha = .46f)) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
                        Text(listOfNotNull(group.commonPeriod, strings.text("exchange.visits_any_order", group.names.size)).joinToString(" · "),
                            style = type.labelMedium, fontWeight = FontWeight.SemiBold)
                        Text(group.names.joinToString(" · "), style = type.bodyMedium)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TravelModeBadge(TravelMode.fromStoryApi(group.after.travelMode), size = 28)
                    Text(strings.text("exchange.after_visits", group.afterLabel), style = type.bodyMedium)
                }
            }
            TextButton(
                onClick = { expanded = !expanded },
                modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp).testTag("exchange-order-relations-toggle")
            ) {
                Text(if (expanded) strings.text("exchange.hide_relations") else strings.text("exchange.show_relations", relations.size))
            }
            if (expanded) Text(relations.joinToString("\n"), style = type.bodySmall,
                modifier = Modifier.fillMaxWidth().testTag("exchange-order-edges"))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExchangeArrivalDateReview(
    flight: StoryFlightDraftDto,
    busy: Boolean,
    onUpdate: (StoryFlightDraftDto) -> Unit,
) {
    val facts = flight.portableFlight ?: return
    if (!facts.arrivalDateNeedsReview) return
    val strings = LocalUiStrings.current
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val chipColors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = colors.primary,
        selectedLabelColor = colors.onPrimary
    )
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("exchange-arrival-date-review-${flight.clientKey}"),
        shape = RoundedCornerShape(14.dp),
        color = colors.surfaceContainerHigh,
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(strings.text("exchange.arrival_date_review"), style = type.bodyMedium)
            if (facts.arrivalDateOptions.isEmpty()) {
                Text(strings.text("exchange.arrival_date_unavailable"), style = type.bodySmall, color = colors.error)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                facts.arrivalDateOptions.forEach { option ->
                    val label = formatStoryPeriod(StoryTimeDto("EXACT_DAY", "POINT", option.date, option.date), strings)
                    FilterChip(
                        selected = flight.arrivalDate == option.date,
                        enabled = !busy,
                        colors = chipColors,
                        onClick = { onUpdate(flight.selectExchangeArrivalDate(option)) },
                        label = { Text(label.ifBlank { option.date }) },
                        modifier = Modifier.heightIn(min = 48.dp)
                            .testTag("exchange-flight-arrival-${flight.clientKey}-${option.date}"),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExchangePortableFlightFacts(
    flight: StoryFlightDraftDto,
    busy: Boolean,
    onUpdate: (StoryFlightDraftDto) -> Unit,
) {
    val strings = LocalUiStrings.current
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val chipColors = FilterChipDefaults.filterChipColors(selectedContainerColor = colors.primary, selectedLabelColor = colors.onPrimary)
    flight.portableFlight?.let { facts ->
        fun momentLabel(moment: StoryPortableFlightMomentDto) =
            "${moment.localDateTime.replace('T', ' ')} · ${moment.utcOffset}"
        val scheduled = listOfNotNull(
            facts.scheduledDeparture?.let { "${strings.text("flight.detail_departure")} ${momentLabel(it)}" },
            facts.scheduledArrival?.let { "${strings.text("flight.detail_arrival")} ${momentLabel(it)}" }
        )
        val actual = listOfNotNull(
            facts.actualDeparture?.let { "${strings.text("flight.detail_departure")} ${momentLabel(it)}" },
            facts.actualArrival?.let { "${strings.text("flight.detail_arrival")} ${momentLabel(it)}" }
        )
        if (scheduled.isNotEmpty()) Text("${strings.text("flight.detail_scheduled")}: ${scheduled.joinToString(" · ")}", style = type.bodySmall)
        if (actual.isNotEmpty()) Text("${strings.text("flight.detail_actual")}: ${actual.joinToString(" · ")}", style = type.bodySmall)
        if (flight.status == "DIVERTED") Text(facts.actualDestinationCode?.let {
            strings.text("flight.timeline.diverted_to", it)
        } ?: strings.text("exchange.actual_destination_unknown"), style = type.bodySmall)
        if (facts.actualDestinationOptions.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            facts.actualDestinationOptions.forEach { option ->
                FilterChip(colors = chipColors, selected = facts.actualDestinationAirportId == option.id, enabled = !busy,
                    label = { Text("${option.code} · ${option.name}") },
                    modifier = Modifier.testTag("exchange-flight-actual-${option.code}"),
                    onClick = { onUpdate(flight.copy(portableFlight = facts.copy(actualDestinationAirportId = option.id,
                        actualDestinationCode = option.code), possibleDuplicateOfFlightId = null)) })
            }
        }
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
            key(accountNamespace, storyApi) {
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
    key(accountNamespace, storyApi, exchangeRevision) {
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
    // The private browser demo permits editing displayed history, not file imports or exports.
    // Operator-only imports remain governed by the server's separate qualification gate.
    if (LocalDemoPrivateActionsBlocked.current) return@with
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
                    message = when {
                        exporting -> "export_error"
                        preview == null -> "read_error"
                        it is ApiCallException && it.statusCode == 409 -> "selection_conflict"
                        else -> "save_error"
                    }
                }
            } finally { busy = false }
        }
    }
    val storyLogin = io.tripventory.compose.story.LocalStoryScope.current
    val pick = io.tripventory.compose.timelinefilm.rememberTimelineChooser(
        listOf("json","csv","zip","gpx","geojson","kml","kmz","fit","tcx","ics","xml"),
    ) { picked ->
        // Years of Timeline are far over the limit of the other formats; its own page reads them on this device piece by piece.
        if (!scope.isActive || storyLogin?.current() == false) return@rememberTimelineChooser
        if (picked != null && picked.bytes > 8388608L && picked.name.endsWith(".json", ignoreCase = true) && !exporting && expanded)
            io.tripventory.compose.timelinefilm.openTimeline(places = true, file = picked, handoffCurrent = { storyLogin?.current() != false })
        else if (picked != null && !exporting && expanded) runAction {
            require(picked.bytes <= 8388608L)
            preview = api.previewExchange(ExchangeFile(picked.name,Base64.encode(picked.all())))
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
                        OutlinedButton(onClick = { io.tripventory.compose.timelinefilm.openTimeline(places = true) }, enabled = !busy,
                            modifier = Modifier.fillMaxWidth().testTag("exchange-timeline")) { Text(strings.text("timeline.ui.entry_files")) }
                    }
                } else {
                    val projection = remember(review) { runCatching { review.selectedJourneys() } }
                    val selected = projection.getOrDefault(emptyList())
                    val unresolvedIdentities = selected.sumOf { j ->
                        j.visits.count { it.needsResolution || it.geoEntityId == null } +
                            j.flights.count { it.exchangeAirportIdentityUnresolved() }
                    }
                    val missingArrivalDates = selected.sumOf { j -> j.flights.count { it.exchangeArrivalUnresolved() } }
                    val unresolved = selected.sumOf { j ->
                        j.visits.count { it.needsResolution || it.geoEntityId == null } +
                            j.flights.count { it.exchangeEndpointUnresolved() }
                    }
                    val flights = selected.sumOf { it.flights.size }
                    val groupedTrips = selected.count { !it.clientKey.startsWith("standalone-") }
                    Text(strings.text("exchange.summary",groupedTrips,selected.sumOf { it.visits.size },flights),
                        style = type.titleSmall,color = colors.primary,
                        modifier = Modifier.testTag("exchange-summary"))
                    val j = review.journeys[page]
                    if (review.journeys.size > 1) FlowRow {
                        TextButton(onClick = { page-- },enabled = page > 0 && !busy) { Text(strings.text("wrapped.prev")) }
                        Text("${page+1} / ${review.journeys.size}",style = type.labelLarge)
                        TextButton(onClick = { page++ },enabled = page < review.journeys.lastIndex && !busy) { Text(strings.text("wrapped.next")) }
                    }
                    Text(j.title,style = type.titleLarge)
                    // A standalone record is not a journey and has no travel sequence to review.
                    if (!j.clientKey.startsWith("standalone-")) {
                        Text(strings.text(when (j.orderMode) {
                            "ORDERED" -> "exchange.order_recorded"
                            "PARTIAL" -> "exchange.order_some"
                            else -> "exchange.order_unknown"
                        }),style = type.labelLarge,color = colors.onSurfaceVariant,
                            modifier = Modifier.testTag("exchange-order-status"))
                        val journeyPeriod = formatStoryPeriod(j.time,strings)
                        if (journeyPeriod.isNotEmpty()) Text(journeyPeriod,style = type.bodyMedium)
                        val selectedJourney = selected.firstOrNull { it.clientKey == j.clientKey }
                        val group = selectedJourney?.let { exchangeOrderGroup(it, strings) }
                        if (group == null) MultimodalTransportStages(j.legs,j.originLabel,j.returnLabel)
                        val relations = selectedJourney?.let { exchangeOrderEdgeLabels(it, strings) }.orEmpty()
                        ExchangeOrderReview(group, relations, review.operationId + j.clientKey)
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
                            modifier = Modifier.fillMaxWidth().testTag("exchange-visit-${v.clientKey}").toggleable(
                                value = v.included,
                                enabled = !busy,
                                role = Role.Checkbox,
                                onValueChange = { update(v.copy(included = it)) }
                            ).padding(vertical = 8.dp)
                        ) {
                            Checkbox(checked = v.included,onCheckedChange = null,enabled = !busy)
                            Column(Modifier.weight(1f)) {
                                Text(v.displayName ?: v.rawMention,style = type.titleSmall)
                                if (v.provenanceNote == "TRACK_ENDPOINT_CANDIDATE") {
                                    Text(strings.text("exchange.track_endpoint_candidate"), style = type.bodySmall,
                                        color = colors.onSurfaceVariant)
                                }
                                val period = formatStoryPeriod(v.time,strings)
                                if (period.isNotBlank()) Text(period,style = type.bodySmall,color = colors.onSurfaceVariant)
                            }
                        }
                        if (v.included && (v.countrySideIds.isNotEmpty() || v.countrySideCodes.isNotEmpty()) && v.candidates.any { it.geoEntityId != v.geoEntityId }) {
                            Text(strings.text("exchange.sided_place_locked"), style = type.bodySmall, color = colors.onSurfaceVariant)
                        }
                        if (v.included && v.candidates.isNotEmpty() && (v.candidates.size > 1 || v.needsResolution)) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                v.candidates.forEach { place ->
                                    FilterChip(colors = chipColors, selected = v.geoEntityId == place.geoEntityId,
                                        enabled = !busy && ((v.countrySideIds.isEmpty() && v.countrySideCodes.isEmpty()) || v.geoEntityId == place.geoEntityId),
                                        label = { Text(listOfNotNull(place.displayName,place.countryCode).joinToString(" · ")) },
                                        modifier = Modifier.testTag("exchange-visit-candidate-${v.clientKey}-${place.geoEntityId}"),
                                        onClick = { update(v.selectExchangeCandidate(place)) })
                                }
                            }
                        }
                    }
                    j.flights.forEachIndexed { flightIdx, f ->
                        fun updateFlight(next: StoryFlightDraftDto) {
                            if (next.included != f.included) passenger = false
                            preview = review.copy(journeys = review.journeys.mapIndexed { idx, current ->
                                if (idx != page) current else j.copy(flights = j.flights.mapIndexed { i, it -> if (i == flightIdx) next else it })
                            })
                        }
                        val period = f.departureDate.orEmpty().take(when (f.timePrecision) {
                            "YEAR" -> 4
                            "MONTH" -> 7
                            else -> 10
                        })
                        HorizontalDivider()
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth().testTag("exchange-flight-${f.clientKey}").toggleable(
                                value = f.included,
                                enabled = !busy,
                                role = Role.Checkbox,
                                onValueChange = { updateFlight(f.copy(included = it)) }
                            ).padding(vertical = 8.dp)
                        ) {
                            Checkbox(checked = f.included, onCheckedChange = null, enabled = !busy)
                            Column(Modifier.weight(1f)) {
                                Text("${f.originIata} → ${f.destinationIata}   ${f.flightNumber.orEmpty()}   $period")
                                Text(strings.text(when (f.status) {
                                    "COMPLETED" -> "status.completed"
                                    "DIVERTED" -> "status.diverted"
                                    "CANCELLED" -> "status.cancelled"
                                    "PLANNED" -> "status.planned"
                                    else -> "status.unconfirmed"
                                }), style = type.labelMedium, color = colors.onSurfaceVariant)
                            }
                        }
                        if (!f.included) return@forEachIndexed
                        ExchangeArrivalDateReview(f, busy, onUpdate = { updateFlight(it) })
                        ExchangePortableFlightFacts(f, busy, onUpdate = { updateFlight(it) })
                        if (f.originOptions.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                f.originOptions.forEach { option ->
                                    FilterChip(colors = chipColors, selected = f.originAirportId == option.id, enabled = !busy,
                                        label = { Text("${option.code} · ${option.name}") },
                                        modifier = Modifier.testTag("exchange-flight-origin-${option.code}"),
                                        onClick = { updateFlight(f.copy(originAirportId = option.id, originIata = option.code,
                                            originLabel = option.name, possibleDuplicateOfFlightId = null)) })
                                }
                            }
                        }
                        if (f.destinationOptions.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                f.destinationOptions.forEach { option ->
                                    FilterChip(colors = chipColors, selected = f.destinationAirportId == option.id, enabled = !busy,
                                        label = { Text("${option.code} · ${option.name}") },
                                        modifier = Modifier.testTag("exchange-flight-dest-${option.code}"),
                                        onClick = { updateFlight(f.copy(destinationAirportId = option.id, destinationIata = option.code,
                                            destinationLabel = option.name, possibleDuplicateOfFlightId = null)) })
                                }
                            }
                        }
                    }
                    if (flights > 0) Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth().testTag("exchange-passenger-confirmation").toggleable(
                            value = passenger,
                            enabled = !busy,
                            role = Role.Checkbox,
                            onValueChange = { passenger = it }
                        ).padding(vertical = 8.dp)
                    ) {
                        Checkbox(checked = passenger,onCheckedChange = null,enabled = !busy)
                        Text(strings.text("exchange.passenger"))
                    }
                    if (unresolvedIdentities > 0) Text(strings.text("exchange.resolve",unresolvedIdentities),
                        color = colors.error, modifier = Modifier.testTag("exchange-resolution-required"))
                    if (missingArrivalDates > 0) Text(strings.text("exchange.arrival_required",missingArrivalDates),
                        color = colors.error, modifier = Modifier.testTag("exchange-arrival-required"))
                    if (projection.isFailure) Text(strings.text("exchange.order_selection_too_complex"), color = colors.error)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = { preview = null; message = null },
                            enabled = !busy,
                            modifier = Modifier.testTag("exchange-cancel"),
                        ) { Text(strings.text(UiText.COMMON_CANCEL)) }
                        Button(enabled = !busy && projection.isSuccess && selected.isNotEmpty() && unresolved == 0 && (flights == 0 || passenger),
                            modifier = Modifier.weight(1f).testTag("exchange-confirm"),onClick = {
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
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                message?.let { Text(strings.text("exchange.$it"),color = if (error) colors.error else colors.primary) }
            }
        }
    }
}
