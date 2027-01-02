package io.tripventory.compose

import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collectLatest

/** Warm the account cache even if Trips hasn't been opened. A later screen save wins. */
internal suspend fun refreshOfflineRoadTrips(
    cache: OfflineReadCache,
    status: OfflineCopyStatus,
    ownerCurrent: () -> Boolean = { true },
    load: suspend () -> List<RoadTripDto>?,
) {
    if (!ownerCurrent()) return
    val revision = status.roadTripRevision
    val key = OfflineReadCache.KEY_ROAD_TRIPS
    val epoch = cache.privateReadRevocations.value.accountEpoch
    val attempt = cache.beginPrivateRead(key)
    val result = cancellableRunCatching { load() }
    if (isAuthoritativeDenial(result.exceptionOrNull())) {
        withContext(NonCancellable) {
            if (ownerCurrent() && revision == status.roadTripRevision &&
                epoch == cache.privateReadRevocations.value.accountEpoch && cache.currentPrivateRead(key, attempt))
                cache.resolvePrivateRead(key, attempt, false, listOf(key))
        }
        return
    }
    kotlinx.coroutines.currentCoroutineContext().ensureActive()
    if (!ownerCurrent() || revision != status.roadTripRevision ||
        epoch != cache.privateReadRevocations.value.accountEpoch || !cache.currentPrivateRead(key, attempt)) return
    val trips = result.getOrNull()
    if (trips != null) cache.grantRoadTrips(attempt, trips, ownerCurrent)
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
