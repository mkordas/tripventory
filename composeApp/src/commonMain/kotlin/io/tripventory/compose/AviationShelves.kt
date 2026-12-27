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
import io.tripventory.shared.flight.AircraftTypeInfo
import io.tripventory.shared.flight.FleetEntry
import io.tripventory.shared.flight.FlownAircraft
import io.tripventory.shared.flight.PersonalFleet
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
internal fun PersonalFleetCard(readCache: OfflineReadCache, aircraftTypeApi: AircraftTypeApi?, strings: UiStrings, refreshKey: Any? = null) {
    val disconnected by OfflineMode.disconnected.collectAsState()
    val privateFrame = privateHistoryFrame(readCache, recordFlightScopes)
    var fleet by remember(readCache) { mutableStateOf<PrivateHistoryProjection<List<FleetEntry>>?>(null) }
    LaunchedEffect(readCache, aircraftTypeApi, refreshKey, disconnected, privateFrame.key, privateFrame.denied) {
        if (privateFrame.denied || briefingHistoryWasDenied(readCache)) {
            fleet = null
            return@LaunchedEffect
        }
        val stamp = readCache.privateReadRevocations.value
        val flown = fleetFlightFacts(readRecordFlightHistory(readCache)) ?: run {
            fleet = null // Missing history is not proof of an empty fleet.
            return@LaunchedEffect
        }
        // Without the catalogue (offline, first run) the types still show, just without a tier.
        val types = if (disconnected) emptyList()
            else cancellableRunCatching { aircraftTypeApi?.types().orEmpty() }.getOrDefault(emptyList())
        currentCoroutineContext().ensureActive()
        val next = PrivateHistoryProjection(readCache, stamp, PersonalFleet.build(flown, types.associate { it.icao to it.toInfo() }))
        if (!briefingHistoryWasDenied(readCache) && next.visible(readCache, recordFlightScopes) != null) fleet = next
    }
    val list = fleet?.takeUnless { briefingHistoryWasDenied(readCache) }?.visible(readCache, recordFlightScopes) ?: return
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
