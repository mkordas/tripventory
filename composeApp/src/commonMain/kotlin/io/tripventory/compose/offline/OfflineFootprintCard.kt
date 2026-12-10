package io.tripventory.compose.offline

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.shared.api.OverviewStatsDto
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.api.VisitEpisodeDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.offline.LocalFootprintBaseBuilder
import io.tripventory.shared.offline.LocalFootprintSources
import io.tripventory.shared.offline.OfflineFootprintDelta
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import kotlinx.serialization.builtins.ListSerializer

/**
 * What the edits waiting to sync would add to the all-time Footprint and `TP`, computed on this device from the offline
 * caches (Tier B, read-time). Hidden when nothing is pending or the all-time figures were never cached.
 */
@Composable
internal fun OfflineFootprintHost(
    stats: OverviewStatsDto?,
    placeCatalogue: PlaceOfflineCatalogue?,
    readCache: OfflineReadCache,
    outbox: OfflineOutbox,
    refreshKey: Any?,
) {
    var delta by remember { mutableStateOf<OfflineFootprintDelta?>(null) }
    LaunchedEffect(stats, placeCatalogue, refreshKey) {
        val pending = outbox.pending()
        if (stats == null || pending.isEmpty()) { delta = null; return@LaunchedEffect }
        val places = runCatching { placeCatalogue?.all().orEmpty() }.getOrDefault(emptyList())
        val cachedVisits = readCache.load(OfflineReadCache.KEY_VISIT_TIMELINE, ListSerializer(VisitTimelineEntryDto.serializer()))
            ?: readCache.load(OfflineReadCache.KEY_VISITS, ListSerializer(VisitEpisodeDto.serializer()))?.map {
                VisitTimelineEntryDto("visit:${it.id}", "VISIT", it.activityId, it.geoEntityId, it.placeName, it.startsOn, it.endsOn, it.precision, it.source, "USER_RECORDED")
            }
        val cachedTrips = readCache.load(OfflineReadCache.KEY_ROAD_TRIPS, ListSerializer(RoadTripDto.serializer()))
        // A cache that was never filled is unknown, not empty: the TP gain is then withheld instead of guessed (Tier E).
        val tpKnown = cachedVisits != null && cachedTrips != null && places.isNotEmpty()
        val visits = cachedVisits.orEmpty()
        val trips = cachedTrips.orEmpty()
        val base = LocalFootprintBaseBuilder.build(
            LocalFootprintSources(places, visits, trips, stats.countries.mapNotNull { it.geoEntityId })
        )
        delta = LocalFootprintBaseBuilder.delta(base, pending, tpKnown)
    }
    delta?.takeUnless { it.isEmpty }?.let { OfflineFootprintCard(it) }
}

@Composable
internal fun OfflineFootprintCard(delta: OfflineFootprintDelta, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    Card(modifier.fillMaxWidth().testTag("overview-offline-footprint")) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(strings.text(UiTextOffline.FOOTPRINT_TITLE), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            if (delta.newCountries > 0) Text(strings.text(UiTextOffline.FOOTPRINT_COUNTRIES, delta.newCountries), modifier = Modifier.testTag("offline-footprint-countries"))
            if ((delta.tpGain ?: 0) > 0) Text(strings.text(UiTextOffline.FOOTPRINT_TP, delta.tpGain ?: 0), modifier = Modifier.testTag("offline-footprint-tp"))
            if (delta.pendingEdits > 0) Text(strings.text(UiTextOffline.FOOTPRINT_PENDING, delta.pendingEdits), style = MaterialTheme.typography.labelMedium, modifier = Modifier.testTag("offline-footprint-pending"))
            if (delta.heldBackEdits > 0) Text(strings.text(UiTextOffline.FOOTPRINT_HELD, delta.heldBackEdits), style = MaterialTheme.typography.labelSmall)
        }
    }
}
