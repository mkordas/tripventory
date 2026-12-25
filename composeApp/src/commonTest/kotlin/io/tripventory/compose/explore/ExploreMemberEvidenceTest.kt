package io.tripventory.compose.explore

import io.tripventory.shared.api.EvidenceTargetDto
import io.tripventory.shared.domain.AppRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ExploreMemberEvidenceTest {
    @Test
    fun `evidence target routes map all four source kinds and reject unknown targets`() {
        assertEquals(
            AppRoute.FlightDetail("flight-1"),
            EvidenceTargetDto("FLIGHT", "flight-1").toAppRoute(),
        )
        assertEquals(
            AppRoute.RoadTripDetail("trip-1"),
            EvidenceTargetDto("TRIP", "trip-1").toAppRoute(),
        )
        assertEquals(
            AppRoute.EntityCard("entity-1", focusVisitId = "visit-1"),
            EvidenceTargetDto("VISIT", "visit-1", entityId = "entity-1").toAppRoute(),
        )
        assertEquals(
            AppRoute.EntityCard("entity-2", focusChecklist = true),
            EvidenceTargetDto("ATTRACTION_CHECKLIST", "conf-1", entityId = "entity-2", checklistSlug = "summit").toAppRoute(),
        )
        assertNull(EvidenceTargetDto("UNKNOWN", "id-1").toAppRoute())
        assertNull(EvidenceTargetDto("VISIT", "visit-1", entityId = null).toAppRoute())
    }

    @Test
    fun `return memory restores the exact set and member after editing a source`() {
        val memory = EvidenceReturnMemory()
        val returnRoute = AppRoute.Explore("collections")
        val target = AppRoute.EntityCard("sight-1", focusVisitId = "visit-1")

        memory.recordNavigation(target, EvidenceReturnContext(returnRoute, setId = "unesco-sights", memberEntityId = "sight-1"))

        // Navigating back from an unrelated route does not consume the return context.
        assertNull(memory.consumeBackFrom(AppRoute.EntityCard("other-sight")))

        // Navigating back from the edited visit returns to Explore collections and restores the set/member.
        assertEquals(returnRoute, memory.consumeBackFrom(AppRoute.EntityCard("sight-1")))
        assertNull(memory.consumeRestoreForSet("other-set"))
        assertEquals("sight-1", memory.consumeRestoreForSet("unesco-sights"))
        // Consumed once.
        assertNull(memory.consumeRestoreForSet("unesco-sights"))
    }
}
