package io.tripventory.collections

import io.tripventory.collections.application.MemberEvidenceService
import io.tripventory.collections.application.ReceiptCursor
import io.tripventory.collections.application.evidenceDate
import io.tripventory.collections.application.receiptPage
import io.tripventory.footprint.application.DescribedEntity
import io.tripventory.footprint.application.DescribedEvidenceSource
import io.tripventory.footprint.application.NonFlightFootprintFacts
import io.tripventory.footprint.application.SourceLabel
import io.tripventory.footprint.application.UserFootprintFacts
import io.tripventory.footprint.application.UserFootprintRepository
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.shared.api.EvidenceReasonDto
import io.tripventory.shared.api.EvidenceTargetDto
import io.tripventory.shared.api.ReceiptGroupDto
import io.tripventory.shared.api.UnavailableReceiptMemberDto
import io.tripventory.shared.domain.footprint.AirportEvidenceRole
import io.tripventory.shared.domain.footprint.SufficientEvidenceChain
import io.tripventory.shared.domain.footprint.DirectVisitFact
import io.tripventory.shared.domain.footprint.EvidenceSourceKind
import io.tripventory.shared.domain.footprint.FootprintPolicy
import io.tripventory.shared.domain.footprint.GeoNode
import io.tripventory.shared.domain.footprint.GeoType
import kotlinx.datetime.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.util.UUID

class CollectionMemberEvidenceBatchTest {
    @Test
    fun `flight dates follow the endpoint and never invent days for historical flights`() {
        val flight = DescribedEvidenceSource(
            EvidenceSourceKind.FLIGHT, "segment", "A to B", null, "USER_FLIGHT", "TIMED",
            null, null, "FLIGHT", "segment",
        )
        val departure = SufficientEvidenceChain(
            "A", EvidenceSourceKind.FLIGHT, "segment", listOf("A"), LocalDate(2025, 5, 31), AirportEvidenceRole.DEPARTURE,
        )
        val arrival = departure.copy(occurredOn = LocalDate(2025, 6, 1), airportRole = AirportEvidenceRole.ARRIVAL_STAY)
        assertEquals("2025-05-31", evidenceDate(departure, flight))
        assertEquals("2025-06-01", evidenceDate(arrival, flight))
        assertEquals("2025-05", evidenceDate(departure, flight.copy(precision = "MONTH")))
        assertEquals("2025", evidenceDate(arrival, flight.copy(precision = "YEAR")))
    }

    @Test
    fun `receipt pages cross from groups to more than fifty unavailable members without gaps`() {
        val group = ReceiptGroupDto(EvidenceReasonDto(
            "DIRECT_VISIT", "v", "Visit", authority = "MANUAL", precision = "UNDATED",
            target = EvidenceTargetDto("VISIT", "v"),
        ))
        val missing = (1..51).map { UnavailableReceiptMemberDto("id-$it", "CITY", "City $it", "INCOMPLETE_CHAIN") }
        for (limit in listOf(1, 15, 50)) {
            val seen = mutableListOf<UnavailableReceiptMemberDto>()
            var cursor: String? = null
            var groups = 0
            do {
                val page = receiptPage(userId, 52, 1L, listOf(group), missing, limit, cursor?.let { ReceiptCursor.decode(it, 1L) })
                groups += page.groups.size
                seen += page.unavailableMembers
                check(page.groups.size + page.unavailableMembers.size in 1..limit)
                check(groups + seen.size <= 52)
                cursor = page.nextCursor
            } while (cursor != null)
            assertEquals(1, groups)
            assertEquals(missing.sortedBy { it.geoEntityId }, seen)
        }
    }

    private val userId = UUID.fromString("44444444-4444-4444-8444-444444444334")

    @Test
    fun `batch evidence resolves many members in one source batch and one entity batch without per-member calls`() {
        val entities = (1..12).map { UUID.randomUUID() }
        val visits = entities.mapIndexed { idx, id ->
            DirectVisitFact(UUID.randomUUID().toString(), id.toString(), occurredOn = LocalDate(2025, 5, (idx % 28) + 1))
        }
        var loadFactsCalls = 0
        var describeSourcesCalls = 0
        var describeEntitiesCalls = 0

        val repo = object : UserFootprintRepository {
            override fun loadFacts(userId: UUID): UserFootprintFacts {
                loadFactsCalls++
                return UserFootprintFacts(emptyList(), emptyList(), visits, FootprintPolicy.DEFAULT_TRANSIT_THRESHOLD_MINUTES)
            }

            override fun loadNonFlightFacts(userId: UUID, airportIds: Set<String>?) =
                NonFlightFootprintFacts(emptyList(), visits, emptySet())

            override fun loadNodes(userId: UUID, entityIds: Set<String>): Map<String, GeoNode> =
                entities.associate { it.toString() to GeoNode(it.toString(), GeoType.ATTRACTION) }

            override fun describeSources(userId: UUID, factIds: Set<String>) = emptyMap<String, SourceLabel>()

            override fun describeEvidenceSources(
                userId: UUID,
                requests: Map<EvidenceSourceKind, Set<String>>,
                languageTag: String,
            ): Map<Pair<EvidenceSourceKind, String>, DescribedEvidenceSource> {
                describeSourcesCalls++
                return visits.associate { v ->
                    (EvidenceSourceKind.DIRECT_VISIT to v.id) to DescribedEvidenceSource(
                        sourceKind = EvidenceSourceKind.DIRECT_VISIT,
                        sourceId = v.id,
                        title = "Place ${v.entityId.take(6)}",
                        subtitle = null,
                        authority = "MANUAL",
                        precision = "EXACT_DAY",
                        occurredOn = v.occurredOn?.toString(),
                        endedOn = null,
                        targetKind = "VISIT",
                        targetId = v.id,
                        targetEntityId = v.entityId,
                    )
                }
            }

            override fun describeEntities(entityIds: Set<String>, languageTag: String): Map<String, DescribedEntity> {
                describeEntitiesCalls++
                return entityIds.associateWith { id -> DescribedEntity(id, "ATTRACTION", "Place ${id.take(6)}") }
            }
        }

        val service = MemberEvidenceService(JdbcTemplate(), UserFootprintService(repo), org.mockito.Mockito.mock(io.tripventory.countries.application.CountryCatalogService::class.java))
        val response = service.explainMembers(userId, entities)

        assertEquals(12, response.items.size)
        assertEquals(12, response.items.count { it.status == MemberEvidenceService.STATUS_AVAILABLE })
        assertEquals(1, loadFactsCalls, "Footprint must load once per batch request")
        assertEquals(1, describeSourcesCalls, "Sources must be described in one batch call, never per member")
        assertEquals(1, describeEntitiesCalls, "Path entities must be described in one batch call, never per member")
    }

    @Test
    fun `missing source or missing path entity fails closed as UNAVAILABLE`() {
        val entityA = UUID.randomUUID()
        val entityB = UUID.randomUUID()
        val visitA = DirectVisitFact(UUID.randomUUID().toString(), entityA.toString(), occurredOn = LocalDate(2025, 6, 1))
        val visitB = DirectVisitFact(UUID.randomUUID().toString(), entityB.toString(), occurredOn = LocalDate(2025, 6, 2))

        val repo = object : UserFootprintRepository {
            override fun loadFacts(userId: UUID) = UserFootprintFacts(
                emptyList(), emptyList(), listOf(visitA, visitB), FootprintPolicy.DEFAULT_TRANSIT_THRESHOLD_MINUTES
            )

            override fun loadNonFlightFacts(userId: UUID, airportIds: Set<String>?) =
                NonFlightFootprintFacts(emptyList(), listOf(visitA, visitB), emptySet())

            override fun loadNodes(userId: UUID, entityIds: Set<String>) = mapOf(
                entityA.toString() to GeoNode(entityA.toString(), GeoType.ATTRACTION),
                entityB.toString() to GeoNode(entityB.toString(), GeoType.ATTRACTION),
            )

            override fun describeSources(userId: UUID, factIds: Set<String>) = emptyMap<String, SourceLabel>()

            override fun describeEvidenceSources(
                userId: UUID,
                requests: Map<EvidenceSourceKind, Set<String>>,
                languageTag: String,
            ): Map<Pair<EvidenceSourceKind, String>, DescribedEvidenceSource> = mapOf(
                // Omit visitA to simulate unavailable source; include visitB whose entity is omitted below.
                (EvidenceSourceKind.DIRECT_VISIT to visitB.id) to DescribedEvidenceSource(
                    EvidenceSourceKind.DIRECT_VISIT, visitB.id, "Place B", null, "MANUAL", "EXACT_DAY",
                    "2025-06-02", null, "VISIT", visitB.id, entityB.toString()
                )
            )

            override fun describeEntities(entityIds: Set<String>, languageTag: String): Map<String, DescribedEntity> = emptyMap()
        }

        val service = MemberEvidenceService(JdbcTemplate(), UserFootprintService(repo), org.mockito.Mockito.mock(io.tripventory.countries.application.CountryCatalogService::class.java))
        val response = service.explainMembers(userId, listOf(entityA, entityB))
        val byId = response.items.associateBy { it.geoEntityId }

        assertEquals(MemberEvidenceService.STATUS_UNAVAILABLE, byId.getValue(entityA.toString()).status)
        assertEquals(MemberEvidenceService.REASON_SOURCE_UNAVAILABLE, byId.getValue(entityA.toString()).unavailableReason)
        assertNull(byId.getValue(entityA.toString()).primary)

        assertEquals(MemberEvidenceService.STATUS_UNAVAILABLE, byId.getValue(entityB.toString()).status)
        assertEquals(MemberEvidenceService.REASON_INCOMPLETE_CHAIN, byId.getValue(entityB.toString()).unavailableReason)
        assertNull(byId.getValue(entityB.toString()).primary)
    }
}
