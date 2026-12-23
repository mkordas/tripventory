package io.tripventory.shared.flight

import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.ManualFlightDto
import io.tripventory.shared.api.ManualFlightMomentDto
import io.tripventory.shared.domain.EvaluatedFlightQualityIssue
import io.tripventory.shared.domain.FlightQualityFlightInput
import io.tripventory.shared.domain.FlightQualityRuleEvaluator
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.QualityAirportSnapshot
import io.tripventory.shared.domain.QualityMomentSnapshot
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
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
    /** DATE_ONLY: the value is not a `YYYY-MM-DD` calendar date. */
    data class DateFormat(val end: FlightEnd) : ManualFlightProblem
    /** DATE_ONLY: a historical flight must already have landed. */
    data object DateInFuture : ManualFlightProblem
    /** DATE_ONLY: a single flight cannot span more than one calendar day. */
    data object DatesTooFarApart : ManualFlightProblem
    /** MONTH/YEAR: the value is not a valid `YYYY-MM` or `YYYY` period. */
    data object PeriodFormat : ManualFlightProblem
    /** MONTH/YEAR: a coarse historical flight cannot be in a future month or year. */
    data object PeriodInFuture : ManualFlightProblem
    data object CarrierInvalid : ManualFlightProblem
}

enum class FlightTimePrecision {
    EXACT_INSTANT, DATE_ONLY, MONTH, YEAR;

    val isHistoricalCoarse: Boolean get() = this == MONTH || this == YEAR
    val isUntimed: Boolean get() = this != EXACT_INSTANT
}

data class ManualFlightDraft(
    val flightNumber: String?,
    val origin: AirportSnapshotEntryDto?,
    val destination: AirportSnapshotEntryDto?,
    /** `YYYY-MM-DDTHH:mm` (seconds optional), local time at the origin airport. */
    val departureLocal: String,
    /** Local time at the destination airport. */
    val arrivalLocal: String,
    /** Only needed after [ManualFlightProblem.TimeAmbiguous]. */
    val departureOffset: String? = null,
    val arrivalOffset: String? = null,
    /** `DATE_ONLY`: [departureLocal]/[arrivalLocal] are `YYYY-MM-DD`; no time is stored or invented (`RV-02`). */
    val timePrecision: FlightTimePrecision = FlightTimePrecision.EXACT_INSTANT,
    /** Optional airline code, useful when [flightNumber] is unknown. */
    val carrierCode: String? = null
)

sealed interface ManualFlightPlan {
    data class Ready(
        val flight: ManualFlightDto,
        /** null for a `DATE_ONLY` flight: no instant is ever invented. */
        val departure: Instant?,
        val arrival: Instant?,
        /** Non-blocking deterministic quality warnings shared with the Flight Data Quality Inbox (TV-040), evaluated offline. */
        val qualityWarnings: List<EvaluatedFlightQualityIssue> = emptyList()
    ) : ManualFlightPlan

    data class Invalid(val problems: List<ManualFlightProblem>) : ManualFlightPlan
}

/**
 * Pure, offline validation of a manually entered flight. It mirrors the server rules (the server stays the authority):
 * airport zones come from the catalogue, ambiguous or missing local times are reported instead of guessed, nothing is
 * shifted, and the status is derived from [now]: landed already = COMPLETED, otherwise PLANNED.
 *
 * Also runs [FlightQualityRuleEvaluator] offline so travelers get immediate, consistent feedback on impossible
 * durations, implausible speeds, ambiguous zones, and incomplete airport metadata before saving.
 */
object ManualFlightPlanner {
    private val carrierPattern = Regex("[A-Z0-9]{2,3}")
    private val flightNumberPattern = Regex("[A-Z0-9]{2,3}\\d{1,4}[A-Z]?")
    private val monthPattern = Regex("(\\d{4})-(0[1-9]|1[0-2])")
    private val yearPattern = Regex("(\\d{4})")
    private val maxDuration = 30.hours

    fun normalizeFlightNumber(value: String?): String = value.orEmpty().filterNot(Char::isWhitespace).uppercase()

    fun plan(draft: ManualFlightDraft, now: Instant): ManualFlightPlan {
        if (draft.timePrecision == FlightTimePrecision.DATE_ONLY) return planDateOnly(draft, now)
        if (draft.timePrecision.isHistoricalCoarse) return planCoarseHistorical(draft, now)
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

        val originAirport = draft.origin
        val destinationAirport = draft.destination
        val status = if (arrival.instant <= now) "COMPLETED" else "PLANNED"
        val flight = ManualFlightDto(
            flightNumber = number,
            originIata = originAirport.iataCode,
            destinationIata = destinationAirport.iataCode,
            departure = ManualFlightMomentDto(departure.local, departure.explicitOffset),
            arrival = ManualFlightMomentDto(arrival.local, arrival.explicitOffset),
            status = status
        )
        val qualityWarnings = FlightQualityRuleEvaluator.evaluateFlight(
            input = FlightQualityFlightInput(
                flightId = "draft",
                flightNumber = number,
                status = status,
                origin = originAirport.toQualitySnapshot(),
                destination = destinationAirport.toQualitySnapshot(),
                scheduledDeparture = QualityMomentSnapshot(departure.local, departure.zoneId, departure.resolvedOffset, departure.instant.toEpochMilliseconds()),
                scheduledArrival = QualityMomentSnapshot(arrival.local, arrival.zoneId, arrival.resolvedOffset, arrival.instant.toEpochMilliseconds())
            ),
            nowEpochMillis = now.toEpochMilliseconds()
        )
        return ManualFlightPlan.Ready(flight, departure.instant, arrival.instant, qualityWarnings)
    }

    /** A historical flight with dates only: COMPLETED, flight number optional, zero fabricated times, no quality time rules. */
    private fun planDateOnly(draft: ManualFlightDraft, now: Instant): ManualFlightPlan {
        val problems = mutableListOf<ManualFlightProblem>()
        val number = normalizeFlightNumber(draft.flightNumber).takeIf { it.isNotEmpty() }
        if (number != null && !flightNumberPattern.matches(number)) problems += ManualFlightProblem.FlightNumberInvalid
        val carrier = draft.carrierCode?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
        if (carrier != null && !carrierPattern.matches(carrier)) problems += ManualFlightProblem.CarrierInvalid
        if (draft.origin == null) problems += ManualFlightProblem.OriginMissing
        if (draft.destination == null) problems += ManualFlightProblem.DestinationMissing
        if (draft.origin != null && draft.origin.iataCode == draft.destination?.iataCode) problems += ManualFlightProblem.SameAirport
        val departure = runCatching { LocalDate.parse(draft.departureLocal.trim()) }.getOrNull()
        val arrival = runCatching { LocalDate.parse(draft.arrivalLocal.trim()) }.getOrNull()
        if (departure == null) problems += ManualFlightProblem.DateFormat(FlightEnd.DEPARTURE)
        if (arrival == null) problems += ManualFlightProblem.DateFormat(FlightEnd.ARRIVAL)
        if (departure != null && arrival != null) {
            if (arrival < departure) problems += ManualFlightProblem.ArrivalNotAfterDeparture
            else if (departure.daysUntil(arrival) > 1) problems += ManualFlightProblem.DatesTooFarApart
        }
        // One day of slack covers every time zone, so a flight that landed "today" locally is never rejected.
        if (arrival != null && arrival > now.toLocalDateTime(TimeZone.UTC).date.plus(1, DateTimeUnit.DAY)) problems += ManualFlightProblem.DateInFuture
        if (problems.isNotEmpty() || departure == null || arrival == null) return ManualFlightPlan.Invalid(problems)
        val flight = ManualFlightDto(
            flightNumber = number,
            originIata = draft.origin!!.iataCode,
            destinationIata = draft.destination!!.iataCode,
            departure = ManualFlightMomentDto(departure.toString(), null),
            arrival = ManualFlightMomentDto(arrival.toString(), null),
            status = "COMPLETED",
            timePrecision = FlightTimePrecision.DATE_ONLY.name,
            carrierCode = carrier
        )
        return ManualFlightPlan.Ready(flight, departure = null, arrival = null)
    }

    /** A historical flight with month (`YYYY-MM`) or year (`YYYY`) precision: COMPLETED, closed span only, no fabricated day or time. */
    private fun planCoarseHistorical(draft: ManualFlightDraft, now: Instant): ManualFlightPlan {
        val problems = mutableListOf<ManualFlightProblem>()
        val number = normalizeFlightNumber(draft.flightNumber).takeIf { it.isNotEmpty() }
        if (number != null && !flightNumberPattern.matches(number)) problems += ManualFlightProblem.FlightNumberInvalid
        val carrier = draft.carrierCode?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
        if (carrier != null && !carrierPattern.matches(carrier)) problems += ManualFlightProblem.CarrierInvalid
        if (draft.origin == null) problems += ManualFlightProblem.OriginMissing
        if (draft.destination == null) problems += ManualFlightProblem.DestinationMissing
        if (draft.origin != null && draft.origin.iataCode == draft.destination?.iataCode) problems += ManualFlightProblem.SameAirport

        val todayPlusSlack = now.toLocalDateTime(TimeZone.UTC).date.plus(1, DateTimeUnit.DAY)
        val raw = draft.departureLocal.trim()
        val span: Pair<LocalDate, LocalDate>? = when (draft.timePrecision) {
            FlightTimePrecision.MONTH -> {
                val match = monthPattern.matchEntire(raw)
                val year = match?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1900..2200 }
                val month = match?.groupValues?.get(2)?.toIntOrNull()
                if (year == null || month == null) {
                    problems += ManualFlightProblem.PeriodFormat
                    null
                } else {
                    val start = LocalDate(year, month, 1)
                    val end = start.plus(1, DateTimeUnit.MONTH).plus(-1, DateTimeUnit.DAY)
                    if (year > todayPlusSlack.year || (year == todayPlusSlack.year && month > todayPlusSlack.monthNumber)) {
                        problems += ManualFlightProblem.PeriodInFuture
                    }
                    start to end
                }
            }
            FlightTimePrecision.YEAR -> {
                val match = yearPattern.matchEntire(raw)
                val year = match?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1900..2200 }
                if (year == null) {
                    problems += ManualFlightProblem.PeriodFormat
                    null
                } else {
                    if (year > todayPlusSlack.year) {
                        problems += ManualFlightProblem.PeriodInFuture
                    }
                    LocalDate(year, 1, 1) to LocalDate(year, 12, 31)
                }
            }
            else -> null
        }

        if (problems.isNotEmpty() || span == null) return ManualFlightPlan.Invalid(problems)
        val flight = ManualFlightDto(
            flightNumber = number,
            originIata = draft.origin!!.iataCode,
            destinationIata = draft.destination!!.iataCode,
            departure = null,
            arrival = null,
            status = "COMPLETED",
            timePrecision = draft.timePrecision.name,
            carrierCode = carrier,
            departureSpanStart = span.first.toString(),
            departureSpanEnd = span.second.toString(),
        )
        return ManualFlightPlan.Ready(flight, departure = null, arrival = null)
    }

    private fun AirportSnapshotEntryDto.toQualitySnapshot() = QualityAirportSnapshot(
        iataCode = iataCode,
        timeZoneId = timeZoneId,
        coordinates = if (latitude != null && longitude != null) GeoCoordinate(latitude, longitude) else null,
        lifecycleStatus = lifecycleStatus
    )

    private class Resolved(
        val local: String,
        val instant: Instant,
        val zoneId: String,
        val resolvedOffset: String,
        val explicitOffset: String?
    )

    private fun resolve(
        text: String,
        offsetText: String?,
        airport: AirportSnapshotEntryDto,
        end: FlightEnd,
        problems: MutableList<ManualFlightProblem>
    ): Resolved? {
        val zoneId = airport.timeZoneId
        val zone = zoneId?.let { runCatching { TimeZone.of(it) }.getOrNull() }
        if (zone == null) { problems += ManualFlightProblem.ZoneUnknown(end); return null }
        val local = runCatching { LocalDateTime.parse(text.trim()) }.getOrNull()
        if (local == null) { problems += ManualFlightProblem.TimeFormat(end); return null }
        val canonical = local.toString() // ISO local time, as the server parses it

        val validOffsets = validOffsets(local, zone)
        val chosen: UtcOffset? = offsetText?.takeIf(String::isNotBlank)?.let {
            runCatching { UtcOffset.parse(it.trim()) }.getOrNull() ?: run { problems += ManualFlightProblem.OffsetInvalid(end); return null }
        }
        return when {
            chosen != null && chosen in validOffsets -> Resolved(canonical, local.toInstant(chosen), zoneId, chosen.toString(), chosen.toString())
            chosen != null -> { problems += ManualFlightProblem.OffsetInvalid(end); null }
            validOffsets.isEmpty() -> { problems += ManualFlightProblem.TimeDoesNotExist(end); null }
            validOffsets.size > 1 -> { problems += ManualFlightProblem.TimeAmbiguous(end, validOffsets.map { it.toString() }); null }
            else -> {
                val single = validOffsets.single()
                Resolved(canonical, local.toInstant(single), zoneId, single.toString(), null)
            }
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
