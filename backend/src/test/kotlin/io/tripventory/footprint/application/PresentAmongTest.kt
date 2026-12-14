package io.tripventory.footprint.application

import io.tripventory.shared.domain.footprint.AchievementVisitFact
import io.tripventory.shared.domain.footprint.DirectVisitFact
import io.tripventory.shared.domain.footprint.GeoNode
import io.tripventory.shared.domain.footprint.GeoType
import io.tripventory.shared.domain.footprint.TripStopFact
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.util.UUID

class PresentAmongTest {
    private val user = UUID.randomUUID()
    private val seen = UUID.randomUUID()
    private val confirmed = UUID.randomUUID()
    private val untouched = UUID.randomUUID()
    private val other = UUID.randomUUID()
    private val city = UUID.randomUUID()

    private class Repo(val facts: UserFootprintFacts, val nodes: Map<String, GeoNode>, val city: UUID) : UserFootprintRepository {
        var asked: Set<String>? = null
        var fullLoads = 0
        override fun loadFacts(userId: UUID): UserFootprintFacts { fullLoads++; return facts }
        override fun loadFactsAbout(userId: UUID, entityIds: Set<String>): UserFootprintFacts {
            asked = entityIds
            return facts.copy(
                flights = emptyList(), stops = emptyList(),
                visits = facts.visits.filter { it.entityId in entityIds }, achievements = facts.achievements.filter { it.parentAttractionId in entityIds }
            )
        }
        override fun loadNonFlightFacts(userId: UUID, airportIds: Set<String>?) = NonFlightFootprintFacts(emptyList(), emptyList(), emptySet())
        override fun loadNodes(userId: UUID, entityIds: Set<String>) = nodes.filterKeys { it in entityIds || it == city.toString() }
        override fun describeSources(userId: UUID, factIds: Set<String>) = emptyMap<String, SourceLabel>()
    }

    private fun repo() = Repo(
        UserFootprintFacts(
            flights = emptyList(),
            stops = listOf(TripStopFact("s1", city.toString())),
            visits = listOf(DirectVisitFact("v1", seen.toString()), DirectVisitFact("v2", other.toString())),
            transitThresholdMinutes = 360,
            achievements = listOf(AchievementVisitFact("a1", confirmed.toString())),
        ),
        mapOf(
            seen.toString() to GeoNode(seen.toString(), GeoType.ATTRACTION),
            other.toString() to GeoNode(other.toString(), GeoType.ATTRACTION),
            confirmed.toString() to GeoNode(confirmed.toString(), GeoType.ATTRACTION),
            untouched.toString() to GeoNode(untouched.toString(), GeoType.ATTRACTION),
            city.toString() to GeoNode(city.toString(), GeoType.CITY),
        ),
        city,
    )

    @Test
    fun `reports direct visits and confirmations among the candidates only`() {
        val r = repo()
        val present = UserFootprintService(r).presentAmong(user, listOf(seen, confirmed, untouched))
        assertEquals(setOf(seen, confirmed), present)
        assertEquals(setOf(seen, confirmed, untouched).map { it.toString() }.toSet(), r.asked)
        assertEquals(0, r.fullLoads, "a candidate check must not load the whole footprint")
    }

    @Test
    fun `agrees with the full footprint for the same places`() {
        val service = UserFootprintService(repo())
        val full = service.visitedEntityIds(user)
        val scoped = service.presentAmong(user, listOf(seen, confirmed, untouched, other))
        assertEquals(full.intersect(setOf(seen, confirmed, untouched, other)), scoped)
    }

    @Test
    fun `no candidates reads nothing`() {
        val r = repo()
        assertEquals(emptySet<UUID>(), UserFootprintService(r).presentAmong(user, emptyList()))
        assertEquals(null, r.asked)
    }
}
