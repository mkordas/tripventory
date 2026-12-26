package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.FlightMomentInputDto
import io.tripventory.shared.api.ManualFlightDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.PendingMutation
import io.tripventory.shared.offline.MutationState
import io.tripventory.shared.offline.streamOf
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.airports.FlightEndpoints
import io.tripventory.shared.offline.airports.UnvisitedAirportRanking
import io.tripventory.shared.domain.parseInstantMillis
import io.tripventory.shared.offline.airports.AirportCollection
import io.tripventory.shared.offline.airports.AirportCounters
import io.tripventory.shared.offline.airports.VisitedAirports
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.toInstant

/**
 * The largest airports the user has not visited yet. Everything comes from the on-device airport copy, the offline read
 * cache and the pending queue, so it works without a connection and a flight or visit queued offline counts at once.
 */
@Composable
internal fun UnvisitedAirportsPanel(
    catalogue: AirportOfflineCatalogue,
    readCache: OfflineReadCache,
    outbox: OfflineOutbox,
    strings: UiStrings,
    refreshKey: Any? = null
) {
    var limit by remember { mutableStateOf(UnvisitedAirportRanking.DEFAULT_LIMIT) }
    var ranked by remember { mutableStateOf<List<AirportSnapshotEntryDto>?>(null) }
    var hasFigures by remember { mutableStateOf(false) }
    LaunchedEffect(catalogue, readCache, outbox, limit, refreshKey) {
        val airports = catalogue.all()
        val visited = loadVisitedAirportIds(airports, readCache, outbox)
        hasFigures = airports.any { (it.annualPassengers ?: 0L) > 0L }
        ranked = UnvisitedAirportRanking.top(airports, visited, limit)
    }
    val rows = ranked ?: return
    Card(
        modifier = Modifier.fillMaxWidth().testTag("unvisited-airports"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(strings.text(UiTextAviation.UV_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(strings.text(UiTextAviation.UV_INTRO), style = MaterialTheme.typography.bodySmall)
            if (rows.isEmpty()) {
                Text(strings.text(if (hasFigures) UiTextAviation.UV_ALL_VISITED else UiTextAviation.UV_NO_DATA), style = MaterialTheme.typography.bodyMedium)
            }
            rows.forEachIndexed { index, airport ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${index + 1}. ${airport.iataCode} · ${airport.name}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f, fill = false))
                    AirportRarityBadge(airport)
                }
                Text(
                    listOfNotNull(airport.cityName, airport.countryName).joinToString(" · ") + "\n" +
                        strings.text(UiTextAviation.UV_PASSENGERS, groupDigits(airport.annualPassengers ?: 0), airport.passengersYear),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            val next = if (limit == UnvisitedAirportRanking.DEFAULT_LIMIT) UnvisitedAirportRanking.MAX_LIMIT else UnvisitedAirportRanking.DEFAULT_LIMIT
            if (rows.size >= UnvisitedAirportRanking.DEFAULT_LIMIT || limit != UnvisitedAirportRanking.DEFAULT_LIMIT) {
                TextButton(onClick = { limit = next }) { Text(strings.text(UiTextAviation.UV_SHOW_TOP, next)) }
            }
        }
    }
}

/** Airports the user counts as visited: synced and still-queued completed flights plus airport visits (never city/country visits). */
internal suspend fun loadVisitedAirportIds(airports: List<AirportSnapshotEntryDto>, readCache: OfflineReadCache, outbox: OfflineOutbox): Set<String> {
    val (flights, visits) = loadAirportFacts(readCache, outbox)
    return VisitedAirports.ids(airports, flights, visits)
}

/** The personal take-off / stay / transit / ground counters per airport, from the same sources as [loadVisitedAirportIds]. */
internal suspend fun loadAirportCounters(airports: List<AirportSnapshotEntryDto>, readCache: OfflineReadCache, outbox: OfflineOutbox): Map<String, AirportCounters> {
    val (flights, visits) = loadAirportFacts(readCache, outbox)
    return AirportCollection.counters(airports, flights, visits)
}

internal suspend fun loadAirportFacts(readCache: OfflineReadCache, outbox: OfflineOutbox): Pair<List<FlightEndpoints>, List<String>> {
    val flights = readCache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer())).orEmpty()
    val dateOnly = readCache.load(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer())).orEmpty()
    val visits = readCache.load(OfflineReadCache.KEY_VISIT_TIMELINE, ListSerializer(VisitTimelineEntryDto.serializer())).orEmpty()
        .filter { it.eventType == "VISIT" }.map { it.geoEntityId }
    val pending = outbox.pending()
    val active = projectableAirportMutations(pending)
    val queuedVisits = active.filter { it.mutationType == "VISIT_CREATE" }
        .mapNotNull { runCatching { Json.decodeFromString<VisitCreateOfflinePayload>(it.payloadJson).visit.geoEntityId }.getOrNull() }
    return airportFlightFacts(flights, dateOnly, pending) to (visits + queuedVisits)
}

internal fun projectableAirportMutations(pending: List<PendingMutation>): List<PendingMutation> {
    val blocked = pending.filter { it.state == MutationState.CONFLICT }.map(::streamOf).toSet()
    return pending.filter { streamOf(it) !in blocked }
}

/** Replaces cached flight facts rather than counting a queued correction as a second flight. */
internal fun airportFlightFacts(flights: List<FlightActivityDto>, dateOnly: List<DateOnlyFlightDto>, pending: List<PendingMutation>): List<FlightEndpoints> {
    val active = projectableAirportMutations(pending)
    val byId = flights.associate { f ->
        f.id to FlightEndpoints(
            f.status, f.flight.originIata, f.flight.destinationIata, f.actualDestinationIata,
            departureUtcMillis = parseInstantMillis((f.actualDeparture ?: f.flight.scheduledDeparture).instantUtc),
            arrivalUtcMillis = parseInstantMillis((f.actualArrival ?: f.flight.scheduledArrival).instantUtc)
        )
    }.toMutableMap()
    val versions = flights.associate { it.id to it.rowVersion }.toMutableMap()
    applyAirportCorrections(active, byId, versions)
    val historical = dateOnly.filter { it.id !in byId }.map { FlightEndpoints(it.status, it.originIata, it.destinationIata) }
    val queuedFlights = queuedManualFlights(active).map { FlightEndpoints(it.status, it.originIata, it.destinationIata) }
    return byId.values.toList() + historical + queuedFlights
}

internal fun queuedManualFlights(active: List<PendingMutation>): List<ManualFlightDto> =
    active.filter { it.mutationType == "FLIGHT_MANUAL_CREATE" }
        .mapNotNull { runCatching { Json.decodeFromString<ManualFlightOfflinePayload>(it.payloadJson).manualFlight }.getOrNull() }

/** Share optimistic endpoint validation with the ledger, including the corrected local departure year. */
internal fun applyAirportCorrections(
    active: List<PendingMutation>,
    byId: MutableMap<String, FlightEndpoints>,
    versions: MutableMap<String, Long>,
    onDeparture: (String, String) -> Unit = { _, _ -> },
) {
    fun FlightMomentInputDto.millis(): Long? =
        runCatching { LocalDateTime.parse(localDateTime).toInstant(UtcOffset.parse(utcOffset)).toEpochMilliseconds() }.getOrNull()
    for (mutation in active.filter { it.mutationType == "FLIGHT_MANUAL_CORRECTION" }) {
        val payload = runCatching { Json.decodeFromString<FlightCorrectionSyncPayload>(mutation.payloadJson) }.getOrNull() ?: continue
        val current = byId[payload.flightId] ?: continue
        val correction = payload.flightCorrection
        if (versions[payload.flightId] != correction.expectedVersion) continue
        val status = correction.status ?: current.status
        // Match the server's terminal-state and paired-actual-time contract. A rejected
        // or stale optimistic command must not award airport visits.
        if (status != current.status && current.status in setOf("COMPLETED", "DIVERTED", "CANCELLED")) continue
        if ((correction.actualDeparture == null) != (correction.actualArrival == null)) continue
        val departure = correction.actualDeparture?.millis()
        val arrival = correction.actualArrival?.millis()
        if ((correction.actualDeparture != null && departure == null) || (correction.actualArrival != null && arrival == null)) continue
        if (departure != null && arrival != null && (departure >= arrival || status !in setOf("COMPLETED", "DIVERTED"))) continue
        if (status == "DIVERTED" && (correction.actualDestinationIata ?: current.actualDestinationIata).let { it.isNullOrBlank() || it.equals(current.destinationIata, ignoreCase = true) }) continue
        if (status != "DIVERTED" && correction.actualDestinationIata != null) continue
        byId[payload.flightId] = current.copy(
            status = status,
            actualDestinationIata = if (status == "DIVERTED") correction.actualDestinationIata ?: current.actualDestinationIata else null,
            departureUtcMillis = departure ?: current.departureUtcMillis,
            arrivalUtcMillis = arrival ?: current.arrivalUtcMillis
        )
        versions[payload.flightId] = correction.expectedVersion + 1
        correction.actualDeparture?.let { onDeparture(payload.flightId, it.localDateTime) }
    }
}

internal fun groupDigits(value: Long): String = value.toString().reversed().chunked(3).joinToString(" ").reversed()
