package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.aircraft.AircraftAppearance
import io.tripventory.compose.aircraft.AircraftCardLayout
import io.tripventory.compose.aircraft.AircraftColoursLine
import io.tripventory.compose.aircraft.AircraftFlights
import io.tripventory.compose.aircraft.AircraftMemoryEffect
import io.tripventory.compose.aircraft.AircraftShelf
import io.tripventory.compose.aircraft.AircraftStudio
import io.tripventory.compose.aircraft.PersonalAirlinesShelf
import io.tripventory.compose.aircraft.rememberAircraftStudio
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
    val studio = rememberAircraftStudio()
    AircraftMemoryEffect()
    var fleet by remember(readCache) { mutableStateOf<PrivateHistoryProjection<Pair<List<FleetEntry>, AircraftShelf>>?>(null) }
    LaunchedEffect(readCache, aircraftTypeApi, refreshKey, disconnected, privateFrame.key, privateFrame.denied, studio) {
        if (privateFrame.denied || privateFlightProjectionKeys.any(readCache::privateReadDenied)) {
            fleet = null
            return@LaunchedEffect
        }
        val stamp = readCache.privateReadRevocations.value
        val completed = cachedFlights(readCache).filter { it.status == "COMPLETED" || it.status == "DIVERTED" }
        val flown = completed.map { FlownAircraft(it.flight.aircraftTypeCode, it.actualAircraftRegistration) }
        // Without the catalogue (offline, first run) the types still show, just without a tier.
        val types = if (disconnected) emptyList()
            else cancellableRunCatching { aircraftTypeApi?.types().orEmpty() }.getOrDefault(emptyList())
        currentCoroutineContext().ensureActive()
        val entries = PersonalFleet.build(flown, types.associate { it.icao to it.toInfo() })
        val next = PrivateHistoryProjection(readCache, stamp, entries to (studio?.let { AircraftShelf.build(it, entries, AircraftFlights.flown(it, completed)) } ?: AircraftShelf.EMPTY))
        if (next.visible(readCache, privateFlightProjectionKeys) != null) fleet = next
    }
    val (list, shelf) = fleet?.visible(readCache, privateFlightProjectionKeys) ?: return
    if (studio != null) PersonalAirlinesShelf(studio, shelf.airlines, strings)
    Column(Modifier.fillMaxWidth().testTag("personal-fleet")) {
        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
        AviationSummary(
            icon = TripventoryIcons.Flight, accent = MaterialTheme.colorScheme.primary,
            title = strings.text(UiTextAviation.FLEET_TITLE),
            description = strings.text(if (list.isEmpty()) UiTextAviation.FLEET_EMPTY else UiTextAviation.FLEET_INTRO)
        )
        if (list.isNotEmpty()) Column(Modifier.padding(horizontal = 16.dp)) {
            list.forEach { FleetCard(it, strings, studio, shelf.looks[it.typeCode]) }
        }
    }
}

@Composable
internal fun AviationSummary(
    icon: ImageVector,
    accent: Color,
    title: String,
    description: String?,
    action: @Composable () -> Unit = {}
) {
    val largeText = LocalDensity.current.fontScale > 1.3f
    val badge: @Composable () -> Unit = {
        Icon(icon, null, Modifier.size(40.dp).background(accent.copy(alpha = 0.12f),
            MaterialTheme.shapes.small).padding(8.dp), tint = accent)
    }
    val copy: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (description != null) Text(description, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (largeText) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                badge()
                action()
            }
            copy(Modifier.fillMaxWidth())
        }
    } else {
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            badge()
            copy(Modifier.weight(1f))
            action()
        }
    }
}

private fun AircraftTypeDto.toInfo() = AircraftTypeInfo(icao, label, produced, classic)

@Composable
private fun FleetCard(entry: FleetEntry, strings: UiStrings, studio: AircraftStudio?, look: AircraftAppearance?) {
    val tier = entry.rarity?.tier
    val accent = tier?.accent() ?: MaterialTheme.colorScheme.outline
    // 16 dp of space around the card holds its glow.
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.5.dp, accent.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp).rarityGlow(tier).testTag("fleet-card-${entry.typeCode}")
    ) {
        Column(Modifier.padding(14.dp)) { AircraftCardLayout(studio, look, strings) { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${entry.typeCode} · ${entry.label}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (tier != null) RarityBadge(tier)
            }
            Text(strings.text(UiTextAviation.FLEET_FLIGHTS, entry.flights), style = MaterialTheme.typography.bodySmall)
            AircraftColoursLine(look, strings)
            if (entry.repeatTails.isNotEmpty()) {
                Text(
                    strings.text(UiTextAviation.FLEET_REPEAT_TAILS, entry.repeatTails.joinToString(", ") { "${it.first} ×${it.second}" }),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("fleet-tails-${entry.typeCode}")
                )
            }
        } } }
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
        ?.visible(readCache, privateAirportHistoryKeys)?.filter { it.total > 0 }?.takeIf { it.isNotEmpty() } ?: return
    Column(Modifier.fillMaxWidth().testTag("airport-world-sets"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(strings.text(UiTextAviation.SETS_TITLE), style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
        Text(strings.text(UiTextAviation.SETS_INTRO), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            // Long lists of visited codes should wrap across the page, without stretching adjacent sets.
            val compactWidth = maxWidth < 300.dp * scale
            if (maxWidth >= 232.dp * scale * sets.size && sets.all { it.done <= 6 }) {
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    sets.forEach { AirportSetMeter(it, strings, Modifier.weight(1f).fillMaxHeight(), stacked = true, equalHeight = true) }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    sets.forEach { AirportSetMeter(it, strings, Modifier.fillMaxWidth(), stacked = compactWidth) }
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

@Composable
private fun AirportSetMeter(
    set: AirportSetProgress,
    strings: UiStrings,
    modifier: Modifier,
    stacked: Boolean,
    equalHeight: Boolean = false
) {
    val accent = set.set.overviewAccent()
    Column(
        modifier.testTag("airport-set-${set.set.name.lowercase()}")
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .background(Brush.horizontalGradient(listOf(accent.copy(alpha = 0.16f), Color.Transparent)))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val label: @Composable (Modifier) -> Unit = { labelModifier ->
            Text(strings.text(set.set.titleKey()), style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface,
                modifier = labelModifier)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(set.set.highlightIcon(), null, Modifier.size(24.dp), tint = accent)
            if (set.crownProgressPartial) {
                label(Modifier.weight(1f))
            } else {
                if (!stacked) label(Modifier.weight(1f))
                Text(airportSetProgressText(set, strings),
                    style = if (stacked) MaterialTheme.typography.titleLarge else MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold, color = accent)
            }
        }
        if (set.crownProgressPartial) {
            Text(airportSetProgressText(set, strings), modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = accent)
            crownCatalogueNotice(set, strings)?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!set.historyKnown) {
                Text(strings.text(UiTextWorld.OVERVIEW_AIRPORT_HISTORY_INCOMPLETE),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            if (stacked) label(if (equalHeight) Modifier.weight(1f) else Modifier)
            LinearProgressIndicator(
                progress = { set.done.toFloat() / set.total },
                modifier = Modifier.fillMaxWidth(),
                color = accent,
                trackColor = accent.copy(alpha = 0.18f),
                drawStopIndicator = {}
            )
        }
        if (set.visited.isNotEmpty()) {
            Text(set.visited.joinToString(" ") { it.iataCode }, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
