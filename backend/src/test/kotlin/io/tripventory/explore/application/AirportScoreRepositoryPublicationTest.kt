package io.tripventory.explore.application

import io.tripventory.backend.TripventoryApplication
import io.tripventory.geography.infrastructure.jdbc.JdbcPublishedAirportScores
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.ApplicationRunner
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.core.annotation.Order
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.annotation.Transactional
import org.testcontainers.junit.jupiter.Testcontainers
import java.util.UUID

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@Import(AirportScoreRepositoryPublicationTest.ChangiFixtureConfiguration::class)
@ActiveProfiles("local")
class AirportScoreRepositoryPublicationTest {
    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var scoreSeeder: ApprovedAirportScoreSeedRunner

    @Test
    @org.springframework.transaction.annotation.Transactional
    fun `airport methodology follows actual stored review rather than latest default`() {
        assertEquals("TV-1096 rating guide v0.4 airports", ApprovedAirportScoreSeeds.REVIEW_REFERENCE)
        assertEquals("0.4", PublishedScoreMethodology.forReviewReference(ApprovedAirportScoreSeeds.REVIEW_REFERENCE))
        val id = changiId()
        val projection = JdbcPublishedAirportScores(jdbc)
        assertEquals("0.4", projection.forEntities(listOf(id)).getValue(id).score.methodology)
        assertEquals(1, jdbc.update("UPDATE airport_score SET review_reference = ? WHERE geo_entity_id = ?",
            "SYNTH/EXAMPLE/TEST historical airport review", id))
        assertEquals("0.3", projection.forEntities(listOf(id)).getValue(id).score.methodology)
    }

    @Test
    @Transactional
    fun `published Changi anchor ranks only active airports`() {
        val changi = changiId()
        val published = JdbcPublishedAirportScores(jdbc).forEntities(listOf(changi, UUID.randomUUID()))
        val row = jdbc.queryForMap(
            """SELECT s.*, e.entity_type FROM current_airport_score s
               JOIN geo_entity e ON e.id = s.geo_entity_id WHERE s.geo_entity_id = ?""",
            changi,
        )
        assertEquals(setOf(changi), published.keys)
        assertEquals(930, published.getValue(changi).score.wow)
        assertEquals(920, published.getValue(changi).score.uniqueness)
        assertEquals(1000, published.getValue(changi).score.significance)
        assertEquals(940, published.getValue(changi).score.atmosphere)
        assertEquals(950, published.getValue(changi).score.experience)
        assertEquals(94500, published.getValue(changi).score.totalTenThousandths)
        assertEquals(1, published.getValue(changi).rank)
        assertEquals("AIRPORT", row["entity_type"])
        assertEquals(94500, row["weighted_total"])
        assertEquals("2026-12-25", row["reviewed_on"].toString())
        assertEquals("TV-1033 current Changi calibration anchor v0.4 (TV-1048)", row["review_reference"])
        assertEquals(1L, row["score_rank"])
        assertEquals(1L, row["score_ordinal"])
        // The isolated local profile now has three authoritative, active seed targets.
        assertEquals(3L, row["ranked_count"])
        assertEquals(setOf("CDG", "FRA", "SIN"), publishedIata())
        // The new ratings carry their own reviewed date/reference, not the retained anchor's provenance.
        val batchReviews = jdbc.query(
            """SELECT upper(btrim(a.current_iata_code)), s.reviewed_on::text, s.review_reference
               FROM current_airport_score s JOIN airport_detail a ON a.geo_entity_id = s.geo_entity_id
               WHERE a.current_iata_code IN ('CDG', 'FRA')""",
            { rs, _ -> rs.getString(1) to (rs.getString(2) to rs.getString(3)) },
        ).toMap()
        assertEquals(mapOf(
            "CDG" to ("2026-12-27" to "TV-1096 rating guide v0.4 airports"),
            "FRA" to ("2026-12-27" to "TV-1096 rating guide v0.4 airports"),
        ), batchReviews)
        // Closing a scored airport excludes it from ranking without deleting its stored score.
        val frankfurt = requireNotNull(jdbc.queryForObject(
            "SELECT geo_entity_id FROM airport_detail WHERE current_iata_code = 'FRA'", UUID::class.java,
        ))
        assertEquals(1, jdbc.update("UPDATE geo_entity SET lifecycle_status = 'CLOSED' WHERE id = ?", frankfurt))
        assertEquals(setOf("CDG", "SIN"), publishedIata())
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM airport_score WHERE geo_entity_id = ?", Int::class.java, frankfurt))
        assertEquals(2L, jdbc.queryForObject("SELECT ranked_count FROM current_airport_score WHERE geo_entity_id = ?", Long::class.java, changi))
    }

    @Test
    @Transactional
    fun `airport and attraction rankings stay isolated`() {
        val sightTableBefore = jdbc.queryForList(
            """SELECT * FROM sight_score ORDER BY geo_entity_id""",
        )
        val sightViewDefinitionBefore = jdbc.queryForObject(
            "SELECT pg_get_viewdef('current_sight_score', true)", String::class.java,
        )
        val sightSnapshotBefore = jdbc.queryForList(
            """SELECT * FROM current_sight_score ORDER BY score_ordinal, geo_entity_id""",
        )
        scoreSeeder.run(org.springframework.boot.DefaultApplicationArguments())
        val sightTableAfter = jdbc.queryForList(
            """SELECT * FROM sight_score ORDER BY geo_entity_id""",
        )
        val sightViewDefinitionAfter = jdbc.queryForObject(
            "SELECT pg_get_viewdef('current_sight_score', true)", String::class.java,
        )
        val sightSnapshotAfter = jdbc.queryForList(
            """SELECT * FROM current_sight_score ORDER BY score_ordinal, geo_entity_id""",
        )
        assertEquals(sightTableBefore, sightTableAfter)
        assertEquals(sightViewDefinitionBefore, sightViewDefinitionAfter)
        assertEquals(sightSnapshotBefore, sightSnapshotAfter)
        assertEquals(0, jdbc.queryForObject(
            """SELECT count(*) FROM current_sight_score s JOIN geo_entity e ON e.id = s.geo_entity_id
               WHERE e.entity_type = 'AIRPORT'""",
            Int::class.java,
        ))
        assertEquals(0, jdbc.queryForObject(
            """SELECT count(*) FROM current_airport_score s JOIN geo_entity e ON e.id = s.geo_entity_id
               WHERE e.entity_type <> 'AIRPORT'""",
            Int::class.java,
        ))
    }

    @Test
    @Transactional
    fun `operator airport rows stay stored but are not published`() {
        val changi = changiId()
        try {
            jdbc.update(
                "UPDATE airport_score SET repository_managed = FALSE WHERE geo_entity_id = ?",
                changi,
            )
            assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM airport_score WHERE geo_entity_id = ?", Int::class.java, changi,
            ))
            assertEquals(0, jdbc.queryForObject(
                "SELECT count(*) FROM current_airport_score WHERE geo_entity_id = ?", Int::class.java, changi,
            ))
        } finally {
            jdbc.update(
                "UPDATE airport_score SET repository_managed = TRUE WHERE geo_entity_id = ?",
                changi,
            )
        }
    }

    @Test
    @Transactional
    fun `a non-airport seed key fails startup validation`() {
        val line = "candidate:eiffel-tower\t\tNon-airport subject.\t500\t500\t500\t500\t500" +
            "\tcatalogue:synthetic-non-airport\tSynthetic non-airport fixture."
        val valid = ApprovedAirportScoreSeeds.entries.single { it.iata == "SIN" }
        val exception = assertThrows<IllegalArgumentException> {
            ApprovedAirportScoreSeeds.parse(
                listOf(
                    "place_key\tpreview_id_override\tdecision\twow\tuniqueness\tsignificance" +
                        "\tatmosphere\texperience\tsource\trationale",
                    line,
                ),
            )
        }
        assertTrue(exception.message!!.contains("Invalid airport score place key"))
        val targetException = assertThrows<IllegalArgumentException> {
            scoreSeeder.publish(listOf(valid.copy(iata = "NOT")), reconcileSnapshot = false)
        }
        assertTrue(targetException.message!!.contains("not an ACTIVE AIRPORT"))
    }

    @Test
    @Transactional
    fun `startup tolerates not yet imported airports and publishes the known anchor`() {
        val known = ApprovedAirportScoreSeeds.entries.single { it.iata == "SIN" }
        scoreSeeder.publish(listOf(known, known.copy(iata = "ZZZ")), reconcileSnapshot = true)
        assertEquals(setOf(changiId()), JdbcPublishedAirportScores(jdbc).forEntities(listOf(changiId())).keys)
        assertEquals(JdbcPublishedAirportScores(jdbc).forEntities(listOf(changiId())), JdbcPublishedAirportScores(jdbc).published())
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM current_airport_score", Int::class.java))
    }

    @Test
    @Transactional
    fun `a complete seed snapshot removes repository rows absent from the file`() {
        val stale = unseededAirport()
        jdbc.update(
            """INSERT INTO airport_score(geo_entity_id, wow, uniqueness, significance, atmosphere, experience,
                                         rationale, source, reviewed_on, review_reference, repository_managed)
               VALUES (?, 500, 500, 500, 500, 500, 'Stale repository anchor', 'catalogue:stale-airport',
                       '2026-01-01', 'SYNTH/EXAMPLE/TEST stale airport score', TRUE)""",
            stale,
        )
        scoreSeeder.publish(ApprovedAirportScoreSeeds.entries, reconcileSnapshot = true)
        assertEquals(0, jdbc.queryForObject(
            "SELECT count(*) FROM airport_score WHERE geo_entity_id = ?", Int::class.java, stale,
        ))
        assertEquals(setOf("CDG", "FRA", "SIN"), publishedIata())
    }

    @Test
    @Transactional
    fun `a guarded write that fails to publish the requested seed cannot delete stale scores`() {
        val stale = unseededAirport()
        jdbc.update(
            """INSERT INTO airport_score(geo_entity_id, wow, uniqueness, significance, atmosphere, experience,
                                         rationale, source, reviewed_on, review_reference, repository_managed)
               VALUES (?, 500, 500, 500, 500, 500, 'Stale repository anchor', 'catalogue:stale-airport',
                       '2026-01-01', 'SYNTH/EXAMPLE/TEST stale airport score', TRUE)""",
            stale,
        )
        val anchor = ApprovedAirportScoreSeeds.entries.single { it.iata == "SIN" }
        // The trigger models a write skipped after preflight, without sleeps or a second transaction.
        jdbc.execute("""CREATE FUNCTION test_skip_airport_score_update() RETURNS trigger
            LANGUAGE plpgsql AS $$ BEGIN RETURN NULL; END; $$""")
        jdbc.execute("""CREATE TRIGGER test_skip_airport_score_update BEFORE UPDATE ON airport_score
            FOR EACH ROW EXECUTE FUNCTION test_skip_airport_score_update()""")
        val changed = anchor.copy(score = anchor.score.copy(wow = anchor.score.wow - 1))
        val error = assertThrows<IllegalStateException> {
            scoreSeeder.publish(listOf(changed), reconcileSnapshot = true)
        }
        assertTrue(error.message!!.contains("publication incomplete"))
        assertEquals(1, jdbc.queryForObject(
            "SELECT count(*) FROM airport_score WHERE geo_entity_id = ?", Int::class.java, stale,
        ))
    }

    /** A dedicated active fixture absent from the complete reviewed seed, not a scored real airport. */
    private fun unseededAirport(): UUID {
        val iata = "ZZZ"
        assertTrue(ApprovedAirportScoreSeeds.entries.none { it.iata == iata })
        val id = UUID.randomUUID()
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'AIRPORT', 'Synthetic stale-score airport')", id)
        jdbc.update("INSERT INTO airport_detail(geo_entity_id, current_iata_code, latitude, longitude) VALUES (?, ?, 0, 0)", id, iata)
        return id
    }

    private fun publishedIata(): Set<String> = jdbc.query(
        """SELECT upper(btrim(a.current_iata_code)) FROM current_airport_score s
           JOIN airport_detail a ON a.geo_entity_id = s.geo_entity_id""",
        { rs, _ -> rs.getString(1) },
    ).toSet()

    private fun changiId(): UUID = requireNotNull(jdbc.query(
        """SELECT a.geo_entity_id FROM airport_detail a
           WHERE upper(btrim(a.current_iata_code)) = 'SIN' LIMIT 1""",
        { rs, _ -> rs.getObject(1, UUID::class.java) },
    ).singleOrNull())

    @TestConfiguration
    class ChangiFixtureConfiguration {
        @Bean
        @Order(25)
        fun changiFixture(jdbc: JdbcTemplate): ApplicationRunner = ApplicationRunner {
            val id = UUID.nameUUIDFromBytes("OURAIRPORTS:WSSS".toByteArray(Charsets.UTF_8))
            val existing = jdbc.query(
                "SELECT geo_entity_id FROM airport_detail WHERE current_iata_code = 'SIN'",
                { rs, _ -> rs.getObject(1, UUID::class.java) },
            ).firstOrNull()
            if (existing == null) {
                jdbc.update(
                    """INSERT INTO geo_entity(id, entity_type, canonical_name)
                       VALUES (?, 'AIRPORT', 'Singapore Changi Airport') ON CONFLICT (id) DO NOTHING""",
                    id,
                )
                jdbc.update(
                    """INSERT INTO airport_detail(geo_entity_id, current_iata_code, current_icao_code,
                                                 latitude, longitude)
                       VALUES (?, 'SIN', 'WSSS', 1.3644, 103.9915)""",
                    id,
                )
            }
        }
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun jdbc(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("airport_score_publication_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
