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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.domain.TravelMode
import io.tripventory.shared.offline.MutationState
import io.tripventory.shared.offline.QueuedPastTrip
import io.tripventory.shared.offline.QueuedPastTrips
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue

/** A past trip saved on this device that has not synced yet: "waiting to sync", or the reason the server refused it. */
@Composable
internal fun RoadTripQueuedRow(
    item: QueuedPastTrip,
    strings: UiStrings,
    previousName: String?,
    placeCatalogue: PlaceOfflineCatalogue? = null,
    onDiscard: () -> Unit,
) {
    val trip = item.trip
    val stopLabel by produceState<String?>(null, trip.title, previousName, trip.cityStops, placeCatalogue, strings.language.code) {
        if (trip.title != null || previousName != null || trip.cityStops.isEmpty()) {
            value = null
            return@produceState
        }
        val catalogue = placeCatalogue?.takeIf { it.isAvailable() } ?: run {
            value = null
            return@produceState
        }
        val ids = trip.cityStops.map { it.geoEntityId }.toSet()
        val names = cancellableRunCatching { catalogue.findByIds(ids).associate { it.geoEntityId to it.name } }
            .getOrDefault(emptyMap())
        value = trip.cityStops.mapNotNull { names[it.geoEntityId] }.joinToString(" → ").ifBlank { null }
    }
    val name = trip.title ?: previousName ?: stopLabel ?: strings.text(UiTextWorld.ROAD_QUEUED_UNTITLED)
    val dates = listOfNotNull(trip.startsOn?.let { "$it${trip.startTime?.let { t -> " $t" }.orEmpty()}" }, trip.endsOn?.let { "$it${trip.endTime?.let { t -> " $t" }.orEmpty()}" })
        .joinToString(" – ").ifBlank { strings.text(UiTextWorld.ROAD_UNDATED) }
    val meta = listOf(localizedTravelMode(strings, TravelMode.fromApi(trip.travelMode)), dates, strings.text(UiTextWorld.ROAD_QUEUED_PLACES, trip.cityStops.size)).joinToString(" · ")
    val conflict = item.state == MutationState.CONFLICT
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, if (conflict) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().testTag("road-trip-queued-${item.clientMutationId}")
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    if (conflict) {
                        offlineConflictDetailMessage(item.conflictMessage, strings.text(UiTextWorld.ROAD_QUEUED_CONFLICT))
                    } else {
                        strings.text(UiTextWorld.ROAD_QUEUED_WAITING)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (conflict) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("road-trip-queued-status")
                )
            }
            TextButton(onClick = onDiscard, modifier = Modifier.testTag("road-trip-queued-discard")) { Text(strings.text(UiTextWorld.ROAD_QUEUED_DISCARD)) }
        }
    }
}
