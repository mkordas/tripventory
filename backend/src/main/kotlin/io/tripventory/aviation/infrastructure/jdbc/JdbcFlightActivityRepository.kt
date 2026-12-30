package io.tripventory.aviation.infrastructure.jdbc

import io.tripventory.aviation.application.FlightActivityRepository
import io.tripventory.aviation.domain.DateOnlyFlight
import io.tripventory.aviation.domain.FlightActivity
import io.tripventory.aviation.domain.FlightCandidate
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightTime
import io.tripventory.common.NotFoundException
import io.tripventory.shared.domain.ActivityId
import io.tripventory.shared.domain.ActivityInterval
import io.tripventory.shared.domain.ActivityKind
import io.tripventory.shared.domain.ActivityRelation
import io.tripventory.shared.domain.ActivityRelationKind
import io.tripventory.shared.domain.ActivityStatus
import io.tripventory.shared.domain.TemporalRange
import io.tripventory.shared.domain.UserId
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

@Repository
class JdbcFlightActivityRepository(private val jdbc: JdbcTemplate, private val timelineLock: io.tripventory.common.UserTimelineLock) : FlightActivityRepository {
    override fun lockUserTimeline(userId: UUID) {
        timelineLock.lock(userId)
    }

    override fun findByProviderCandidate(userId: UUID, providerCode: String, candidateId: String): FlightActivity? =
        jdbc.query(selectFlights() + " WHERE a.user_id = ? AND f.provider_code = ? AND f.provider_candidate_id = ? AND a.deleted_at IS NULL",
            { rs, _ -> mapFlight(rs) }, userId, providerCode, candidateId).firstOrNull()

    override fun candidateIdUsed(userId: UUID, providerCode: String, candidateId: String): Boolean =
        jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM flight_activity WHERE user_id = ? AND provider_code = ? AND provider_candidate_id = ?)",
            Boolean::class.java, userId, providerCode, candidateId
        ) ?: false

    override fun findActiveTimelineIntervals(userId: UUID): List<ActivityInterval> = jdbc.query(
        """SELECT id, user_id, activity_type, status, occupied_start_at, occupied_end_at
             FROM activity
            WHERE user_id = ? AND deleted_at IS NULL
              AND status NOT IN ('CANCELLED', 'SOFT_DELETED')
              AND occupied_start_at IS NOT NULL AND occupied_end_at IS NOT NULL""".trimIndent(),
        { rs, _ ->
            ActivityInterval(
                ActivityId(rs.getObject("id", UUID::class.java).toString()),
                UserId(rs.getObject("user_id", UUID::class.java).toString()),
                ActivityKind.valueOf(rs.getString("activity_type")),
                ActivityStatus.valueOf(rs.getString("status")),
                TemporalRange(rs.getTimestamp("occupied_start_at").toInstant().toEpochMilli(), rs.getTimestamp("occupied_end_at").toInstant().toEpochMilli())
            )
        }, userId
    )

    override fun findRelationsForUser(userId: UUID): List<ActivityRelation> = jdbc.query(
        """SELECT r.activity_id, r.related_activity_id, r.relation_type
             FROM activity_relation r
            WHERE r.user_id = ?""".trimIndent(),
        { rs, _ ->
            ActivityRelation(
                ActivityId(rs.getObject("activity_id", UUID::class.java).toString()),
                ActivityId(rs.getObject("related_activity_id", UUID::class.java).toString()),
                ActivityRelationKind.valueOf(rs.getString("relation_type"))
            )
        }, userId
    )

    @Transactional
    override fun save(activity: FlightActivity): FlightActivity = persist(activity, null, null)

    override fun saveWithAirports(activity: FlightActivity, originAirportId: UUID, destinationAirportId: UUID): FlightActivity =
        persist(activity, originAirportId, destinationAirportId)

    private fun persist(activity: FlightActivity, originAirportId: UUID?, destinationAirportId: UUID?): FlightActivity {
        val flight = activity.candidate
        val originId = originAirportId ?: requireAirportId(flight.originIata)
        val destinationId = destinationAirportId ?: requireAirportId(flight.destinationIata)
        jdbc.update(
            """INSERT INTO activity(id, user_id, activity_type, status, occupied_start_at, occupied_end_at)
               VALUES (?, ?, 'FLIGHT', ?, ?, ?)""".trimIndent(),
            activity.id, activity.userId, genericActivityStatus(activity.status),
            Timestamp.from(flight.scheduledDeparture.instant), Timestamp.from(flight.scheduledArrival.instant)
        )
        jdbc.update(
            """INSERT INTO flight_activity(
                 activity_id, user_id, provider_code, provider_candidate_id, flight_number,
                 marketing_carrier_code, operating_carrier_code, origin_airport_id, destination_airport_id,
                 scheduled_departure_local, scheduled_departure_zone, scheduled_departure_offset, scheduled_departure_at,
                 scheduled_arrival_local, scheduled_arrival_zone, scheduled_arrival_offset, scheduled_arrival_at,
                 aircraft_type_code, flight_status)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""".trimIndent(),
            activity.id, activity.userId, flight.providerCode, flight.candidateId, flight.flightNumber.ifBlank { null },
            flight.marketingCarrierCode, flight.operatingCarrierCode, originId, destinationId,
            flight.scheduledDeparture.localDateTime, flight.scheduledDeparture.zoneId.id, flight.scheduledDeparture.offset.id,
            Timestamp.from(flight.scheduledDeparture.instant),
            flight.scheduledArrival.localDateTime, flight.scheduledArrival.zoneId.id, flight.scheduledArrival.offset.id,
            Timestamp.from(flight.scheduledArrival.instant), flight.aircraftTypeCode, activity.status.name
        )
        val actualDeparture = activity.actualDeparture
        val actualArrival = activity.actualArrival
        if (actualDeparture != null && actualArrival != null) {
            jdbc.update(
                """UPDATE flight_activity SET
                     actual_departure_local = ?, actual_departure_zone = ?, actual_departure_offset = ?, actual_departure_at = ?,
                     actual_arrival_local = ?, actual_arrival_zone = ?, actual_arrival_offset = ?, actual_arrival_at = ?,
                     actual_departure_source = ?, actual_arrival_source = ?
                   WHERE activity_id = ?""".trimIndent(),
                actualDeparture.localDateTime, actualDeparture.zoneId.id, actualDeparture.offset.id, Timestamp.from(actualDeparture.instant),
                actualArrival.localDateTime, actualArrival.zoneId.id, actualArrival.offset.id, Timestamp.from(actualArrival.instant),
                activity.provenance.actualDeparture, activity.provenance.actualArrival, activity.id
            )
        }
        return activity
    }

    override fun findAllForUser(userId: UUID): List<FlightActivity> = jdbc.query(
        selectFlights() + " WHERE a.user_id = ? AND a.deleted_at IS NULL ORDER BY a.occupied_start_at DESC",
        { rs, _ -> mapFlight(rs) }, userId
    )

    override fun findByIdForUser(userId: UUID, flightId: UUID): FlightActivity? = jdbc.query(
        selectFlights() + " WHERE a.id = ? AND a.user_id = ? AND a.deleted_at IS NULL",
        { rs, _ -> mapFlight(rs) }, flightId, userId
    ).firstOrNull()

    override fun scheduledAirportIds(userId: UUID, flightId: UUID): Pair<UUID, UUID>? =
        jdbc.query(
            """SELECT f.origin_airport_id, f.destination_airport_id FROM flight_activity f
               JOIN activity a ON a.id = f.activity_id
               WHERE f.user_id = ? AND a.user_id = f.user_id AND a.id = ? AND a.deleted_at IS NULL""".trimIndent(),
            { rs, _ -> rs.getObject("origin_airport_id", UUID::class.java) to rs.getObject("destination_airport_id", UUID::class.java) },
            userId, flightId
        ).firstOrNull()

    override fun journeyAirportIds(userId: UUID, flightId: UUID): Triple<UUID, UUID, UUID?>? =
        jdbc.query(
            """SELECT f.origin_airport_id, f.destination_airport_id, f.actual_destination_airport_id
               FROM flight_activity f JOIN activity a ON a.id = f.activity_id
               WHERE f.user_id = ? AND a.user_id = f.user_id AND a.id = ? AND a.deleted_at IS NULL""".trimIndent(),
            { rs, _ -> Triple(rs.getObject("origin_airport_id", UUID::class.java),
                rs.getObject("destination_airport_id", UUID::class.java),
                rs.getObject("actual_destination_airport_id", UUID::class.java)) },
            userId, flightId
        ).firstOrNull()

    override fun findDateOnlyByCandidate(userId: UUID, providerCode: String, candidateId: String): DateOnlyFlight? =
        jdbc.query(selectDateOnly() + " AND f.provider_code = ? AND f.provider_candidate_id = ?", dateOnlyMapper(userId), userId, providerCode, candidateId).firstOrNull()

    override fun findDateOnlyForUser(userId: UUID): List<DateOnlyFlight> =
        jdbc.query(selectDateOnly() + " ORDER BY COALESCE(f.scheduled_departure_date, f.departure_span_start) DESC, a.created_at DESC", dateOnlyMapper(userId), userId)

    override fun findDateOnlyByIdForUser(userId: UUID, flightId: UUID): DateOnlyFlight? =
        jdbc.query(selectDateOnly() + " AND a.id = ?", dateOnlyMapper(userId), userId, flightId).firstOrNull()

    private fun selectDateOnly() = """
        SELECT a.id, a.created_at, a.row_version, f.flight_status, f.time_precision,
               f.provider_candidate_id, f.flight_number, f.marketing_carrier_code,
               f.scheduled_departure_date, f.scheduled_arrival_date,
               f.departure_span_start, f.departure_span_end,
               airport_iata_on(f.origin_airport_id, COALESCE(f.scheduled_departure_date, f.departure_span_start)) AS origin_iata,
               airport_iata_on(f.destination_airport_id, COALESCE(f.scheduled_arrival_date, f.departure_span_end)) AS destination_iata,
               CASE WHEN f.actual_destination_airport_id IS NOT NULL
                    THEN airport_iata_on(f.actual_destination_airport_id, COALESCE(f.scheduled_arrival_date, f.departure_span_end))
               END AS actual_destination_iata
          FROM activity a JOIN flight_activity f ON f.activity_id = a.id
         WHERE a.user_id = ? AND f.time_precision IN ('DATE_ONLY', 'MONTH', 'YEAR') AND a.deleted_at IS NULL""".trimIndent()

    private fun dateOnlyMapper(userId: UUID) = org.springframework.jdbc.core.RowMapper { rs: ResultSet, _: Int ->
        val precision = io.tripventory.aviation.domain.FlightTimePrecision.valueOf(rs.getString("time_precision"))
        DateOnlyFlight(
            id = rs.getObject("id", UUID::class.java),
            userId = userId,
            candidateId = rs.getString("provider_candidate_id"),
            flightNumber = rs.getString("flight_number"),
            carrierCode = rs.getString("marketing_carrier_code"),
            originIata = rs.getString("origin_iata").trim(),
            destinationIata = rs.getString("destination_iata").trim(),
            departureDate = rs.getObject("scheduled_departure_date", java.time.LocalDate::class.java),
            arrivalDate = rs.getObject("scheduled_arrival_date", java.time.LocalDate::class.java),
            createdAt = rs.getTimestamp("created_at").toInstant(),
            timePrecision = precision,
            departureSpanStart = rs.getObject("departure_span_start", java.time.LocalDate::class.java),
            departureSpanEnd = rs.getObject("departure_span_end", java.time.LocalDate::class.java),
            status = FlightStatus.valueOf(rs.getString("flight_status")),
            actualDestinationIata = rs.getString("actual_destination_iata")?.trim(),
            rowVersion = rs.getLong("row_version"),
        )
    }

    @Transactional
    override fun saveDateOnly(flight: DateOnlyFlight, originAirportId: UUID, destinationAirportId: UUID, providerCode: String, dataQualityLabel: String): DateOnlyFlight {
        // No occupied window: an untimed historical flight has no clock time, so it can never create a fabricated overlap.
        jdbc.update(
            "INSERT INTO activity(id, user_id, activity_type, status) VALUES (?, ?, 'FLIGHT', 'COMPLETED')",
            flight.id, flight.userId
        )
        jdbc.update(
            """INSERT INTO flight_activity(
                 activity_id, user_id, provider_code, provider_candidate_id, flight_number, marketing_carrier_code,
                 origin_airport_id, destination_airport_id, scheduled_departure_date, scheduled_arrival_date,
                 departure_span_start, departure_span_end, time_precision, flight_status)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""".trimIndent(),
            flight.id, flight.userId, providerCode, flight.candidateId, flight.flightNumber, flight.carrierCode,
            originAirportId, destinationAirportId, flight.departureDate, flight.arrivalDate,
            flight.departureSpanStart, flight.departureSpanEnd, flight.timePrecision.name, flight.status.name
        )
        return flight
    }

    private fun genericActivityStatus(status: FlightStatus): String = when (status) {
        FlightStatus.PLANNED, FlightStatus.UNCONFIRMED -> "PLANNED"
        FlightStatus.COMPLETED, FlightStatus.DIVERTED -> "COMPLETED"
        FlightStatus.CANCELLED -> "CANCELLED"
    }

    private fun requireAirportId(iata: String): UUID = jdbc.query(
        "SELECT geo_entity_id FROM airport_detail WHERE upper(trim(current_iata_code)) = upper(?)",
        { rs, _ -> rs.getObject("geo_entity_id", UUID::class.java) }, iata
    ).firstOrNull() ?: throw NotFoundException("Airport $iata is not in the reference catalogue")

    private fun selectFlights() = """
        SELECT a.id, a.user_id, a.status, a.row_version, a.created_at,
               f.flight_status, f.actual_departure_local, f.actual_departure_zone, f.actual_departure_offset, f.actual_departure_at,
               f.actual_arrival_local, f.actual_arrival_zone, f.actual_arrival_offset, f.actual_arrival_at,
               f.actual_aircraft_registration, f.actual_destination_airport_id,
               f.provider_code, f.provider_candidate_id, f.flight_number,
               f.marketing_carrier_code, f.operating_carrier_code,
               airport_iata_on(origin.geo_entity_id, f.scheduled_departure_local::date) AS origin_iata,
               airport_iata_on(destination.geo_entity_id, f.scheduled_arrival_local::date) AS destination_iata,
               f.scheduled_departure_local, f.scheduled_departure_zone, f.scheduled_departure_offset, f.scheduled_departure_at,
               f.scheduled_arrival_local, f.scheduled_arrival_zone, f.scheduled_arrival_offset, f.scheduled_arrival_at,
               f.aircraft_type_code,
               f.actual_departure_source, f.actual_arrival_source, f.aircraft_source, f.actual_destination_source,
               f.manual_correction_at, actual_destination.current_iata_code AS actual_destination_iata
          FROM activity a
          JOIN flight_activity f ON f.activity_id = a.id AND f.time_precision = 'EXACT_INSTANT'
          JOIN airport_detail origin ON origin.geo_entity_id = f.origin_airport_id
          JOIN airport_detail destination ON destination.geo_entity_id = f.destination_airport_id
          LEFT JOIN airport_detail actual_destination ON actual_destination.geo_entity_id = f.actual_destination_airport_id
    """.trimIndent()

    private fun mapFlight(rs: ResultSet): FlightActivity {
        val departure = FlightTime(
            rs.getObject("scheduled_departure_local", LocalDateTime::class.java),
            ZoneId.of(rs.getString("scheduled_departure_zone")),
            ZoneOffset.of(rs.getString("scheduled_departure_offset")),
            rs.getTimestamp("scheduled_departure_at").toInstant()
        )
        val arrival = FlightTime(
            rs.getObject("scheduled_arrival_local", LocalDateTime::class.java),
            ZoneId.of(rs.getString("scheduled_arrival_zone")),
            ZoneOffset.of(rs.getString("scheduled_arrival_offset")),
            rs.getTimestamp("scheduled_arrival_at").toInstant()
        )
        val candidate = FlightCandidate(
            rs.getString("provider_code"), rs.getString("provider_candidate_id"), rs.getString("flight_number").orEmpty(),
            rs.getString("marketing_carrier_code"), rs.getString("operating_carrier_code"),
            rs.getString("origin_iata").trim(), rs.getString("destination_iata").trim(),
            departure, arrival, rs.getString("aircraft_type_code"), "PERSISTED_SCHEDULE_CANDIDATE"
        )
        fun actual(prefix: String): FlightTime? {
            val instant = rs.getTimestamp("actual_${prefix}_at")?.toInstant() ?: return null
            return FlightTime(
                rs.getObject("actual_${prefix}_local", LocalDateTime::class.java),
                ZoneId.of(rs.getString("actual_${prefix}_zone")),
                ZoneOffset.of(rs.getString("actual_${prefix}_offset")),
                instant
            )
        }
        val actualDestination = rs.getString("actual_destination_iata")?.trim()
        return FlightActivity(
            rs.getObject("id", UUID::class.java), rs.getObject("user_id", UUID::class.java),
            candidate, FlightStatus.valueOf(rs.getString("flight_status")), rs.getTimestamp("created_at").toInstant(),
            actualDeparture = actual("departure"), actualArrival = actual("arrival"),
            actualAircraftRegistration = rs.getString("actual_aircraft_registration"),
            actualDestinationIata = actualDestination,
            rowVersion = rs.getLong("row_version"),
            provenance = rs.readFlightFieldProvenance(),
            manualCorrectionAt = rs.getTimestamp("manual_correction_at")?.toInstant()
        )
    }
}
