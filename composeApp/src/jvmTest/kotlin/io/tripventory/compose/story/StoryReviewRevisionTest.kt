package io.tripventory.compose.story

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StoryReviewRevisionTest {
    @Test
    fun `delayed response cannot overwrite a more recent edit or unlock saving`() {
        val gate = StoryReviewRevision()
        val previous = gate.begin()
        val latest = gate.begin()
        assertFalse(gate.canSave)
        assertFalse(gate.succeed(previous))
        assertFalse(gate.fail(previous, "stale"))
        assertTrue(gate.pending)
        assertNull(gate.error)
        assertTrue(gate.succeed(latest))
        assertTrue(gate.canSave)
        assertFalse(gate.succeed(previous))
    }

    @Test
    fun `failed recompute requires a verified retry and leaving review invalidates it`() {
        val gate = StoryReviewRevision()
        assertTrue(gate.fail(gate.begin(), "Unavailable"))
        assertFalse(gate.canSave)
        assertEquals("Unavailable", gate.error)
        val recovered = gate.begin()
        assertFalse(gate.canSave)
        assertTrue(gate.succeed(recovered))
        assertTrue(gate.canSave)
        val retry = gate.begin()
        gate.invalidate()
        assertFalse(gate.succeed(retry))
        assertTrue(gate.canSave)
        val newReview = gate.begin()
        assertFalse(gate.fail(retry, "old failure"))
        assertTrue(gate.succeed(newReview))
        assertTrue(gate.canSave)
    }
}
