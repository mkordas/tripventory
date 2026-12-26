package io.tripventory.achievements.infrastructure

import io.tripventory.achievements.application.MarginaliaCatalogue
import io.tripventory.shared.marginalia.MarginaliaCatalogueValues
import kotlinx.datetime.LocalDate
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowCallbackHandler
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class JdbcMarginaliaCatalogue(private val jdbc: JdbcTemplate) : MarginaliaCatalogue {
    override fun load(airportIds: Set<String>, aircraftCodes: Set<String>, language: String, today: LocalDate): MarginaliaCatalogueValues {
        val names = mutableMapOf<String, String>()
        val countries = mutableMapOf<String, String>()
        val aircraft = mutableMapOf<String, String>()
        if (airportIds.isNotEmpty()) jdbc.query(
            """SELECT a.geo_entity_id, a.country_geo_entity_id,
                      COALESCE((SELECT n.name FROM geo_entity_name n
                                 WHERE n.geo_entity_id = a.geo_entity_id AND lower(n.language_tag) = ?
                                 ORDER BY n.is_preferred_name DESC, n.name_type, n.name LIMIT 1),
                               g.canonical_name) AS label
                 FROM airport_detail a JOIN geo_entity g ON g.id = a.geo_entity_id
                WHERE a.geo_entity_id = ANY(?)""".trimIndent(),
            RowCallbackHandler { rs ->
                val id = rs.getString("geo_entity_id")
                rs.getString("country_geo_entity_id")?.let { countries[id] = it }
                label(rs.getString("label"))?.let { names[id] = it }
            }, language, airportIds.map(UUID::fromString).toTypedArray()
        )
        if (aircraftCodes.isNotEmpty()) jdbc.query(
            "SELECT icao_code, model FROM aircraft_type WHERE icao_code = ANY(?)",
            RowCallbackHandler { rs ->
                label(rs.getString("model"))?.let { aircraft[rs.getString("icao_code")] = it }
            }, aircraftCodes.toTypedArray()
        )
        // There is no verified airport-to-island, served-city or physical continent relation in this catalogue.
        return MarginaliaCatalogueValues(today, names, aircraft, countries)
    }

    private fun label(raw: String?): String? = raw?.trim()?.takeIf { it.length in 1..120 && it.none(Char::isISOControl) }
}
