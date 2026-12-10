package io.tripventory.shared.offline

import io.tripventory.shared.api.ManualFlightDto
import io.tripventory.shared.api.ManualFlightMomentDto
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** The three Conflict Drawer actions: *Edit Times* (user supplies a reviewed payload), *Save Date-Only*, *Discard*. */
enum class ConflictChoice { EDIT_TIMES, SAVE_DATE_ONLY, DISCARD }

/**
 * Pure rules behind the Conflict Drawer. Times are never invented: *Save Date-Only* only drops clock times
 * (`occupied_* = NULL` on the server) and keeps the dates the user typed.
 */
object ConflictResolution {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }
    private val flightPayload = "manualFlight"
    private val tripPayload = "tripHistoricalUpsert"

    /** Which choices the drawer offers for [mutation]; *Discard* is always available. */
    fun choices(mutation: PendingMutation): List<ConflictChoice> {
        if (mutation.state != MutationState.CONFLICT) return emptyList()
        return buildList {
            if (hasTimes(mutation)) add(ConflictChoice.EDIT_TIMES)
            if (dateOnlyPayload(mutation) != null) add(ConflictChoice.SAVE_DATE_ONLY)
            add(ConflictChoice.DISCARD)
        }
    }

    private fun hasTimes(mutation: PendingMutation): Boolean = when (mutation.mutationType) {
        "FLIGHT_MANUAL_CREATE" -> manualFlight(mutation)?.timePrecision != "DATE_ONLY"
        "TRIP_HISTORICAL_UPSERT" -> trip(mutation)?.let { it.startTime != null || it.endTime != null } == true
        else -> false
    }

    /** The payload that keeps the dates and drops the times, or null when the mutation has no time to drop. */
    fun dateOnlyPayload(mutation: PendingMutation): String? = when (mutation.mutationType) {
        "FLIGHT_MANUAL_CREATE" -> manualFlight(mutation)?.takeIf { it.timePrecision != "DATE_ONLY" && it.status.uppercase() == "COMPLETED" }?.let {
            val dateOnly = it.copy(
                flightNumber = it.flightNumber?.takeIf(String::isNotBlank),
                departure = ManualFlightMomentDto(it.departure.localDateTime.take(10)),
                arrival = ManualFlightMomentDto(it.arrival.localDateTime.take(10)),
                timePrecision = "DATE_ONLY"
            )
            val root = json.parseToJsonElement(mutation.payloadJson).jsonObject
            json.encodeToString(JsonObject.serializer(), JsonObject(root + (flightPayload to json.encodeToJsonElement(ManualFlightDto.serializer(), dateOnly))))
        }
        "TRIP_HISTORICAL_UPSERT" -> trip(mutation)?.takeIf { it.startTime != null || it.endTime != null }?.let {
            val dateOnly = it.copy(startTime = null, endTime = null, timeZoneId = null)
            val root = json.parseToJsonElement(mutation.payloadJson).jsonObject
            json.encodeToString(JsonObject.serializer(), JsonObject(root + (tripPayload to json.encodeToJsonElement(TripHistoricalUpsertPayload.serializer(), dateOnly))))
        }
        else -> null
    }

    /** Applies *Save Date-Only* or *Discard*; *Edit Times* goes through [OfflineOutbox.resolveConflict] with the user's reviewed payload. */
    suspend fun apply(outbox: OfflineOutbox, mutation: PendingMutation, choice: ConflictChoice) {
        require(choice in choices(mutation)) { "$choice is not available for ${mutation.mutationType}" }
        when (choice) {
            ConflictChoice.DISCARD -> outbox.discard(mutation.clientMutationId)
            ConflictChoice.SAVE_DATE_ONLY -> outbox.resolveConflict(mutation.clientMutationId, requireNotNull(dateOnlyPayload(mutation)), mutation.baseVersion)
            ConflictChoice.EDIT_TIMES -> error("Edit Times needs a reviewed payload: call OfflineOutbox.resolveConflict")
        }
    }

    private fun manualFlight(m: PendingMutation): ManualFlightDto? = runCatching {
        json.decodeFromJsonElement(ManualFlightDto.serializer(), json.parseToJsonElement(m.payloadJson).jsonObject.getValue(flightPayload))
    }.getOrNull()

    private fun trip(m: PendingMutation): TripHistoricalUpsertPayload? = runCatching {
        json.decodeFromJsonElement(TripHistoricalUpsertPayload.serializer(), json.parseToJsonElement(m.payloadJson).jsonObject.getValue(tripPayload))
    }.getOrNull()
}
