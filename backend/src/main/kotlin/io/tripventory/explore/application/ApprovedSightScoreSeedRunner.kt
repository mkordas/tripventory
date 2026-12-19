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
        publish(ApprovedSightScoreSeeds.entries)
    }

    internal fun publish(entries: List<ApprovedSightScoreSeeds.Entry>) {
        val batch = ApprovedSightScoreSeeds.publicationTargets(unescoCatalogue.curatedLinks, entries).map { (item, binding, reconciledId) ->
            val score = item.score
            arrayOf<Any>(
                score.wow, score.uniqueness, score.significance, score.atmosphere, score.experience, score.rationale,
                score.source, Date.valueOf(ApprovedSightScoreSeeds.REVIEWED_ON), ApprovedSightScoreSeeds.REVIEW_REFERENCE,
                binding.sourceCode, binding.externalId, binding.expectedId, reconciledId ?: binding.expectedId,
            )
        }
        if (batch.isEmpty()) return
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
        if (counts.any { it != 0 }) placeSnapshots.invalidate()
    }
}
