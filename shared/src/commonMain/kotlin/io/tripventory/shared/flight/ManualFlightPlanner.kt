package io.tripventory.shared.flight

import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.ManualFlightDto
import io.tripventory.shared.api.ManualFlightMomentDto
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.offsetAt
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

enum class FlightEnd { DEPARTURE, ARRIVAL }

sealed interface ManualFlightProblem {
    data object FlightNumberInvalid : ManualFlightProblem
    data object OriginMissing : ManualFlightProblem
    data object DestinationMissing : ManualFlightProblem
    data object SameAirport : ManualFlightProblem
    /** The airport has no time zone in the offline copy, so its local time cannot be converted. */
    data class ZoneUnknown(val end: FlightEnd) : ManualFlightProblem
    data class TimeFormat(val end: FlightEnd) : ManualFlightProblem
    /** The local time falls into a clock change and does not exist. */
    data class TimeDoesNotExist(val end: FlightEnd) : ManualFlightProblem
    /** The local time occurs twice; the user must choose one of [offsets]. */
    data class TimeAmbiguous(val end: FlightEnd, val offsets: List<String>) : ManualFlightProblem
    data class OffsetInvalid(val end: FlightEnd) : ManualFlightProblem
    data object ArrivalNotAfterDeparture : ManualFlightProblem
    data object TooLong : ManualFlightProblem
}

data class ManualFlightDraft(
    val flightNumber: String,
    val origin: AirportSnapshotEntryDto?,
    val destination: AirportSnapshotEntryDto?,
    /** `YYYY-MM-DDTHH:mm` (seconds optional), local time at the origin airport. */
    val departureLocal: String,
    /** Local time at the destination airport. */
    val arrivalLocal: String,
    /** Only needed after [ManualFlightProblem.TimeAmbiguous]. */
    val departureOffset: String? = null,
    val arrivalOffset: String? = null
)

sealed interface ManualFlightPlan {
    data class Ready(
        val flight: ManualFlightDto,
        val departure: Instant,
        val arrival: Instant
    ) : ManualFlightPlan

    data class Invalid(val problems: List<ManualFlightProblem>) : ManualFlightPlan
}

/**
 * Pure, offline validation of a manually entered flight. It mirrors the server rules (the server stays the authority):
 * airport zones come from the catalogue, ambiguous or missing local times are reported instead of guessed, nothing is
 * shifted, and the status is derived from [now]: landed already = COMPLETED, otherwise PLANNED.
 */
object ManualFlightPlanner {
    private val flightNumberPattern = Regex("[A-Z0-9]{2,3}\\d{1,4}[A-Z]?")
    private val maxDuration = 30.hours

    fun normalizeFlightNumber(value: String): String = value.filterNot(Char::isWhitespace).uppercase()

    fun plan(draft: ManualFlightDraft, now: Instant): ManualFlightPlan {
        val problems = mutableListOf<ManualFlightProblem>()
        val number = normalizeFlightNumber(draft.flightNumber)
        if (!flightNumberPattern.matches(number)) problems += ManualFlightProblem.FlightNumberInvalid
        if (draft.origin == null) problems += ManualFlightProblem.OriginMissing
        if (draft.destination == null) problems += ManualFlightProblem.DestinationMissing
        if (draft.origin != null && draft.origin.iataCode == draft.destination?.iataCode) problems += ManualFlightProblem.SameAirport

        val departure = draft.origin?.let { resolve(draft.departureLocal, draft.departureOffset, it, FlightEnd.DEPARTURE, problems) }
        val arrival = draft.destination?.let { resolve(draft.arrivalLocal, draft.arrivalOffset, it, FlightEnd.ARRIVAL, problems) }
        if (departure != null && arrival != null) {
            if (arrival.instant <= departure.instant) problems += ManualFlightProblem.ArrivalNotAfterDeparture
            else if (arrival.instant - departure.instant > maxDuration) problems += ManualFlightProblem.TooLong
        }
        if (problems.isNotEmpty() || departure == null || arrival == null) return ManualFlightPlan.Invalid(problems)

        val flight = ManualFlightDto(
            flightNumber = number,
            originIata = draft.origin!!.iataCode,
            destinationIata = draft.destination!!.iataCode,
            departure = ManualFlightMomentDto(departure.local, departure.explicitOffset),
            arrival = ManualFlightMomentDto(arrival.local, arrival.explicitOffset),
            status = if (arrival.instant <= now) "COMPLETED" else "PLANNED"
        )
        return ManualFlightPlan.Ready(flight, departure.instant, arrival.instant)
    }

    private class Resolved(val local: String, val instant: Instant, val explicitOffset: String?)

    private fun resolve(
        text: String,
        offsetText: String?,
        airport: AirportSnapshotEntryDto,
        end: FlightEnd,
        problems: MutableList<ManualFlightProblem>
    ): Resolved? {
        val zone = airport.timeZoneId?.let { runCatching { TimeZone.of(it) }.getOrNull() }
        if (zone == null) { problems += ManualFlightProblem.ZoneUnknown(end); return null }
        val local = runCatching { LocalDateTime.parse(text.trim()) }.getOrNull()
        if (local == null) { problems += ManualFlightProblem.TimeFormat(end); return null }
        val canonical = local.toString() // ISO local time, as the server parses it

        val validOffsets = validOffsets(local, zone)
        val chosen: UtcOffset? = offsetText?.takeIf(String::isNotBlank)?.let {
            runCatching { UtcOffset.parse(it.trim()) }.getOrNull() ?: run { problems += ManualFlightProblem.OffsetInvalid(end); return null }
        }
        return when {
            chosen != null && chosen in validOffsets -> Resolved(canonical, local.toInstant(chosen), chosen.toString())
            chosen != null -> { problems += ManualFlightProblem.OffsetInvalid(end); null }
            validOffsets.isEmpty() -> { problems += ManualFlightProblem.TimeDoesNotExist(end); null }
            validOffsets.size > 1 -> { problems += ManualFlightProblem.TimeAmbiguous(end, validOffsets.map { it.toString() }); null }
            else -> Resolved(canonical, local.toInstant(validOffsets.single()), null)
        }
    }

    /** Offsets under which [local] is a real wall-clock time in [zone]; two for a repeated hour, none for a skipped one. Larger offset (earlier instant) first. */
    private fun validOffsets(local: LocalDateTime, zone: TimeZone): List<UtcOffset> {
        val guess = local.toInstant(UtcOffset.ZERO)
        return listOf(zone.offsetAt(guess - 1.days), zone.offsetAt(guess + 1.days)).distinct()
            .filter { local.toInstant(it).toLocalDateTime(zone) == local }
            .sortedByDescending { it.totalSeconds }
    }
}
