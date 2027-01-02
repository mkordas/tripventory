package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.offline.airports.displayRarity
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportCounters
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.airports.RarestVisitedAirports
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** The rarest airports the user has been to, from the on-device airport copy and cached history; works offline like the unvisited list. */
internal data class RarestVisitedAirportData(
    val rows: List<AirportSnapshotEntryDto>, val counters: Map<String, AirportCounters>,
)

/** Keep the authorized shelf outside lazy item composition, including a return from a profile. */
@Composable
internal fun rememberRarestVisitedAirports(
    catalogue: AirportOfflineCatalogue,
    readCache: OfflineReadCache,
    outbox: OfflineOutbox,
    refreshKey: Any?,
    active: Boolean,
): AirportInsightsLane<RarestVisitedAirportData> {
    val privateFrame = privateHistoryFrame(readCache, privateAirportHistoryKeys)
    var projection by remember(catalogue, readCache, outbox) { mutableStateOf<PrivateHistoryProjection<RarestVisitedAirportData>?>(null) }
    var completed by remember(catalogue, readCache, outbox) { mutableStateOf<List<Any?>?>(null) }
    val airportRevision by catalogue.revision.collectAsState()
    val travelRevision = LocalOfflineCopyStatus.current?.worldmarkRevision
    val inputKey = listOf(refreshKey, airportRevision, travelRevision, privateFrame.key, privateFrame.denied)
    LaunchedEffect(catalogue, readCache, outbox, inputKey, active) {
        if (privateFrame.denied) {
            projection = null
            completed = inputKey
            return@LaunchedEffect
        }
        if (!active || completed == inputKey) return@LaunchedEffect
        val stamp = readCache.privateReadRevocations.value
        val data = cancellableRunCatching {
            val airports = catalogue.all()
            val counters = loadAirportCounters(airports, readCache, outbox)
            RarestVisitedAirportData(RarestVisitedAirports.top(airports, loadVisitedAirportIds(airports, readCache, outbox)), counters)
        }.getOrNull()
        currentCoroutineContext().ensureActive()
        val next = data?.let { PrivateHistoryProjection(readCache, stamp, it) }
        projection = next?.takeIf { it.visible(readCache, privateAirportHistoryKeys) != null }
        completed = inputKey
    }
    val current = completed == inputKey
    return AirportInsightsLane(projection?.takeIf { current }?.visible(readCache, privateAirportHistoryKeys), current || privateFrame.denied)
}

@Composable
internal fun RarestVisitedAirportsPanel(data: RarestVisitedAirportData?, strings: UiStrings) {
    val list = data?.rows ?: return
    val counters = data.counters
    var showMethod by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().testTag("rarest-visited-airports")) {
        AviationSummary(
            icon = StatIcons.Diamond, accent = MaterialTheme.colorScheme.tertiary,
            title = strings.text(UiTextWorld.RAREST_TITLE),
            description = if (list.isEmpty()) strings.text(UiTextWorld.RAREST_EMPTY) else null
        ) {
            IconButton(
                onClick = { showMethod = !showMethod },
                modifier = Modifier.size(48.dp).testTag("rarest-airport-method-toggle").semantics {
                    stateDescription = strings.text(if (showMethod) UiTextWorld.OVERVIEW_FLAGS_SHOW_LESS else UiTextEntity.SET_SHOW_MORE)
                }
            ) {
                Icon(Icons.Filled.Info, contentDescription = strings.text(UiTextSightAchievements.DETAILS),
                    tint = if (showMethod) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (showMethod || list.isNotEmpty()) Column(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (showMethod) Text(strings.text(UiTextWorld.RAREST_INTRO), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("rarest-airport-method"))
            list.forEach { airport ->
                androidx.compose.runtime.key(airport.geoEntityId) {
                    val quickActions = LocalPlaceQuickActions.current
                    val focus = androidx.compose.ui.platform.LocalFocusManager.current
                    RarestAirportCard(airport) {
                        Column(
                            Modifier.fillMaxWidth()
                                .then(
                                    if (quickActions != null) {
                                        Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button) {
                                            focus.clearFocus(force = true)
                                            quickActions.onOpenEntityCard(airport.geoEntityId, false)
                                        }
                                    } else Modifier
                                ),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(airport.iataCode, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                AirportRarityBadge(airport)
                                if (quickActions != null) {
                                    Icon(
                                        androidx.compose.material.icons.Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                            Text(airport.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            val location = listOfNotNull(airport.cityName, airport.countryName).distinct().joinToString(" · ")
                            if (location.isNotBlank()) Text(location, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        airport.annualPassengers?.let { passengers ->
                            Text(strings.passengersLine(passengers, airport.passengersYear), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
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
}

/** Common is deliberately quiet; a rare collection item earns the existing tier-coloured frame. */
@Composable
private fun RarestAirportCard(airport: AirportSnapshotEntryDto, content: @Composable () -> Unit) {
    val rarity = airport.displayRarity()
    if (rarity.tier == RarityTier.COMMON && !rarity.isVaulted) {
        Surface(
            modifier = Modifier.fillMaxWidth().testTag("airport-card-${airport.iataCode}"),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) { content() }
        }
    } else {
        AirportRarityCard(airport, Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), compact = true, content = content)
    }
}
