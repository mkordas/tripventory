package io.tripventory.compose.aviation

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.map.FlightRouteMapPanel
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.flight.*
import io.tripventory.shared.offline.airports.displayRarity

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AirportDirectory(state: AviationCollectionState, onOpen: (String) -> Unit) {
    var search by remember { mutableStateOf("") }
    var limit by remember(search) { mutableStateOf(8) }
    var ownership by remember { mutableStateOf(AircraftOwnershipFilter.COLLECTED) }
    val tier = LocalJournal.current?.tier
    val strings = LocalUiStrings.current
    val rows = remember(search, ownership, state, tier) {
        state.airports.filter { a ->
            val visited = a.geoEntityId in state.visitedAirportIds
            val wanted = when (ownership) {
                AircraftOwnershipFilter.ALL -> true
                AircraftOwnershipFilter.COLLECTED -> visited
                AircraftOwnershipFilter.MISSING -> !visited && !a.isVaulted && a.lifecycleStatus == "ACTIVE"
            }
            wanted && (tier == null || tier == a.displayRarity().tier?.name) &&
                (search.isBlank() || listOfNotNull(a.iataCode, a.icaoCode, a.name, a.cityName, a.countryName)
                    .any { it.contains(search.trim(), true) })
        }.sortedBy { it.iataCode }
    }
    CollectionSearch(search) { search = it }
    RaritySelection()
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        AircraftOwnershipFilter.entries.forEach { option ->
            SlimCapsulePill(strings.text(option.labelKey), ownership == option, { ownership = option; limit = 8 })
        }
    }
    rows.take(limit).forEach { a ->
        TextButton(onClick = { onOpen(a.geoEntityId) }, modifier = Modifier.fillMaxWidth().testTag("airport-directory-row-${a.geoEntityId}")) {
            Text(a.iataCode, fontWeight = FontWeight.Bold)
            Text(a.name, Modifier.weight(1f).padding(start = 12.dp), color = MaterialTheme.colorScheme.onSurface)
            if (a.geoEntityId in state.visitedAirportIds) Text("✓")
        }
    }
    if (rows.size > limit) TextButton(onClick = { limit += 20 }) { Text(journalText("more") + " · $limit / ${rows.size}") }
}

@Composable
internal fun NextDiscovery(state: AviationCollectionState, onOpen: (String) -> Unit) {
    val journal = LocalJournal.current ?: return
    val suggestion = remember(state, journal.goals) {
        state.catalogEntries.asSequence().filter { it.isCommercialGoal && it.icao !in state.aircraftRecordsByIcao }
            .map { entry ->
                val albums = AviationAlbums.albumsForAircraft(entry.icao, state.aircraftAlbums)
                    .filter { a -> !a.id.isLegacy && a.done > 0 && a.nextMissing.any { it.key == entry.icao || entry.icao in it.variantCodes } }
                entry to albums
            }.filter { it.second.isNotEmpty() || it.first.icao in journal.goals }
            .maxByOrNull { (entry, albums) ->
                (if (entry.icao in journal.goals) 100 else 0) + albums.count { it.remaining == 1 } * 10 + albums.size
            }
    } ?: return
    val (type, albums) = suggestion
    val strings = LocalUiStrings.current
    ElevatedCard(onClick = { onOpen(type.icao) }, modifier = Modifier.fillMaxWidth().testTag("next-aircraft")) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AircraftCardIllustration(type.icao, type.tier, false, false, Modifier.size(82.dp))
            Column(Modifier.weight(1f)) {
                Text(journalText("next"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(type.label, style = MaterialTheme.typography.titleMedium)
                albums.sortedBy { it.remaining }.take(2).forEach {
                    Text(strings.text(it.id.titleKey) + " · ${it.done}/${it.total}", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
internal fun AirlineAlbums(state: AviationCollectionState) {
    val journal = LocalJournal.current ?: return
    val groups = remember(state.airlines) { state.airlines.groupBy { it.country }.filterKeys { it != null } }
    var selected by remember { mutableStateOf<String?>(null) }
    val strings = LocalUiStrings.current
    if (groups.isEmpty()) return
    Text(journalText("carriers"), style = MaterialTheme.typography.titleMedium)
    Column {
        groups.entries.sortedByDescending { it.value.size }.forEach { (country, collected) ->
            val roster = AviationEvidence.carriers.filter { it.country == country && it.end == null }
            if (roster.size > 1) {
                val count = roster.count { era -> collected.any { it.eraKey == era.key } }
                TextButton(onClick = { selected = if (selected == country) null else country }) {
                    Text("$country · " + strings.text(UiTextAviationCollection.ALBUM_PROGRESS, count, roster.size))
                }
                if (selected == country) roster.forEach { era ->
                    val owned = collected.any { it.eraKey == era.key }
                    TextButton(onClick = { journal.airline = era.key }, enabled = owned) {
                        Text((if (owned) "✓ " else "") + era.name)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AirlinePassport(
    state: AviationCollectionState, carrier: CollectedAirlineRecord, journal: CollectionJournal,
    onOpenAirport: (String) -> Unit, onOpenAircraft: (String) -> Unit,
) {
    val strings = LocalUiStrings.current
    val flights = remember(state, carrier) {
        state.flownFlights.filter { it.carrierEra?.key == carrier.eraKey }.sortedByDescending { it.flownDate }
    }
    val map = rememberPassportMap(state, flights)
    TextButton(onClick = { journal.airline = null }) { Text(strings.text(UiTextAviationCollection.PASSPORT_BACK_COLLECTION)) }
    Surface(shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth().testTag("airline-passport")) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(listOfNotNull(carrier.code, carrier.country).joinToString("  /  "), color = MaterialTheme.colorScheme.primary)
            Text(carrier.name, style = MaterialTheme.typography.headlineSmall)
            Text(strings.text(UiTextAviationCollection.AIRLINES_FLIGHTS, carrier.flights))
            carrier.firstFlownDate?.let { Text(strings.text(UiTextAviationCollection.PASSPORT_FIRST_FLOWN) + " · $it") }
            JourneyTotals(flights)
            carrier.latestFlownDate?.let { Text(strings.text(UiTextAviationCollection.PASSPORT_LATEST_FLOWN) + " · $it") }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        carrier.aircraftTypes.forEach { code ->
            AssistChip(onClick = { onOpenAircraft(code) }, label = { Text(state.catalogByIcao[code]?.model ?: code) })
        }
    }
    if (map != null && map.routes.isNotEmpty()) FlightRouteMapPanel(map)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        carrier.airports.forEach { code ->
            state.airportsByIata[code]?.let { airport ->
                AssistChip(onClick = { onOpenAirport(airport.geoEntityId) }, label = { Text(code) })
            }
        }
    }
    Text(journalText("history"), style = MaterialTheme.typography.titleMedium)
    flights.forEach { f ->
        TextButton(onClick = { journal.navigate(AppRoute.FlightDetail(f.flightId)) }) {
            Text(listOfNotNull(f.flownDate, f.originIata, f.destinationIata, f.typeCode).joinToString("  ·  "))
        }
    }
}

@Composable
internal fun JourneyTotals(flights: List<RichFlownFlight>, showDistance: Boolean = true) {
    if (flights.isEmpty()) return
    val strings = LocalUiStrings.current
    val durations = flights.mapNotNull { it.elapsedMinutes }
    val distances = flights.mapNotNull { it.distanceKm }
    if (showDistance && distances.size == flights.size) {
        Text(strings.text(UiTextAviationCollection.PASSPORT_DISTANCE) + " · ${distances.sum().toLong()} km")
    }
    if (durations.size == flights.size) {
        val total = durations.sum()
        Text("${total / 60} h ${total % 60} min")
    }
}
