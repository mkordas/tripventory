package io.tripventory.geography.infrastructure.jdbc

import io.tripventory.geography.imports.OurAirportsRunwayEnd
import io.tripventory.geography.imports.OurAirportsRunwayRow
import org.springframework.jdbc.core.JdbcTemplate

internal class AirportRunwayStore(private val jdbc: JdbcTemplate) {
    private val fields = listOf("source_edition", "length_meters", "width_meters", "surface", "lighted", "closed") +
        listOf("le", "he").flatMap { end ->
            listOf("designator", "latitude", "longitude", "elevation_meters", "true_heading_degrees",
                "displaced_threshold_meters").map { "${end}_$it" }
        }

    /** Called within the import transaction. Serialize writers without blocking detail reads. */
    fun replaceEdition(rows: List<OurAirportsRunwayRow>) {
        jdbc.execute("LOCK TABLE airport_runway IN SHARE ROW EXCLUSIVE MODE")
        jdbc.execute(
            """CREATE TEMP TABLE incoming_runway ON COMMIT DROP AS
               SELECT NULL::text AS ident, runway_id, ${fields.joinToString()}
               FROM airport_runway WITH NO DATA"""
        )
        val placeholders = List(fields.size + 2) { "?" }.joinToString()
        jdbc.batchUpdate("INSERT INTO incoming_runway VALUES ($placeholders)", rows, 500) { ps, row ->
            ps.setString(1, row.airportIdent)
            ps.setString(2, row.rowId)
            ps.setString(3, row.sourceEdition)
            ps.setObject(4, row.lengthMeters)
            ps.setObject(5, row.widthMeters)
            ps.setString(6, row.surface)
            ps.setObject(7, row.lighted)
            ps.setObject(8, row.closed)
            fun bindEnd(start: Int, end: OurAirportsRunwayEnd?) {
                ps.setString(start, end?.designator)
                ps.setObject(start + 1, end?.coordinates?.latitudeDegrees)
                ps.setObject(start + 2, end?.coordinates?.longitudeDegrees)
                ps.setObject(start + 3, end?.elevationMeters)
                ps.setObject(start + 4, end?.trueHeadingDegrees)
                ps.setObject(start + 5, end?.displacedThresholdMeters)
            }
            bindEnd(9, row.lowEnd)
            bindEnd(15, row.highEnd)
        }
        jdbc.execute(
            """CREATE TEMP TABLE matched_runway ON COMMIT DROP AS
               SELECT a.geo_entity_id AS airport_id, r.*
               FROM incoming_runway r JOIN airport_detail a ON a.source_ident = r.ident"""
        )
        require(jdbc.queryForObject("SELECT EXISTS (SELECT FROM matched_runway)", Boolean::class.java) == true) {
            "Runway edition matches no airports"
        }
        val columns = "airport_id, runway_id, ${fields.joinToString()}"
        jdbc.update(
            """INSERT INTO airport_runway ($columns)
               SELECT $columns FROM matched_runway
               ON CONFLICT (airport_id, runway_id) DO UPDATE SET
               ${fields.joinToString { "$it = EXCLUDED.$it" }}
               WHERE airport_runway.source_edition <> EXCLUDED.source_edition"""
        )
        jdbc.update(
            """DELETE FROM airport_runway a WHERE NOT EXISTS (
               SELECT FROM matched_runway r WHERE r.airport_id = a.airport_id AND r.runway_id = a.runway_id)"""
        )
        jdbc.execute("DROP TABLE matched_runway, incoming_runway")
    }
}
