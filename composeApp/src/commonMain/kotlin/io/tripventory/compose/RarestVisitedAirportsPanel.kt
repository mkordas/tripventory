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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportCounters
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.airports.RarestVisitedAirports

/** The rarest airports the user has been to, from the on-device airport copy and cached history; works offline like the unvisited list. */
@Composable
internal fun RarestVisitedAirportsPanel(
    catalogue: AirportOfflineCatalogue,
    readCache: OfflineReadCache,
    outbox: OfflineOutbox,
    strings: UiStrings,
    refreshKey: Any? = null
) {
    var rows by remember { mutableStateOf<List<AirportSnapshotEntryDto>?>(null) }
    var counters by remember { mutableStateOf<Map<String, AirportCounters>>(emptyMap()) }
    // The local catalogue and travel cache can arrive after this lazy panel is first composed.
    val airportRevision by catalogue.revision.collectAsState()
    val travelRevision = LocalOfflineCopyStatus.current?.worldmarkRevision
    LaunchedEffect(catalogue, readCache, outbox, refreshKey, airportRevision, travelRevision) {
        val airports = catalogue.all()
        counters = loadAirportCounters(airports, readCache, outbox)
        rows = RarestVisitedAirports.top(airports, loadVisitedAirportIds(airports, readCache, outbox))
    }
    val list = rows ?: return
    Card(
        modifier = Modifier.fillMaxWidth().testTag("rarest-visited-airports"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(strings.text(UiTextWorld.RAREST_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(strings.text(UiTextWorld.RAREST_INTRO), style = MaterialTheme.typography.bodySmall)
            if (list.isEmpty()) Text(strings.text(UiTextWorld.RAREST_EMPTY), style = MaterialTheme.typography.bodyMedium)
            list.forEach { airport ->
                // 16 dp of space around each card holds its glow.
                AirportRarityCard(airport, Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("${airport.iataCode} · ${airport.name}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        AirportRarityBadge(airport)
                    }
                    Text(listOfNotNull(airport.cityName, airport.countryName).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                    Text(strings.passengersLine(airport.annualPassengers ?: 0, airport.passengersYear), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val personal = counters[airport.geoEntityId]
                    val state = personal?.state
                    state?.let {
                        Text(strings.collectorStateLabel(it), style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("airport-collector-state-${airport.iataCode}"))
                    }
                    CardDetailsDisclosure(airport.geoEntityId, "rarest-airport-details-${airport.iataCode}") {
                        // The canonical state is already visible above; do not render it a second time.
                        AirportCollectorDetails(airport, counters = null)
                        if (personal != null && state != null) {
                            Text(
                                strings.text(UiTextAviation.AIRPORT_COLLECTOR_COUNTS, personal.flownTakeoffs, personal.qualifyingStayLandings, personal.transitLandings, personal.groundVisits),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("rarest-airport-counts-${airport.iataCode}")
                            )
                        }
                    }
                }
            }
        }
    }
}
