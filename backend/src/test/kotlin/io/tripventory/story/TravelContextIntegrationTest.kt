package io.tripventory.story

import io.tripventory.archive.application.PersonalArchiveService
import io.tripventory.backend.LocalE2eSupportController
import io.tripventory.backend.LocalStoryStubState
import io.tripventory.backend.TripventoryApplication
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.DismissInferredBaseRequestDto
import io.tripventory.shared.api.TravelBaseDto
import io.tripventory.shared.api.UpdateTravelContextRequestDto
import io.tripventory.story.application.TravelContextService
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.TestPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
@TestPropertySource(properties = ["tripventory.local.demo-data.enabled=false"])
class TravelContextIntegrationTest {

    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var context: TravelContextService
    @Autowired private lateinit var archive: PersonalArchiveService
    @Autowired private lateinit var verification: io.tripventory.intelligence.application.ProposalVerificationService

    private val userId = UUID.randomUUID()
    private lateinit var polandId: UUID
    private lateinit var ukId: UUID
    private val warsawId = UUID.randomUUID()

    @BeforeEach
    fun setUp() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", userId)
        polandId = findOrInsertCountry("Poland", "PL", "POL")
        ukId = findOrInsertCountry("United Kingdom", "GB", "GBR")
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'CITY', 'Warsaw', 'ACTIVE')", warsawId)
        jdbc.update(
            "INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, 'LOCATED_IN', 'TEST')",
            UUID.randomUUID(), polandId, warsawId
        )
    }

    @org.junit.jupiter.api.AfterEach
    fun cleanUp() {
        archive.eraseAccount(userId)
        jdbc.update("DELETE FROM geo_entity_relationship WHERE child_geo_entity_id = ? OR parent_geo_entity_id = ?", warsawId, warsawId)
        jdbc.update("DELETE FROM geo_entity WHERE id = ?", warsawId)
    }

    @Test
    fun `stores and clears optional birth year and full birth date`() {
        val withYear = context.updateBirth(userId, UpdateTravelContextRequestDto(birthYear = 1984))
        assertEquals(1984, withYear.birthYear)
        assertNull(withYear.birthDate)

        val withDate = context.updateBirth(userId, UpdateTravelContextRequestDto(birthDate = "1984-02-29"))
        assertEquals(1984, withDate.birthYear)
        assertEquals("1984-02-29", withDate.birthDate)

        val cleared = context.updateBirth(userId, UpdateTravelContextRequestDto(clearBirth = true))
        assertNull(cleared.birthYear)
        assertNull(cleared.birthDate)
    }

    @Test
    fun `manages current and historical bases without crediting countries`() {
        context.upsertBase(
            userId,
            TravelBaseDto(geoEntityId = polandId.toString(), label = "Poland", isCurrent = false, startsOn = "1990-01-01", endsOn = "2010-12-31", startPrecision = "YEAR", endPrecision = "YEAR")
        )
        val afterSecond = context.upsertBase(
            userId,
            TravelBaseDto(geoEntityId = warsawId.toString(), label = "Warsaw", isCurrent = true, startsOn = "2011-01-01", startPrecision = "YEAR")
        )
        assertEquals(2, afterSecond.bases.size)
        assertEquals(1, afterSecond.bases.count { it.isCurrent })
        assertEquals("CITY", afterSecond.bases.first { it.isCurrent }.entityType)

        // Travel base MUST NOT create any visit episode.
        val visits = jdbc.queryForObject("SELECT count(*) FROM visit_episode WHERE user_id = ?", Int::class.java, userId)
        assertEquals(0, visits)

        val baseId = UUID.fromString(afterSecond.bases.first { it.isCurrent }.id!!)
        val deleted = context.deleteBase(userId, baseId)
        assertEquals(1, deleted.bases.size)
    }

    @Test
    fun `dismissed inferred base is persisted and suppressed until materially new evidence`() {
        // Seed 3 journeys with EXPLICIT origin = Poland.
        repeat(3) { idx ->
            val actId = UUID.randomUUID()
            jdbc.update("INSERT INTO activity(id, user_id, activity_type, status) VALUES (?, ?, 'UNKNOWN_TRANSPORT', 'COMPLETED')", actId, userId)
            jdbc.update(
                """INSERT INTO travel_journey(id, user_id, activity_id, title, date_precision, date_semantics, starts_on, ends_on, order_mode, origin_geo_entity_id, origin_raw_label, origin_source, source)
                   VALUES (?, ?, ?, ?, 'YEAR', 'WINDOW', ?, ?, 'UNORDERED', ?, 'Poland', 'EXPLICIT', 'TRAVEL_STORY')""".trimIndent(),
                UUID.randomUUID(), userId, actId, "Trip $idx",
                java.sql.Date.valueOf("${2001 + idx}-01-01"),
                java.sql.Date.valueOf("${2001 + idx}-12-31"),
                polandId
            )
        }
        val before = context.get(userId)
        assertTrue(before.suggestedBases.any { it.geoEntityId == polandId.toString() })

        val afterDismiss = context.dismissInferredBase(
            userId,
            DismissInferredBaseRequestDto(geoEntityId = polandId.toString(), periodStartYear = 2001, periodEndYear = 2003, tripCount = 3)
        )
        assertTrue(afterDismiss.suggestedBases.none { it.geoEntityId == polandId.toString() })

        // Hard account erasure removes travel context rows cleanly.
        archive.eraseAccount(userId)
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM user_travel_base WHERE user_id = ?", Int::class.java, userId))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM user_rejected_base_inference WHERE user_id = ?", Int::class.java, userId))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM user_travel_context WHERE user_id = ?", Int::class.java, userId))
    }

    @Test
    fun `local E2E reset clears real story context tables for only the requested account`() {
        val other = UUID.randomUUID()
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", other)
        try {
            for (id in listOf(userId, other)) {
                context.updateBirth(id, UpdateTravelContextRequestDto(birthYear = 1984))
                val date = java.time.LocalDate.parse("2025-03-08")
                verification.stage(id, io.tripventory.intelligence.application.VisitProposal(
                    warsawId, io.tripventory.visits.domain.VisitDatePrecision.EXACT_DAY, date, date
                ), io.tripventory.intelligence.application.ProposalSource.TRAVEL_NOTE)
                jdbc.update(
                    "INSERT INTO user_rejected_base_inference(user_id, geo_entity_id, trip_count_at_rejection) VALUES (?, ?, ?)",
                    id, polandId, 3
                )
            }
            val stub = LocalStoryStubState().apply {
                setAiAvailable(userId, false)
                setFailNextCommitOnce(userId, true)
                setAiAvailable(other, false)
                setFailNextCommitOnce(other, true)
            }
            val reset = LocalE2eSupportController(jdbc, object : CurrentUserProvider {
                override fun requireUserId(): UUID = userId
            }, stub)
            val exported = archive.exportArchive(userId).travelContext
            assertEquals(1984, exported?.birthYear)
            assertEquals(1, exported?.rejectedInferences?.size)
            reset.resetCurrentUserTravelData()
            reset.resetCurrentUserTravelData()
            for (table in listOf("user_rejected_base_inference", "user_travel_context", "import_staging_proposal")) {
                assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM $table WHERE user_id = ?", Int::class.java, userId))
                assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM $table WHERE user_id = ?", Int::class.java, other))
            }
            assertTrue(stub.isAiAvailable(userId))
            assertTrue(!stub.isFailNextCommitOnce(userId))
            assertTrue(!stub.isAiAvailable(other))
            assertTrue(stub.isFailNextCommitOnce(other))
        } finally {
            archive.eraseAccount(other)
        }
    }

    @Test
    fun `rejects updating another user's travel base id with NotFoundException`() {
        val other = UUID.randomUUID()
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", other)
        try {
            val otherBaseId = context.upsertBase(
                other,
                TravelBaseDto(geoEntityId = polandId.toString(), label = "Poland", isCurrent = true)
            ).bases.single().id!!
            kotlin.test.assertFailsWith<io.tripventory.common.NotFoundException> {
                context.upsertBase(
                    userId,
                    TravelBaseDto(id = otherBaseId, geoEntityId = warsawId.toString(), label = "Warsaw", isCurrent = true)
                )
            }
        } finally {
            archive.eraseAccount(other)
        }
    }

    private fun findOrInsertCountry(name: String, alpha2: String, alpha3: String): UUID {
        jdbc.query(
            "SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha3 = ? LIMIT 1",
            { rs, _ -> rs.getObject(1, UUID::class.java) }, alpha3
        ).firstOrNull()?.let { return it }
        val id = UUID.randomUUID()
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'TERRITORIAL_UNIT', ?, 'ACTIVE')", id, name)
        jdbc.update(
            "INSERT INTO territorial_unit_detail(geo_entity_id, unit_kind, iso_3166_1_alpha2, iso_3166_1_alpha3) VALUES (?, 'SOVEREIGN_STATE', ?, ?)",
            id, alpha2, alpha3
        )
        return id
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_travel_context_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
