package io.tripventory.compose

import io.tripventory.shared.api.CreateVisitRequestDto
import io.tripventory.shared.api.VisitEpisodeDto
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.PendingMutation
import io.tripventory.shared.offline.MutationState
import io.tripventory.shared.offline.isAutomaticVisitMutation
import io.tripventory.shared.offline.MutationStream
import io.tripventory.shared.offline.streamOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlin.time.Clock

internal fun allowsManualVisit(type: String) = type == "CITY" || type == "ATTRACTION" || type == "TERRITORIAL_UNIT"

internal fun isOfflineFallbackError(error: Throwable): Boolean =
    isRetryableForOffline(error) &&
        error !is kotlinx.serialization.SerializationException &&
        error !is UnsupportedOperationException

internal sealed interface ManualVisitResult {
    data class Saved(val visit: VisitEpisodeDto) : ManualVisitResult
    data object Queued : ManualVisitResult
    data object StorageFailed : ManualVisitResult
    data class Rejected(val error: Exception) : ManualVisitResult
}

internal suspend fun saveManualVisit(
    request: CreateVisitRequestDto,
    outbox: OfflineOutbox,
    queueOnly: Boolean = false,
    create: suspend (CreateVisitRequestDto) -> VisitEpisodeDto,
): ManualVisitResult {
    if (!queueOnly) {
        try {
            return ManualVisitResult.Saved(create(request))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (!isOfflineFallbackError(error)) {
                return ManualVisitResult.Rejected(error)
            }
        }
    }
    return cancellableRunCatching {
        outbox.enqueue(
            mutationType = "VISIT_CREATE",
            payloadJson = Json.encodeToString(VisitCreateOfflinePayload(request)),
            createdAtEpochMillis = Clock.System.now().toEpochMilliseconds(),
        )
    }.fold({ ManualVisitResult.Queued }, { ManualVisitResult.StorageFailed })
}

internal fun PendingMutation.isPendingManualVisit() =
    mutationType == "VISIT_CREATE" && state == MutationState.PENDING && !isAutomaticVisitMutation(this)

private fun List<PendingMutation>.hasSendableVisit(): Boolean {
    for (mutation in this) {
        if (mutation.isPendingManualVisit()) return true
        if (mutation.state == MutationState.CONFLICT && streamOf(mutation) == MutationStream.TIMELINE) return false
    }
    return false
}

internal suspend fun retryManualVisits(
    pending: StateFlow<List<PendingMutation>>,
    sync: suspend () -> Unit,
) {
    while (true) {
        pending.first { it.hasSendableVisit() }
        var pause = 5_000L
        while (true) {
            delay(pause)
            if (!pending.value.hasSendableVisit()) break
            sync()
            pause = (pause * 2).coerceAtMost(60_000L)
        }
    }
}
