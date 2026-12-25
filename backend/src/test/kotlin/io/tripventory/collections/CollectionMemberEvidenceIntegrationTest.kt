package io.tripventory.collections

import io.tripventory.backend.TripventoryApplication
import io.tripventory.collections.application.CollectionService
import io.tripventory.collections.application.MemberEvidenceService
import io.tripventory.common.NotFoundException
import io.tripventory.testing.SharedPostgisContainer
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.domain.VisitDatePrecision
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.LocalDate
import java.util.UUID

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class CollectionMemberEvidenceIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var visits: VisitEpisodeService
    @Autowired private lateinit var collections: CollectionService
    @Autowired private lateinit var evidence: MemberEvidenceService

    private val userA: UUID = UUID.fromString("44444444-4444-4444-8444-444444444334")
    private val userB: UUID = UUID.fromString("44444444-4444-4444-8444-444444444335")

    @BeforeEach
    fun reset() {
        for (u in listOf(userA, userB)) {
            jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", u)
            jdbc.update("DELETE FROM attraction_achievement_confirmation WHERE user_id = ?", u)
            jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", u)
            jdbc.update("DELETE FROM activity WHERE user_id = ?", u)
            jdbc.update("DELETE FROM collection_member WHERE collection_id IN (SELECT id FROM collection WHERE owner_user_id = ?)", u)
            jdbc.update("DELETE FROM collection WHERE owner_user_id = ?", u)
        }
    }

    private fun entity(type: String, name: String): UUID = UUID.randomUUID().also {
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, ?, ?)", it, type, name)
    }

    private fun link(parentId: UUID, childId: UUID, type: String) {
        jdbc.update(
            "INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, ?, 'TEST')",
            UUID.randomUUID(), parentId, childId, type
        )
    }

    @Test
    fun `same visit in two sets opens same source and deleting primary retains alternate visit`() {
        val sight = entity("ATTRACTION", "TV-334 Test Citadel")
        val setOne = collections.create(userA, "Set One", null)
        val setTwo = collections.create(userA, "Set Two", null)
        collections.addMember(userA, setOne.id, sight)
        collections.addMember(userA, setTwo.id, sight)

        val visit1 = visits.create(userA, CreateVisitCommand(sight, VisitDatePrecision.EXACT_DAY, LocalDate.of(2025, 5, 1), LocalDate.of(2025, 5, 1), UUID.randomUUID()))
        val visit2 = visits.create(userA, CreateVisitCommand(sight, VisitDatePrecision.EXACT_DAY, LocalDate.of(2025, 6, 1), LocalDate.of(2025, 6, 1), UUID.randomUUID()))

        val fromSetOne = evidence.explainMembers(userA, listOf(sight), includeOtherSources = true).items.single()
        val fromSetTwo = evidence.explainMembers(userA, listOf(sight), includeOtherSources = false).items.single()

        assertEquals(MemberEvidenceService.STATUS_AVAILABLE, fromSetOne.status)
        assertEquals(fromSetOne.primary?.sourceId, fromSetTwo.primary?.sourceId)
        assertEquals(fromSetOne.primary?.target, fromSetTwo.primary?.target)
        assertEquals(1, fromSetOne.otherSourceCount)
        assertEquals(1, fromSetOne.otherSources.size)

        val expectedFirst = minOf(visit1.id.toString(), visit2.id.toString())
        val expectedSecond = maxOf(visit1.id.toString(), visit2.id.toString())
        assertEquals(expectedFirst, fromSetOne.primary?.sourceId)
        assertEquals(expectedSecond, fromSetOne.otherSources.single().sourceId)

        // Delete the primary visit: the second independent visit must retain credit.
        visits.softDelete(userA, UUID.fromString(expectedFirst))
        val afterDelete = evidence.explainMembers(userA, listOf(sight), includeOtherSources = true).items.single()
        assertEquals(MemberEvidenceService.STATUS_AVAILABLE, afterDelete.status)
        assertEquals(expectedSecond, afterDelete.primary?.sourceId)
        assertEquals(0, afterDelete.otherSourceCount)
    }

    @Test
    fun `TV-238 confirmation resolves to parent attraction checklist target`() {
        val sight = entity("ATTRACTION", "TV-334 Summit Peak")
        jdbc.update(
            "INSERT INTO attraction_achievement(parent_geo_entity_id, slug, published) VALUES (?, 'summit-ridge', TRUE)",
            sight
        )
        val confirmationId = UUID.randomUUID()
        jdbc.update(
            """INSERT INTO attraction_achievement_confirmation(id, user_id, parent_geo_entity_id, slug, observed_on)
               VALUES (?, ?, ?, 'summit-ridge', DATE '2025-07-14')""".trimIndent(),
            confirmationId, userA, sight
        )

        val item = evidence.explainMembers(userA, listOf(sight)).items.single()
        assertEquals(MemberEvidenceService.STATUS_AVAILABLE, item.status)
        val primary = requireNotNull(item.primary) { "Expected primary evidence for TV-238 confirmation" }
        assertEquals("ATTRACTION_ACHIEVEMENT", primary.sourceKind)
        assertEquals("ATTRACTION_CHECKLIST", primary.target.kind)
        assertEquals(sight.toString(), primary.target.entityId)
        assertEquals("summit-ridge", primary.target.checklistSlug)
        assertEquals("2025-07-14", primary.occurredOn)
    }

    @Test
    fun `cross-account IDs fail closed for both batch evidence and collection receipts`() {
        val sight = entity("ATTRACTION", "TV-334 Private Sight")
        visits.create(userB, CreateVisitCommand(sight, VisitDatePrecision.EXACT_DAY, LocalDate.of(2025, 4, 10), LocalDate.of(2025, 4, 10), UUID.randomUUID()))
        val userBCollection = collections.create(userB, "User B Private Set", null)
        collections.addMember(userB, userBCollection.id, sight)

        // User A must never see User B's visit as evidence.
        val crossAccountEvidence = evidence.explainMembers(userA, listOf(sight), includeOtherSources = true).items.single()
        assertEquals(MemberEvidenceService.STATUS_UNAVAILABLE, crossAccountEvidence.status)
        assertEquals(MemberEvidenceService.REASON_NOT_COLLECTED, crossAccountEvidence.unavailableReason)
        assertNull(crossAccountEvidence.primary)
        assertTrue(crossAccountEvidence.otherSources.isEmpty())

        // User A must be denied User B's private collection receipt (404 fail closed).
        assertThrows(NotFoundException::class.java) {
            evidence.collectionReceipt(userA, userBCollection.id)
        }
    }

    @Test
    fun `completed set receipt groups members by shared source and paginates deterministically`() {
        val city = entity("CITY", "TV-334 Shared City")
        val sightInCity = entity("ATTRACTION", "TV-334 Shared Landmark")
        val otherSight = entity("ATTRACTION", "TV-334 Solo Landmark")
        link(city, sightInCity, "WITHIN_CITY_BOUNDARY")

        val set = collections.create(userA, "TV-334 Completed Receipt Set", null)
        collections.addMember(userA, set.id, city)
        collections.addMember(userA, set.id, sightInCity)
        collections.addMember(userA, set.id, otherSight)

        // Before all members are collected, receipt reports completed = false.
        val sharedVisit = visits.create(userA, CreateVisitCommand(sightInCity, VisitDatePrecision.EXACT_DAY, LocalDate.of(2025, 8, 1), LocalDate.of(2025, 8, 1), UUID.randomUUID()))
        val incomplete = evidence.collectionReceipt(userA, set.id)
        assertFalse(incomplete.completed)
        assertEquals(2, incomplete.collectedMembers)
        assertEquals(3, incomplete.totalMembers)
        assertTrue(incomplete.groups.isEmpty())

        // Complete the set with a second visit.
        val secondVisit = visits.create(userA, CreateVisitCommand(otherSight, VisitDatePrecision.EXACT_DAY, LocalDate.of(2025, 8, 2), LocalDate.of(2025, 8, 2), UUID.randomUUID()))
        val page1 = evidence.collectionReceipt(userA, set.id, limit = 1)
        assertTrue(page1.completed)
        assertEquals(1, page1.groups.size)
        assertNotNull(page1.nextCursor)

        val page2 = evidence.collectionReceipt(userA, set.id, cursor = page1.nextCursor, limit = 1)
        assertTrue(page2.completed)
        assertEquals(1, page2.groups.size)
        assertNull(page2.nextCursor)

        val allGroups = page1.groups + page2.groups
        val sharedGroup = allGroups.first { it.source.target.id == sharedVisit.id.toString() }
        assertEquals(setOf(city.toString(), sightInCity.toString()), sharedGroup.members.map { it.geoEntityId }.toSet())
        val soloGroup = allGroups.first { it.source.target.id == secondVisit.id.toString() }
        assertEquals(listOf(otherSight.toString()), soloGroup.members.map { it.geoEntityId })

        // Tampered or stale cursor is rejected.
        assertThrows(IllegalArgumentException::class.java) {
            evidence.collectionReceipt(userA, set.id, cursor = "not-a-valid-cursor")
        }
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun datasource(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_collection_evidence_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
