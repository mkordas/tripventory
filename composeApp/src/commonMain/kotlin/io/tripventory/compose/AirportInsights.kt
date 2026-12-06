package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import io.tripventory.compose.map.FlightRouteMapPanel
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.ManualFlightDto
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.flight.FlightRouteInput
import io.tripventory.shared.flight.FlightRouteMap
import io.tripventory.shared.flight.FlightRouteMapBuilder
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Offline airport pages built from the on-device airport copy, cached flights and the pending queue. */
@Composable
internal fun AirportInsights(
    catalogue: AirportOfflineCatalogue,
    readCache: OfflineReadCache,
    outbox: OfflineOutbox,
    strings: UiStrings,
    refreshKey: Any? = null
) {
    var routeMap by remember { mutableStateOf<FlightRouteMap?>(null) }
    LaunchedEffect(catalogue, readCache, outbox, refreshKey) {
        val coordinates = catalogue.all().mapNotNull { a ->
            val lat = a.latitude ?: return@mapNotNull null
            val lon = a.longitude ?: return@mapNotNull null
            runCatching { a.iataCode.uppercase() to GeoCoordinate(lat, lon) }.getOrNull()
        }.toMap()
        val synced = readCache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer())).orEmpty()
            .map { FlightRouteInput(it.status, it.flight.originIata, it.flight.destinationIata, it.actualDestinationIata) }
        val queued = outbox.pending().filter { it.mutationType == "FLIGHT_MANUAL_CREATE" }
            .mapNotNull { runCatching { Json.decodeFromString<ManualFlightOfflinePayload>(it.payloadJson).manualFlight }.getOrNull() }
            .map { f: ManualFlightDto -> FlightRouteInput(f.status, f.originIata, f.destinationIata) }
        routeMap = FlightRouteMapBuilder.build(synced + queued) { coordinates[it] }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FlightRouteMapPanel(routeMap.takeIf { hasSomethingToShow(it) })
        UnvisitedAirportsPanel(catalogue, readCache, outbox, strings, refreshKey)
    }
}

// The map needs the airport copy; without it nothing can be drawn and the card would only say "no flights".
private fun hasSomethingToShow(map: FlightRouteMap?): Boolean = map != null && (map.routes.isNotEmpty() || map.unplottableFlights == 0)
