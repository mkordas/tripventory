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
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.AirportConnectionDto
import io.tripventory.shared.api.AirportConnectionFlightDto
import io.tripventory.shared.api.AirportConnectionsDto
import io.tripventory.shared.offline.airports.AirportConnections

/**
 * TV-358: the user's own most frequent direct connections at the selected airport. Online it reads the grouped server
 * query; when the server cannot answer it ranks the locally cached flights with the same rules and says so. A schematic
 * list only: no map, route planning or inferred home airport.
 */
@Composable
internal fun AirportConnectionsSection(
    api: AirportDirectoryApi,
    collector: AirportCollectorSources?,
    airportId: String,
    iataCode: String?,
    accountNamespace: String
) {
    val strings = LocalUiStrings.current
    var connections by remember(accountNamespace, airportId) { mutableStateOf<AirportConnectionsDto?>(null) }
    var fromCache by remember(accountNamespace, airportId) { mutableStateOf(false) }
    var failed by remember(accountNamespace, airportId) { mutableStateOf(false) }
    var drill by remember(accountNamespace, airportId) { mutableStateOf<AirportConnectionDto?>(null) }

    LaunchedEffect(airportId, api, collector, accountNamespace) {
        connections = null; fromCache = false; failed = false
        runCatching { api.airportConnections(airportId) }
            .onSuccess { connections = it }
            .onFailure {
                // Stale-response guard: the effect is cancelled on a new selection, so this only ever fills the current airport.
                val cached = if (collector != null && !iataCode.isNullOrBlank()) {
                    val (flights, _) = loadAirportFacts(collector.readCache, collector.outbox)
                    AirportConnections.rank(airportId, iataCode, flights)
                } else null
                connections = cached; fromCache = cached != null; failed = cached == null
            }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth().testTag("airport-connections")
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(strings.text(UiTextAviation.AIRPORT_CONNECTIONS_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(strings.text(UiTextAviation.AIRPORT_CONNECTIONS_INTRO), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (failed) Text(strings.text(UiTextAviation.AIRPORT_CONNECTIONS_LOAD_FAILED), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            if (fromCache) Text(strings.text(UiTextAviation.AIRPORT_CONNECTIONS_OFFLINE), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("airport-connections-offline"))
            connections?.let { current ->
                if (current.neighbors.isEmpty()) Text(strings.text(UiTextAviation.AIRPORT_CONNECTIONS_EMPTY), style = MaterialTheme.typography.bodyMedium)
                current.neighbors.forEachIndexed { index, neighbor ->
                    val counts = strings.text(UiTextAviation.AIRPORT_CONNECTIONS_ROW, neighbor.outboundCount, neighbor.inboundCount)
                    // The spoken label repeats the visual rank so a screen reader hears the same order as it is drawn.
                    Row(
                        Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = "${index + 1}. ${neighbor.otherIataCode}, $counts" }
                            .testTag("airport-connection-${neighbor.otherIataCode}"),
                        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("${index + 1}. ${neighbor.otherIataCode}", fontWeight = FontWeight.SemiBold)
                        Text(counts, style = MaterialTheme.typography.bodyMedium)
                        if (neighbor.otherAirportId != null && !fromCache) {
                            TextButton(onClick = { drill = if (drill == neighbor) null else neighbor }) {
                                Text(strings.text(UiTextAviation.AIRPORT_CONNECTIONS_PAGE, neighbor.otherIataCode))
                            }
                        }
                    }
                }
                if (current.remainingDistinct > 0) Text(strings.text(UiTextAviation.AIRPORT_CONNECTIONS_MORE, current.remainingDistinct), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (current.unknownEndpointFlights > 0) Text(strings.text(UiTextAviation.AIRPORT_CONNECTIONS_UNKNOWN, current.unknownEndpointFlights), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            drill?.let { AirportConnectionFlights(api, airportId, it, accountNamespace) { drill = null } }
        }
    }
}

@Composable
private fun AirportConnectionFlights(api: AirportDirectoryApi, airportId: String, neighbor: AirportConnectionDto, accountNamespace: String, onClose: () -> Unit) {
    val strings = LocalUiStrings.current
    val otherId = neighbor.otherAirportId ?: return
    var items by remember(accountNamespace, airportId, otherId) { mutableStateOf(emptyList<AirportConnectionFlightDto>()) }
    var nextPage by remember(accountNamespace, airportId, otherId) { mutableStateOf<Int?>(0) }
    var failed by remember(accountNamespace, airportId, otherId) { mutableStateOf(false) }
    var requested by remember(accountNamespace, airportId, otherId) { mutableStateOf(0) }

    LaunchedEffect(airportId, otherId, requested, api) {
        val page = nextPage ?: return@LaunchedEffect
        if (page != items.size / PAGE_SIZE) return@LaunchedEffect
        runCatching { api.airportConnectionFlights(airportId, otherId, page, PAGE_SIZE) }
            .onSuccess { result -> items = items + result.items; nextPage = if (result.hasNext) page + 1 else null; failed = false }
            .onFailure { failed = true }
    }

    Column(Modifier.fillMaxWidth().testTag("airport-connection-flights"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(strings.text(UiTextAviation.AIRPORT_CONNECTIONS_PAGE, neighbor.otherIataCode), fontWeight = FontWeight.SemiBold)
        if (failed) Text(strings.text(UiTextAviation.AIRPORT_CONNECTIONS_LOAD_FAILED), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        items.forEach { flight ->
            Text(
                listOfNotNull(flight.effectiveDepartureDateLocal, flight.flightNumber, "${flight.originIata} → ${flight.destinationIata}").joinToString(" · "),
                style = MaterialTheme.typography.bodySmall
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (nextPage != null) OutlinedButton(onClick = { requested++ }) { Text(strings.text(UiTextAviation.AIRPORT_CONNECTIONS_LOAD_MORE)) }
            TextButton(onClick = onClose) { Text(strings.text(UiTextAviation.AIRPORT_CONNECTIONS_CLOSE)) }
        }
    }
}

private const val PAGE_SIZE = 20
