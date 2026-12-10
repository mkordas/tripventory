package io.tripventory.shared.offline

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Wire shape of a queued past trip (`{"tripHistoricalUpsert": {...}}`), the same envelope the sync endpoint reads. */
@Serializable
data class TripHistoricalUpsertOfflinePayload(val tripHistoricalUpsert: TripHistoricalUpsertPayload)

/** A past trip created while offline that has not reached the server yet. */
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

    fun encode(trip: TripHistoricalUpsertPayload): String =
        json.encodeToString(TripHistoricalUpsertOfflinePayload.serializer(), TripHistoricalUpsertOfflinePayload(trip))

    /** New trips only (`tripId == null`), oldest first; unreadable items are skipped, never deleted. */
    fun list(pending: List<PendingMutation>): List<QueuedPastTrip> = pending
        .filter { it.mutationType == MUTATION_TYPE }
        .mapNotNull { m ->
            val trip = runCatching {
                json.decodeFromString(TripHistoricalUpsertOfflinePayload.serializer(), m.payloadJson).tripHistoricalUpsert
            }.getOrNull() ?: return@mapNotNull null
            if (trip.tripId != null) null
            else QueuedPastTrip(m.clientMutationId, trip, m.state, m.conflictMessage, m.createdAtEpochMillis)
        }
        .sortedBy { it.createdAtEpochMillis }
}
