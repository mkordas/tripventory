package io.tripventory.shared.offline

import kotlin.jvm.JvmInline
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Every mutation type the outbox accepts offline (the backend `SyncMutationService` accepts the same set). */
val OFFLINE_MUTATION_TYPES: Set<String> = setOf(
    "FLIGHT_SELECT",
    "FLIGHT_MANUAL_CREATE",
    "FLIGHT_MANUAL_CORRECTION",
    "VISIT_CREATE",
    "ROAD_TRIP_TRACK_APPEND",
    "COUNTRY_PREFERENCES_UPDATE",
    "TRIP_HISTORICAL_UPSERT",
    "VISIT_UPDATE",
    "ACTIVITY_SOFT_DELETE",
    "COLLECTION_MEMBER_TOGGLE",
)

/**
 * A causal FIFO stream: mutations inside one stream are applied strictly in order, while a conflict or
 * failure in one stream never blocks another. Streams: `TIMELINE`, `TRIP_TRACK:<tripId>`, `ENTITY:<geoEntityId>`, `PREFS`.
 */
@JvmInline
value class MutationStream(val key: String) {
    companion object {
        val TIMELINE = MutationStream("TIMELINE")
        val PREFS = MutationStream("PREFS")
        fun tripTrack(tripId: String) = MutationStream("TRIP_TRACK:$tripId")
        fun entity(geoEntityId: String) = MutationStream("ENTITY:$geoEntityId")
    }
}

private val streamJson = Json { ignoreUnknownKeys = true }

private fun JsonObject.text(vararg path: String): String? {
    var node: JsonObject = this
    for ((index, key) in path.withIndex()) {
        val value = node[key] ?: return null
        if (index == path.lastIndex) return runCatching { value.jsonPrimitive.contentOrNull }.getOrNull()?.takeIf(String::isNotBlank)
        node = runCatching { value.jsonObject }.getOrNull() ?: return null
    }
    return null
}

/**
 * Stream of [mutation]. Anything that touches the dated timeline (overlap checks) shares `TIMELINE`; GPS appends
 * are per trip; visit edits and collection toggles are per entity. An unreadable payload falls back to `TIMELINE`
 * (the strictest ordering), never to an unordered stream.
 */
fun streamOf(mutation: PendingMutation): MutationStream {
    val payload = runCatching { streamJson.parseToJsonElement(mutation.payloadJson).jsonObject }.getOrNull()
        ?: return MutationStream.TIMELINE
    return when (mutation.mutationType) {
        "COUNTRY_PREFERENCES_UPDATE" -> MutationStream.PREFS
        "ROAD_TRIP_TRACK_APPEND" -> payload.text("roadTripTrackAppend", "tripId")?.let(MutationStream::tripTrack) ?: MutationStream.TIMELINE
        "VISIT_UPDATE" -> payload.text("visitUpdate", "geoEntityId")?.let(MutationStream::entity) ?: MutationStream.TIMELINE
        "COLLECTION_MEMBER_TOGGLE" -> payload.text("collectionMember", "geoEntityId")?.let(MutationStream::entity) ?: MutationStream.TIMELINE
        else -> MutationStream.TIMELINE
    }
}

/** `PUT`-style historical road trip: [tripId] null creates, otherwise replaces the trip's editable fields. */
@Serializable
data class TripHistoricalUpsertPayload(
    val tripId: String? = null,
    val title: String? = null,
    val startsOn: String? = null,
    val endsOn: String? = null,
    val startTime: String? = null,
    val endTime: String? = null,
    val timeZoneId: String? = null,
    val travelMode: String = "CAR",
    val notes: String? = null,
    val cityStops: List<TripCityStopPayload> = emptyList(),
)

@Serializable
data class TripCityStopPayload(
    val geoEntityId: String,
    val arrivalOn: String? = null,
    val departureOn: String? = null,
    val note: String? = null,
    val transit: Boolean = false,
)

/** [geoEntityId] only orders the mutation inside its `ENTITY` stream; the server edits [visitId]. */
@Serializable
data class VisitUpdatePayload(
    val visitId: String,
    val geoEntityId: String,
    val rowVersion: Long,
    val precision: String,
    val startsOn: String? = null,
    val endsOn: String? = null,
    val notes: String? = null,
)

@Serializable
data class ActivitySoftDeletePayload(val activityId: String)

/** Idempotent set (not a blind flip): replaying a retried mutation can never undo itself. */
@Serializable
data class CollectionMemberTogglePayload(val collectionId: String, val geoEntityId: String, val member: Boolean)
