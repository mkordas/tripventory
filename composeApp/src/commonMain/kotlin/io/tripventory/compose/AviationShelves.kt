package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import io.tripventory.shared.api.AircraftTypeDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.domain.parseInstantMillis
import io.tripventory.shared.flight.AircraftTypeInfo
import io.tripventory.shared.flight.ConnectionAnalyzer
import io.tripventory.shared.flight.ConnectionLeg
import io.tripventory.shared.flight.ConnectionPlace
import io.tripventory.shared.flight.ConnectionRiskKind
import io.tripventory.shared.flight.FleetEntry
import io.tripventory.shared.flight.FlownAircraft
import io.tripventory.shared.flight.PersonalFleet
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.airports.AirportSetProgress
import io.tripventory.shared.offline.airports.AirportWorldSet
import io.tripventory.shared.offline.airports.AirportWorldSets
import kotlinx.serialization.builtins.ListSerializer

private fun AirportWorldSet.titleKey() = when (this) {
    AirportWorldSet.MEGA_HUBS -> UiTextAviation.SET_MEGA_HUBS
    AirportWorldSet.EXTREME_APPROACHES_STOL -> UiTextAviation.SET_EXTREME
    AirportWorldSet.POLAR_RUNWAYS -> UiTextAviation.SET_POLAR
    AirportWorldSet.VAULTED_LEGENDS -> UiTextAviation.SET_VAULTED
}

private suspend fun cachedFlights(readCache: OfflineReadCache): List<FlightActivityDto> =
    readCache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer())).orEmpty()

/** Personal Aircraft Fleet: one collector card per aircraft type flown, glowing in its rarity tier, with the tails flown more than once. */
@Composable
internal fun PersonalFleetCard(readCache: OfflineReadCache, aircraftTypeApi: AircraftTypeApi?, strings: UiStrings, refreshKey: Any? = null) {
    var fleet by remember { mutableStateOf<List<FleetEntry>?>(null) }
    LaunchedEffect(readCache, aircraftTypeApi, refreshKey) {
        val flown = cachedFlights(readCache).filter { it.status == "COMPLETED" || it.status == "DIVERTED" }
            .map { FlownAircraft(it.flight.aircraftTypeCode, it.actualAircraftRegistration) }
        // Without the catalogue (offline, first run) the types still show, just without a tier.
        val types = runCatching { aircraftTypeApi?.types().orEmpty() }.getOrDefault(emptyList())
        fleet = PersonalFleet.build(flown, types.associate { it.icao to it.toInfo() })
    }
    val list = fleet ?: return
    Card(
        modifier = Modifier.fillMaxWidth().testTag("personal-fleet"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(strings.text(UiTextAviation.FLEET_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(strings.text(UiTextAviation.FLEET_INTRO), style = MaterialTheme.typography.bodySmall)
            if (list.isEmpty()) Text(strings.text(UiTextAviation.FLEET_EMPTY), style = MaterialTheme.typography.bodyMedium)
            list.forEach { FleetCard(it, strings) }
        }
    }
}

private fun AircraftTypeDto.toInfo() = AircraftTypeInfo(icao, label, produced, classic)

@Composable
private fun FleetCard(entry: FleetEntry, strings: UiStrings) {
    val tier = entry.rarity?.tier
    val accent = tier?.accent() ?: MaterialTheme.colorScheme.outline
    // 16 dp of space around the card holds its glow.
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.5.dp, accent.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp).rarityGlow(tier).testTag("fleet-card-${entry.typeCode}")
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${entry.typeCode} · ${entry.label}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (tier != null) RarityBadge(tier)
            }
            Text(strings.text(UiTextAviation.FLEET_FLIGHTS, entry.flights), style = MaterialTheme.typography.bodySmall)
            if (entry.repeatTails.isNotEmpty()) {
                Text(
                    strings.text(UiTextAviation.FLEET_REPEAT_TAILS, entry.repeatTails.joinToString(", ") { "${it.first} ×${it.second}" }),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("fleet-tails-${entry.typeCode}")
                )
            }
        }
    }
}

/** The four curated Airport World Sets with how many of each the user has been to. */
@Composable
internal fun AirportWorldSetsCard(catalogue: AirportOfflineCatalogue, readCache: OfflineReadCache, outbox: OfflineOutbox, strings: UiStrings, refreshKey: Any? = null) {
    var progress by remember { mutableStateOf<List<AirportSetProgress>?>(null) }
    LaunchedEffect(catalogue, readCache, outbox, refreshKey) {
        val airports = catalogue.all()
        progress = AirportWorldSets.progress(airports, loadVisitedAirportIds(airports, readCache, outbox))
    }
    val sets = progress?.takeIf { it.any { s -> s.total > 0 } } ?: return
    Card(
        modifier = Modifier.fillMaxWidth().testTag("airport-world-sets"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(strings.text(UiTextAviation.SETS_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(strings.text(UiTextAviation.SETS_INTRO), style = MaterialTheme.typography.bodySmall)
            sets.filter { it.total > 0 }.forEach { set ->
                Column(Modifier.testTag("airport-set-${set.set.name.lowercase()}"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(strings.text(set.set.titleKey()), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        Text(strings.text(UiTextAviation.SETS_PROGRESS, set.done, set.total), style = MaterialTheme.typography.labelMedium)
                    }
                    if (set.visited.isNotEmpty()) {
                        Text(set.visited.joinToString(" ") { it.iataCode }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** Advisory warnings for PLANNED flights that connect too tightly or need a transfer between two airports of one city. Shows nothing when all is fine. */
@Composable
internal fun ConnectionRiskCard(catalogue: AirportOfflineCatalogue, readCache: OfflineReadCache, strings: UiStrings, refreshKey: Any? = null) {
    var lines by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    LaunchedEffect(catalogue, readCache, refreshKey) {
        val planned = cachedFlights(readCache).filter { it.status == "PLANNED" }
        val airports = catalogue.all()
        val places = airports.groupBy { it.iataCode.uppercase() }.mapValues { (iata, rows) -> rows.first().let { ConnectionPlace(iata, it.cityName, it.countryName) } }
        val legs = planned.map {
            ConnectionLeg(
                it.id, it.flight.originIata, it.actualDestinationIata ?: it.flight.destinationIata,
                parseInstantMillis((it.actualDeparture ?: it.flight.scheduledDeparture).instantUtc),
                parseInstantMillis((it.actualArrival ?: it.flight.scheduledArrival).instantUtc)
            )
        }
        val byId = planned.associateBy { it.id }
        lines = ConnectionAnalyzer.analyze(legs, places).map { risk ->
            val a = byId.getValue(risk.inboundId).flight
            val b = byId.getValue(risk.outboundId).flight
            val key = when (risk.kind) {
                ConnectionRiskKind.TIGHT_DOMESTIC -> UiTextAviation.CONNECTION_TIGHT_DOMESTIC
                ConnectionRiskKind.TIGHT_INTERNATIONAL -> UiTextAviation.CONNECTION_TIGHT_INTERNATIONAL
                ConnectionRiskKind.CO_TERMINAL_TRANSFER -> UiTextAviation.CONNECTION_TRANSFER
            }
            risk.inboundId to strings.text(key, a.flightNumber, b.flightNumber, b.originIata, risk.layoverMinutes)
        }
    }
    if (lines.isEmpty()) return
    Card(
        modifier = Modifier.fillMaxWidth().testTag("connection-risks"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(strings.text(UiTextAviation.CONNECTION_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            lines.forEach { (id, text) -> Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("connection-risk-$id")) }
        }
    }
}
