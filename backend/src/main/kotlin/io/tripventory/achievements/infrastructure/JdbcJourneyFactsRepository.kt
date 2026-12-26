package io.tripventory.achievements.infrastructure

import io.tripventory.achievements.application.JourneyFactsRepository
import io.tripventory.shared.domain.footprint.GeoType
import io.tripventory.shared.domain.journey.IataSpan
import io.tripventory.shared.domain.journey.JourneyAircraft
import io.tripventory.shared.domain.journey.JourneyAirportRecord
import io.tripventory.shared.domain.journey.JourneyFlightDetail
import io.tripventory.shared.domain.journey.JourneyPlace
import io.tripventory.shared.domain.journey.JourneyTripRow
import io.tripventory.shared.offline.airports.AirportRarityInputs
import io.tripventory.shared.offline.airports.AirportRarityV2
import io.tripventory.visits.domain.recordedSpan
import kotlinx.datetime.LocalDate
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowCallbackHandler
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.util.UUID

/** Parameterised, user- or id-bounded reads for [io.tripventory.achievements.application.JourneyFactsLoader]; never scans a catalogue. */
@Repository
class JdbcJourneyFactsRepository(private val jdbc: JdbcTemplate) : JourneyFactsRepository {

    override fun flightDetails(userId: UUID): Map<String, JourneyFlightDetail> {
        val rows = linkedMapOf<String, JourneyFlightDetail>()
        jdbc.query(
            """SELECT f.activity_id,
                      COALESCE(f.actual_departure_zone, f.scheduled_departure_zone) AS dep_zone,
                      COALESCE(f.actual_departure_offset, f.scheduled_departure_offset) AS dep_offset,
                      COALESCE(f.actual_arrival_zone, f.scheduled_arrival_zone) AS arr_zone,
                      COALESCE(f.actual_arrival_offset, f.scheduled_arrival_offset) AS arr_offset,
                      NULLIF(btrim(f.aircraft_type_code), '') AS aircraft,
                      (f.flight_status = 'DIVERTED') AS diverted
                 FROM flight_activity f
                 JOIN activity a ON a.id = f.activity_id AND a.user_id = f.user_id
                WHERE f.user_id = ? AND f.flight_status IN ('COMPLETED', 'DIVERTED')
                  AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'""".trimIndent(),
            RowCallbackHandler { rs ->
                rows[rs.getString("activity_id")] = JourneyFlightDetail(
                    rs.getString("dep_zone"), rs.getString("dep_offset"), rs.getString("arr_zone"), rs.getString("arr_offset"),
                    rs.getString("aircraft")?.uppercase(), rs.getBoolean("diverted"),
                )
            }, userId
        )
        return rows
    }

    override fun airports(airportIds: Set<String>): Map<String, JourneyAirportRecord> {
        if (airportIds.isEmpty()) return emptyMap()
        val ids = airportIds.map(UUID::fromString).toTypedArray()
        val lineage = HashMap<String, MutableList<IataSpan>>()
        jdbc.query(
            """SELECT geo_entity_id, upper(identifier_value) AS code, valid_from, valid_to
                 FROM geo_entity_identifier
                WHERE identifier_type = 'IATA_LINEAGE' AND geo_entity_id = ANY(?)""".trimIndent(),
            RowCallbackHandler { rs ->
                lineage.getOrPut(rs.getString("geo_entity_id")) { mutableListOf() } +=
                    IataSpan(rs.getString("code"), rs.getDate("valid_from")?.toLocalDate()?.toKx(), rs.getDate("valid_to")?.toLocalDate()?.toKx())
            }, ids
        )
        val out = linkedMapOf<String, JourneyAirportRecord>()
        jdbc.query(
            """SELECT a.geo_entity_id, a.current_icao_code, btrim(a.current_iata_code) AS iata, a.latitude, a.longitude,
                      a.elevation_meters, a.annual_passengers, a.operational_to, a.scheduled_service, a.shortest_commercial_runway_meters,
                      a.unusual_surface_code, a.special_approach_code, g.lifecycle_status
                 FROM airport_detail a
                 JOIN geo_entity g ON g.id = a.geo_entity_id
                WHERE a.geo_entity_id = ANY(?)""".trimIndent(),
            RowCallbackHandler { rs ->
                val id = rs.getString("geo_entity_id")
                val elevation = rs.getObject("elevation_meters") as Int?
                val passengers = rs.getObject("annual_passengers") as Long?
                val traits = AirportRarityV2.traitsOf(
                    AirportRarityInputs(
                        lifecycleStatus = rs.getString("lifecycle_status"), annualPassengers = passengers, elevationMeters = elevation,
                        shortestCommercialRunwayMeters = rs.getObject("shortest_commercial_runway_meters") as Int?,
                        unusualSurfaceCode = rs.getString("unusual_surface_code"), specialApproachCode = rs.getString("special_approach_code"),
                    )
                ).mapTo(sortedSetOf()) { it.name }
                out[id] = JourneyAirportRecord(
                    id = id, ident = rs.getString("current_icao_code"), currentIata = rs.getString("iata"),
                    lineage = lineage[id].orEmpty(), latitude = rs.getObject("latitude") as Double?, longitude = rs.getObject("longitude") as Double?,
                    elevationMeters = elevation, traits = traits, annualPassengers = passengers,
                    closedOn = rs.getDate("operational_to")?.toLocalDate()?.toKx(),
                )
            }, ids
        )
        return out
    }

    override fun currentCodeHolders(codes: Set<String>): Map<String, String> {
        if (codes.isEmpty()) return emptyMap()
        val out = HashMap<String, String>()
        jdbc.query(
            "SELECT btrim(current_iata_code) AS code, geo_entity_id FROM airport_detail WHERE current_iata_code = ANY(?)",
            RowCallbackHandler { rs -> out[rs.getString("code")] = rs.getString("geo_entity_id") }, codes.toTypedArray()
        )
        return out
    }

    override fun aircraft(icaoCodes: Set<String>): Map<String, JourneyAircraft> {
        if (icaoCodes.isEmpty()) return emptyMap()
        val out = HashMap<String, JourneyAircraft>()
        jdbc.query(
            "SELECT icao_code, manufacturer, propulsion, produced_count, classic FROM aircraft_type WHERE icao_code = ANY(?)",
            RowCallbackHandler { rs ->
                out[rs.getString("icao_code")] = JourneyAircraft(
                    rs.getString("icao_code"), rs.getString("manufacturer"), rs.getString("propulsion"), rs.getInt("produced_count"), rs.getBoolean("classic")
                )
            }, icaoCodes.toTypedArray()
        )
        return out
    }

    override fun places(entityIds: Set<String>): Map<String, JourneyPlace> {
        if (entityIds.isEmpty()) return emptyMap()
        val out = HashMap<String, JourneyPlace>()
        jdbc.query(
            """SELECT e.id, e.entity_type,
                      COALESCE(ap.latitude, ST_Y(pt.p)) AS lat, COALESCE(ap.longitude, ST_X(pt.p)) AS lon,
                      COALESCE(ap.elevation_meters, pd.elevation_meters) AS elevation
                 FROM geo_entity e
                 LEFT JOIN airport_detail ap ON ap.geo_entity_id = e.id
                 LEFT JOIN place_detail pd ON pd.geo_entity_id = e.id
                 LEFT JOIN LATERAL (SELECT ST_PointOnSurface(g.geom) AS p FROM geo_entity_geometry g
                                     WHERE g.geo_entity_id = e.id
                                     ORDER BY (g.geometry_role = 'PRIMARY') DESC, g.id LIMIT 1) pt ON TRUE
                WHERE e.id = ANY(?)""".trimIndent(),
            RowCallbackHandler { rs ->
                out[rs.getString("id")] = JourneyPlace(
                    rs.getString("id"), GeoType.valueOf(rs.getString("entity_type")),
                    rs.getObject("lat") as Double?, rs.getObject("lon") as Double?, rs.getObject("elevation") as Int?,
                )
            }, entityIds.map(UUID::fromString).toTypedArray()
        )
        return out
    }

    // Same date fallback as the footprint's stops, so a trip's days and its presence rows agree.
    override fun completedTrips(userId: UUID): List<JourneyTripRow> = jdbc.query(
        """SELECT t.id AS trip_id, t.date_precision, t.starts_on AS local_start, t.ends_on AS local_end,
                  COALESCE(t.starts_on, (t.started_at AT TIME ZONE 'UTC')::date) AS starts_on,
                  COALESCE(t.ends_on, (t.ended_at AT TIME ZONE 'UTC')::date) AS ends_on, s.id AS stop_id
             FROM road_trip_entry t
             JOIN activity a ON a.id = t.activity_id AND a.user_id = t.user_id
             LEFT JOIN road_trip_city_stop s ON s.road_trip_id = t.id AND s.user_id = t.user_id AND NOT s.is_transit
            WHERE t.user_id = ? AND t.status = 'COMPLETED' AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'""".trimIndent(),
        { rs, _ -> rs.toRow() }, userId
    )

    private fun ResultSet.toRow() = JourneyTripRow(
        getString("trip_id"), getDate("starts_on")?.toLocalDate()?.toKx(), getDate("ends_on")?.toLocalDate()?.toKx(), getString("stop_id"),
        recordedSpan(getString("date_precision"), getDate("local_start")?.toLocalDate(), getDate("local_end")?.toLocalDate(), trip = true),
    )

    private fun java.time.LocalDate.toKx() = LocalDate(year, monthValue, dayOfMonth)
}
