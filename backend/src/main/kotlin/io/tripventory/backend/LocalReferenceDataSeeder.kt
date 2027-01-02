package io.tripventory.backend

import io.tripventory.identity.LocalE2eFixtureAccounts
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.context.annotation.Profile
import org.springframework.core.annotation.Order
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import java.util.UUID

/** Synthetic, tiny reference catalogue for local development and deterministic tests only. */
@Component
@Profile("local")
@Order(1)
class LocalReferenceDataSeeder(
    private val jdbc: JdbcTemplate,
    @Value("\${tripventory.local.user-id}") private val localUserId: UUID,
    @Value("\${tripventory.local.e2e-parallel:false}") private val e2eParallel: Boolean = false,
    @Value("\${tripventory.local.e2e-knowledge-fixture:false}") private val e2eKnowledgeFixture: Boolean = false
) : ApplicationRunner {
    override fun run(args: ApplicationArguments) {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", localUserId)
        if (e2eParallel) {
            LocalE2eFixtureAccounts.userIds.forEach { id ->
                jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", id)
            }
        }
        // The visual knowledge scenario needs the physical SIN identity used by the shipped facts.
        // Use this public catalogue reference for both single- and dual-worker E2E launches only.
        if (e2eKnowledgeFixture) {
            val changi = UUID.nameUUIDFromBytes("OURAIRPORTS:WSSS".toByteArray(Charsets.UTF_8))
            if (jdbc.queryForObject("SELECT count(*) FROM airport_detail WHERE current_iata_code = 'SIN'", Int::class.java) == 0) {
                jdbc.update(
                    "INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'AIRPORT', 'Singapore Changi Airport', 'ACTIVE') ON CONFLICT (id) DO NOTHING",
                    changi,
                )
                jdbc.update(
                    """INSERT INTO airport_detail(geo_entity_id, current_iata_code, current_icao_code, source_ident, latitude, longitude, timezone_id)
                       VALUES (?, 'SIN', 'WSSS', 'WSSS', 1.3644, 103.9915, 'Asia/Singapore') ON CONFLICT (geo_entity_id) DO NOTHING""".trimIndent(),
                    changi,
                )
            }
            // The rarest-finds airport E2E scenario needs a real territory-linked airport with shipped passenger data.
            val sabaAirport = UUID.nameUUIDFromBytes("OURAIRPORTS:TNCS".toByteArray(Charsets.UTF_8))
            if (jdbc.queryForObject("SELECT count(*) FROM airport_detail WHERE current_iata_code = 'SAB'", Int::class.java) == 0) {
                jdbc.update(
                    "INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'AIRPORT', 'Juancho E. Yrausquin Airport', 'ACTIVE') ON CONFLICT (id) DO NOTHING",
                    sabaAirport,
                )
                jdbc.update(
                    """INSERT INTO airport_detail(geo_entity_id, current_iata_code, current_icao_code, source_ident, country_geo_entity_id, latitude, longitude, timezone_id, scheduled_service)
                       VALUES (?, 'SAB', 'TNCS', 'TNCS', '10000000-0000-4000-8000-000000000007'::uuid, 17.645330, -63.220514, 'America/Kralendijk', TRUE)
                       ON CONFLICT (geo_entity_id) DO NOTHING""".trimIndent(),
                    sabaAirport,
                )
                jdbc.update(
                    "INSERT INTO geo_entity_identifier(id, geo_entity_id, identifier_type, identifier_value, source_code) VALUES (?, ?, 'IATA', 'SAB', 'LOCAL_FIXTURE') ON CONFLICT (id) DO NOTHING",
                    UUID.nameUUIDFromBytes("OURAIRPORTS:TNCS:IATA".toByteArray(Charsets.UTF_8)),
                    sabaAirport,
                )
                jdbc.update(
                    "INSERT INTO geo_entity_identifier(id, geo_entity_id, identifier_type, identifier_value, source_code) VALUES (?, ?, 'ICAO', 'TNCS', 'LOCAL_FIXTURE') ON CONFLICT (id) DO NOTHING",
                    UUID.nameUUIDFromBytes("OURAIRPORTS:TNCS:ICAO".toByteArray(Charsets.UTF_8)),
                    sabaAirport,
                )
            }
        }
        // The sequential catalogue UUIDs include real territories (…0004 is Montserrat).
        val fixtureUsId = UUID.nameUUIDFromBytes("LOCAL_FIXTURE:COUNTRY:US".toByteArray()).toString()
        val countries = listOf(
            CountrySeed("10000000-0000-4000-8000-000000000001", "Poland", "PL", "POL", 52.0, 19.0),
            CountrySeed("10000000-0000-4000-8000-000000000002", "Germany", "DE", "DEU", 51.0, 10.0),
            CountrySeed("10000000-0000-4000-8000-000000000003", "France", "FR", "FRA", 46.0, 2.0),
            CountrySeed(fixtureUsId, "United States", "US", "USA", 39.8, -98.6)
        )
        val countryIds = HashMap<String, UUID>() // fixture id -> id actually in the database
        countries.forEach { country ->
            // A catalogue sync or GeoNames import may already own this ISO code under another id
            // (the local demo imports cities before the backend starts): reuse it, never add a second row.
            val id = jdbc.query(
                "SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha2 = ? OR iso_3166_1_alpha3 = ? ORDER BY (geo_entity_id = ?) DESC LIMIT 1",
                { rs, _ -> rs.getObject(1, UUID::class.java) }, country.iso2, country.iso3, UUID.fromString(country.id)
            ).firstOrNull() ?: UUID.fromString(country.id)
            countryIds[country.id] = id
            jdbc.update(
                "INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'TERRITORIAL_UNIT', ?) ON CONFLICT (id) DO NOTHING",
                id, country.name
            )
            jdbc.update(
                """INSERT INTO territorial_unit_detail(geo_entity_id, unit_kind, iso_3166_1_alpha2, iso_3166_1_alpha3, center_latitude, center_longitude, map_key)
                   VALUES (?, 'SOVEREIGN_STATE', ?, ?, ?, ?, ?)
                   ON CONFLICT (geo_entity_id) DO UPDATE SET center_latitude = EXCLUDED.center_latitude,
                     center_longitude = EXCLUDED.center_longitude, map_key = COALESCE(territorial_unit_detail.map_key, EXCLUDED.map_key)""".trimIndent(),
                id, country.iso2, country.iso3, country.centerLat, country.centerLon, country.iso3
            )
            listOf("UN_MEMBER_STATE", "SOVEREIGN_STATE", "ISO_3166_1_ENTITY").forEach { category ->
                jdbc.update(
                    "INSERT INTO geo_entity_country_category(geo_entity_id, category_code, source_code) VALUES (?, ?, 'LOCAL_FIXTURE') ON CONFLICT DO NOTHING",
                    id, category
                )
            }
            jdbc.update(
                "INSERT INTO geo_entity_geometry(id, geo_entity_id, geometry_role, geom, source_code) VALUES (?, ?, 'MAP_CENTER', ST_SetSRID(ST_Point(?, ?), 4326), 'LOCAL_FIXTURE') ON CONFLICT (id) DO UPDATE SET geom = EXCLUDED.geom",
                UUID.nameUUIDFromBytes("LOCAL_FIXTURE:COUNTRY_CENTER:${country.iso3}".toByteArray()), id, country.centerLon, country.centerLat
            )
        }
        val cities = listOf(
            CitySeed("20000000-0000-4000-8000-000000000001", "Kraków", 50.0647, 19.9445, 779000),
            CitySeed("20000000-0000-4000-8000-000000000002", "Frankfurt", 50.1109, 8.6821, 773000),
            CitySeed("20000000-0000-4000-8000-000000000003", "Paris", 48.8566, 2.3522, 2100000),
            CitySeed("20000000-0000-4000-8000-000000000004", "Farmington", 36.7281, -108.2187, 45000)
        )
        cities.forEach { city ->
            val id = UUID.fromString(city.id)
            jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'CITY', ?) ON CONFLICT (id) DO NOTHING", id, city.name)
            jdbc.update("INSERT INTO city_detail(geo_entity_id, settlement_kind, population) VALUES (?, 'CITY', ?) ON CONFLICT (geo_entity_id) DO UPDATE SET population = EXCLUDED.population", id, city.population)
            jdbc.update(
                "INSERT INTO geo_entity_geometry(id, geo_entity_id, geometry_role, geom, source_code) VALUES (?, ?, 'PRIMARY', ST_SetSRID(ST_Point(?, ?), 4326), 'LOCAL_FIXTURE') ON CONFLICT (id) DO UPDATE SET geom = EXCLUDED.geom",
                UUID.nameUUIDFromBytes("LOCAL_FIXTURE:CITY_POINT:${city.id}".toByteArray()), id, city.longitude, city.latitude
            )
        }
        // Local reference cities are linked to their sovereign country so the travel-log
        // summary can count countries from canonical geography, not from text heuristics.
        listOf(
            Triple("10000000-0000-4000-8000-000000000001", "20000000-0000-4000-8000-000000000001", "PL"),
            Triple("10000000-0000-4000-8000-000000000002", "20000000-0000-4000-8000-000000000002", "DE"),
            Triple("10000000-0000-4000-8000-000000000003", "20000000-0000-4000-8000-000000000003", "FR")
        ).forEach { (countryId, cityId, code) ->
            jdbc.update(
                "INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, 'CONTAINS', 'LOCAL_FIXTURE') ON CONFLICT DO NOTHING",
                UUID.nameUUIDFromBytes("LOCAL_FIXTURE:$countryId:$cityId".toByteArray()), countryIds.getValue(countryId), UUID.fromString(cityId)
            )
            if (code == "FR") {
                val referenceCityId = UUID.fromString(cityId)
                jdbc.update(
                    """INSERT INTO geo_entity_name(id, geo_entity_id, name, language_tag, name_type, source_code)
                       SELECT ?, e.id, 'Paryż', 'pl', 'ALIAS', 'LOCAL_FIXTURE'
                       FROM geo_entity e
                       WHERE e.id = ? AND e.entity_type = 'CITY' AND e.canonical_name = 'Paris'
                         AND EXISTS (SELECT 1 FROM geo_entity_relationship r
                             WHERE r.child_geo_entity_id = e.id AND r.parent_geo_entity_id = ?
                               AND r.relationship_type = 'CONTAINS' AND r.source_code = 'LOCAL_FIXTURE')
                         AND NOT EXISTS (SELECT 1 FROM geo_entity_name n WHERE n.geo_entity_id = e.id
                             AND (lower(n.language_tag) = 'pl' OR lower(n.language_tag) LIKE 'pl-%'))
                       ON CONFLICT DO NOTHING""".trimIndent(),
                    UUID.nameUUIDFromBytes("LOCAL_FIXTURE:CITY_NAME:$cityId:pl".toByteArray()),
                    referenceCityId, countryIds.getValue(countryId),
                )
            }
        }
        val airports = listOf(
            AirportSeed("30000000-0000-4000-8000-000000000001", "KRK", "EPKK", "Kraków John Paul II International Airport", "20000000-0000-4000-8000-000000000001", "10000000-0000-4000-8000-000000000001", 50.0777, 19.7848, "Europe/Warsaw"),
            AirportSeed("30000000-0000-4000-8000-000000000002", "FRA", "EDDF", "Frankfurt Airport", "20000000-0000-4000-8000-000000000002", "10000000-0000-4000-8000-000000000002", 50.0379, 8.5622, "Europe/Berlin"),
            AirportSeed("30000000-0000-4000-8000-000000000003", "CDG", "LFPG", "Paris Charles de Gaulle Airport", "20000000-0000-4000-8000-000000000003", "10000000-0000-4000-8000-000000000003", 49.0097, 2.5479, "Europe/Paris"),
            // Enplanement-only fixture: FAA boardings are set by LocalReferenceEnplanementSeeder, with no passenger total.
            AirportSeed("30000000-0000-4000-8000-000000000005", "FMN", "KFMN", "Four Corners Regional Airport", "20000000-0000-4000-8000-000000000004", fixtureUsId, 36.7412, -108.2300, "America/Denver")
        )
        airports.forEach { airport ->
            // The local demo's one-time OurAirports import may already own this IATA code under its own id (airport_detail
            // has a unique current_iata_code): reuse that row instead of inserting a second airport with the same code.
            val existing = jdbc.query(
                "SELECT geo_entity_id FROM airport_detail WHERE current_iata_code = ? ORDER BY (geo_entity_id = ?) DESC LIMIT 1",
                { rs, _ -> rs.getObject(1, UUID::class.java) }, airport.iata, UUID.fromString(airport.id)
            ).firstOrNull()
            val id = existing ?: UUID.fromString(airport.id)
            jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'AIRPORT', ?) ON CONFLICT (id) DO NOTHING", id, airport.name)
            jdbc.update(
                """INSERT INTO airport_detail(geo_entity_id, current_iata_code, current_icao_code, city_geo_entity_id, country_geo_entity_id, latitude, longitude, timezone_id)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (geo_entity_id) DO UPDATE SET timezone_id = COALESCE(airport_detail.timezone_id, EXCLUDED.timezone_id)""".trimIndent(),
                id, airport.iata, airport.icao, UUID.fromString(airport.cityId), countryIds.getValue(airport.countryId), airport.lat, airport.lon, airport.timeZoneId
            )
            if (existing == null) { // a reused row already carries its imported identifiers
                jdbc.update(
                    "INSERT INTO geo_entity_identifier(id, geo_entity_id, identifier_type, identifier_value, source_code) VALUES (?, ?, 'IATA', ?, 'LOCAL_FIXTURE') ON CONFLICT (id) DO NOTHING",
                    UUID.nameUUIDFromBytes("${airport.id}:IATA".toByteArray()), id, airport.iata
                )
                jdbc.update(
                    "INSERT INTO geo_entity_identifier(id, geo_entity_id, identifier_type, identifier_value, source_code) VALUES (?, ?, 'ICAO', ?, 'LOCAL_FIXTURE') ON CONFLICT (id) DO NOTHING",
                    UUID.nameUUIDFromBytes("${airport.id}:ICAO".toByteArray()), id, airport.icao
                )
            }
        }
    }

    private data class CountrySeed(
        val id: String, val name: String, val iso2: String, val iso3: String,
        val centerLat: Double, val centerLon: Double
    )
    private data class CitySeed(val id: String, val name: String, val latitude: Double, val longitude: Double, val population: Long)
    private data class AirportSeed(
        val id: String, val iata: String, val icao: String, val name: String,
        val cityId: String, val countryId: String, val lat: Double, val lon: Double, val timeZoneId: String
    )
}

/**
 * Gives the enplanement-only fixture airport its FAA CY2025 boarding count. Runs after the shipped-catalogue reconciler
 * (order 20), which clears enplanement counts for airports it does not own. No passenger total is written.
 */
@Component
@Profile("local")
@Order(21)
class LocalReferenceEnplanementSeeder(private val jdbc: JdbcTemplate) : ApplicationRunner {
    override fun run(args: ApplicationArguments) {
        // The curated demo row marks FMN as not scheduled. Setting it here keeps the E2E fixture on the same footing, so the
        // commercial gate under test admits FMN only through its verified boardings.
        jdbc.update(
            "UPDATE airport_detail SET scheduled_service = FALSE WHERE current_iata_code = ? AND scheduled_service IS NULL",
            "FMN"
        )
        // The reconciler normally supplies this count first; the write only fills the gap when it did not.
        jdbc.update(
            """UPDATE airport_detail SET annual_enplanements = ?, enplanements_year = ?, enplanements_source = ?
               WHERE current_iata_code = ? AND annual_passengers IS NULL AND annual_enplanements IS NULL""".trimIndent(),
            7643L, 2025, "https://example.invalid/tripventory-local-fixture/enplanements", "FMN"
        )
    }
}

/** Seed the fictional browser fixture after AirportFacetSeeder (order 30) reconciles the real manifest. */
@Component
@Profile("local")
@Order(40)
class LocalHistoricAirportFixtureSeeder(private val jdbc: JdbcTemplate) : ApplicationRunner {
    override fun run(args: ApplicationArguments) {
        val germanyId = jdbc.queryForObject(
            "SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha2 = 'DE'",
            UUID::class.java
        )
        jdbc.update(
            "INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'AIRPORT', 'Sample Harbour Airport', 'CLOSED') ON CONFLICT (id) DO NOTHING",
            FIXTURE_ID
        )
        // A previous startup already inserted this row; reconciliation removed its
        // unsourced-for-production fields. Restore only the reserved synthetic airport.
        jdbc.update(
            """INSERT INTO airport_detail(geo_entity_id, current_iata_code, country_geo_entity_id, latitude, longitude,
                   timezone_id, operational_to, vaulted_historic_tier, vaulted_source)
               VALUES (?, 'X0Z', ?, 53.55, 10.00, 'Europe/Berlin', DATE '1998-07-06', 'MYTHIC', 'LOCAL_FIXTURE')
               ON CONFLICT (geo_entity_id) DO UPDATE SET operational_to = EXCLUDED.operational_to,
                   vaulted_historic_tier = EXCLUDED.vaulted_historic_tier, vaulted_source = EXCLUDED.vaulted_source
               WHERE airport_detail.current_iata_code = 'X0Z'""".trimIndent(),
            FIXTURE_ID, germanyId
        )
    }

    private companion object {
        val FIXTURE_ID = UUID.fromString("30000000-0000-4000-8000-000000000004")
    }
}

/** Singapore becomes available after territory sync. Link only the browser fixture for the landing card. */
@Component
@Profile("local")
@Order(41)
class LocalChangiLandingFixture(
    private val jdbc: JdbcTemplate,
    @Value("\${tripventory.local.e2e-knowledge-fixture:false}") private val enabled: Boolean,
) : ApplicationRunner {
    override fun run(args: ApplicationArguments) {
        if (!enabled) return
        jdbc.update(
            """UPDATE airport_detail SET country_geo_entity_id = unit.geo_entity_id
               FROM territorial_unit_detail unit
               WHERE unit.iso_3166_1_alpha2 = 'SG' AND airport_detail.geo_entity_id = ?
                 AND current_iata_code = 'SIN' AND country_geo_entity_id IS NULL""".trimIndent(),
            UUID.nameUUIDFromBytes("OURAIRPORTS:WSSS".toByteArray(Charsets.UTF_8))
        )
    }
}

/**
 * The Polish Wrapped ranking scenario uses real airport records without importing an external catalogue.
 * Run only for the explicit local browser fixture, after TerritoryCatalogSyncService (order 5).
 * Codes, names and coordinates match the checked-in OurAirports calibration fixture.
 */
@Component
@Profile("local")
@Order(6)
class LocalWrappedRankingAirportFixture(
    private val jdbc: JdbcTemplate,
    @Value("\${tripventory.local.e2e-knowledge-fixture:false}") private val enabled: Boolean,
) : ApplicationRunner {
    @org.springframework.transaction.annotation.Transactional
    override fun run(args: ApplicationArguments) {
        if (!enabled) return
        val airports = listOf(
            RankingAirport("WAW", "EPWA", "Warsaw Chopin Airport", "PL", 52.165699, 20.9671, "Europe/Warsaw"),
            RankingAirport("AMS", "EHAM", "Amsterdam Airport Schiphol", "NL", 52.308601, 4.76389, "Europe/Amsterdam"),
            RankingAirport("AUA", "TNCA", "Queen Beatrix International Airport", "AW", 12.501056, -70.014281, "America/Aruba"),
            RankingAirport("BON", "TNCB", "Flamingo International Airport", "BQ", 12.131, -68.268501, "America/Kralendijk"),
        )
        for (airport in airports) {
            // A real catalogue supplied by a developer must never be replaced or duplicated.
            val id = UUID.nameUUIDFromBytes("OURAIRPORTS:${airport.icao}".toByteArray(Charsets.UTF_8))
            if (jdbc.queryForObject(
                    """SELECT count(*) FROM airport_detail WHERE current_iata_code = ? OR current_icao_code = ?
                       OR source_ident = ? OR geo_entity_id = ?""".trimIndent(),
                    Int::class.java, airport.iata, airport.icao, airport.icao, id,
                ) != 0) continue
            val country = requireNotNull(jdbc.queryForObject(
                "SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha2 = ?",
                UUID::class.java, airport.iso2,
            ))
            jdbc.update(
                "INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'AIRPORT', ?, 'ACTIVE') ON CONFLICT (id) DO NOTHING",
                id, airport.name,
            )
            jdbc.update(
                """INSERT INTO airport_detail(geo_entity_id, current_iata_code, current_icao_code, source_ident,
                    country_geo_entity_id, latitude, longitude, timezone_id, scheduled_service)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, TRUE) ON CONFLICT (geo_entity_id) DO NOTHING""".trimIndent(),
                id, airport.iata, airport.icao, airport.icao, country, airport.lat, airport.lon, airport.zone,
            )
            for ((type, code) in listOf("IATA" to airport.iata, "ICAO" to airport.icao)) {
                jdbc.update(
                    """INSERT INTO geo_entity_identifier(id, geo_entity_id, identifier_type, identifier_value, source_code)
                       VALUES (?, ?, ?, ?, 'LOCAL_FIXTURE') ON CONFLICT (id) DO NOTHING""".trimIndent(),
                    UUID.nameUUIDFromBytes("OURAIRPORTS:${airport.icao}:$type".toByteArray(Charsets.UTF_8)), id, type, code,
                )
            }
        }
    }

    private data class RankingAirport(
        val iata: String, val icao: String, val name: String, val iso2: String,
        val lat: Double, val lon: Double, val zone: String,
    )
}
