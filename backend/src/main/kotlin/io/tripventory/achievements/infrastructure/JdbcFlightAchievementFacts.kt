package io.tripventory.achievements.infrastructure

import io.tripventory.achievements.application.CompletedFlightFact
import io.tripventory.achievements.application.FlightAchievementFacts
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID
import io.tripventory.shared.domain.FlightDistanceCalculator

@Repository
class JdbcFlightAchievementFacts(private val jdbc: JdbcTemplate) : FlightAchievementFacts {
    override fun completedFlights(userId: UUID): List<CompletedFlightFact> = jdbc.query(
        """
            SELECT f.activity_id, f.origin_airport_id,
                   CASE WHEN f.flight_status = 'DIVERTED'
                        THEN COALESCE(f.actual_destination_airport_id, f.destination_airport_id)
                        ELSE f.destination_airport_id END AS destination_airport_id,
                   f.aircraft_type_code, f.operating_carrier_code, f.marketing_carrier_code,
                   f.time_precision,
                   (f.flight_status <> 'DIVERTED' OR f.actual_destination_airport_id IS NOT NULL) AS actual_endpoint_known,
                   COALESCE(f.actual_departure_local::date, f.scheduled_departure_local::date,
                            f.scheduled_departure_date) AS departure_date,
                   o.latitude AS origin_lat, o.longitude AS origin_lon,
                   d.latitude AS destination_lat, d.longitude AS destination_lon,
                   o.country_geo_entity_id AS origin_territory, d.country_geo_entity_id AS destination_territory,
                   btrim(ot.iso_3166_1_alpha3) AS origin_iso3, btrim(dt.iso_3166_1_alpha3) AS destination_iso3,
                   o.city_geo_entity_id AS origin_city, d.city_geo_entity_id AS destination_city
              FROM activity a
              JOIN flight_activity f ON f.activity_id = a.id
              LEFT JOIN airport_detail o ON o.geo_entity_id = f.origin_airport_id
              LEFT JOIN airport_detail d ON d.geo_entity_id = CASE WHEN f.flight_status = 'DIVERTED'
                   THEN f.actual_destination_airport_id ELSE f.destination_airport_id END
              LEFT JOIN territorial_unit_detail ot ON ot.geo_entity_id = o.country_geo_entity_id
              LEFT JOIN territorial_unit_detail dt ON dt.geo_entity_id = d.country_geo_entity_id
             WHERE a.user_id = ?
               AND a.deleted_at IS NULL
               AND a.status <> 'SOFT_DELETED'
               AND f.flight_status IN ('COMPLETED', 'DIVERTED')
        """.trimIndent(),
        { rs, _ ->
            CompletedFlightFact(
                originAirportId = rs.getObject("origin_airport_id", UUID::class.java),
                destinationAirportId = rs.getObject("destination_airport_id", UUID::class.java),
                aircraftTypeCode = rs.getString("aircraft_type_code"),
                segmentId = rs.getString("activity_id"),
                operatingCarrierCode = rs.getString("operating_carrier_code"),
                marketingCarrierCode = rs.getString("marketing_carrier_code"),
                actualEndpointKnown = rs.getBoolean("actual_endpoint_known"),
                distanceKm = FlightDistanceCalculator.tryGreatCircleKm(
                    rs.getObject("origin_lat", Double::class.javaObjectType),
                    rs.getObject("origin_lon", Double::class.javaObjectType),
                    rs.getObject("destination_lat", Double::class.javaObjectType),
                    rs.getObject("destination_lon", Double::class.javaObjectType),
                ),
                originTerritoryId = rs.getObject("origin_territory", UUID::class.java),
                destinationTerritoryId = rs.getObject("destination_territory", UUID::class.java),
                originTerritoryIso3 = rs.getString("origin_iso3"),
                destinationTerritoryIso3 = rs.getString("destination_iso3"),
                originServedCityId = rs.getObject("origin_city", UUID::class.java),
                destinationServedCityId = rs.getObject("destination_city", UUID::class.java),
                departureYear = rs.getDate("departure_date")?.toLocalDate()?.year,
                departureMonth = rs.getDate("departure_date")?.toLocalDate()?.monthValue
                    ?.takeIf { rs.getString("time_precision") in setOf("EXACT_INSTANT", "DATE_ONLY", "MONTH") },
            )
        },
        userId,
    )
}
