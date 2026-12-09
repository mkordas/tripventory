package io.tripventory.geography.infrastructure.jdbc

import io.tripventory.geography.application.HistoricalIataCodeCatalog
import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import java.sql.Date
import java.util.UUID

/**
 * Seeds the dated IATA lineage (`geo_entity_identifier`, type `IATA_LINEAGE`) from `catalogue/airport-historical-codes.tsv` (TV-223).
 * Idempotent with deterministic ids; rows no longer in the manifest are removed. A manifest row that matches no airport (or more than one) is
 * skipped and logged, so lineage only ever links catalogue airports whose ident/name and lifecycle fit.
 */
@Component
class HistoricalAirportCodeReconciler(private val jdbc: JdbcTemplate) {
    private val log = org.slf4j.LoggerFactory.getLogger(HistoricalAirportCodeReconciler::class.java)

    fun reconcile() {
        val rows = HistoricalIataCodeCatalog.parse(ClassPathResource("catalogue/airport-historical-codes.tsv").inputStream.use { String(it.readBytes(), Charsets.UTF_8) })
        val kept = mutableListOf<UUID>()
        rows.forEach { r ->
            val matches = jdbc.queryForList(
                """SELECT a.geo_entity_id FROM airport_detail a JOIN geo_entity e ON e.id = a.geo_entity_id
                    WHERE (CASE ? WHEN 'ACTIVE' THEN e.lifecycle_status = 'ACTIVE' WHEN 'CLOSED' THEN e.lifecycle_status IN ('CLOSED', 'HISTORICAL') ELSE TRUE END)
                      AND ((?::text IS NOT NULL AND (upper(a.current_icao_code) = ? OR upper(a.source_ident) = ?)) OR lower(e.canonical_name) = lower(?))""",
                UUID::class.java, r.lifecycle, r.ident, r.ident, r.ident, r.name
            ).distinct()
            if (matches.size != 1) {
                log.info("IATA lineage {} for {} matches {} airports in the catalogue, skipped", r.iata, r.name, matches.size)
                return@forEach
            }
            val airportId = matches.single()
            val id = UUID.nameUUIDFromBytes("$airportId:IATA_LINEAGE:${r.iata}:${r.validFrom}".toByteArray())
            kept += id
            jdbc.update(
                """INSERT INTO geo_entity_identifier(id, geo_entity_id, identifier_type, identifier_value, valid_from, valid_to, source_code)
                   VALUES (?, ?, 'IATA_LINEAGE', ?, ?, ?, ?)
                   ON CONFLICT (id) DO UPDATE SET valid_to = EXCLUDED.valid_to, source_code = EXCLUDED.source_code""",
                id, airportId, r.iata, r.validFrom?.let { Date.valueOf(it) }, r.validTo?.let { Date.valueOf(it) }, r.source
            )
        }
        jdbc.update("DELETE FROM geo_entity_identifier WHERE identifier_type = 'IATA_LINEAGE' AND id <> ALL (?::uuid[])", kept.toTypedArray())
    }
}
