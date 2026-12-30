package io.tripventory.exchange

import io.tripventory.aviation.application.FlightActivityRepository
import io.tripventory.geography.application.AirportCodeLineage
import io.tripventory.geography.application.HistoricalAirportResolver
import io.tripventory.geography.application.ResolvedAirport
import io.tripventory.shared.api.StoryFlightDraftDto
import io.tripventory.shared.api.StoryPortableFlightMomentDto
import io.tripventory.shared.domain.ActivityId
import io.tripventory.shared.domain.ActivityInterval
import io.tripventory.shared.domain.ActivityKind
import io.tripventory.shared.domain.ActivityStatus
import io.tripventory.shared.domain.TemporalRange
import io.tripventory.shared.domain.TimelineValidator
import io.tripventory.shared.domain.UserId
import io.tripventory.common.ConflictException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.sql.Timestamp
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

internal data class Moment(val local: LocalDateTime, val zone: ZoneId, val offset: ZoneOffset, val instant: Instant)
internal fun parsePortableFlightMoment(value: StoryPortableFlightMomentDto): Moment {
    val local = LocalDateTime.parse(value.localDateTime)
    val zone = ZoneId.of(value.timeZoneId)
    val offset = ZoneOffset.of(value.utcOffset)
    val instant = Instant.parse(value.instant)
    require(local.year in 1..9999 && zone !is ZoneOffset)
    require(offset in zone.rules.getValidOffsets(local) && local.toInstant(offset) == instant) {
        "The recorded flight moment has inconsistent local time, time zone, offset or instant"
    }
    require(local.nano % 1_000 == 0) { "Flight time precision exceeds stored microseconds" }
    return Moment(local, zone, offset, instant)
}


/** File history preserves recorded schedule and actual facts separately. Caller owns the story receipt and transaction. */
@Service
class ExchangeHistoricalFlightWriter(
    private val jdbc: JdbcTemplate,
    private val repository: FlightActivityRepository,
    private val airports: HistoricalAirportResolver,
    private val lineage: AirportCodeLineage,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val named = NamedParameterJdbcTemplate(jdbc)


    private fun legacyMoment(date: LocalDate, time: String?, airport: ResolvedAirport): Moment {
        val local = LocalDateTime.of(date, LocalTime.parse(requireNotNull(time)))
        require(local.nano % 1000 == 0) { "Flight time is more precise than supported storage" }
        val zone = ZoneId.of(requireNotNull(airport.airport.timeZoneId) { "Airport time zone is unknown" })
        val offset = requireNotNull(zone.rules.getValidOffsets(local).singleOrNull()) {
            "Review the ambiguous or invalid historical local time"
        }
        return Moment(local, zone, offset, local.toInstant(offset))
    }

    private fun resolve(
        sourceCode: String?, expected: UUID, start: LocalDate, end: LocalDate, label: String,
    ): ResolvedAirport {
        val code = requireNotNull(sourceCode?.trim()?.uppercase())
        require(code.matches(Regex("[A-Z0-9_-]{2,16}")))
        fun byCode(value: String) = if (start == end) airports.resolve(value, start, label)
            else airports.resolveCoarse(value, start, end, label)
        val resolved = try {
            byCode(code)
        } catch (error: IllegalArgumentException) {
            // An explicit choice can disambiguate a reused dated IATA, never substitute an unrelated airport.
            val holders = if (code.length == 3) lineage.holdings(code).filter {
                (it.validFrom == null || !it.validFrom.isAfter(end)) &&
                    (it.validTo == null || !it.validTo.isBefore(start))
            }.distinctBy { it.airportId } else emptyList()
            if (holders.size <= 1 || holders.none { it.airportId == expected }) throw error
            val stable = jdbc.query("SELECT source_ident FROM airport_detail WHERE geo_entity_id = ?",
                { rs, _ -> rs.getString(1)?.trim() }, expected).singleOrNull()
            require(stable != null && stable.length != 3) { "Selected airport has no stable identifier" }
            byCode(stable)
        }
        require(resolved.airport.geoEntityId == expected) { "The reviewed airport does not match the recorded identifier and date" }
        return resolved
    }

    @Transactional(propagation = Propagation.MANDATORY)
    fun create(userId: UUID, candidateId: UUID, f: StoryFlightDraftDto): UUID =
        try { createValidated(userId,candidateId,f) }
        catch (error: java.time.DateTimeException) { throw IllegalArgumentException("Invalid recorded flight date or time",error) }

    private fun createValidated(userId: UUID, candidateId: UUID, f: StoryFlightDraftDto): UUID {
        val facts = requireNotNull(f.portableFlight)
        require(f.status in setOf("COMPLETED", "DIVERTED"))
        val originId = UUID.fromString(requireNotNull(f.originAirportId))
        val destinationId = UUID.fromString(requireNotNull(f.destinationAirportId))
        require(originId != destinationId)
        val actualId = facts.actualDestinationAirportId?.let(UUID::fromString)
        require((facts.actualDestinationCode == null) == (actualId == null))
        require(actualId == null || (f.status == "DIVERTED" && actualId != destinationId))
        val precision = f.timePrecision.uppercase()
        require(precision in setOf("EXACT_INSTANT", "DATE_ONLY", "MONTH", "YEAR"))
        val timed = precision == "EXACT_INSTANT"
        val coarse = precision == "MONTH" || precision == "YEAR"
        require(timed || f.status != "DIVERTED" || actualId != null) {
            "An untimed diverted flight must specify its actual destination"
        }
        require(!facts.legacyScheduledOnly || (facts.scheduledDeparture == null && facts.scheduledArrival == null &&
            facts.actualDeparture == null && facts.actualArrival == null && actualId == null && f.status == "COMPLETED"))

        val departureDate = LocalDate.parse(requireNotNull(f.departureDate))
        val arrivalDate = f.arrivalDate?.let(LocalDate::parse)
        if (facts.arrivalDateNeedsReview) {
            require(facts.legacyScheduledOnly && precision == "DATE_ONLY" &&
                arrivalDate != null && !arrivalDate.isBefore(departureDate) &&
                !arrivalDate.isAfter(departureDate.plusDays(2))) {
                "Choose the recorded arrival date before saving this legacy flight"
            }
        }
        require(departureDate.year in 1..9999 && (arrivalDate == null || arrivalDate.year in 1..9999))
        val spanStart = if (coarse) {
            val start = if (precision == "MONTH") YearMonth.from(departureDate).atDay(1)
                else LocalDate.of(departureDate.year, 1, 1)
            require(start == departureDate)
            start
        } else null
        val spanEnd = spanStart?.let {
            if (precision == "MONTH") YearMonth.from(it).atEndOfMonth() else LocalDate.of(it.year, 12, 31)
        }
        if (coarse) {
            require(arrivalDate == null && f.departureTime == null && f.arrivalTime == null)
            require(facts.departureSpanStart == spanStart.toString() && facts.departureSpanEnd == spanEnd.toString() ||
                facts.legacyScheduledOnly && facts.departureSpanStart == null && facts.departureSpanEnd == null)
        } else {
            require(facts.departureSpanStart == null && facts.departureSpanEnd == null)
            require(arrivalDate != null) { "A recorded arrival date is required" }
            if (!timed) require(!arrivalDate.isBefore(departureDate))
        }
        val origin = resolve(f.originIata, originId, spanStart ?: departureDate, spanEnd ?: departureDate, "Origin")
        val destination = resolve(f.destinationIata, destinationId, spanStart ?: requireNotNull(arrivalDate),
            spanEnd ?: requireNotNull(arrivalDate), "Destination")
        require(origin.iata != destination.iata) { "A single flight must have distinct dated airport codes" }

        val scheduledDeparture = if (timed) {
            if (facts.legacyScheduledOnly) legacyMoment(departureDate, f.departureTime, origin)
            else parsePortableFlightMoment(requireNotNull(facts.scheduledDeparture))
        } else null
        val scheduledArrival = if (timed) {
            if (facts.legacyScheduledOnly) legacyMoment(requireNotNull(arrivalDate), f.arrivalTime, destination)
            else parsePortableFlightMoment(requireNotNull(facts.scheduledArrival))
        } else null
        val actualDeparture = facts.actualDeparture?.let(::parsePortableFlightMoment)
        val actualArrival = facts.actualArrival?.let(::parsePortableFlightMoment)
        if (!timed) {
            require(facts.scheduledDeparture == null && facts.scheduledArrival == null &&
                actualDeparture == null && actualArrival == null && f.departureTime == null && f.arrivalTime == null)
        } else {
            val dep = requireNotNull(scheduledDeparture)
            val arr = requireNotNull(scheduledArrival)
            require(dep.local.toLocalDate() == departureDate && arr.local.toLocalDate() == arrivalDate)
            require(dep.local.toLocalTime() == LocalTime.parse(requireNotNull(f.departureTime)) &&
                arr.local.toLocalTime() == LocalTime.parse(requireNotNull(f.arrivalTime)))
            require(dep.instant.isBefore(arr.instant))
            require(Duration.between(dep.instant, arr.instant) <= Duration.ofHours(30))
        }
        if (actualId != null) {
            val actualDay = actualArrival?.local?.toLocalDate()
            // Unknown actual arrival clock does not imply a different invented date.
            resolve(facts.actualDestinationCode, actualId, spanStart ?: actualDay ?: requireNotNull(arrivalDate),
                spanEnd ?: actualDay ?: requireNotNull(arrivalDate), "Actual destination")
        }
        val effectiveStart = actualDeparture?.instant ?: scheduledDeparture?.instant
        val effectiveEnd = actualArrival?.instant ?: scheduledArrival?.instant
        val latest = clock.instant().plus(Duration.ofHours(24))
        if (timed) {
            require(effectiveStart != null && effectiveEnd != null && effectiveStart.isBefore(effectiveEnd))
            require(Duration.between(effectiveStart, effectiveEnd) <= Duration.ofHours(30))
            require(!effectiveEnd.isAfter(latest))
        } else {
            val today = LocalDate.ofInstant(latest, ZoneOffset.UTC)
            require(!(spanStart ?: requireNotNull(arrivalDate)).isAfter(today))
        }
        val number = f.flightNumber?.takeIf { it.isNotBlank() }
        require(number == null || number.length <= 30)
        require(!timed || number != null) { "A timed flight requires its recorded flight number" }
        val carriers = listOf(facts.marketingCarrierCode, facts.operatingCarrierCode)
        require(carriers.all { it == null || it.matches(Regex("[A-Z0-9]{2,8}")) })
        repository.lockUserTimeline(userId)
        val candidate = candidateId.toString()
        require(!repository.candidateIdUsed(userId, PROVIDER, candidate)) { "This imported flight identity was already used" }
        val id = UUID.randomUUID()
        if (effectiveStart != null && effectiveEnd != null) {
            val interval = ActivityInterval(ActivityId(id.toString()), UserId(userId.toString()), ActivityKind.FLIGHT,
                ActivityStatus.COMPLETED, TemporalRange(effectiveStart.toEpochMilli(),effectiveEnd.toEpochMilli()))
            if (TimelineValidator.findUnexplainedOverlaps(interval,repository.findActiveTimelineIntervals(userId),
                    repository.findRelationsForUser(userId)).isNotEmpty()) {
                throw ConflictException("This historical flight overlaps another activity in your timeline. Review the recorded times before saving.")
            }
        }
        jdbc.update("""INSERT INTO activity(id,user_id,activity_type,status,occupied_start_at,occupied_end_at)
            VALUES (?,?,'FLIGHT','COMPLETED',?,?)""",
            id,userId,effectiveStart?.let(Timestamp::from),effectiveEnd?.let(Timestamp::from))
        val params = mutableMapOf<String, Any?>(
            "id" to id, "user" to userId, "provider" to PROVIDER, "candidate" to candidate,
            "number" to number, "marketing" to facts.marketingCarrierCode, "operating" to facts.operatingCarrierCode,
            "origin" to originId, "destination" to destinationId, "actualDestination" to actualId,
            "status" to f.status, "precision" to precision,
            "departureDate" to departureDate.takeIf { precision == "DATE_ONLY" },
            "arrivalDate" to arrivalDate.takeIf { precision == "DATE_ONLY" },
            "spanStart" to spanStart, "spanEnd" to spanEnd,
            "actualDestinationSource" to "USER_AFFIRMED_FILE".takeIf { actualId != null },
            "actualDepartureSource" to "USER_AFFIRMED_FILE_TIMES".takeIf { actualDeparture != null },
            "actualArrivalSource" to "USER_AFFIRMED_FILE_TIMES".takeIf { actualArrival != null },
        )
        fun putMoment(prefix: String, moment: Moment?) {
            params[prefix+"Local"] = moment?.local
            params[prefix+"Zone"] = moment?.zone?.id
            params[prefix+"Offset"] = moment?.offset?.id
            params[prefix+"At"] = moment?.instant?.let(Timestamp::from)
        }
        putMoment("sd",scheduledDeparture); putMoment("sa",scheduledArrival)
        putMoment("ad",actualDeparture); putMoment("aa",actualArrival)
        named.update("""INSERT INTO flight_activity(
            activity_id,user_id,provider_code,provider_candidate_id,flight_number,marketing_carrier_code,operating_carrier_code,
            origin_airport_id,destination_airport_id,actual_destination_airport_id,flight_status,time_precision,
            scheduled_departure_date,scheduled_arrival_date,departure_span_start,departure_span_end,
            scheduled_departure_local,scheduled_departure_zone,scheduled_departure_offset,scheduled_departure_at,
            scheduled_arrival_local,scheduled_arrival_zone,scheduled_arrival_offset,scheduled_arrival_at,
            actual_departure_local,actual_departure_zone,actual_departure_offset,actual_departure_at,
            actual_arrival_local,actual_arrival_zone,actual_arrival_offset,actual_arrival_at,
            actual_departure_source,actual_arrival_source,actual_destination_source)
            VALUES (:id,:user,:provider,:candidate,:number,:marketing,:operating,:origin,:destination,:actualDestination,:status,:precision,
                :departureDate,:arrivalDate,:spanStart,:spanEnd,:sdLocal,:sdZone,:sdOffset,:sdAt,
                :saLocal,:saZone,:saOffset,:saAt,:adLocal,:adZone,:adOffset,:adAt,
                :aaLocal,:aaZone,:aaOffset,:aaAt,:actualDepartureSource,:actualArrivalSource,:actualDestinationSource)""",params)
        return id
    }

    companion object { const val PROVIDER = "TVX_IMPORT" }
}
