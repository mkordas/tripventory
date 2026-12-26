package io.tripventory.shared.offline

import io.tripventory.shared.api.HistoricalRoadTripRequestDto
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Wire shape of a queued past trip (`{"tripHistoricalUpsert": {...}}`), the same envelope the sync endpoint reads. */
@Serializable
data class TripHistoricalUpsertOfflinePayload(val tripHistoricalUpsert: TripHistoricalUpsertPayload)

/** A past trip created or edited while offline that has not reached the server yet. */
data class QueuedPastTrip(
    val clientMutationId: String,
    val trip: TripHistoricalUpsertPayload,
    val state: MutationState,
    val conflictMessage: String?,
    val createdAtEpochMillis: Long,
)

object QueuedPastTrips {
    const val MUTATION_TYPE = "TRIP_HISTORICAL_UPSERT"
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    /**
     * Builds the payload for a past-trip form. Times are sent only as typed and the zone only when a time exists,
     * so nothing is invented (no `12:00`); blank values become null.
     */
    fun payload(
        title: String?, startsOn: String?, endsOn: String?, startTime: String?, endTime: String?, timeZoneId: String?,
        travelMode: String, cityStops: List<TripCityStopPayload>,
    ): TripHistoricalUpsertPayload {
        val hasTimes = !startTime.isNullOrBlank() || !endTime.isNullOrBlank()
        return TripHistoricalUpsertPayload(
            title = title?.trim()?.ifEmpty { null },
            startsOn = startsOn?.ifBlank { null },
            endsOn = endsOn?.ifBlank { null },
            startTime = startTime?.ifBlank { null },
            endTime = endTime?.ifBlank { null },
            timeZoneId = timeZoneId?.takeIf { hasTimes && it.isNotBlank() },
            travelMode = travelMode,
            cityStops = cityStops,
        )
    }

    fun fromRequest(tripId: String?, request: HistoricalRoadTripRequestDto): TripHistoricalUpsertPayload = with(request) {
        payload(title, startsOn, endsOn, startTime, endTime, timeZoneId, travelMode, cityStops.map {
            TripCityStopPayload(it.geoEntityId, it.arrivalOn, it.departureOn, it.note, it.transit, it.stopId, it.visitTargetId)
        }).copy(tripId = tripId, notes = notes, expectedRowVersion = expectedRowVersion)
    }

    fun encode(trip: TripHistoricalUpsertPayload): String =
        json.encodeToString(TripHistoricalUpsertOfflinePayload.serializer(), TripHistoricalUpsertOfflinePayload(trip))

    /** Creates and edits, oldest first; unreadable items are skipped, never deleted. */
    fun list(pending: List<PendingMutation>): List<QueuedPastTrip> = pending
        .filter { it.mutationType == MUTATION_TYPE }
        .mapNotNull { m ->
            val trip = runCatching {
                json.decodeFromString(TripHistoricalUpsertOfflinePayload.serializer(), m.payloadJson).tripHistoricalUpsert
            }.getOrNull() ?: return@mapNotNull null
            QueuedPastTrip(m.clientMutationId, trip, m.state, m.conflictMessage, m.createdAtEpochMillis)
        }
        .sortedBy { it.createdAtEpochMillis }
}

/**
 * Autosaves are durable immediately, but the timeline must not send a mutable payload.
 * Only fresh UUIDs can be held. A process restart releases all holds, so a crash leaves
 * the last durable snapshot ready for replay with its original idempotency key.
 */
class OfflineTripDraft(private val outbox: OfflineOutbox) {
    val id = outbox.newClientMutationId()
    private var closed = false

    suspend fun save(payload: TripHistoricalUpsertPayload, now: Long): String {
        check(!closed)
        editing.update { it + id }
        outbox.upsertPending(id, QueuedPastTrips.MUTATION_TYPE, QueuedPastTrips.encode(payload), now)
        return id
    }

    fun close() {
        closed = true
        if (isEditing(id)) {
            editing.update { it - id }
            outbox.tripChanged()
        }
    }

    companion object {
        private val editing = MutableStateFlow(emptySet<String>())
        internal fun isEditing(id: String) = id in editing.value
    }
}
