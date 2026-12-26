package io.tripventory.collections

import io.tripventory.collections.api.RegionalCollectionController
import io.tripventory.collections.application.RegionalCollectionService
import io.tripventory.collections.application.RegionalEdition
import io.tripventory.common.UnauthorizedException
import io.tripventory.footprint.application.DescribedEvidenceSource
import io.tripventory.footprint.application.SourceLabel
import io.tripventory.footprint.application.UserFootprintFacts
import io.tripventory.footprint.application.UserFootprintRepository
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.domain.footprint.DirectVisitFact
import io.tripventory.shared.domain.footprint.EvidenceSourceKind
import io.tripventory.shared.domain.footprint.GeoNode
import io.tripventory.shared.domain.footprint.GeoType
import io.tripventory.shared.domain.footprint.RegionalPresenceCriterion
import io.tripventory.shared.domain.footprint.RegionalPresenceTarget
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.util.UUID

class RegionalCollectionServiceTest {
    private val owner = UUID.randomUUID()
    private val sight = UUID.randomUUID().toString()
    private val target = RegionalPresenceTarget(sight, GeoType.ATTRACTION)
    private val roster = (1..32).map { index ->
        val untouched = RegionalPresenceTarget(UUID.randomUUID().toString(), GeoType.ATTRACTION)
        RegionalPresenceCriterion("criterion-$index", setOf(target, untouched))
    }
    private val edition = RegionalEdition("test", "1", roster.map { it.id }, roster, emptySet(), emptySet())

    @Test
    fun `one projection and one bounded batch for repeated targets independent of history and roster size`() {
        val repo = CountingRepository()
        val service = RegionalCollectionService(UserFootprintService(repo), listOf(edition))
        val response = service.read(owner, "test")
        assertEquals(32, response.collected)
        assertEquals("COMPLETE", response.state)
        assertEquals(setOf(3), response.members.map { it.evidence.size }.toSet())
        assertEquals(listOf("facts", "nodes", "sources"), repo.calls)
        repo.describe = false
        assertNull(service.read(owner, "test").collected)
    }

    @Test
    fun `auth is required before catalogue lookup and unpublished codes never read history`() {
        val repo = CountingRepository()
        val service = RegionalCollectionService(UserFootprintService(repo), emptyList())
        val controller = RegionalCollectionController(service, object : CurrentUserProvider {
            override fun requireUserId(): UUID = throw UnauthorizedException("Missing session")
        })
        assertThrows(UnauthorizedException::class.java) { controller.read("test") }
        val result = service.read(owner, "test")
        assertEquals("UNAVAILABLE", result.state)
        assertNull(result.total)
        assertEquals(emptyList<String>(), repo.calls)
    }

    @Test
    fun `edition rejects missing slots and city or territory outside approved baseline`() {
        fun build(criteria: List<RegionalPresenceCriterion>) =
            RegionalEdition("test", "1", roster.map { it.id }, criteria, emptySet(), emptySet())
        assertThrows(IllegalArgumentException::class.java) { build(roster.dropLast(1)) }
        for (type in listOf(GeoType.CITY, GeoType.TERRITORIAL_UNIT)) {
            val invalid = roster.first().copy(alternatives = setOf(target.copy(type = type)))
            assertThrows(IllegalArgumentException::class.java) { build(listOf(invalid) + roster.drop(1)) }
        }
        val copy = roster.toMutableList()
        val frozen = build(copy)
        copy.clear()
        assertEquals(32, frozen.criteria.size)
    }

    private inner class CountingRepository : UserFootprintRepository {
        val calls = mutableListOf<String>()
        var describe = true

        override fun loadFacts(userId: UUID): UserFootprintFacts {
            assertEquals(owner, userId)
            calls += "facts"
            val visits = (1..2000).map { DirectVisitFact("source-$it", sight) }
            return UserFootprintFacts(emptyList(), emptyList(), visits, 360)
        }

        override fun loadNodes(userId: UUID, entityIds: Set<String>): Map<String, GeoNode> {
            assertEquals(owner, userId)
            calls += "nodes"
            assertEquals(setOf(sight), entityIds)
            return mapOf(sight to GeoNode(sight, GeoType.ATTRACTION))
        }

        override fun describeEvidenceSources(
            userId: UUID,
            requests: Map<EvidenceSourceKind, Set<String>>,
            languageTag: String,
        ): Map<Pair<EvidenceSourceKind, String>, DescribedEvidenceSource> {
            assertEquals(owner, userId)
            calls += "sources"
            val kind = EvidenceSourceKind.DIRECT_VISIT
            assertEquals(setOf(kind), requests.keys)
            assertEquals(3, requests.getValue(kind).size)
            if (!describe) return emptyMap()
            return requests.getValue(kind).associate { id ->
                (kind to id) to DescribedEvidenceSource(
                    sourceKind = kind, sourceId = id, title = "Fixture", subtitle = null, authority = "MANUAL_USER",
                    precision = "UNDATED", occurredOn = null, endedOn = null, targetKind = "VISIT",
                    targetId = id, targetEntityId = sight,
                )
            }
        }

        override fun loadNonFlightFacts(userId: UUID, airportIds: Set<String>?) = error("Second fact read")
        override fun describeSources(userId: UUID, factIds: Set<String>): Map<String, SourceLabel> = error("Untyped source read")
    }
}
