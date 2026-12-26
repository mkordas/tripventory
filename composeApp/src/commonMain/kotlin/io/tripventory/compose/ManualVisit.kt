package io.tripventory.compose

import io.tripventory.shared.api.CreateVisitRequestDto
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.EntityRefDto
import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.api.VisitEpisodeDto
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.PendingMutation
import io.tripventory.shared.offline.MutationState
import io.tripventory.shared.offline.isAutomaticVisitMutation
import io.tripventory.shared.offline.MutationStream
import io.tripventory.shared.offline.streamOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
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

/**
 * Snapshot parentCountryIds are the same sovereign, dependent or de facto
 * identities used for server-side selection, not the user’s counting preferences.
 * Do not infer identity from the comma-joined display name or from ISO codes alone.
 * Null means the required side choices cannot yet be verified on this device.
 */
internal fun offlineManualCountrySides(
    place: PlaceSnapshotEntryDto?,
    countries: List<CountryItemDto>,
): List<EntityRefDto>? {
    if (place == null || place.entityType != "ATTRACTION") return null
    val ids = place.parentCountryIds.distinct()
    val iso3 = place.explore?.countryIso3s.orEmpty().distinct()
    if (ids.isEmpty() || iso3.isEmpty() || ids.size != iso3.size) return null
    val matched = ids.map { id ->
        countries.singleOrNull { it.geoEntityId == id && it.name.isNotBlank() && it.isoAlpha3 in iso3 } ?: return null
    }
    if (matched.map { it.isoAlpha3 }.toSet() != iso3.toSet()) return null
    if (matched.size == 1) return emptyList()
    return matched.map { EntityRefDto(it.geoEntityId, "TERRITORIAL_UNIT", it.name) }.sortedBy { it.name }
}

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
    operationId: String = outbox.newClientMutationId(),
    create: suspend (CreateVisitRequestDto, String) -> VisitEpisodeDto,
): ManualVisitResult {
    val operation = cancellableRunCatching {
        outbox.prepareManualVisit(Json.encodeToString(VisitCreateOfflinePayload(request)),
            operationId, Clock.System.now().toEpochMilliseconds())
    }.getOrElse { return ManualVisitResult.StorageFailed }
    if (operation.state == MutationState.CONFLICT) return ManualVisitResult.Rejected(IllegalStateException("Visit requires conflict resolution"))
    if (queueOnly) return ManualVisitResult.Queued
    val claimed = cancellableRunCatching { outbox.tryBeginSend(operation.clientMutationId) }
        .getOrElse { return ManualVisitResult.Queued }
    if (!claimed) return ManualVisitResult.Queued
    try {
        val exactRequest = Json.decodeFromString<VisitCreateOfflinePayload>(operation.payloadJson).visit
        val receipt = create(exactRequest, operation.clientMutationId)
        // If a server reply is lost or local acknowledgement fails, the same immutable intent remains for replay.
        try { outbox.remove(operation.clientMutationId) } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { return ManualVisitResult.Queued }
        return ManualVisitResult.Saved(receipt)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        if (error is ApiCallException && error.statusCode != 401 && !isRetryableForOffline(error) ||
            error is UnsupportedOperationException || error is IllegalArgumentException || error is IllegalStateException ||
            error is kotlinx.serialization.SerializationException) {
            if (cancellableRunCatching { outbox.markConflict(operation.clientMutationId, "Visit requires review") }.isFailure) {
                return ManualVisitResult.Queued
            }
            return ManualVisitResult.Rejected(error)
        }
        return ManualVisitResult.Queued
    } finally {
        withContext(NonCancellable) { outbox.endSend(operation.clientMutationId) }
    }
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
            // A transient storage or refresh failure must not permanently stop this worker.
            cancellableRunCatching { sync() }
            pause = (pause * 2).coerceAtMost(60_000L)
        }
    }
}
