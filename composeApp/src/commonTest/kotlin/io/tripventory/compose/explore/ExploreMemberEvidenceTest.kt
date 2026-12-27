package io.tripventory.compose.explore

import io.tripventory.shared.api.EvidenceTargetDto
import io.tripventory.shared.api.SetMemberDto
import io.tripventory.shared.domain.AppRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ExploreMemberEvidenceTest {
    @Test
    fun `three loaded member pages retain every collected ID in bounded requests`() {
        val ids = (1..72).map { "member-$it" }
        val members = ids.map { SetMemberDto(it, "CITY", it, true) } + SetMemberDto("missing", "CITY", "Missing", false)
        val batches = evidenceBatches(members, emptySet())
        assertEquals(listOf(50, 22), batches.map { it.size })
        assertEquals(ids, batches.flatten())
        assertEquals(listOf(ids.drop(48)), evidenceBatches(members, ids.take(48).toSet()))
    }

    @Test
    fun `featured sets use canonical collection codes for receipts`() {
        assertEquals("WORLD_ICONS_250", featuredSetCode("unesco-sights"))
        assertEquals("WORLD_UNESCO", featuredSetCode("unesco-heritage"))
        assertNull(featuredSetCode("unknown"))
    }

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
    fun `evidence navigation records return before opening and ignores unsupported targets`() {
        val memory = EvidenceReturnMemory()
        val returnRoute = AppRoute.Explore("collections")
        val context = EvidenceReturnContext(returnRoute, setId = "second")
        val navigations = mutableListOf<AppRoute>()
        val open = memory.opener { destination ->
            navigations += destination
            assertEquals(returnRoute, memory.consumeBackFrom(destination))
        }
        open(EvidenceTargetDto("UNKNOWN", "unknown"), context)
        assertEquals(emptyList<AppRoute>(), navigations)
        assertNull(memory.peekRestore())
        open(EvidenceTargetDto("FLIGHT", "flight-1"), context)
        assertEquals(listOf<AppRoute>(AppRoute.FlightDetail("flight-1")), navigations)
        assertEquals(context, memory.peekRestore())
    }

    @Test
    fun `receipt return survives the default collection and opens only the second set once`() {
        val memory = EvidenceReturnMemory()
        val target = AppRoute.FlightDetail("flight")
        val route = AppRoute.Explore("collections")
        memory.recordNavigation(target, EvidenceReturnContext(route, setId = "second"))
        assertEquals(route, memory.consumeBackFrom(target))
        assertEquals(false, memory.consumeReceiptForSet("first"))
        assertNull(memory.consumeRestoreForSet("second"))
        assertEquals(true, memory.consumeReceiptForSet("second"))
        assertNull(memory.peekRestore())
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
