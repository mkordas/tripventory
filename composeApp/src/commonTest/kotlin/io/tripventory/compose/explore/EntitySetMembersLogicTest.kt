package io.tripventory.compose.explore

import io.tripventory.shared.api.SetProgressDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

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

    @Test
    fun emptySetIsDetected() {
        assertTrue(SetProgressDto("c3", total = 0, collected = 0, state = "EMPTY").isEmptySet())
        assertTrue(SetProgressDto("c3", total = 0, collected = 0).isEmptySet())
        assertFalse(p.isEmptySet())
    }
}
