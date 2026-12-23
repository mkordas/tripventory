package io.tripventory.shared.offline

import io.tripventory.shared.api.ManualFlightDto
import io.tripventory.shared.api.ManualFlightMomentDto
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** The three Conflict Drawer actions: *Edit Times* (user supplies a reviewed payload), *Save Date-Only*, *Discard*. */
enum class ConflictChoice { EDIT_TIMES, SAVE_DATE_ONLY, DISCARD }

/**
 * What the *Edit Times* editor shows, taken from the conflicted payload. [startLocal]/[endLocal] are `YYYY-MM-DDTHH:mm`
 * (a road trip may carry a bare `YYYY-MM-DD` when that end has no time); offsets are optional (`+02:00`, empty = none).
 * [zoneId] is the IANA zone of a road trip (flights carry per-airport offsets instead).
 */
data class ConflictTimesDraft(
    val isFlight: Boolean,
    val startLocal: String,
    val startOffset: String = "",
    val endLocal: String,
    val endOffset: String = "",
    val zoneId: String = "",
)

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

    /** The values *Edit Times* starts from; null when the mutation has no editable times. */
    fun timesDraft(mutation: PendingMutation): ConflictTimesDraft? = when (mutation.mutationType) {
        "FLIGHT_MANUAL_CREATE" -> manualFlight(mutation)?.takeIf { it.timePrecision == "EXACT_INSTANT" }?.let { flight ->
            val dep = flight.departure ?: return@let null
            val arr = flight.arrival ?: return@let null
            ConflictTimesDraft(true, dep.localDateTime, dep.utcOffset.orEmpty(), arr.localDateTime, arr.utcOffset.orEmpty())
        }
        "TRIP_HISTORICAL_UPSERT" -> trip(mutation)?.takeIf { it.startTime != null || it.endTime != null }?.let {
            ConflictTimesDraft(
                false,
                listOfNotNull(it.startsOn, it.startTime).joinToString("T"), "",
                listOfNotNull(it.endsOn ?: it.startsOn, it.endTime).joinToString("T"), "",
                it.timeZoneId.orEmpty()
            )
        }
        else -> null
    }

    /**
     * The reviewed payload for *Edit Times*, or null when [draft] is not valid. Nothing is invented: a flight needs full
     * local times, a trip with any time needs its IANA zone, and an end before its start is refused.
     */
    fun editedPayload(mutation: PendingMutation, draft: ConflictTimesDraft): String? {
        val root = runCatching { json.parseToJsonElement(mutation.payloadJson).jsonObject }.getOrNull() ?: return null
        return when (mutation.mutationType) {
            "FLIGHT_MANUAL_CREATE" -> {
                val flight = manualFlight(mutation)?.takeIf { draft.isFlight } ?: return null
                val dep = runCatching { LocalDateTime.parse(draft.startLocal.trim()) }.getOrNull() ?: return null
                val arr = runCatching { LocalDateTime.parse(draft.endLocal.trim()) }.getOrNull() ?: return null
                val depOffset = offset(draft.startOffset) ?: return null
                val arrOffset = offset(draft.endOffset) ?: return null
                val depZone = depOffset.value
                val arrZone = arrOffset.value
                // Both offsets or neither: one alone cannot be ordered against the other.
                if ((depZone == null) != (arrZone == null)) return null
                if (depZone != null && arrZone != null) {
                    if (arr.toInstantMs(arrZone) <= dep.toInstantMs(depZone)) return null
                } else if (arr <= dep) return null
                val edited = flight.copy(
                    departure = ManualFlightMomentDto(dep.toString(), depOffset.value?.toString()),
                    arrival = ManualFlightMomentDto(arr.toString(), arrOffset.value?.toString())
                )
                json.encodeToString(JsonObject.serializer(), JsonObject(root + (flightPayload to json.encodeToJsonElement(ManualFlightDto.serializer(), edited))))
            }
            "TRIP_HISTORICAL_UPSERT" -> {
                val base = trip(mutation)?.takeIf { !draft.isFlight } ?: return null
                val (startDate, startTime) = splitLocal(draft.startLocal) ?: return null
                val (endDate, endTime) = splitLocal(draft.endLocal) ?: return null
                if (endDate < startDate) return null
                if (startTime != null && endTime != null && endDate == startDate && endTime < startTime) return null
                val zone = draft.zoneId.trim().takeIf(String::isNotEmpty)
                if ((startTime != null || endTime != null) && (zone == null || runCatching { TimeZone.of(zone) }.isFailure)) return null
                val edited = base.copy(
                    startsOn = startDate.toString(),
                    endsOn = if (base.endsOn == null && endDate == startDate) null else endDate.toString(),
                    startTime = startTime?.toString(), endTime = endTime?.toString(), timeZoneId = zone.takeIf { startTime != null || endTime != null }
                )
                json.encodeToString(JsonObject.serializer(), JsonObject(root + (tripPayload to json.encodeToJsonElement(TripHistoricalUpsertPayload.serializer(), edited))))
            }
            else -> null
        }
    }

    /** `value == null` means "no offset typed" (valid); the wrapper itself is null for an unparsable offset. */
    private class OffsetInput(val value: UtcOffset?)

    private fun offset(raw: String): OffsetInput? =
        if (raw.isBlank()) OffsetInput(null) else runCatching { UtcOffset.parse(raw.trim()) }.getOrNull()?.let(::OffsetInput)

    private fun LocalDateTime.toInstantMs(offset: UtcOffset): Long =
        date.toEpochDays() * 86_400_000L + time.toMillisecondOfDay() - offset.totalSeconds * 1000L

    private fun splitLocal(raw: String): Pair<LocalDate, LocalTime?>? {
        val parts = raw.trim().split('T')
        if (parts.size > 2) return null
        val date = runCatching { LocalDate.parse(parts[0]) }.getOrNull() ?: return null
        val time = parts.getOrNull(1)?.let { runCatching { LocalTime.parse(it) }.getOrNull() ?: return null }
        return date to time
    }

    private fun hasTimes(mutation: PendingMutation): Boolean = timesDraft(mutation) != null

    /** The payload that keeps the dates and drops the times, or null when the mutation has no time to drop. */
    fun dateOnlyPayload(mutation: PendingMutation): String? = when (mutation.mutationType) {
        "FLIGHT_MANUAL_CREATE" -> manualFlight(mutation)?.takeIf { it.timePrecision == "EXACT_INSTANT" && it.status.uppercase() == "COMPLETED" }?.let { flight ->
            val dep = flight.departure ?: return@let null
            val arr = flight.arrival ?: return@let null
            val dateOnly = flight.copy(
                flightNumber = flight.flightNumber?.takeIf(String::isNotBlank),
                departure = ManualFlightMomentDto(dep.localDateTime.take(10)),
                arrival = ManualFlightMomentDto(arr.localDateTime.take(10)),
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
