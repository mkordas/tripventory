package io.tripventory.compose

import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.serialization.builtins.ListSerializer

/** Warm the account cache even if Trips hasn't been opened. A later screen save wins. */
internal suspend fun refreshOfflineRoadTrips(
    cache: OfflineReadCache,
    status: OfflineCopyStatus,
    load: suspend () -> List<RoadTripDto>,
) {
    val revision = status.roadTripRevision
    val trips = cancellableRunCatching { load() }.getOrNull() ?: return
    if (revision == status.roadTripRevision) {
        cache.save(OfflineReadCache.KEY_ROAD_TRIPS, ListSerializer(RoadTripDto.serializer()), trips)
    }
}

/** Startup already flushes once. Retry only while there is a sendable trip in this account. */
internal suspend fun retryOfflineTrips(
    outbox: OfflineOutbox,
    refreshPending: suspend () -> Unit,
    sync: suspend () -> Unit,
) {
    outbox.tripRevisions.collectLatest { revision ->
        if (revision > 0) refreshPending()
        var wait = if (revision == 0L) 5_000L else 0L
        while (outbox.hasReadyTrip()) {
            delay(wait)
            if (!outbox.hasReadyTrip()) break
            sync()
            wait = (wait * 2).coerceIn(5_000L, 60_000L)
        }
    }
}
