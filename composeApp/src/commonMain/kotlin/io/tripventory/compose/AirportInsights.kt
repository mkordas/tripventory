package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.tripventory.compose.map.FlightRouteMapPanel
import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.ManualFlightDto
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.flight.FlightRouteInput
import io.tripventory.shared.flight.FlightYear
import io.tripventory.shared.flight.FlightRouteMap
import io.tripventory.shared.flight.FlightRouteMapBuilder
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Every flight of the user as route lines, from cached flights, flights queued offline and the on-device airport copy.
 * Null until the first computation finishes. [refreshKey] recomputes it when the pending queue changes.
 */
@Composable
internal fun rememberFlightRouteMap(
    catalogue: AirportOfflineCatalogue,
    readCache: OfflineReadCache,
    outbox: OfflineOutbox,
    refreshKey: Any? = null,
    /** Draws only the flights that departed in this calendar year; null draws every year. */
    year: Int? = null,
    /** Draws only the flights that departed in this year or earlier (Overview Era scrubber); null draws every year. */
    throughYear: Int? = null
): FlightRouteMap? {
    val revision by catalogue.revision.collectAsState()
    // Reuse the catalogue and parsed log while scrubbing. A catalogue refresh can finish after first paint.
    var build by remember(catalogue, readCache, outbox) {
        mutableStateOf<((Int?, Int?) -> FlightRouteMap)?>(null)
    }
    LaunchedEffect(catalogue, revision, readCache, outbox, refreshKey) {
        // One entry per IATA code; an active airport wins over a closed one that used the same code.
        val byIata = catalogue.all()
            .filter { it.iataCode.isNotBlank() }
            .groupBy { it.iataCode.trim().uppercase() }
            .mapValues { (_, entries) -> entries.firstOrNull { it.lifecycleStatus != "CLOSED" } ?: entries.first() }
        val labels = byIata.mapValues { (_, a) -> a.name }
        val coordinates = byIata.mapNotNull { (iata, a) ->
            val lat = a.latitude ?: return@mapNotNull null
            val lon = a.longitude ?: return@mapNotNull null
            runCatching { iata to GeoCoordinate(lat, lon) }.getOrNull()
        }.toMap()
        val synced = readCache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer())).orEmpty()
            .map {
                val departure = it.actualDeparture ?: it.flight.scheduledDeparture
                FlightRouteInput(
                    it.status, it.flight.originIata, it.flight.destinationIata, it.actualDestinationIata,
                    FlightYear.ofLocal(departure.localDateTime), airlineDepartureDate(departure.localDateTime), it.flight.routeOperator()
                )
            }
        // Untimed historical flights (TV-277/TV-1141) have no times; their route and year come from their recorded date or span.
        val dateOnly = readCache.load(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer())).orEmpty()
            .map {
                val date = it.departureDate ?: it.departureSpanStart
                FlightRouteInput(it.status, it.originIata, it.destinationIata, it.actualDestinationIata,
                    date?.let(FlightYear::ofLocal), airlineDepartureDate(date), airlineBrandCode(it.carrierCode, it.flightNumber.orEmpty()),
                    airlineDepartureDate(it.departureSpanEnd))
            }
        val queued = outbox.pending().filter { it.mutationType == "FLIGHT_MANUAL_CREATE" }
            .mapNotNull { runCatching { Json.decodeFromString<ManualFlightOfflinePayload>(it.payloadJson).manualFlight }.getOrNull() }
            .map { f: ManualFlightDto ->
                val date = f.departure?.localDateTime ?: f.departureSpanStart
                FlightRouteInput(f.status, f.originIata, f.destinationIata, null,
                    date?.let(FlightYear::ofLocal), airlineDepartureDate(date), airlineBrandCode(f.carrierCode, f.flightNumber.orEmpty()),
                    airlineDepartureDate(f.departureSpanEnd))
            }
        val airspace = RouteAirspace.load()
        val inputs = synced + dateOnly + queued
        build = { single, through ->
            FlightRouteMapBuilder.build(
                inputs, airspace = airspace, labelOf = { labels[it] }, year = single,
                throughYear = through, airspaceUnavailable = airspace == null
            ) { coordinates[it] }
        }
    }
    return remember(build, year, throughYear) { build?.invoke(year, throughYear) }
}

/** Overview: a flights-only map kept behind a toggle (the main map lives on the Overview) and the unvisited ranking. */
@Composable
internal fun AirportInsights(
    catalogue: AirportOfflineCatalogue,
    readCache: OfflineReadCache,
    outbox: OfflineOutbox,
    strings: UiStrings,
    refreshKey: Any? = null,
    aircraftTypeApi: AircraftTypeApi? = null
) {
    var showRoutes by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = { showRoutes = !showRoutes }) {
                    Text(strings.text(if (showRoutes) UiTextAviation.FM_HIDE else UiTextAviation.FM_SHOW))
                }
            }
        }
        if (showRoutes) FlightRouteMapPanel(rememberFlightRouteMap(catalogue, readCache, outbox, refreshKey))
        RarestVisitedAirportsPanel(catalogue, readCache, outbox, strings, refreshKey)
        PersonalFleetCard(readCache, aircraftTypeApi, strings, refreshKey)
        UnvisitedAirportsPanel(catalogue, readCache, outbox, strings, refreshKey)
    }
}
