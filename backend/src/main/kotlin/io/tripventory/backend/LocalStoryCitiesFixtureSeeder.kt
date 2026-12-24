package io.tripventory.backend

import org.slf4j.LoggerFactory
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.context.annotation.Profile
import org.springframework.core.annotation.Order
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import java.nio.charset.StandardCharsets
import java.util.UUID

/**
 * Local/E2E fixture cities for the Travel Story full-stack Web E2E scenario (TV-1170, §14).
 *
 * Runs at `@Order(25)` — AFTER `TerritoryCatalogSyncService` / `UnescoCatalogImporter` (`@Order(20)`)
 * and BEFORE `SignaturePlaceCatalogImporter` (`@Order(30)`), so real `WITHIN_CITY_BOUNDARY` links
 * (Siena -> 717, Assisi -> 990, Venice -> 394) are wired automatically in PostgreSQL/PostGIS.
 *
 * Never active outside the `local` Spring profile; always reuses existing territorial/city rows.
 */
@Component
@Profile("local")
@Order(25)
class LocalStoryCitiesFixtureSeeder(private val jdbc: JdbcTemplate) : ApplicationRunner {
    private val log = LoggerFactory.getLogger(LocalStoryCitiesFixtureSeeder::class.java)

    override fun run(args: ApplicationArguments) {
        val italyId = ensureCountry("ITA", "IT", "Italy", 42.5, 12.6)
        val austriaId = ensureCountry("AUT", "AT", "Austria", 47.5, 14.5)
        ensureCountry("POL", "PL", "Poland", 52.0, 19.0)

        val seeds = listOf(
            CitySeed(italyId, "Siena", 43.3188, 11.3308, "6541466"),
            CitySeed(italyId, "Assisi", 43.0707, 12.6196, "6538612"),
            CitySeed(italyId, "Florence", 43.7696, 11.2558, null),
            CitySeed(italyId, "Pisa", 43.7228, 10.4017, "6542122"),
            CitySeed(italyId, "Venice", 45.4408, 12.3155, null),
            CitySeed(italyId, "Rome", 41.9028, 12.4964, "3169070"),
            CitySeed(austriaId, "Mariazell", 47.7728, 15.3164, null)
        )
        seeds.forEach(::ensureCity)
        log.info("Ensured {} local Travel Story fixture cities", seeds.size)
    }

    private fun ensureCountry(alpha3: String, alpha2: String, name: String, lat: Double, lon: Double): UUID {
        jdbc.query(
            "SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha3 = ? OR iso_3166_1_alpha2 = ? LIMIT 1",
            { rs, _ -> rs.getObject(1, UUID::class.java) }, alpha3, alpha2
        ).firstOrNull()?.let { return it }

        val id = deterministicUuid("LOCAL_STORY_FIXTURE:COUNTRY:$alpha3")
        jdbc.update(
            "INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'TERRITORIAL_UNIT', ?, 'ACTIVE') ON CONFLICT (id) DO NOTHING",
            id, name
        )
        jdbc.update(
            """INSERT INTO territorial_unit_detail(geo_entity_id, unit_kind, iso_3166_1_alpha2, iso_3166_1_alpha3, center_latitude, center_longitude, map_key)
               VALUES (?, 'SOVEREIGN_STATE', ?, ?, ?, ?, ?) ON CONFLICT (geo_entity_id) DO NOTHING""".trimIndent(),
            id, alpha2, alpha3, lat, lon, alpha3
        )
        jdbc.update(
            "INSERT INTO geo_entity_country_category(geo_entity_id, category_code, source_code) VALUES (?, 'UN_MEMBER_STATE', 'LOCAL_FIXTURE') ON CONFLICT DO NOTHING",
            id
        )
        jdbc.update(
            """INSERT INTO geo_entity_geometry(id, geo_entity_id, geometry_role, geom, source_code)
               VALUES (?, ?, 'MAP_CENTER', ST_SetSRID(ST_Point(?, ?), 4326), 'LOCAL_FIXTURE')
               ON CONFLICT (id) DO NOTHING""".trimIndent(),
            deterministicUuid("LOCAL_STORY_FIXTURE:COUNTRY_GEOM:$alpha3"), id, lon, lat
        )
        return id
    }

    private fun ensureCity(seed: CitySeed) {
        val existingId = jdbc.query(
            """SELECT g.id FROM geo_entity g
                 JOIN geo_entity_relationship r ON r.child_geo_entity_id = g.id AND r.parent_geo_entity_id = ? AND r.relationship_type = 'LOCATED_IN'
                WHERE g.entity_type = 'CITY' AND lower(g.canonical_name) = lower(?) AND g.lifecycle_status = 'ACTIVE'
                LIMIT 1""".trimIndent(),
            { rs, _ -> rs.getObject(1, UUID::class.java) }, seed.countryId, seed.name
        ).firstOrNull()

        val cityId = existingId ?: deterministicUuid("LOCAL_STORY_FIXTURE:CITY:${seed.countryId}:${seed.name}").also { id ->
            jdbc.update(
                "INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'CITY', ?, 'ACTIVE') ON CONFLICT (id) DO NOTHING",
                id, seed.name
            )
            jdbc.update(
                "INSERT INTO city_detail(geo_entity_id, settlement_kind) VALUES (?, 'CITY') ON CONFLICT (geo_entity_id) DO NOTHING",
                id
            )
            jdbc.update(
                """INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
                   VALUES (?, ?, ?, 'LOCATED_IN', 'LOCAL_STORY_FIXTURE') ON CONFLICT DO NOTHING""".trimIndent(),
                deterministicUuid("LOCAL_STORY_FIXTURE:CITY_COUNTRY:$id"), seed.countryId, id
            )
        }
        val hasGeom = jdbc.queryForObject(
            "SELECT count(*) FROM geo_entity_geometry WHERE geo_entity_id = ? AND geometry_role = 'PRIMARY'",
            Int::class.java, cityId
        ) ?: 0
        if (hasGeom == 0) {
            jdbc.update(
                """INSERT INTO geo_entity_geometry(id, geo_entity_id, geometry_role, geom, source_code)
                   VALUES (?, ?, 'PRIMARY', ST_SetSRID(ST_Point(?, ?), 4326), 'LOCAL_STORY_FIXTURE')
                   ON CONFLICT (id) DO NOTHING""".trimIndent(),
                deterministicUuid("LOCAL_STORY_FIXTURE:CITY_GEOM:$cityId"), cityId, seed.lon, seed.lat
            )
        }
        if (!seed.geoNamesId.isNullOrBlank()) {
            jdbc.update(
                """INSERT INTO geo_entity_external_id(id, geo_entity_id, source_code, external_id)
                   VALUES (?, ?, 'GEONAMES', ?) ON CONFLICT (source_code, external_id) DO NOTHING""".trimIndent(),
                deterministicUuid("LOCAL_STORY_FIXTURE:CITY_GN:${seed.geoNamesId}"), cityId, seed.geoNamesId
            )
        }
    }

    private data class CitySeed(
        val countryId: UUID,
        val name: String,
        val lat: Double,
        val lon: Double,
        val geoNamesId: String?
    )

    private fun deterministicUuid(seed: String): UUID =
        UUID.nameUUIDFromBytes(seed.toByteArray(StandardCharsets.UTF_8))
}
