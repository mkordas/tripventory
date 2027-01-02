package io.tripventory.geography.imports

import io.tripventory.geography.domain.ourAirportsEntityId
import io.tripventory.imports.domain.Rfc4180Parser
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.nio.charset.StandardCharsets
import java.util.UUID

data class AirportImportSummary(val processedRows: Int, val importedAirports: Int, val skippedRows: Int, val skippedDuplicateIata: Int)

/**
 * Ingests the public-domain OurAirports CSV by its stable `ident`; it never merges entities.
 * timezone_id is optional in enriched CSVs because the upstream airports.csv does not provide it.
 * If absent, the airport remains usable in autocomplete but schedule search fails closed.
 */
@Service
class OurAirportsImportService(
    private val jdbc: JdbcTemplate,
    private val passengers: io.tripventory.geography.infrastructure.jdbc.AirportPassengerReconciler,
    private val constituentLinks: io.tripventory.countries.application.ConstituentAirportLinker,
    private val facets: io.tripventory.geography.infrastructure.jdbc.AirportFacetReconciler,
    private val airportScores: io.tripventory.explore.application.ApprovedAirportScoreSeedRunner,
) {
    @Transactional
    fun import(csv: String): AirportImportSummary {
        require(csv.length <= 50_000_000) { "Airport catalogue CSV exceeds 50 MB" }
        val records = Rfc4180Parser.parse(csv)
        require(records.size >= 2) { "Airport CSV must contain a header and data" }
        val headers = records.first().values.map { it.trim().lowercase() }
        val required = setOf("ident", "type", "name", "latitude_deg", "longitude_deg", "iso_country", "municipality", "iata_code")
        val missing = required - headers.toSet()
        require(missing.isEmpty()) { "Airport CSV is missing columns: ${missing.joinToString(", ")}" }
        val index = headers.withIndex().associate { it.value to it.index }
        fun CsvRowValue(record: io.tripventory.imports.domain.CsvRecord, key: String): String = record.values.getOrNull(index[key] ?: -1)?.trim().orEmpty()
        var imported = 0
        var skipped = 0
        var duplicateIata = 0
        val dataRows = records.drop(1)
        dataRows.forEach { row ->
            val ident = CsvRowValue(row, "ident")
            val name = CsvRowValue(row, "name")
            val type = CsvRowValue(row, "type")
            val latitude = CsvRowValue(row, "latitude_deg").toDoubleOrNull()
            val longitude = CsvRowValue(row, "longitude_deg").toDoubleOrNull()
            if (ident.isBlank() || name.isBlank() || latitude == null || longitude == null || latitude !in -90.0..90.0 || longitude !in -180.0..180.0) {
                skipped++; return@forEach
            }
            // Historical-only airfields keep their physical identity and dated lineage, not a current passenger code.
            val scheduledServiceRaw = CsvRowValue(row, "scheduled_service")
            val formerCivil = OurAirportsCommercialFilter.isFormerCivilReference(ident, type, scheduledServiceRaw)
            val iataCandidate = CsvRowValue(row, "iata_code").uppercase().takeIf {
                !type.equals("closed", true) && !formerCivil && it.matches(Regex("[A-Z0-9]{3}"))
            }
            val airportId = ourAirportsEntityId(ident)
            val duplicate = iataCandidate?.let { code ->
                jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM airport_detail WHERE current_iata_code = ? AND geo_entity_id <> ?)", Boolean::class.java, code, airportId) ?: false
            } ?: false
            val iata = if (duplicate) null else iataCandidate
            if (duplicate) duplicateIata++

            val countryCode = CsvRowValue(row, "iso_country").uppercase().takeIf { it.matches(Regex("[A-Z]{2}")) }
            val countryId = countryCode?.let { code -> jdbc.query(
                "SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha2 = ?", { rs, _ -> rs.getObject(1, UUID::class.java) }, code
            ).firstOrNull() }
            val municipality = CsvRowValue(row, "municipality").takeIf(String::isNotBlank)
            val matchedGeoNamesCityId = if (municipality != null && countryId != null) {
                findGeoNamesCity(municipality, countryId, latitude, longitude)
            } else null
            val cityId = if (matchedGeoNamesCityId != null) {
                matchedGeoNamesCityId
            } else if (municipality != null && countryCode != null) {
                // Keep a clearly source-scoped fallback only if GeoNames has no exact
                // country-scoped name match. A later OurAirports import can upgrade this link.
                val cityKey = "OURAIRPORTS_CITY:$countryCode:${municipality.lowercase()}"
                UUID.nameUUIDFromBytes(cityKey.toByteArray(StandardCharsets.UTF_8)).also { id ->
                    jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'CITY', ?) ON CONFLICT (id) DO NOTHING", id, municipality)
                    jdbc.update("INSERT INTO city_detail(geo_entity_id, settlement_kind) VALUES (?, 'CITY') ON CONFLICT (geo_entity_id) DO NOTHING", id)
                    jdbc.update("INSERT INTO geo_entity_identifier(id, geo_entity_id, identifier_type, identifier_value, source_code) VALUES (?, ?, 'OURAIRPORTS_CITY', ?, 'OURAIRPORTS') ON CONFLICT (id) DO NOTHING",
                        UUID.nameUUIDFromBytes("$cityKey:IDENT".toByteArray()), id, "$countryCode:${municipality.lowercase()}")
                }
            } else null
            val lifecycle = if (type.equals("closed", true)) "CLOSED" else "ACTIVE"
            jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'AIRPORT', ?, ?) ON CONFLICT (id) DO NOTHING", airportId, name, lifecycle)
            val icao = CsvRowValue(row, "gps_code").uppercase().takeIf { it.matches(Regex("[A-Z0-9]{4}")) }
            val timeZone = CsvRowValue(row, "timezone_id").takeIf { it.isNotBlank() }
            val websiteUrl = CsvRowValue(row, "home_link").takeIf { it.startsWith("https://", true) || it.startsWith("http://", true) }
            val wikipediaUrl = CsvRowValue(row, "wikipedia_link").takeIf { it.startsWith("https://", true) || it.startsWith("http://", true) }
            val scheduledService = when (scheduledServiceRaw.lowercase()) { "yes" -> true; "no" -> false; else -> null }
            val elevationMeters = CsvRowValue(row, "elevation_ft").toDoubleOrNull()?.let { Math.round(it * 0.3048).toInt() }?.takeIf { it in -500..6000 }
            val previousCityId = jdbc.query(
                "SELECT city_geo_entity_id FROM airport_detail WHERE geo_entity_id = ?",
                { rs, _ -> rs.getObject(1, UUID::class.java) }, airportId
            ).firstOrNull()
            jdbc.update(
                """INSERT INTO airport_detail(geo_entity_id, current_iata_code, current_icao_code, city_geo_entity_id,
                       country_geo_entity_id, latitude, longitude, timezone_id, source_ident, website_url, wikipedia_url,
                       scheduled_service, elevation_meters)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                   ON CONFLICT (geo_entity_id) DO UPDATE SET
                       current_iata_code = COALESCE(airport_detail.current_iata_code, EXCLUDED.current_iata_code),
                       current_icao_code = COALESCE(airport_detail.current_icao_code, EXCLUDED.current_icao_code),
                       city_geo_entity_id = CASE
                           WHEN EXISTS (SELECT 1 FROM geo_entity_identifier old_city_ref
                                         WHERE old_city_ref.geo_entity_id = airport_detail.city_geo_entity_id
                                           AND old_city_ref.identifier_type = 'OURAIRPORTS_CITY')
                           THEN COALESCE(EXCLUDED.city_geo_entity_id, airport_detail.city_geo_entity_id)
                           ELSE COALESCE(airport_detail.city_geo_entity_id, EXCLUDED.city_geo_entity_id)
                       END,
                       country_geo_entity_id = COALESCE(airport_detail.country_geo_entity_id, EXCLUDED.country_geo_entity_id),
                       latitude = COALESCE(airport_detail.latitude, EXCLUDED.latitude),
                       longitude = COALESCE(airport_detail.longitude, EXCLUDED.longitude),
                       timezone_id = COALESCE(airport_detail.timezone_id, EXCLUDED.timezone_id),
                       source_ident = EXCLUDED.source_ident,
                       website_url = EXCLUDED.website_url,
                       wikipedia_url = EXCLUDED.wikipedia_url,
                       scheduled_service = COALESCE(EXCLUDED.scheduled_service, airport_detail.scheduled_service),
                       elevation_meters = COALESCE(EXCLUDED.elevation_meters, airport_detail.elevation_meters)""".trimIndent(),
                airportId, iata, icao, cityId, countryId, latitude, longitude, timeZone, ident, websiteUrl, wikipediaUrl, scheduledService, elevationMeters
            )
            // Store canonical geography as explicit catalogue edges. These edges do not create
            // visits by themselves; VisitEpisodeService requires a separately enabled rule.
            if (cityId != null) {
                jdbc.update(
                    """DELETE FROM geo_entity_relationship
                         WHERE child_geo_entity_id = ? AND source_code = 'OURAIRPORTS'
                           AND relationship_type = 'LOCATED_IN' AND parent_geo_entity_id <> ?""".trimIndent(),
                    airportId, cityId
                )
                jdbc.update(
                    """INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
                       VALUES (?, ?, ?, 'LOCATED_IN', 'OURAIRPORTS') ON CONFLICT DO NOTHING""".trimIndent(),
                    UUID.nameUUIDFromBytes("OURAIRPORTS:$cityId:$airportId:LOCATED_IN".toByteArray()), cityId, airportId
                )
                if (previousCityId != null && previousCityId != cityId) {
                    jdbc.update(
                        """UPDATE geo_entity SET lifecycle_status = 'DEPRECATED', updated_at = now()
                             WHERE id = ?
                               AND EXISTS (SELECT 1 FROM geo_entity_identifier ref
                                            WHERE ref.geo_entity_id = geo_entity.id
                                              AND ref.identifier_type = 'OURAIRPORTS_CITY'
                                              AND ref.source_code = 'OURAIRPORTS')
                               AND NOT EXISTS (SELECT 1 FROM airport_detail WHERE city_geo_entity_id = geo_entity.id)
                               AND NOT EXISTS (SELECT 1 FROM road_trip_city_stop WHERE city_geo_entity_id = geo_entity.id)
                               AND NOT EXISTS (SELECT 1 FROM visit_episode WHERE geo_entity_id = geo_entity.id)
                               AND NOT EXISTS (SELECT 1 FROM collection_member WHERE geo_entity_id = geo_entity.id)""".trimIndent(),
                        previousCityId
                    )
                }
            }
            if (countryId != null && cityId != null) {
                jdbc.update(
                    """INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
                       VALUES (?, ?, ?, 'CONTAINS', 'OURAIRPORTS') ON CONFLICT DO NOTHING""".trimIndent(),
                    UUID.nameUUIDFromBytes("OURAIRPORTS:$countryId:$cityId:CONTAINS".toByteArray()), countryId, cityId
                )
            }
            jdbc.update("INSERT INTO geo_entity_geometry(id, geo_entity_id, geometry_role, geom, source_code) VALUES (?, ?, 'PRIMARY', ST_SetSRID(ST_Point(?, ?),4326), 'OURAIRPORTS') ON CONFLICT (id) DO NOTHING",
                UUID.nameUUIDFromBytes("OURAIRPORTS:$ident:POINT".toByteArray()), airportId, longitude, latitude)
            listOf("IATA" to iata, "ICAO" to icao).forEach { (kind, code) ->
                if (code != null) jdbc.update(
                    "INSERT INTO geo_entity_identifier(id, geo_entity_id, identifier_type, identifier_value, source_code) VALUES (?, ?, ?, ?, 'OURAIRPORTS') ON CONFLICT (id) DO NOTHING",
                    UUID.nameUUIDFromBytes("OURAIRPORTS:$ident:$kind".toByteArray()), airportId, kind, code
                )
            }
            imported++
        }
        passengers.reconcile() // airports added now get their curated passenger figure without a restart
        constituentLinks.reconcile() // and their constituent unit (England, Saba, ...) when the ISO country is split
        facets.reconcile() // hub proximity, special approaches and the closed-airport Vault
        airportScores.reconcileAvailable() // scores follow the actual imported airport catalogue
        return AirportImportSummary(dataRows.size, imported, skipped, duplicateIata)
    }

    /**
     * Applies the OurAirports `runways.csv` to existing airports (matched by `airport_ident`): the longest open runway length in metres
     * (`shortest_commercial_runway_meters`, low values mark extreme short-runway airports) and the surface of that runway when unusual
     * (`unusual_surface_code`). Unknown airports are skipped. Runway facets stay NULL until this file is imported.
     */
    @Transactional
    fun importRunways(csv: String): Int {
        require(csv.length <= 50_000_000) { "Runway CSV exceeds 50 MB" }
        val records = Rfc4180Parser.parse(csv)
        require(records.size >= 2) { "Runway CSV must contain a header and data" }
        val headers = records.first().values.map { it.trim().lowercase() }
        val missing = setOf("airport_ident", "length_ft", "surface", "closed") - headers.toSet()
        require(missing.isEmpty()) { "Runway CSV is missing columns: ${missing.joinToString(", ")}" }
        val idx = headers.withIndex().associate { it.value to it.index }
        fun cell(r: io.tripventory.imports.domain.CsvRecord, k: String) = r.values.getOrNull(idx[k] ?: -1)?.trim().orEmpty()
        val best = HashMap<String, Pair<Int, String?>>()
        records.drop(1).forEach { r ->
            if (cell(r, "closed") == "1") return@forEach
            val ident = cell(r, "airport_ident")
            val metres = cell(r, "length_ft").toDoubleOrNull()?.let { Math.round(it * 0.3048).toInt() }?.takeIf { it in 1..8000 } ?: return@forEach
            if (ident.isBlank()) return@forEach
            val current = best[ident]
            if (current == null || metres > current.first) best[ident] = metres to unusualSurface(cell(r, "surface"))
        }
        return applyRunwayFacets(best)
    }

    /** The expected digest identifies the complete upstream file, including unknown airports. */
    @Transactional
    fun importRunwayEdition(csv: String, expectedSha256: String): Int {
        require(csv.length <= 50_000_000) { "Runway CSV exceeds 50 MB" }
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(csv.toByteArray())
        val edition = java.util.HexFormat.of().formatHex(digest)
        require(edition.equals(expectedSha256, ignoreCase = true)) { "Runway edition checksum mismatch" }
        val rows = OurAirportsRunwayRowDecoder.decode(csv, edition)
        require(rows.isNotEmpty()) { "Empty runway edition" }
        val seen = HashSet<Pair<String, String>>()
        val best = HashMap<String, Pair<Int, String?>>()
        for (row in rows) {
            require(seen.add(row.airportIdent to row.rowId)) { "Duplicate runway identity" }
            if (row.closed == true) continue
            val metres = row.lengthMeters?.let { Math.round(it).toInt() }?.takeIf { it in 1..8000 } ?: continue
            if (metres > (best[row.airportIdent]?.first ?: 0)) {
                best[row.airportIdent] = metres to unusualSurface(row.surface.orEmpty())
            }
        }
        io.tripventory.geography.infrastructure.jdbc.AirportRunwayStore(jdbc).replaceEdition(rows)
        return applyRunwayFacets(best)
    }

    private fun applyRunwayFacets(best: Map<String, Pair<Int, String?>>): Int {
        // Airports whose runways are now all closed or unmeasurable lose their stale runway facets.
        jdbc.update(
            """UPDATE airport_detail SET shortest_commercial_runway_meters = NULL, unusual_surface_code = NULL
                WHERE (shortest_commercial_runway_meters IS NOT NULL OR unusual_surface_code IS NOT NULL)
                  AND source_ident IS NOT NULL AND source_ident <> ALL (?::text[])""",
            best.keys.toTypedArray()
        )
        var updated = 0
        best.forEach { (ident, v) ->
            updated += jdbc.update(
                """UPDATE airport_detail SET shortest_commercial_runway_meters = ?, unusual_surface_code = ?
                    WHERE source_ident = ?
                      AND (shortest_commercial_runway_meters, unusual_surface_code) IS DISTINCT FROM (?::integer, ?::varchar)""",
                v.first, v.second, ident, v.first, v.second
            )
        }
        return updated
    }

    private val PAVED_TOKENS = listOf("ASP", "CON", "PEM", "BIT", "PAVED", "TAR", "MAC")

    /** Maps OurAirports surface text to a closed code set; paved/common surfaces return null (not unusual). */
    private fun unusualSurface(raw: String): String? {
        val s = raw.uppercase()
        return when {
            s.isBlank() -> null
            PAVED_TOKENS.any { it in s } -> null // mixed surfaces such as ASP-GRS keep a paved main surface: not unusual
            "WATER" in s -> "WATER"
            "ICE" in s || "SNOW" in s -> "ICE_SNOW"
            "SAND" in s || "BEACH" in s -> "SAND"
            "GRVL" in s || "GRAVEL" in s || "COR" in s -> "GRAVEL"
            "TURF" in s || "GRASS" in s || "GRS" in s -> "GRASS"
            "DIRT" in s || "EARTH" in s || "CLAY" in s -> "DIRT"
            else -> null
        }
    }

    /** Prefer the nearest GeoNames populated place with an exact canonical or alternate name. */
    private fun findGeoNamesCity(municipality: String, countryId: UUID, latitude: Double, longitude: Double): UUID? = jdbc.query(
        """SELECT city.id
             FROM geo_entity city
             JOIN geo_entity_relationship country_link
               ON country_link.child_geo_entity_id = city.id
              AND country_link.parent_geo_entity_id = ?
              AND country_link.relationship_type = 'CONTAINS'
             JOIN geo_entity_external_id source_ref
               ON source_ref.geo_entity_id = city.id AND source_ref.source_code = 'GEONAMES'
             LEFT JOIN geo_entity_geometry point
               ON point.geo_entity_id = city.id AND point.geometry_role = 'PRIMARY'
            WHERE city.entity_type = 'CITY'
              AND (lower(city.canonical_name) = lower(?) OR EXISTS (
                    SELECT 1 FROM geo_entity_name alias
                     WHERE alias.geo_entity_id = city.id AND lower(alias.name) = lower(?)))
            ORDER BY CASE WHEN point.geom IS NULL THEN 1 ELSE 0 END,
                     ST_Distance(point.geom::geography, ST_SetSRID(ST_Point(?, ?), 4326)::geography),
                     city.id
            LIMIT 1""".trimIndent(),
        { rs, _ -> rs.getObject(1, UUID::class.java) },
        countryId, municipality, municipality, longitude, latitude
    ).firstOrNull()
}
