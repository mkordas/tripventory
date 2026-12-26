package io.tripventory.shared.offline

import io.tripventory.shared.api.WantAction
import io.tripventory.shared.api.WantUndoContextDto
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
    "COUNTRY_MEMORY",
    "COUNTRY_MANUAL_MARKING",
    "TRIP_HISTORICAL_UPSERT",
    "VISIT_UPDATE",
    "ACTIVITY_SOFT_DELETE",
    "ACTIVITY_RESTORE",
    "COLLECTION_MEMBER_TOGGLE",
    "WANT_MUTATE",
    AUTO_VISIT_CONSENT_MUTATION,
)

/** Registers, narrows or revokes the consent epoch that automatic receipts refer to (`docs/api/AUTO_VISITS.md`). */
const val AUTO_VISIT_CONSENT_MUTATION = "AUTO_VISIT_CONSENT_UPSERT"

private const val AUTOMATIC_VISIT_SOURCE = "GPS_AUTOMATIC"

/**
 * A causal FIFO stream: mutations inside one stream are applied strictly in order, while a conflict or
 * failure in one stream never blocks another. Streams: `TIMELINE`, `TRIP_TRACK:<tripId>`, `ENTITY:<geoEntityId>`, `PREFS`,
 * `AUTO_VISIT` (consent epochs and the automatic receipts that depend on them).
 */
@JvmInline
value class MutationStream(val key: String) {
    companion object {
        val TIMELINE = MutationStream("TIMELINE")
        val PREFS = MutationStream("PREFS")
        val AUTO_VISIT = MutationStream("AUTO_VISIT")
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
 * are per trip; visit edits, collection toggles, and Want intents are per entity. An unreadable payload falls back
 * to `TIMELINE` (the strictest ordering), never to an unordered stream.
 */
fun streamOf(mutation: PendingMutation): MutationStream {
    val payload = runCatching { streamJson.parseToJsonElement(mutation.payloadJson).jsonObject }.getOrNull()
        ?: return MutationStream.TIMELINE
    return when (mutation.mutationType) {
        "COUNTRY_PREFERENCES_UPDATE", "COUNTRY_MANUAL_MARKING", "COUNTRY_MEMORY" -> MutationStream.PREFS
        AUTO_VISIT_CONSENT_MUTATION -> MutationStream.AUTO_VISIT
        "VISIT_CREATE" -> if (payload.text("visit", "source") == AUTOMATIC_VISIT_SOURCE) MutationStream.AUTO_VISIT else MutationStream.TIMELINE
        "ROAD_TRIP_TRACK_APPEND" -> payload.text("roadTripTrackAppend", "tripId")?.let(MutationStream::tripTrack) ?: MutationStream.TIMELINE
        "VISIT_UPDATE" -> payload.text("visitUpdate", "geoEntityId")?.let(MutationStream::entity) ?: MutationStream.TIMELINE
        "COLLECTION_MEMBER_TOGGLE" -> payload.text("collectionMember", "geoEntityId")?.let(MutationStream::entity) ?: MutationStream.TIMELINE
        "WANT_MUTATE" -> payload.text("wantMutation", "geoEntityId")?.let(MutationStream::entity) ?: MutationStream.TIMELINE
        else -> MutationStream.TIMELINE
    }
}

/** Consent epochs and automatic receipts: queued by the device, never an edit the user typed or can correct. */
fun isAutomaticVisitMutation(mutation: PendingMutation): Boolean = streamOf(mutation) == MutationStream.AUTO_VISIT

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
    val expectedRowVersion: Long? = null,
)

@Serializable
data class TripCityStopPayload(
    val geoEntityId: String,
    val arrivalOn: String? = null,
    val departureOn: String? = null,
    val note: String? = null,
    val transit: Boolean = false,
    val stopId: String? = null,
    val visitTargetId: String? = null,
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

/** Optional [geoEntityId]/[evidenceId] let the local Explore overlay match removed evidence without guessing. */
@Serializable
data class ActivitySoftDeletePayload(
    val activityId: String,
    val geoEntityId: String? = null,
    val evidenceId: String? = null,
)

/** Restores a soft-deleted activity from 30-day Trash (`ACTIVITY_RESTORE`). */
@Serializable
data class ActivityRestorePayload(
    val activityId: String,
    val geoEntityId: String? = null,
    val evidenceId: String? = null,
)

/** Idempotent set (not a blind flip): replaying a retried mutation can never undo itself. */
@Serializable
data class CollectionMemberTogglePayload(val collectionId: String, val geoEntityId: String, val member: Boolean)

/**
 * Revisioned private Want intent operation (`EXPLORE_ARCHITECTURE.md#want`, TV-807).
 *
 * [dependsOnMutationId] links a chained offline Want edit to a still-pending predecessor on the same place
 * so its [expectedIntentRevision] advances atomically once the predecessor applies.
 */
@Serializable
data class WantMutationPayload(
    val geoEntityId: String,
    val expectedIntentRevision: String,
    val action: WantAction,
    val episodeId: String? = null,
    val evidenceId: String? = null,
    val clientOccurredAt: String? = null,
    val dependsOnMutationId: String? = null,
    /** Canonical predecessor and created episode from the original operation's server receipt. Local only. */
    val undoContext: WantUndoContextDto? = null,
)

@Serializable
data class WantMutationEnvelope(val wantMutation: WantMutationPayload)
