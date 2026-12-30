package io.tripventory.aviation.infrastructure.jdbc

import io.tripventory.aviation.application.FlightTimelineFacets
import io.tripventory.aviation.application.FlightTimelineProvenance
import io.tripventory.aviation.application.FlightTimelineQuery
import io.tripventory.aviation.application.FlightTimelineRecord
import io.tripventory.aviation.application.FlightTimelineRepository
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightTime
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowCallbackHandler
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

@Repository
class JdbcFlightTimelineRepository(private val jdbc: JdbcTemplate) : FlightTimelineRepository {

    override fun findTimelinePage(query: FlightTimelineQuery): List<FlightTimelineRecord> {
        val where = buildWhereClause(query)
        val sql = """
            SELECT a.id, a.user_id, a.row_version, a.created_at,
                   f.flight_status, f.provider_code, f.flight_number,
                   f.marketing_carrier_code, f.operating_carrier_code,
                   airport_iata_on(origin.geo_entity_id, f.scheduled_departure_local::date) AS origin_iata,
                   airport_iata_on(destination.geo_entity_id, f.scheduled_arrival_local::date) AS destination_iata,
                   actual_dest.current_iata_code AS actual_destination_iata,
                   f.scheduled_departure_local, f.scheduled_departure_zone, f.scheduled_departure_offset, f.scheduled_departure_at,
                   f.scheduled_arrival_local, f.scheduled_arrival_zone, f.scheduled_arrival_offset, f.scheduled_arrival_at,
                   f.actual_departure_local, f.actual_departure_zone, f.actual_departure_offset, f.actual_departure_at,
                   f.actual_arrival_local, f.actual_arrival_zone, f.actual_arrival_offset, f.actual_arrival_at,
                   f.aircraft_type_code, f.actual_aircraft_registration,
                   f.actual_departure_source, f.actual_arrival_source,
                   f.aircraft_source, f.actual_destination_source, f.manual_correction_at
              FROM activity a
              JOIN flight_activity f ON f.activity_id = a.id AND f.time_precision = 'EXACT_INSTANT'
              JOIN airport_detail origin ON origin.geo_entity_id = f.origin_airport_id
              JOIN airport_detail destination ON destination.geo_entity_id = f.destination_airport_id
              LEFT JOIN airport_detail actual_dest ON actual_dest.geo_entity_id = f.actual_destination_airport_id
             WHERE ${where.sql}
             ORDER BY COALESCE(f.actual_departure_at, f.scheduled_departure_at) DESC, a.created_at DESC, a.id DESC
             LIMIT ? OFFSET ?
        """.trimIndent()
        val params = where.params + listOf(query.size, query.page.toLong() * query.size)
        return jdbc.query(sql, { rs, _ -> mapRecord(rs) }, *params.toTypedArray())
    }

    override fun countTimeline(query: FlightTimelineQuery): Long {
        val where = buildWhereClause(query)
        val sql = """
            SELECT COUNT(*)
              FROM activity a
              JOIN flight_activity f ON f.activity_id = a.id AND f.time_precision = 'EXACT_INSTANT'
              JOIN airport_detail origin ON origin.geo_entity_id = f.origin_airport_id
              JOIN airport_detail destination ON destination.geo_entity_id = f.destination_airport_id
              LEFT JOIN airport_detail actual_dest ON actual_dest.geo_entity_id = f.actual_destination_airport_id
             WHERE ${where.sql}
        """.trimIndent()
        return jdbc.queryForObject(sql, Long::class.java, *where.params.toTypedArray()) ?: 0L
    }

    override fun findTimelineFacets(userId: UUID, timeZoneId: String): FlightTimelineFacets {
        val years = mutableListOf<Int>()
        val airlines = mutableListOf<String>()
        val airports = mutableListOf<String>()
        jdbc.query(
            """
            WITH eligible_flights AS MATERIALIZED (
                SELECT COALESCE(f.actual_departure_at, f.scheduled_departure_at) AS departed_at,
                       f.marketing_carrier_code, f.operating_carrier_code,
                       f.origin_airport_id, f.destination_airport_id, f.actual_destination_airport_id
                  FROM activity a
                  JOIN flight_activity f ON f.activity_id = a.id AND f.time_precision = 'EXACT_INSTANT'
                 WHERE a.user_id = ? AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'
            ), airport_ids AS (
                SELECT DISTINCT endpoint.id
                  FROM eligible_flights f
                  CROSS JOIN LATERAL (VALUES (f.origin_airport_id), (f.destination_airport_id),
                                             (f.actual_destination_airport_id)) AS endpoint(id)
                 WHERE endpoint.id IS NOT NULL
            )
            SELECT DISTINCT 0 AS kind,
                   EXTRACT(YEAR FROM (departed_at AT TIME ZONE ?))::INT AS dep_year, NULL::TEXT AS code
              FROM eligible_flights
            UNION ALL
            SELECT DISTINCT 1, NULL::INT, upper(trim(carrier.code))
              FROM eligible_flights f
              CROSS JOIN LATERAL (VALUES (f.marketing_carrier_code), (f.operating_carrier_code)) AS carrier(code)
             WHERE trim(carrier.code) <> ''
            UNION ALL
            SELECT DISTINCT 2, NULL::INT, upper(trim(airport.current_iata_code))
              FROM airport_ids
              JOIN airport_detail airport ON airport.geo_entity_id = airport_ids.id
             WHERE trim(airport.current_iata_code) <> ''
             ORDER BY kind, dep_year DESC, code
            """.trimIndent(),
            RowCallbackHandler { rs ->
                when (rs.getInt("kind")) {
                    0 -> years.add(rs.getInt("dep_year"))
                    1 -> airlines.add(rs.getString("code"))
                    2 -> airports.add(rs.getString("code"))
                    else -> error("Unknown flight timeline facet kind")
                }
            },
            userId,
            timeZoneId
        )
        return FlightTimelineFacets(years = years, airlines = airlines, airports = airports)
    }

    private data class WhereClause(val sql: String, val params: List<Any>)

    private fun buildWhereClause(query: FlightTimelineQuery): WhereClause {
        val clauses = mutableListOf("a.user_id = ?", "a.deleted_at IS NULL", "a.status <> 'SOFT_DELETED'")
        val params = mutableListOf<Any>(query.userId)

        query.year?.let { year ->
            clauses += "EXTRACT(YEAR FROM (COALESCE(f.actual_departure_at, f.scheduled_departure_at) AT TIME ZONE ?))::INT = ?"
            params += query.timeZoneId
            params += year
        }
        query.airline?.let { airline ->
            clauses += "(upper(trim(f.marketing_carrier_code)) = ? OR upper(trim(f.operating_carrier_code)) = ?)"
            params += airline
            params += airline
        }
        query.airport?.let { airport ->
            clauses += "(upper(trim(origin.current_iata_code)) = ? OR upper(trim(destination.current_iata_code)) = ? OR upper(trim(actual_dest.current_iata_code)) = ?)"
            params += airport
            params += airport
            params += airport
        }
        query.status?.let { status ->
            clauses += "f.flight_status = ?"
            params += status.name
        }

        return WhereClause(clauses.joinToString(" AND "), params)
    }

    private fun mapRecord(rs: ResultSet): FlightTimelineRecord {
        val fieldSources = rs.readFlightFieldProvenance()
        fun actual(prefix: String): FlightTime? {
            val instant = rs.getTimestamp("actual_${prefix}_at")?.toInstant() ?: return null
            return FlightTime(
                rs.getObject("actual_${prefix}_local", LocalDateTime::class.java),
                ZoneId.of(rs.getString("actual_${prefix}_zone")),
                ZoneOffset.of(rs.getString("actual_${prefix}_offset")),
                instant
            )
        }

        val scheduledDeparture = FlightTime(
            rs.getObject("scheduled_departure_local", LocalDateTime::class.java),
            ZoneId.of(rs.getString("scheduled_departure_zone")),
            ZoneOffset.of(rs.getString("scheduled_departure_offset")),
            rs.getTimestamp("scheduled_departure_at").toInstant()
        )
        val scheduledArrival = FlightTime(
            rs.getObject("scheduled_arrival_local", LocalDateTime::class.java),
            ZoneId.of(rs.getString("scheduled_arrival_zone")),
            ZoneOffset.of(rs.getString("scheduled_arrival_offset")),
            rs.getTimestamp("scheduled_arrival_at").toInstant()
        )
        val providerCode = rs.getString("provider_code")
        return FlightTimelineRecord(
            id = rs.getObject("id", UUID::class.java),
            userId = rs.getObject("user_id", UUID::class.java),
            status = FlightStatus.valueOf(rs.getString("flight_status")),
            flightNumber = rs.getString("flight_number").orEmpty(),
            marketingCarrierCode = rs.getString("marketing_carrier_code")?.trim(),
            operatingCarrierCode = rs.getString("operating_carrier_code")?.trim(),
            originIata = rs.getString("origin_iata")?.trim().orEmpty(),
            destinationIata = rs.getString("destination_iata")?.trim().orEmpty(),
            actualDestinationIata = rs.getString("actual_destination_iata")?.trim(),
            scheduledDeparture = scheduledDeparture,
            scheduledArrival = scheduledArrival,
            actualDeparture = actual("departure"),
            actualArrival = actual("arrival"),
            aircraftTypeCode = rs.getString("aircraft_type_code"),
            actualAircraftRegistration = rs.getString("actual_aircraft_registration"),
            provenance = FlightTimelineProvenance(
                scheduleSource = providerCode,
                dataQualityLabel = "PERSISTED_SCHEDULE_CANDIDATE",
                actualDepartureSource = fieldSources.actualDeparture,
                actualArrivalSource = fieldSources.actualArrival,
                aircraftSource = fieldSources.aircraftRegistration,
                actualDestinationSource = fieldSources.actualDestination,
                manualCorrectionAt = rs.getTimestamp("manual_correction_at")?.toInstant()
            ),
            createdAt = rs.getTimestamp("created_at").toInstant(),
            rowVersion = rs.getLong("row_version")
        )
    }
}
