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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlin.time.Clock

internal fun allowsManualVisit(type: String) = type == "CITY" || type == "ATTRACTION" || type == "TERRITORIAL_UNIT"

// Ktor's Wasm commonFetch wraps a rejected browser fetch in this exact plain Error.
// Keep the original error/cause, and do not classify arbitrary programming errors by message.
private class ManualVisitReadTransportFailure(cause: Error) : Exception("Fail to fetch", cause)

internal suspend fun <T> readManualVisitTransport(block: suspend () -> T): T = try {
    block()
} catch (error: Error) {
    if (error::class != Error::class || error.message != "Fail to fetch" || error.cause == null) throw error
    throw ManualVisitReadTransportFailure(error)
}

/** The manual READ boundary catches ordinary exceptions, not unrelated fatal errors or cancellation. */
internal suspend fun <T> readManualVisitCatching(block: suspend () -> T): Result<T> = try {
    Result.success(readManualVisitTransport(block))
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: Exception) {
    Result.failure(error)
}

internal fun isOfflineFallbackError(error: Throwable): Boolean =
    error is ManualVisitReadTransportFailure || isRetryableForOfflineRead(error)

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
    isDisconnected: () -> Boolean = { OfflineMode.disconnected.value },
    create: suspend (CreateVisitRequestDto, String) -> VisitEpisodeDto,
): ManualVisitResult {
    val operation = cancellableRunCatching {
        outbox.prepareManualVisit(Json.encodeToString(VisitCreateOfflinePayload(request)),
            operationId, Clock.System.now().toEpochMilliseconds())
    }.getOrElse { return ManualVisitResult.StorageFailed }
    if (operation.state == MutationState.CONFLICT) return ManualVisitResult.Rejected(IllegalStateException("Visit requires conflict resolution"))
    if (queueOnly || isDisconnected()) return ManualVisitResult.Queued
    val claimed = cancellableRunCatching { outbox.tryBeginSend(operation) }
        .getOrElse { return ManualVisitResult.Queued }
    if (!claimed) return ManualVisitResult.Queued
    try {
        currentCoroutineContext().ensureActive()
        val exactRequest = Json.decodeFromString<VisitCreateOfflinePayload>(operation.payloadJson).visit
        // Both durable preparation and the shared send claim may suspend. A known
        // disconnect must leave this exact immutable intent queued, never call POST.
        if (isDisconnected()) return ManualVisitResult.Queued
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
