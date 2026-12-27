package io.tripventory.compose

import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest

/** Warm the account cache even if Trips hasn't been opened. A later screen save wins. */
internal suspend fun refreshOfflineRoadTrips(
    cache: OfflineReadCache,
    status: OfflineCopyStatus,
    load: suspend () -> List<RoadTripDto>,
) {
    val revision = status.roadTripRevision
    val key = OfflineReadCache.KEY_ROAD_TRIPS
    val attempt = cache.beginPrivateRead(key)
    val result = cancellableRunCatching { load() }
    kotlinx.coroutines.currentCoroutineContext().ensureActive()
    if (revision != status.roadTripRevision || !cache.currentPrivateRead(key, attempt)) return
    val trips = result.getOrNull()
    if (trips != null) cache.grantRoadTrips(attempt, trips)
    else if (isAuthoritativeDenial(result.exceptionOrNull())) cache.resolvePrivateRead(key, attempt, false, listOf(key))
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
