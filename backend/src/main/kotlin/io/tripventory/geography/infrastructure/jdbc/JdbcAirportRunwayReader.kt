package io.tripventory.geography.infrastructure.jdbc

import io.tripventory.geography.api.AirportRunwayEndResponse
import io.tripventory.geography.api.AirportRunwayResponse
import io.tripventory.geography.application.AirportRunwayReader
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.util.UUID

@Repository
class JdbcAirportRunwayReader(private val jdbc: JdbcTemplate) : AirportRunwayReader {
    override fun forAirport(airportId: UUID): List<AirportRunwayResponse> = jdbc.query(
        """SELECT runway_id, source_edition, length_meters, width_meters, surface, lighted, closed,
                  le_designator, le_latitude, le_longitude, le_elevation_meters,
                  le_true_heading_degrees, le_displaced_threshold_meters,
                  he_designator, he_latitude, he_longitude, he_elevation_meters,
                  he_true_heading_degrees, he_displaced_threshold_meters
           FROM airport_runway WHERE airport_id = ?
           ORDER BY le_designator COLLATE "C" NULLS LAST, he_designator COLLATE "C" NULLS LAST,
                    runway_id COLLATE "C" """,
        { rs, _ ->
            AirportRunwayResponse(
                runwayId = rs.getString("runway_id"),
                sourceEdition = rs.getString("source_edition"),
                lengthMeters = rs.getObject("length_meters") as Double?,
                widthMeters = rs.getObject("width_meters") as Double?,
                surface = rs.getString("surface"),
                lighted = rs.getObject("lighted") as Boolean?,
                closed = rs.getObject("closed") as Boolean?,
                le = rs.end("le"),
                he = rs.end("he")
            )
        },
        airportId
    )

    private fun ResultSet.end(prefix: String) = AirportRunwayEndResponse(
        designator = getString("${prefix}_designator"),
        latitude = getObject("${prefix}_latitude") as Double?,
        longitude = getObject("${prefix}_longitude") as Double?,
        elevationMeters = getObject("${prefix}_elevation_meters") as Double?,
        trueHeadingDegrees = getObject("${prefix}_true_heading_degrees") as Double?,
        displacedThresholdMeters = getObject("${prefix}_displaced_threshold_meters") as Double?
    )
}
