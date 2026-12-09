package io.tripventory.geography.infrastructure.jdbc

import io.tripventory.geography.application.AirportSpecialApproachCatalog
import io.tripventory.geography.application.AirportVaultCatalog
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.core.annotation.Order
import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/**
 * Derives and seeds the Airport Collector facets on `airport_detail` (TV-220): the `150 km` major-hub proximity flag
 * (PostGIS `ST_DWithin` to active airports with `>= 1M` passengers), curated special approaches and the closed-airport Vault.
 * Idempotent; unchanged rows are not rewritten. The same-landmass condition of the rarity cap belongs to AirportRarity v2 (TV-221).
 */
@Component
class AirportFacetReconciler(
    private val jdbc: JdbcTemplate,
    private val snapshots: io.tripventory.geography.application.AirportSnapshotService,
    private val historicalCodes: HistoricalAirportCodeReconciler
) {
    private val log = org.slf4j.LoggerFactory.getLogger(AirportFacetReconciler::class.java)

    @Transactional
    fun reconcile() {
        reconcileHubProximity()
        reconcileSpecialApproaches()
        reconcileVault()
        historicalCodes.reconcile()
        snapshots.invalidate()
    }

    /** `true` when another ACTIVE airport with >= 1M passengers lies within 150 km, `false` otherwise; NULL when the airport has no coordinates. */
    internal fun reconcileHubProximity() {
        jdbc.update(
            """WITH hubs AS (
                   SELECT a.geo_entity_id, a.latitude, a.longitude
                     FROM airport_detail a JOIN geo_entity e ON e.id = a.geo_entity_id
                    WHERE a.annual_passengers >= 1000000 AND e.lifecycle_status = 'ACTIVE'
                      AND a.latitude IS NOT NULL AND a.longitude IS NOT NULL),
               flags AS (
                   SELECT a.geo_entity_id,
                          CASE WHEN a.latitude IS NULL OR a.longitude IS NULL THEN NULL
                               ELSE EXISTS (SELECT 1 FROM hubs h
                                             WHERE h.geo_entity_id <> a.geo_entity_id
                                               AND abs(h.latitude - a.latitude) <= 1.4  -- cheap prefilter: 150 km is < 1.4 degrees of latitude
                                               AND ST_DWithin(ST_SetSRID(ST_MakePoint(h.longitude, h.latitude), 4326)::geography,
                                                              ST_SetSRID(ST_MakePoint(a.longitude, a.latitude), 4326)::geography, 150000))
                          END AS near_hub
                     FROM airport_detail a)
               UPDATE airport_detail t SET within_150km_major_hub = f.near_hub
                 FROM flags f
                WHERE t.geo_entity_id = f.geo_entity_id AND t.within_150km_major_hub IS DISTINCT FROM f.near_hub"""
        )
    }

    internal fun reconcileSpecialApproaches() {
        val rows = AirportSpecialApproachCatalog.parse(read("catalogue/airport-special-approaches.tsv"))
        val idents = rows.map { it.ident }.toTypedArray()
        jdbc.update(
            """UPDATE airport_detail SET special_approach_code = NULL
                WHERE special_approach_code IS NOT NULL
                  AND NOT (coalesce(upper(current_icao_code) = ANY (?::text[]), false) OR coalesce(upper(source_ident) = ANY (?::text[]), false))""",
            idents, idents
        )
        rows.forEach { r ->
            val n = jdbc.update(
                """UPDATE airport_detail SET special_approach_code = ?
                    WHERE (upper(current_icao_code) = ? OR upper(source_ident) = ?) AND special_approach_code IS DISTINCT FROM ?""",
                r.code, r.ident, r.ident, r.code
            )
            if (n == 0) log.debug("special approach {} matched no changed airport", r.ident)
        }
    }

    internal fun reconcileVault() {
        val rows = AirportVaultCatalog.parse(read("catalogue/airport-historic-vault.tsv"))
        // Only permanently CLOSED airports are vaulted; clearing first keeps the table equal to the manifest.
        // operational_to is only filled while no vault source exists, so dropping a row never leaves an unsourced closure date behind.
        val sources = rows.map { it.source }.toTypedArray()
        jdbc.update("UPDATE airport_detail SET operational_to = NULL WHERE vaulted_source IS NOT NULL AND operational_to IS NOT NULL AND vaulted_source <> ALL (?::text[])", sources)
        jdbc.update("UPDATE airport_detail SET vaulted_historic_tier = NULL, vaulted_source = NULL WHERE vaulted_historic_tier IS NOT NULL")
        rows.forEach { r ->
            val n = jdbc.update(
                """UPDATE airport_detail a
                      SET vaulted_historic_tier = ?, vaulted_source = ?, operational_to = COALESCE(a.operational_to, ?::date)
                     FROM geo_entity e
                    WHERE e.id = a.geo_entity_id AND e.lifecycle_status = 'CLOSED'
                      AND (upper(a.current_icao_code) = ? OR upper(a.source_ident) = ? OR lower(e.canonical_name) = lower(?))""",
                r.tier.name, r.source, r.closedOn.toString(), r.ident, r.ident, r.name
            )
            if (n == 0) log.info("vault entry {} ({}) matches no CLOSED airport in the catalogue yet", r.ident, r.name)
        }
    }

    private fun read(path: String) = ClassPathResource(path).inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
}

/** Applies the facets at startup, after passenger figures (`@Order(20)`) so the hub flag sees them. */
@Component
@Order(30)
class AirportFacetSeeder(private val reconciler: AirportFacetReconciler) : ApplicationRunner {
    override fun run(args: ApplicationArguments) = reconciler.reconcile()
}
