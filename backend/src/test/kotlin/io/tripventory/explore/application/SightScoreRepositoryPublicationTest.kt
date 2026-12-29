package io.tripventory.explore.application

import io.tripventory.backend.TripventoryApplication
import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.annotation.Transactional
import org.testcontainers.junit.jupiter.Testcontainers

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
class SightScoreRepositoryPublicationTest {
    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var scoreSeeder: ApprovedSightScoreSeedRunner

    @Autowired
    private lateinit var unescoCatalogue: UnescoCatalogLoader

    @Autowired
    private lateinit var editorialScores: EditorialCandidateScores

    @Test
    @Transactional
    fun `missing catalogue identity keeps public rank but removes visit action`() {
        val subject = ApprovedSightScoreSeeds.entries.single { it.researchId == "matterhorn" }
        val binding = requireNotNull(subject.binding)
        val geometry = CandidatePreviewCatalogue().snapshot
        val before = editorialScores.official(geometry).single { it.subjectId == subject.subjectId }
        assertTrue(before.canRecordVisit)
        assertEquals(1, jdbc.update(
            "DELETE FROM geo_entity_external_id WHERE source_code = ? AND external_id = ?",
            binding.sourceCode, binding.externalId,
        ))

        val after = editorialScores.official(geometry).single { it.subjectId == subject.subjectId }
        assertEquals(before.publishedScore.rank, after.publishedScore.rank)
        assertEquals(before.publishedScore.score, after.publishedScore.score)
        assertNull(after.canonicalEntityId)
        assertNull(after.place.canonicalIdentity)
        assertFalse(after.canRecordVisit)
        assertTrue(editorialScores.forCanonicalEntities(listOf(binding.expectedId)).isEmpty())
    }

    @Test
    fun `ranking view retains its original ordered projection`() {
        val columns = jdbc.queryForList(
            """
            SELECT column_name FROM information_schema.columns
            WHERE table_schema = current_schema() AND table_name = 'current_sight_score'
            ORDER BY ordinal_position
            """.trimIndent(),
            String::class.java,
        )
        assertEquals(
            listOf(
                "geo_entity_id", "wow", "uniqueness", "significance", "atmosphere", "experience",
                "rationale", "source", "reviewed_on", "review_reference", "weighted_total",
                "score_rank", "score_ordinal", "ranked_count",
            ),
            columns,
        )
    }

    @Test
    fun `ranked count matches published repository rows only`() {
        val viewCount = jdbc.queryForObject("SELECT count(*) FROM current_sight_score", Int::class.java)
        val rankedCount = jdbc.queryForObject("SELECT ranked_count FROM current_sight_score LIMIT 1", Int::class.java)
        assertEquals(viewCount, rankedCount)
        val bound = ApprovedSightScoreSeeds.publicationTargets(unescoCatalogue.curatedLinks).size
        assertTrue(viewCount!! >= bound, "view=$viewCount boundTargets=$bound")
    }

    @Test
    fun `fresh repository scores publish the v0 point 4 review`() {
        scoreSeeder.run(org.springframework.boot.DefaultApplicationArguments())
        val jasna = requireNotNull(ApprovedSightScoreSeeds.entries.single {
            it.subjectId == "curated:jasna-chopok"
        }.binding).expectedId
        val bernina = requireNotNull(ApprovedSightScoreSeeds.entries.single {
            it.subjectId == "curated:bernina-railway"
        }.binding).expectedId
        val reviews = jdbc.query(
            "SELECT geo_entity_id, review_reference FROM current_sight_score",
            { rs, _ -> rs.getObject(1, java.util.UUID::class.java) to rs.getString(2) },
        )
        assertTrue(reviews.any { it.first == jasna })
        assertTrue(reviews.any { it.first == bernina })
        reviews.forEach { (id, reference) ->
            val expected = when (id) {
                jasna -> "Jasná – Chopok rating guide v0.4 re-score"
                bernina -> "Bernina Railway rating guide v0.4 review"
                else -> "TV-1034 rating guide v0.4 re-score"
            }
            assertEquals(expected, reference, id.toString())
        }
        val entityIds = jdbc.queryForList(
            "SELECT geo_entity_id FROM current_sight_score", java.util.UUID::class.java,
        )
        val publishedScores = editorialScores.forCanonicalEntities(entityIds.map { requireNotNull(it) { "Published score has no entity ID" } })
        assertEquals(entityIds.size, publishedScores.size)
        assertTrue(publishedScores.values.all { it.score.methodology == "0.4" })
    }

    @Test
    @Transactional
    fun `historical persisted review is not relabelled as current methodology`() {
        val subject = ApprovedSightScoreSeeds.entries.single { it.researchId == "matterhorn" }
        val id = requireNotNull(subject.binding).expectedId
        assertEquals("0.4", editorialScores.forCanonicalEntities(listOf(id)).getValue(id).score.methodology)
        assertEquals(1, jdbc.update("UPDATE sight_score SET review_reference = ? WHERE geo_entity_id = ? AND repository_managed IS TRUE",
            "TV-902 historical editorial review", id))
        assertEquals("0.3", editorialScores.forCanonicalEntities(listOf(id)).getValue(id).score.methodology)
        assertEquals("0.4", PublishedScoreMethodology.forReviewReference("TV-1033 current Changi calibration anchor v0.4 (TV-1048)"))
        assertEquals("0.4", PublishedScoreMethodology.forReviewReference("TV-1034 rating guide v0.4 re-score"))
        assertEquals("0.4", PublishedScoreMethodology.forReviewReference("Owner-approved standalone identity, v0.4 calibration anchor"))
        assertEquals("0.3", PublishedScoreMethodology.forReviewReference("Unverified v0.4 claim"))
    }

    @Test
    fun `publishing a subset leaves unrelated repository scores in storage and ranking`() {
        val before = jdbc.queryForObject("SELECT count(*) FROM current_sight_score", Int::class.java)
        val bound = ApprovedSightScoreSeeds.publicationTargets(unescoCatalogue.curatedLinks).size
        assertTrue(before!! >= bound, "expected full repository seed in view, found $before/$bound rows")
        scoreSeeder.publish(ApprovedSightScoreSeeds.entries.take(1), reconcileSnapshot = false)
        assertEquals(before, jdbc.queryForObject("SELECT count(*) FROM current_sight_score", Int::class.java))
        scoreSeeder.run(org.springframework.boot.DefaultApplicationArguments())
    }

    @Test
    @Transactional
    fun `a complete snapshot without canonical rows removes stale published repository scores only`() {
        val matterhorn = io.tripventory.sights.application.CuratedSightCatalogLoader
            .deterministicUuid("TRIPVENTORY_SIGHT:matterhorn")
        assertEquals(1, jdbc.update(
            "UPDATE sight_score SET repository_managed = FALSE WHERE geo_entity_id = ? AND repository_managed IS TRUE",
            matterhorn,
        ))
        fun repoCount(): Int? = jdbc.queryForObject(
            "SELECT count(*) FROM sight_score WHERE repository_managed IS TRUE", Int::class.java,
        )

        val before = requireNotNull(repoCount())
        assertTrue(before > 0)
        val unbound = ApprovedSightScoreSeeds.entries.first { it.binding == null }
        scoreSeeder.publish(listOf(unbound), reconcileSnapshot = false)
        assertEquals(before, repoCount())

        scoreSeeder.publish(listOf(unbound), reconcileSnapshot = true)
        assertEquals(0, repoCount())
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM current_sight_score", Int::class.java))
        assertEquals(1, jdbc.queryForObject(
            "SELECT count(*) FROM sight_score WHERE geo_entity_id = ? AND repository_managed IS FALSE",
            Int::class.java, matterhorn,
        ))
    }

    @Test
    fun `operator and legacy rows stay stored but not ranked`() {
        val matterhorn = io.tripventory.sights.application.CuratedSightCatalogLoader
            .deterministicUuid("TRIPVENTORY_SIGHT:matterhorn")
        val original = jdbc.queryForObject(
            "SELECT rationale FROM sight_score WHERE geo_entity_id = ?", String::class.java, matterhorn,
        )
        try {
            jdbc.update(
                "UPDATE sight_score SET rationale = 'operator-only', repository_managed = FALSE WHERE geo_entity_id = ?",
                matterhorn,
            )
            org.junit.jupiter.api.assertThrows<IllegalStateException> {
                scoreSeeder.run(org.springframework.boot.DefaultApplicationArguments())
            }
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM sight_score WHERE geo_entity_id = ?",
                Int::class.java, matterhorn))
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM current_sight_score WHERE geo_entity_id = ?",
                Int::class.java, matterhorn))
        } finally {
            jdbc.update(
                "UPDATE sight_score SET rationale = ?, repository_managed = TRUE WHERE geo_entity_id = ?",
                original, matterhorn,
            )
            scoreSeeder.run(org.springframework.boot.DefaultApplicationArguments())
        }
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun jdbc(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("sight_score_repository_publication_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
