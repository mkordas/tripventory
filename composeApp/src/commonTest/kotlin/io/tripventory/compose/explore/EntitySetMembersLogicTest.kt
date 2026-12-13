package io.tripventory.compose.explore

import io.tripventory.shared.api.SetProgressDto
import io.tripventory.shared.api.SetMemberDto
import io.tripventory.shared.api.SetMemberPageDto
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EntitySetMembersLogicTest {
    private val p = SetProgressDto("c1", "WORLD_ICONS_250", 3, total = 50, collected = 8)

    @Test
    fun matchingCountsFollowTheFilter() {
        assertEquals(50, p.matching(SetMemberFilter.ALL))
        assertEquals(8, p.matching(SetMemberFilter.COLLECTED))
        assertEquals(42, p.matching(SetMemberFilter.MISSING))
    }

    @Test
    fun unavailableSetHasNoCounts() {
        assertNull(SetProgressDto("c2", state = "UNAVAILABLE").matching(SetMemberFilter.ALL))
    }

    @Test
    fun remainingNeverGoesNegative() {
        assertEquals(38, remainingMembers(50, SET_TILE_PREVIEW))
        assertEquals(0, remainingMembers(5, 12))
        assertEquals(0, remainingMembers(null, 12))
    }

    private fun member(id: String) = SetMemberDto(id, "ATTRACTION", id, false)

    @Test
    fun onlyOneNextPageRequestCanBePending() {
        val first = SetMemberState().append(SetMemberPageDto(listOf(member("a")), "cursor", 4))
        val pending = first.requestMore()
        assertTrue(pending.pending)
        assertEquals(pending, pending.requestMore())
        assertEquals("cursor", pending.next)
        assertEquals(1, pending.request)
    }

    @Test
    fun retryPreservesPageAndCursor() {
        val first = SetMemberState().append(SetMemberPageDto(listOf(member("a")), "cursor", 4))
        val failed = first.requestMore().failure()
        assertTrue(failed.failed)
        assertEquals(first.members, failed.members)
        assertEquals(first.next, failed.next)
        val retry = failed.requestMore()
        assertFalse(retry.failed)
        assertEquals(listOf("a", "b"), retry.append(SetMemberPageDto(listOf(member("a"), member("b")), null, 4)).members.map { it.geoEntityId })
    }

    @Test
    fun editionChangeCannotAppendToOldPage() {
        val first = SetMemberState().append(SetMemberPageDto(listOf(member("a")), "cursor", 4))
        val changed = SetMemberPageDto(listOf(member("b")), null, 5)
        assertFalse(first.accepts(changed))
        assertFailsWith<IllegalArgumentException> { first.append(changed) }
        val restarted = first.restart()
        assertTrue(restarted.pending)
        assertNull(restarted.next)
        assertTrue(restarted.members.isEmpty())
        assertEquals(5L, restarted.append(changed).edition)
    }

    @Test
    fun firstPageCanBeRetriedAndFinalPageCannotBeRequestedAgain() {
        val failed = SetMemberState().failure()
        assertTrue(failed.requestMore().pending)
        val complete = failed.requestMore().append(SetMemberPageDto(emptyList(), null, 1))
        assertTrue(complete.loaded)
        assertFalse(complete.pending)
        assertEquals(complete, complete.requestMore())
    }

    @Test
    fun automaticRecoveryIsBoundedAndManualRetryRearmsIt() {
        val first = SetMemberState().append(SetMemberPageDto(listOf(member("a")), "cursor", 4))
        val recovered = first.restart()
        assertTrue(recovered.recovered)
        val again = recovered.append(SetMemberPageDto(listOf(member("b")), "cursor2", 5))
        val failure = again.restart()
        assertTrue(failure.failed)
        assertFalse(failure.pending)
        assertEquals(again.members, failure.members)
        assertFalse(failure.requestMore().recovered)
    }

    @Test
    fun navigationMemoryKeepsSelectionAndBoundsRestoration() {
        val memory = SetBrowseMemory()
        val saved = SetBrowseSelection("set", SetMemberFilter.MISSING, index = 80, offset = 12, loadedCount = 250)
        memory.put("entity", saved)
        assertEquals(saved, memory.get("entity"))
        assertEquals(100, restoreSetLimit(saved))
        assertEquals(12, restoreSetLimit(null))
        memory.put("entity", null)
        assertNull(memory.get("entity"))
        repeat(30) { memory.put(it.toString(), saved) }
        assertNull(memory.get("0"))
        assertEquals(saved, memory.get("29"))
    }

    @Test
    fun memberNavigationReturnsToParentWithoutLoops() {
        val memory = SetBrowseMemory()
        memory.openMember("a", "b")
        memory.openMember("b", "c")
        assertEquals("b", memory.backFrom("c"))
        assertEquals("a", memory.backFrom("b"))
        assertNull(memory.backFrom("a"))
        memory.openMember("a", "b")
        memory.openMember("b", "a")
        assertNull(memory.backFrom("a"))
        memory.openMember("a", "b")
        memory.leaveEntityCards()
        assertNull(memory.backFrom("b"))
    }
}
