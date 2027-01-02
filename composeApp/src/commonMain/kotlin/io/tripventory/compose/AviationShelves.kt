package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.AircraftTypeDto
import io.tripventory.shared.flight.AircraftTypeInfo
import io.tripventory.shared.flight.FleetEntry
import io.tripventory.shared.flight.FlownAircraft
import io.tripventory.shared.flight.PersonalFleet
import io.tripventory.shared.offline.airports.AirportSetProgress
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Null means history is incomplete; a known empty historical lane is valid evidence.
 * Newer date-only versions supersede obsolete timed aircraft/tail evidence. */
internal fun fleetFlightFacts(history: RecordFlightHistory): List<FlownAircraft>? {
    if (!history.complete) return null
    val historicalVersions = history.dateOnly.orEmpty().groupBy { it.id }
        .mapValues { (_, rows) -> rows.maxOf { it.rowVersion } }
    return history.timed.orEmpty().groupBy { it.id }.values.mapNotNull { rows ->
        val version = rows.maxOf { it.rowVersion }
        val current = rows.filter { it.rowVersion == version }.distinct().singleOrNull() ?: return@mapNotNull null
        if ((historicalVersions[current.id]?.let { it > current.rowVersion } == true) ||
            current.status !in setOf("COMPLETED", "DIVERTED")) return@mapNotNull null
        FlownAircraft(current.flight.aircraftTypeCode, current.actualAircraftRegistration)
    }
}

/** Personal Aircraft Fleet: one collector card per aircraft type flown, glowing in its rarity tier, with the tails flown more than once. */
@Composable
internal fun rememberPersonalFleet(readCache: OfflineReadCache, aircraftTypeApi: AircraftTypeApi?, refreshKey: Any?, active: Boolean): AirportInsightsLane<List<FleetEntry>> {
    val disconnected by OfflineMode.disconnected.collectAsState()
    val privateFrame = privateHistoryFrame(readCache, recordFlightScopes)
    val denied = privateFrame.denied || briefingHistoryWasDenied(readCache)
    var fleet by remember(readCache, aircraftTypeApi) { mutableStateOf<PrivateHistoryProjection<List<FleetEntry>>?>(null) }
    var completed by remember(readCache, aircraftTypeApi) { mutableStateOf<List<Any?>?>(null) }
    val inputKey = listOf(refreshKey, disconnected, privateFrame.key, denied)
    LaunchedEffect(readCache, aircraftTypeApi, inputKey, active) {
        if (denied) {
            fleet = null
            completed = inputKey
            return@LaunchedEffect
        }
        if (!active || completed == inputKey) return@LaunchedEffect
        val stamp = readCache.privateReadRevocations.value
        val flown = fleetFlightFacts(readRecordFlightHistory(readCache)) ?: run {
            fleet = null // Missing history is not proof of an empty fleet.
            completed = inputKey
            return@LaunchedEffect
        }
        // Without the catalogue (offline, first run) the types still show, just without a tier.
        val types = if (disconnected) emptyList()
            else cancellableRunCatching { aircraftTypeApi?.types().orEmpty() }.getOrDefault(emptyList())
        currentCoroutineContext().ensureActive()
        val next = PrivateHistoryProjection(readCache, stamp, PersonalFleet.build(flown, types.associate { it.icao to it.toInfo() }))
        fleet = next.takeIf { !briefingHistoryWasDenied(readCache) && it.visible(readCache, recordFlightScopes) != null }
        completed = inputKey
    }
    val current = completed == inputKey
    return AirportInsightsLane(fleet?.takeIf { current && !briefingHistoryWasDenied(readCache) }
        ?.visible(readCache, recordFlightScopes), current || denied)
}

@Composable
internal fun PersonalFleetCard(list: List<FleetEntry>?, strings: UiStrings) {
    if (list == null) return
    Column(Modifier.fillMaxWidth().testTag("personal-fleet")) {
        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
        AviationSummary(
            icon = TripventoryIcons.Flight, accent = MaterialTheme.colorScheme.primary,
            title = strings.text(UiTextAviation.FLEET_TITLE),
            description = strings.text(if (list.isEmpty()) UiTextAviation.FLEET_EMPTY else UiTextAviation.FLEET_INTRO)
        )
        if (list.isNotEmpty()) Column(Modifier.padding(horizontal = 16.dp)) {
            list.forEach { FleetCard(it, strings) }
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

internal fun airportSetProgressText(set: AirportSetProgress, strings: UiStrings): String =
    strings.text(if (set.crownProgressPartial) UiTextAviation.CROWN_KNOWN_PROGRESS else UiTextAviation.SETS_PROGRESS,
        set.done, set.total)

internal fun crownCatalogueNotice(set: AirportSetProgress, strings: UiStrings): String? =
    set.crownCoverage?.takeIf { it.unavailable.isNotEmpty() }?.let {
        strings.text(UiTextAviation.CROWN_CATALOGUE_PARTIAL, it.members.size, it.editionSize)
    }
