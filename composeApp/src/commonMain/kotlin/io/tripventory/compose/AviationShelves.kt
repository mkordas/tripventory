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
import androidx.compose.runtime.collectAsState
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
import io.tripventory.shared.flight.AircraftTypeInfo
import io.tripventory.shared.flight.FleetEntry
import io.tripventory.shared.flight.FlownAircraft
import io.tripventory.shared.flight.PersonalFleet
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.airports.AirportSetProgress
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.offline.airports.AirportWorldSet
import io.tripventory.shared.offline.airports.AirportWorldSets
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.builtins.ListSerializer

private fun AirportWorldSet.titleKey() = when (this) {
    AirportWorldSet.MEGA_HUBS -> UiTextAviation.SET_MEGA_HUBS
    AirportWorldSet.EXTREME_APPROACHES_STOL -> UiTextAviation.SET_EXTREME
    AirportWorldSet.POLAR_RUNWAYS -> UiTextAviation.SET_POLAR
    AirportWorldSet.VAULTED_LEGENDS -> UiTextAviation.SET_VAULTED
    AirportWorldSet.CROWN_JEWELS -> UiTextAviation.SET_CROWN_JEWELS
}

private suspend fun cachedFlights(readCache: OfflineReadCache): List<FlightActivityDto> =
    readCache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer())).orEmpty()

/** Personal Aircraft Fleet: one collector card per aircraft type flown, glowing in its rarity tier, with the tails flown more than once. */
@Composable
internal fun PersonalFleetCard(readCache: OfflineReadCache, aircraftTypeApi: AircraftTypeApi?, strings: UiStrings, refreshKey: Any? = null) {
    val disconnected by OfflineMode.disconnected.collectAsState()
    val privateFrame = privateHistoryFrame(readCache, privateFlightProjectionKeys)
    var fleet by remember(readCache) { mutableStateOf<PrivateHistoryProjection<List<FleetEntry>>?>(null) }
    LaunchedEffect(readCache, aircraftTypeApi, refreshKey, disconnected, privateFrame.key, privateFrame.denied) {
        if (privateFrame.denied || privateFlightProjectionKeys.any(readCache::privateReadDenied)) {
            fleet = null
            return@LaunchedEffect
        }
        val stamp = readCache.privateReadRevocations.value
        val flown = cachedFlights(readCache).filter { it.status == "COMPLETED" || it.status == "DIVERTED" }
            .map { FlownAircraft(it.flight.aircraftTypeCode, it.actualAircraftRegistration) }
        // Without the catalogue (offline, first run) the types still show, just without a tier.
        val types = if (disconnected) emptyList()
            else cancellableRunCatching { aircraftTypeApi?.types().orEmpty() }.getOrDefault(emptyList())
        currentCoroutineContext().ensureActive()
        val next = PrivateHistoryProjection(readCache, stamp, PersonalFleet.build(flown, types.associate { it.icao to it.toInfo() }))
        if (next.visible(readCache, privateFlightProjectionKeys) != null) fleet = next
    }
    val list = fleet?.visible(readCache, privateFlightProjectionKeys) ?: return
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

/** The curated Airport World Sets with how many of each the user has been to. */
@Composable
internal fun AirportWorldSetsCard(catalogue: AirportOfflineCatalogue, readCache: OfflineReadCache, outbox: OfflineOutbox, strings: UiStrings, refreshKey: Any? = null) {
    val revision by catalogue.revision.collectAsState()
    val frame = privateHistoryFrame(readCache, privateAirportHistoryKeys)
    var progress by remember(catalogue, readCache, outbox, revision, frame.key) {
        mutableStateOf<PrivateHistoryProjection<List<AirportSetProgress>>?>(null)
    }
    LaunchedEffect(catalogue, readCache, outbox, refreshKey, revision, frame.key) {
        if (frame.denied) return@LaunchedEffect
        val requestedRevision = revision
        val stamp = readCache.privateReadRevocations.value
        val airports = catalogue.all()
        val crownJewelIatas = loadAirportCrownJewels().mapTo(mutableSetOf()) { it.iata }
        val facts = loadAirportFactSnapshot(readCache, outbox)
        val visited = io.tripventory.shared.offline.airports.VisitedAirports.ids(airports, facts.flights, facts.visits)
        val next = PrivateHistoryProjection(readCache, stamp,
            AirportWorldSets.progress(airports, visited, crownJewelIatas, crownHistoryKnown = facts.complete))
        currentCoroutineContext().ensureActive()
        if (catalogue.revision.value == requestedRevision && next.visible(readCache, privateAirportHistoryKeys) != null)
            progress = next
    }
    val sets = progress?.takeIf { catalogue.revision.value == revision }
        ?.visible(readCache, privateAirportHistoryKeys)?.takeIf { it.any { s -> s.total > 0 } } ?: return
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
                        val accent = if (set.set == AirportWorldSet.CROWN_JEWELS) RarityTier.EPIC.accent()
                            else androidx.compose.ui.graphics.Color.Unspecified
                        Text(strings.text(set.set.titleKey()), color = accent, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        Text(airportSetProgressText(set, strings), color = accent, style = MaterialTheme.typography.labelMedium)
                    }
                    crownCatalogueNotice(set, strings)?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (set.crownCoverage != null && !set.historyKnown) {
                        Text(strings.text(UiTextWorld.OVERVIEW_AIRPORT_HISTORY_INCOMPLETE),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (set.visited.isNotEmpty()) {
                        Text(set.visited.joinToString(" ") { it.iataCode }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

internal fun airportSetProgressText(set: AirportSetProgress, strings: UiStrings): String =
    strings.text(if (set.crownProgressPartial) UiTextAviation.CROWN_KNOWN_PROGRESS else UiTextAviation.SETS_PROGRESS,
        set.done, set.total)

internal fun crownCatalogueNotice(set: AirportSetProgress, strings: UiStrings): String? =
    set.crownCoverage?.takeIf { it.unavailable.isNotEmpty() }?.let {
        strings.text(UiTextAviation.CROWN_CATALOGUE_PARTIAL, it.members.size, it.editionSize)
    }
