package io.tripventory.geography.infrastructure.jdbc

import io.tripventory.geography.application.AirportCodeLineage
import io.tripventory.geography.application.ConfirmedClosure
import io.tripventory.geography.application.IataHolding
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.LocalDate
import java.util.UUID

@Repository
class JdbcAirportCodeLineage(private val jdbc: JdbcTemplate) : AirportCodeLineage {
    override fun holdings(iata: String): List<IataHolding> = jdbc.query(
        """SELECT i.geo_entity_id, upper(i.identifier_value) AS iata, i.valid_from, i.valid_to, i.source_code, e.canonical_name,
                  COALESCE(btrim(a.current_icao_code), btrim(a.source_ident)) AS icao
             FROM geo_entity_identifier i
             JOIN geo_entity e ON e.id = i.geo_entity_id
             JOIN airport_detail a ON a.geo_entity_id = i.geo_entity_id
            WHERE i.identifier_type = 'IATA_LINEAGE' AND upper(i.identifier_value) = upper(?)
            ORDER BY i.valid_from NULLS FIRST, i.id""",
        { rs, _ -> map(rs) }, iata
    )

    override fun closure(airportId: UUID): ConfirmedClosure? = jdbc.query(
        "SELECT operational_to, vaulted_source FROM airport_detail WHERE geo_entity_id = ? AND operational_to IS NOT NULL AND vaulted_source IS NOT NULL",
        { rs, _ -> ConfirmedClosure(rs.getObject("operational_to", LocalDate::class.java), rs.getString("vaulted_source")) }, airportId
    ).firstOrNull()

    override fun iataOn(airportId: UUID, date: LocalDate): String? =
        jdbc.queryForObject("SELECT airport_iata_on(?, ?)", String::class.java, airportId, date)?.trim()?.takeIf(String::isNotBlank)

    private fun map(rs: ResultSet) = IataHolding(
        airportId = rs.getObject("geo_entity_id", UUID::class.java), iata = rs.getString("iata"), icao = rs.getString("icao")?.takeIf(String::isNotBlank),
        name = rs.getString("canonical_name"), validFrom = rs.getObject("valid_from", LocalDate::class.java),
        validTo = rs.getObject("valid_to", LocalDate::class.java), source = rs.getString("source_code") ?: ""
    )
}
