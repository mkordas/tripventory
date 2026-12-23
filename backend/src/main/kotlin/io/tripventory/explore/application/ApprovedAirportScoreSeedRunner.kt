package io.tripventory.explore.application

import org.slf4j.LoggerFactory
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.core.annotation.Order
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.Date
import java.util.UUID

/** Publish repository-managed airport scores in one authoritative seed snapshot. */
@Service
@Order(27)
class ApprovedAirportScoreSeedRunner(private val jdbc: JdbcTemplate) : ApplicationRunner {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    override fun run(args: ApplicationArguments) {
        reconcileAvailable()
    }

    /** Airport import is optional at startup; reconcile again when actual catalogue rows arrive. */
    @Transactional
    fun reconcileAvailable() {
        publish(ApprovedAirportScoreSeeds.entries, reconcileSnapshot = true)
    }

    @Transactional
    internal fun publish(entries: List<ApprovedAirportScoreSeeds.Entry>, reconcileSnapshot: Boolean = false) {
        val targets = resolveTargets(entries, allowMissing = reconcileSnapshot)
        ensureNoBlockedSeeds(targets)
        if (targets.isNotEmpty()) {
            jdbc.batchUpdate(
                """
                INSERT INTO airport_score(geo_entity_id, wow, uniqueness, significance, atmosphere, experience,
                                          rationale, source, reviewed_on, review_reference, repository_managed)
                SELECT e.id, ?, ?, ?, ?, ?, ?, ?, ?, ?, TRUE
                FROM geo_entity e
                JOIN airport_detail a ON a.geo_entity_id = e.id
                WHERE e.id = ? AND upper(btrim(a.current_iata_code)) = ?
                  AND e.entity_type = 'AIRPORT' AND e.lifecycle_status = 'ACTIVE'
                ON CONFLICT (geo_entity_id) DO UPDATE SET
                    wow = EXCLUDED.wow, uniqueness = EXCLUDED.uniqueness, significance = EXCLUDED.significance,
                    atmosphere = EXCLUDED.atmosphere, experience = EXCLUDED.experience,
                    rationale = EXCLUDED.rationale, source = EXCLUDED.source, reviewed_on = EXCLUDED.reviewed_on,
                    review_reference = EXCLUDED.review_reference, repository_managed = TRUE
                WHERE (airport_score.repository_managed IS TRUE AND
                       (airport_score.wow, airport_score.uniqueness, airport_score.significance,
                        airport_score.atmosphere, airport_score.experience, airport_score.rationale,
                        airport_score.source, airport_score.reviewed_on, airport_score.review_reference)
                       IS DISTINCT FROM
                       (EXCLUDED.wow, EXCLUDED.uniqueness, EXCLUDED.significance, EXCLUDED.atmosphere,
                        EXCLUDED.experience, EXCLUDED.rationale, EXCLUDED.source, EXCLUDED.reviewed_on,
                        EXCLUDED.review_reference))
                   OR (airport_score.repository_managed IS NULL AND
                       (airport_score.wow, airport_score.uniqueness, airport_score.significance,
                        airport_score.atmosphere, airport_score.experience, airport_score.rationale,
                        airport_score.source, airport_score.reviewed_on, airport_score.review_reference)
                       IS NOT DISTINCT FROM
                       (EXCLUDED.wow, EXCLUDED.uniqueness, EXCLUDED.significance, EXCLUDED.atmosphere,
                        EXCLUDED.experience, EXCLUDED.rationale, EXCLUDED.source, EXCLUDED.reviewed_on,
                        EXCLUDED.review_reference))
                """.trimIndent(),
                targets.map { target ->
                    val score = target.entry.score
                    arrayOf<Any>(
                        score.wow, score.uniqueness, score.significance, score.atmosphere, score.experience,
                        score.rationale, score.source, Date.valueOf(target.entry.reviewedOn),
                        target.entry.reviewReference, target.geoEntityId, target.entry.iata,
                    )
                },
            )
        }
        ensurePublishedSeeds(targets)
        if (reconcileSnapshot) {
            jdbc.update(
                """
                DELETE FROM airport_score
                WHERE repository_managed IS TRUE
                  AND NOT (geo_entity_id = ANY(?))
                """.trimIndent(),
                targets.map { it.geoEntityId }.toTypedArray(),
            )
        }
    }

    private fun resolveTargets(entries: List<ApprovedAirportScoreSeeds.Entry>, allowMissing: Boolean): List<Target> {
        if (entries.isEmpty()) return emptyList()
        val rows = jdbc.query(
            """
            SELECT upper(btrim(a.current_iata_code)) AS iata, a.geo_entity_id
            FROM unnest(?::text[]) AS requested(iata)
            JOIN airport_detail a ON upper(btrim(a.current_iata_code)) = requested.iata
            JOIN geo_entity e ON e.id = a.geo_entity_id
            WHERE e.entity_type = 'AIRPORT' AND e.lifecycle_status = 'ACTIVE'
            """.trimIndent(),
            { rs, _ -> rs.getString("iata") to rs.getObject("geo_entity_id", UUID::class.java) },
            entries.map { it.iata }.toTypedArray(),
        )
        val byIata = rows.groupBy({ it.first }, { it.second })
        return entries.mapNotNull { entry ->
            val candidates = byIata[entry.iata].orEmpty()
            require(candidates.size <= 1) { "Ambiguous ACTIVE AIRPORT: airport:${entry.iata}" }
            val id = candidates.singleOrNull()
            if (id == null) {
                require(allowMissing) { "Airport score seed target is not an ACTIVE AIRPORT: airport:${entry.iata}" }
                log.info("Airport score seed airport:{} awaits catalogue import", entry.iata)
                null
            } else Target(entry, id)
        }
    }

    private fun ensureNoBlockedSeeds(targets: List<Target>) {
        if (targets.isEmpty()) return
        val blocked = jdbc.query(
            """
            SELECT target.iata
            FROM unnest(?::text[], ?::uuid[], ?::int[], ?::int[], ?::int[], ?::int[], ?::int[],
                        ?::text[], ?::text[], ?::date[], ?::text[])
                AS target(iata, geo_entity_id, wow, uniqueness, significance, atmosphere, experience,
                          rationale, source, reviewed_on, review_reference)
            JOIN airport_score s ON s.geo_entity_id = target.geo_entity_id
            WHERE s.repository_managed IS FALSE
               OR (s.repository_managed IS NULL AND
                   (s.wow, s.uniqueness, s.significance, s.atmosphere, s.experience, s.rationale,
                    s.source, s.reviewed_on, s.review_reference)
                   IS DISTINCT FROM
                   (target.wow, target.uniqueness, target.significance, target.atmosphere, target.experience,
                    target.rationale, target.source, target.reviewed_on, target.review_reference))
            ORDER BY target.iata
            """.trimIndent(),
            { rs, _ -> rs.getString("iata") },
            *seedParameters(targets),
        )
        if (blocked.isNotEmpty()) {
            error("Seed airport scores blocked by stored operator or legacy rows: ${blocked.joinToString(", ")}")
        }
    }

    /** Never treat a guarded upsert that was concurrently blocked or skipped as publication. */
    private fun ensurePublishedSeeds(targets: List<Target>) {
        if (targets.isEmpty()) return
        val missing = jdbc.query(
            """
            SELECT target.iata
            FROM unnest(?::text[], ?::uuid[], ?::int[], ?::int[], ?::int[], ?::int[], ?::int[],
                        ?::text[], ?::text[], ?::date[], ?::text[])
                AS target(iata, geo_entity_id, wow, uniqueness, significance, atmosphere, experience,
                          rationale, source, reviewed_on, review_reference)
            LEFT JOIN airport_score s ON s.geo_entity_id = target.geo_entity_id
            LEFT JOIN airport_detail a ON a.geo_entity_id = target.geo_entity_id
            LEFT JOIN geo_entity e ON e.id = target.geo_entity_id
            WHERE s.repository_managed IS DISTINCT FROM TRUE
               OR upper(btrim(a.current_iata_code)) IS DISTINCT FROM target.iata
               OR e.entity_type IS DISTINCT FROM 'AIRPORT'
               OR e.lifecycle_status IS DISTINCT FROM 'ACTIVE'
               OR (s.wow, s.uniqueness, s.significance, s.atmosphere, s.experience,
                   s.rationale, s.source, s.reviewed_on, s.review_reference)
                  IS DISTINCT FROM
                  (target.wow, target.uniqueness, target.significance, target.atmosphere, target.experience,
                   target.rationale, target.source, target.reviewed_on, target.review_reference)
            ORDER BY target.iata
            """.trimIndent(),
            { rs, _ -> rs.getString("iata") },
            *seedParameters(targets),
        )
        check(missing.isEmpty()) { "Airport score seed publication incomplete: ${missing.joinToString(", ")}" }
    }

    private fun seedParameters(targets: List<Target>): Array<Any> = arrayOf(
            targets.map { it.entry.iata }.toTypedArray(),
            targets.map { it.geoEntityId }.toTypedArray(),
            targets.map { it.entry.score.wow }.toTypedArray(),
            targets.map { it.entry.score.uniqueness }.toTypedArray(),
            targets.map { it.entry.score.significance }.toTypedArray(),
            targets.map { it.entry.score.atmosphere }.toTypedArray(),
            targets.map { it.entry.score.experience }.toTypedArray(),
            targets.map { it.entry.score.rationale }.toTypedArray(),
            targets.map { it.entry.score.source }.toTypedArray(),
            targets.map { Date.valueOf(it.entry.reviewedOn) }.toTypedArray(),
            targets.map { it.entry.reviewReference }.toTypedArray()
    )

    private data class Target(val entry: ApprovedAirportScoreSeeds.Entry, val geoEntityId: UUID)
}
