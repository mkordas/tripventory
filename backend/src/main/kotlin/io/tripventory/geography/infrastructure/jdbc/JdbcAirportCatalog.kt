package io.tripventory.geography.infrastructure.jdbc

import io.tripventory.geography.application.AirportCatalog
import io.tripventory.geography.domain.Airport
import io.tripventory.geography.domain.AirportCountryFlag
import io.tripventory.countries.infrastructure.jdbc.AIRPORT_CONSTITUENT_LATERAL
import io.tripventory.geography.api.LanguagePreferences
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class JdbcAirportCatalog(private val jdbc: JdbcTemplate) : AirportCatalog {
    override fun findByIataCode(iataCode: String): Airport? {
        val language = LanguagePreferences.fromAcceptLanguage("en")
        return jdbc.query(
            selectSql() + " WHERE upper(trim(a.current_iata_code)) = ?",
            { rs, _ -> mapAirport(rs) },
            *languageParams(language),
            iataCode
        ).firstOrNull()
    }

    override fun findByIdentifier(identifier: String, languageTag: String): Airport? {
        val language = LanguagePreferences.fromAcceptLanguage(languageTag)
        return jdbc.query(
            selectSql(includeFlag = true) + "\n" + """
                WHERE e.lifecycle_status IN ('ACTIVE', 'HISTORICAL', 'CLOSED')
                  AND (
                      upper(trim(a.current_iata_code)) = ?
                      OR upper(trim(a.current_icao_code)) = ?
                      OR upper(trim(a.source_ident)) = ?
                  )
                ORDER BY CASE
                    WHEN upper(trim(a.current_iata_code)) = ? THEN 0
                    WHEN upper(trim(a.current_icao_code)) = ? THEN 1
                    ELSE 2
                END,
                CASE e.lifecycle_status WHEN 'ACTIVE' THEN 0 ELSE 1 END,
                e.id
                LIMIT 1
            """.trimIndent(),
            { rs, _ -> mapAirport(rs).copy(countryFlag = mapCountryFlag(rs)) },
            *languageParams(language),
            language.exactTag, language.baseTag, language.exactTag, language.baseTag,
            identifier, identifier, identifier, identifier, identifier
        ).firstOrNull()
    }

    override fun search(query: String, limit: Int, languageTag: String): List<Airport> =
        searchInternal(query, limit, languageTag, iataOnly = false)

    override fun searchIata(query: String, limit: Int, languageTag: String): List<Airport> =
        searchInternal(query, limit, languageTag, iataOnly = true)

    private fun searchInternal(query: String, limit: Int, languageTag: String, iataOnly: Boolean): List<Airport> {
        val language = LanguagePreferences.fromAcceptLanguage(languageTag)
        val pattern = "%$query%"
        return jdbc.query(
            selectSql() + "\n" + """
                 WHERE e.lifecycle_status IN ('ACTIVE', 'HISTORICAL', 'CLOSED')
                   AND (? = FALSE OR a.current_iata_code IS NOT NULL)
                   AND (
                       e.canonical_name ILIKE ? OR a.current_iata_code ILIKE ? OR a.current_icao_code ILIKE ?
                       OR a.source_ident ILIKE ?
                       OR city.canonical_name ILIKE ? OR country.canonical_name ILIKE ?
                       OR EXISTS (SELECT 1 FROM geo_entity_name n WHERE n.geo_entity_id = e.id AND n.name ILIKE ?)
                       OR EXISTS (SELECT 1 FROM geo_entity_name n WHERE n.geo_entity_id = city.id AND n.name ILIKE ?)
                       OR EXISTS (SELECT 1 FROM geo_entity_name n WHERE n.geo_entity_id = country.id AND n.name ILIKE ?)
                   )
                 ORDER BY CASE WHEN upper(trim(a.current_iata_code)) = upper(?) THEN 0
                               WHEN upper(trim(a.current_icao_code)) = upper(?) THEN 1
                               WHEN upper(trim(a.source_ident)) = upper(?) THEN 2 ELSE 3 END,
                          e.canonical_name
                 LIMIT ?
            """.trimIndent(),
            { rs, _ -> mapAirport(rs) },
            *languageParams(language),
            iataOnly,
            pattern, pattern, pattern, pattern, pattern, pattern, pattern, pattern, pattern,
            query, query, query, limit
        )
    }

    override fun listIataAirports(): List<Airport> = jdbc.query(
        facetSelectSql() + """
            WHERE btrim(coalesce(a.current_iata_code, '')) <> ''
            ORDER BY a.current_iata_code, e.id""".trimIndent()
    ) { rs, _ -> mapFacets(rs) }

    override fun findByIds(ids: Set<UUID>): List<Airport> = if (ids.isEmpty()) emptyList() else jdbc.query(
        facetSelectSql() + """
            WHERE btrim(coalesce(a.current_iata_code, '')) <> '' AND e.id = ANY(?::uuid[])
            ORDER BY a.current_iata_code, e.id""".trimIndent(),
        { rs, _ -> mapFacets(rs) },
        ids.toTypedArray()
    )

    override fun findForRarity(ids: Set<UUID>, languageTag: String): List<Airport> {
        if (ids.isEmpty()) return emptyList()
        val language = LanguagePreferences.fromAcceptLanguage(languageTag)
        fun label(alias: String) = """COALESCE((SELECT n.name FROM geo_entity_name n
            WHERE n.geo_entity_id = $alias.id AND lower(n.language_tag) IN (?, ?, 'en')
            ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                     n.is_preferred_name DESC, n.name_type, n.name LIMIT 1), $alias.canonical_name)"""
        // An airport may point to Saba or directly to the Caribbean Netherlands.
        // Show the sovereign state in either case without changing visit credit.
        val sovereign = """(SELECT ${label("state")}
            FROM geo_entity_relationship overseas
            JOIN geo_entity state ON state.id = overseas.parent_geo_entity_id
            WHERE overseas.source_code = 'TRIPVENTORY_INTEGRAL_OVERSEAS'
              AND overseas.relationship_type = 'CONTAINS'
              AND (overseas.child_geo_entity_id = country.id OR overseas.child_geo_entity_id IN (
                  SELECT link.parent_geo_entity_id FROM geo_entity_relationship link
                  WHERE link.child_geo_entity_id = country.id AND link.source_code = 'TRIPVENTORY_SPECIAL'
                    AND link.relationship_type = 'CONTAINS'))
            ORDER BY state.id LIMIT 1)"""
        val location = """NULLIF(CONCAT_WS(' · ', ${label("country")}, $sovereign), '')"""
        return jdbc.query(
            facetSelectSql(label("e"), location) +
                "WHERE e.id = ANY(?::uuid[]) ORDER BY e.id",
            { rs, _ -> mapFacets(rs) },
            language.exactTag, language.baseTag, language.exactTag, language.baseTag,
            language.exactTag, language.baseTag, language.exactTag, language.baseTag,
            language.exactTag, language.baseTag, language.exactTag, language.baseTag, ids.toTypedArray()
        )
    }

    private fun facetSelectSql(
        airportLabel: String = "e.canonical_name",
        countryLabel: String = "country.canonical_name"
    ) = """SELECT e.id, a.current_iata_code, a.current_icao_code, $airportLabel AS canonical_name,
                  city.canonical_name AS city_name, $countryLabel AS country_name,
                  a.latitude, a.longitude, e.lifecycle_status, a.timezone_id,
                  a.source_ident, a.website_url, a.wikipedia_url, a.annual_passengers, a.passengers_year, a.passengers_source,
                  a.annual_enplanements, a.enplanements_year, a.enplanements_source,
                  a.scheduled_service, a.elevation_meters, a.shortest_commercial_runway_meters, a.unusual_surface_code,
                  a.within_150km_major_hub, a.special_approach_code, a.vaulted_historic_tier
             FROM airport_detail a
             JOIN geo_entity e ON e.id = a.geo_entity_id
             LEFT JOIN geo_entity city ON city.id = a.city_geo_entity_id
             LEFT JOIN geo_entity country ON country.id = a.country_geo_entity_id
""".trimIndent() + "\n"

    private fun mapFacets(rs: java.sql.ResultSet) = mapAirport(rs).copy(
        annualPassengers = rs.getObject("annual_passengers", Long::class.javaObjectType),
        passengersYear = rs.getObject("passengers_year", Int::class.javaObjectType),
        scheduledService = rs.getObject("scheduled_service", Boolean::class.javaObjectType),
        elevationMeters = rs.getObject("elevation_meters", Int::class.javaObjectType),
        shortestCommercialRunwayMeters = rs.getObject("shortest_commercial_runway_meters", Int::class.javaObjectType),
        unusualSurfaceCode = rs.getString("unusual_surface_code"),
        within150kmMajorHub = rs.getObject("within_150km_major_hub", Boolean::class.javaObjectType),
        specialApproachCode = rs.getString("special_approach_code"),
        vaultedHistoricTier = rs.getString("vaulted_historic_tier")
    )

    private fun languageParams(language: LanguagePreferences): Array<Any> = arrayOf(
        language.exactTag, language.baseTag, language.exactTag, language.baseTag,
        language.exactTag, language.baseTag, language.exactTag, language.baseTag,
        language.exactTag, language.baseTag, language.exactTag, language.baseTag
    )

    private fun selectSql(includeFlag: Boolean = false) = """
        SELECT e.id, a.current_iata_code, a.current_icao_code,
               COALESCE(airport_label.name, e.canonical_name) AS canonical_name,
               COALESCE(city_label.name, city.canonical_name) AS city_name,
               COALESCE(country_label.name, country.canonical_name) AS country_name,
               a.latitude, a.longitude, e.lifecycle_status, a.timezone_id,
               a.source_ident, a.website_url, a.wikipedia_url, a.annual_passengers, a.passengers_year, a.passengers_source,
               a.annual_enplanements, a.enplanements_year, a.enplanements_source
               ${if (includeFlag) """,
                   flag_unit.geo_entity_id AS flag_country_id,
                   COALESCE(flag_label.name, flag_entity.canonical_name) AS flag_country_name,
                   flag_unit.map_key AS flag_map_key,
                   flag_unit.iso_3166_1_alpha2 AS flag_iso_alpha2,
                   flag_unit.flag_asset_key AS flag_asset_key
               """ else ""}
          FROM airport_detail a
          JOIN geo_entity e ON e.id = a.geo_entity_id
          LEFT JOIN geo_entity city ON city.id = a.city_geo_entity_id
          LEFT JOIN geo_entity country ON country.id = a.country_geo_entity_id
          LEFT JOIN LATERAL (
              SELECT n.name FROM geo_entity_name n
               WHERE n.geo_entity_id = e.id AND lower(n.language_tag) IN (?, ?, 'en')
               ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                        n.is_preferred_name DESC, n.name_type, n.name LIMIT 1
          ) airport_label ON TRUE
          LEFT JOIN LATERAL (
              SELECT n.name FROM geo_entity_name n
               WHERE n.geo_entity_id = city.id AND lower(n.language_tag) IN (?, ?, 'en')
               ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                        n.is_preferred_name DESC, n.name_type, n.name LIMIT 1
          ) city_label ON TRUE
          LEFT JOIN LATERAL (
              SELECT n.name FROM geo_entity_name n
               WHERE n.geo_entity_id = country.id AND lower(n.language_tag) IN (?, ?, 'en')
               ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                        n.is_preferred_name DESC, n.name_type, n.name LIMIT 1
          ) country_label ON TRUE
          ${if (includeFlag) flagJoins() else ""}
    """.trimIndent()

    // Reuse the same source-qualified constituent edge as country counting, without
    // changing the airport's country or any visit/credit semantics.
    private fun flagJoins() = """
          ${AIRPORT_CONSTITUENT_LATERAL.replace("airport.geo_entity_id", "a.geo_entity_id")}
          LEFT JOIN territorial_unit_detail flag_unit
            ON flag_unit.geo_entity_id = COALESCE(constituent.constituent_id, country.id)
          LEFT JOIN geo_entity flag_entity ON flag_entity.id = flag_unit.geo_entity_id
          LEFT JOIN LATERAL (
              SELECT n.name FROM geo_entity_name n
               WHERE n.geo_entity_id = flag_entity.id AND lower(n.language_tag) IN (?, ?, 'en')
               ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                        n.is_preferred_name DESC, n.name_type, n.name LIMIT 1
          ) flag_label ON TRUE
    """.trimIndent()

    private fun mapCountryFlag(rs: java.sql.ResultSet): AirportCountryFlag? {
        val id = rs.getObject("flag_country_id", UUID::class.java) ?: return null
        val name = rs.getString("flag_country_name") ?: return null
        val iso = rs.getString("flag_iso_alpha2")?.trim()?.uppercase()?.takeIf { it.length == 2 && it.all { c -> c in 'A'..'Z' } }
        val asset = rs.getString("flag_asset_key")?.trim()?.takeIf(String::isNotBlank)
        val key = rs.getString("flag_map_key")?.takeIf(String::isNotBlank) ?: iso ?: asset ?: return null
        return AirportCountryFlag(id, name, key, iso, asset)
    }

    private fun mapAirport(rs: java.sql.ResultSet) = Airport(
        geoEntityId = rs.getObject("id", UUID::class.java),
        iataCode = rs.getString("current_iata_code")?.trim()?.takeIf(String::isNotBlank),
        icaoCode = rs.getString("current_icao_code")?.trim()?.takeIf(String::isNotBlank),
        name = rs.getString("canonical_name"),
        cityName = rs.getString("city_name"),
        countryName = rs.getString("country_name"),
        latitude = rs.getObject("latitude", Double::class.javaObjectType),
        longitude = rs.getObject("longitude", Double::class.javaObjectType),
        lifecycleStatus = rs.getString("lifecycle_status"),
        timeZoneId = rs.getString("timezone_id"),
        sourceIdent = rs.getString("source_ident"),
        websiteUrl = rs.getString("website_url"),
        wikipediaUrl = rs.getString("wikipedia_url"),
        annualPassengers = rs.getObject("annual_passengers", Long::class.javaObjectType),
        passengersYear = rs.getObject("passengers_year", Int::class.javaObjectType),
        passengersSource = rs.getString("passengers_source"),
        annualEnplanements = rs.getObject("annual_enplanements", Long::class.javaObjectType),
        enplanementsYear = rs.getObject("enplanements_year", Int::class.javaObjectType),
        enplanementsSource = rs.getString("enplanements_source")
    )
}
