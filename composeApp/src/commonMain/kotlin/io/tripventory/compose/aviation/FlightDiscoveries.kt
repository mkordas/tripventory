package io.tripventory.compose.aviation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.flight.*

@Composable
internal fun FlightDiscoveries(flight: SavedFlightOption, state: AviationCollectionState) {
    val planned = flight.status == "PLANNED"
    val strings = LocalUiStrings.current
    val journal = LocalJournal.current ?: return
    if (state.loading || state.denied) return
    val evidence = state.flownFlights.firstOrNull { it.flightId == flight.id }
    if (!planned && evidence == null) return
    val date = evidence?.flownDate
    val code = (if (planned) flight.aircraftTypeCode else evidence?.typeCode)?.trim()?.uppercase()
    val type = code?.let { state.catalogByIcao[it] }
    val others = remember(state, flight.id) { state.flownFlights.filterNot { it.flightId == flight.id } }
    // Same-day ties and undated records cannot prove who was first.
    val before = remember(others, planned, date) {
        if (planned || date == null) others else others.filter { previous ->
            val thisTime = evidence?.departureUtc
            val thatTime = previous.departureUtc
            if (thisTime != null && thatTime != null) {
                runCatching { kotlin.time.Instant.parse(thatTime) <= kotlin.time.Instant.parse(thisTime) }.getOrDefault(true)
            } else previous.flownDate.orEmpty() <= date
        }
    }
    val seen = remember(before) { before.mapNotNullTo(mutableSetOf()) { it.typeCode?.trim()?.uppercase() } }
    val fresh = type != null && type.icao !in seen && (planned || date != null)
    val repeat = remember(others, evidence) {
        val registration = evidence?.registration?.trim()?.takeIf(String::isNotEmpty)
        if (registration == null || date == null) null else others.filter {
            it.registration?.trim().equals(registration, true) && it.flownDate?.let { day -> day < date } == true
        }.maxByOrNull { it.flownDate.orEmpty() }
    }
    val era = evidence?.carrierEra
    val newCarrier = date != null && era != null && before.none { it.carrierEra?.key == era.key }
    val airports = if (date == null) emptyList() else listOfNotNull(evidence?.originIata, evidence?.destinationIata)
        .distinct().filter { iata -> before.none { it.originIata == iata || it.destinationIata == iata } }
        .mapNotNull { state.airportsByIata[it] }
    if (!fresh && repeat == null && !newCarrier && airports.isEmpty()) return
    val gained = remember(state, fresh, seen, type) {
        if (!fresh || type == null) emptyList() else {
            val prior = AviationAlbums.buildAircraftAlbums(state.catalogEntries, seen).associateBy { it.id }
            AviationAlbums.buildAircraftAlbums(state.catalogEntries, seen + type.icao)
                .filter { it.done > (prior[it.id]?.done ?: 0) }
        }
    }
    var expanded by remember(flight.id, planned) { mutableStateOf(planned) }
    Column(Modifier.fillMaxWidth().testTag("flight-discoveries"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (planned) Text(journalText("planned"), style = MaterialTheme.typography.titleMedium)
        else TextButton(onClick = { expanded = !expanded }, modifier = Modifier.testTag("reveal-flight")) {
            Text(journalText(if (expanded) "close" else "reveal") + " · " +
                journalText(if (fresh || newCarrier || airports.isNotEmpty()) "earned" else "again"))
        }
        AnimatedVisibility(visible = expanded, enter = fadeIn(tween(420)) + scaleIn(tween(520), initialScale = .95f)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (fresh && type != null) {
                    AircraftCardIllustration(type.icao, type.tier, !planned, type.isLegacy, Modifier.fillMaxWidth().height(132.dp))
                    TextButton(onClick = { journal.navigate(io.tripventory.shared.domain.AppRoute.AircraftPassport(type.icao, flight.id)) }) {
                        Text(type.label)
                    }
                }
                if (newCarrier && era != null) TextButton(onClick = {
                    journal.open("airlines")
                    journal.airline = era.key
                }) { Text(era.name) }
                airports.forEach { airport ->
                    TextButton(onClick = { journal.navigate(io.tripventory.shared.domain.AppRoute.EntityCard(airport.geoEntityId)) }) {
                        Text(airport.iataCode + " · " + airport.name)
                    }
                }
                if (repeat != null) {
                    Text(strings.text("aviation.journal.repeat", repeat.flownDate.orEmpty()))
                    TextButton(onClick = { journal.navigate(io.tripventory.shared.domain.AppRoute.FlightDetail(repeat.flightId)) }) {
                        Text(listOfNotNull(repeat.originIata, repeat.destinationIata).joinToString(" → "))
                    }
                }
                gained.forEach { album ->
                    TextButton(onClick = {
                        journal.open("aircraft")
                        journal.album = album.id
                    }) {
                        AviationAlbumEmblem(album.id, !planned && album.isComplete, Modifier.size(32.dp))
                        Text(strings.text(album.id.titleKey) + " · ${album.done - 1} → ${album.done}/${album.total}",
                            modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
        }
    }
}

@Composable
internal fun AircraftMilestones(record: CollectedAircraftRecord) {
    val steps = listOf(1, 5, 10, 25, 50, 100)
    Text(journalText("milestone"), style = MaterialTheme.typography.labelLarge)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        steps.forEach { threshold ->
            Text(threshold.toString(), color = if (record.flights >= threshold) TripventorySemanticColors.achievement
                else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    val next = steps.firstOrNull { it > record.flights } ?: steps.last()
    LinearProgressIndicator(progress = { (record.flights.toFloat() / next).coerceAtMost(1f) },
        modifier = Modifier.fillMaxWidth(), color = TripventorySemanticColors.achievement)
}
