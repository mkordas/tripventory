package io.tripventory.explore.application

import io.tripventory.geography.application.PlaceSnapshotService
import io.tripventory.geography.unesco.UnescoCatalogLoader
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.core.annotation.Order
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.Date
import java.util.UUID

/** Publish repository-managed rows after curated and UNESCO catalogue sync, without overwriting operator edits. */
@Service
@Order(26)
class ApprovedSightScoreSeedRunner(
    private val jdbc: JdbcTemplate,
    private val placeSnapshots: PlaceSnapshotService,
    private val unescoCatalogue: UnescoCatalogLoader,
) : ApplicationRunner {
    @Transactional
    override fun run(args: ApplicationArguments) {
        publish(ApprovedSightScoreSeeds.entries, reconcileSnapshot = true)
    }

    internal fun publish(entries: List<ApprovedSightScoreSeeds.Entry>, reconcileSnapshot: Boolean = false) {
        val targets = ApprovedSightScoreSeeds.publicationTargets(unescoCatalogue.curatedLinks, entries)
        if (targets.isEmpty()) {
            // A complete, valid snapshot may contain only non-canonical entries.
            // A partial publication still has no authority to remove other scores.
            if (reconcileSnapshot && jdbc.update("DELETE FROM sight_score WHERE repository_managed IS TRUE") > 0) {
                placeSnapshots.invalidate()
            }
            return
        }
        ensureNoBlockedSeeds(targets)
        val batch = targets.map { (item, binding, reconciledId) ->
            val score = item.score
            arrayOf<Any>(
                score.wow, score.uniqueness, score.significance, score.atmosphere, score.experience, score.rationale,
                score.source, Date.valueOf(ApprovedSightScoreSeeds.REVIEWED_ON), ApprovedSightScoreSeeds.REVIEW_REFERENCE,
                binding.sourceCode, binding.externalId, binding.expectedId, reconciledId ?: binding.expectedId,
            )
        }
        val counts = jdbc.batchUpdate(
            """
            INSERT INTO sight_score(geo_entity_id, wow, uniqueness, significance, atmosphere, experience,
                                    rationale, source, reviewed_on, review_reference, repository_managed)
            SELECT e.id, ?, ?, ?, ?, ?, ?, ?, ?, ?, TRUE
            FROM geo_entity_external_id x
            JOIN geo_entity e ON e.id = x.geo_entity_id
            WHERE x.source_code = ? AND x.external_id = ? AND e.id IN (?, ?)
              AND e.entity_type = 'ATTRACTION' AND e.lifecycle_status = 'ACTIVE'
              AND (EXISTS (SELECT 1 FROM sight_catalog_entry sc WHERE sc.geo_entity_id = e.id AND sc.active)
                OR EXISTS (SELECT 1 FROM place_detail pd WHERE pd.geo_entity_id = e.id AND pd.unesco_ref IS NOT NULL)
                OR EXISTS (SELECT 1 FROM standalone_sight st WHERE st.geo_entity_id = e.id AND st.active))
            ON CONFLICT (geo_entity_id) DO UPDATE SET
                wow = EXCLUDED.wow, uniqueness = EXCLUDED.uniqueness, significance = EXCLUDED.significance,
                atmosphere = EXCLUDED.atmosphere, experience = EXCLUDED.experience,
                rationale = EXCLUDED.rationale, source = EXCLUDED.source, reviewed_on = EXCLUDED.reviewed_on,
                review_reference = EXCLUDED.review_reference, repository_managed = TRUE
            WHERE (sight_score.repository_managed IS TRUE AND
                   (sight_score.wow, sight_score.uniqueness, sight_score.significance, sight_score.atmosphere,
                    sight_score.experience, sight_score.rationale, sight_score.source, sight_score.reviewed_on,
                    sight_score.review_reference) IS DISTINCT FROM
                   (EXCLUDED.wow, EXCLUDED.uniqueness, EXCLUDED.significance, EXCLUDED.atmosphere,
                    EXCLUDED.experience, EXCLUDED.rationale, EXCLUDED.source, EXCLUDED.reviewed_on,
                    EXCLUDED.review_reference))
               OR (sight_score.repository_managed IS NULL AND
                   (sight_score.wow, sight_score.uniqueness, sight_score.significance, sight_score.atmosphere,
                    sight_score.experience, sight_score.rationale, sight_score.source, sight_score.reviewed_on,
                    sight_score.review_reference) IS NOT DISTINCT FROM
                   (EXCLUDED.wow, EXCLUDED.uniqueness, EXCLUDED.significance, EXCLUDED.atmosphere,
                    EXCLUDED.experience, EXCLUDED.rationale, EXCLUDED.source, EXCLUDED.reviewed_on,
                    EXCLUDED.review_reference))
            """.trimIndent(),
            batch,
        )
        // A partial publication updates only its entries. Only the complete startup seed is an authoritative snapshot.
        val removed = if (reconcileSnapshot) {
            val retainedIds = resolvePublishedEntityIds(targets)
            jdbc.update(
                """
                DELETE FROM sight_score
                WHERE repository_managed IS TRUE
                  AND NOT (geo_entity_id = ANY(?))
                """.trimIndent(),
                retainedIds.toTypedArray(),
            )
        } else 0
        if (counts.any { it != 0 } || removed > 0) placeSnapshots.invalidate()
    }

    private fun resolvePublishedEntityIds(targets: List<ApprovedSightScoreSeeds.PublicationTarget>): List<UUID> {
        if (targets.isEmpty()) return emptyList()
        return jdbc.query(
            """
            SELECT DISTINCT e.id
            FROM unnest(?::text[], ?::text[], ?::uuid[], ?::uuid[])
                AS target(source_code, external_id, expected_id, reconciled_id)
            JOIN geo_entity_external_id x ON x.source_code = target.source_code AND x.external_id = target.external_id
                AND x.geo_entity_id IN (target.expected_id, target.reconciled_id)
            JOIN geo_entity e ON e.id = x.geo_entity_id
            WHERE e.entity_type = 'ATTRACTION' AND e.lifecycle_status = 'ACTIVE'
            """.trimIndent(),
            { rs, _ -> rs.getObject("id", UUID::class.java) },
            targets.map { it.binding.sourceCode }.toTypedArray(),
            targets.map { it.binding.externalId }.toTypedArray(),
            targets.map { it.binding.expectedId }.toTypedArray(),
            targets.map { it.reconciledId ?: it.binding.expectedId }.toTypedArray(),
        )
    }

    private fun ensureNoBlockedSeeds(targets: List<ApprovedSightScoreSeeds.PublicationTarget>) {
        val blocked = jdbc.query(
            """
            SELECT target.place_key
            FROM unnest(?::text[], ?::text[], ?::text[], ?::uuid[], ?::uuid[], ?::int[], ?::int[], ?::int[],
                         ?::int[], ?::int[], ?::text[], ?::text[], ?::date[], ?::text[])
                AS target(place_key, source_code, external_id, expected_id, reconciled_id,
                          wow, uniqueness, significance, atmosphere, experience, rationale, source,
                          reviewed_on, review_reference)
            JOIN geo_entity_external_id x ON x.source_code = target.source_code AND x.external_id = target.external_id
                AND x.geo_entity_id IN (target.expected_id, target.reconciled_id)
            JOIN sight_score s ON s.geo_entity_id = x.geo_entity_id
            WHERE s.repository_managed IS FALSE
               OR (s.repository_managed IS NULL AND
                   (s.wow, s.uniqueness, s.significance, s.atmosphere, s.experience,
                    s.rationale, s.source, s.reviewed_on, s.review_reference)
                    IS DISTINCT FROM
                   (target.wow, target.uniqueness, target.significance, target.atmosphere, target.experience,
                    target.rationale, target.source, target.reviewed_on, target.review_reference))
            ORDER BY target.place_key
            """.trimIndent(),
            { rs, _ -> rs.getString("place_key") },
            targets.map { it.entry.subjectId }.toTypedArray(),
            targets.map { it.binding.sourceCode }.toTypedArray(),
            targets.map { it.binding.externalId }.toTypedArray(),
            targets.map { it.binding.expectedId }.toTypedArray(),
            targets.map { it.reconciledId ?: it.binding.expectedId }.toTypedArray(),
            targets.map { it.entry.score.wow }.toTypedArray(),
            targets.map { it.entry.score.uniqueness }.toTypedArray(),
            targets.map { it.entry.score.significance }.toTypedArray(),
            targets.map { it.entry.score.atmosphere }.toTypedArray(),
            targets.map { it.entry.score.experience }.toTypedArray(),
            targets.map { it.entry.score.rationale }.toTypedArray(),
            targets.map { it.entry.score.source }.toTypedArray(),
            targets.map { Date.valueOf(ApprovedSightScoreSeeds.REVIEWED_ON) }.toTypedArray(),
            targets.map { ApprovedSightScoreSeeds.REVIEW_REFERENCE }.toTypedArray(),
        )
        if (blocked.isNotEmpty()) {
            error("Seed sight scores blocked by stored operator or legacy rows: ${blocked.joinToString(", ")}")
        }
    }
}