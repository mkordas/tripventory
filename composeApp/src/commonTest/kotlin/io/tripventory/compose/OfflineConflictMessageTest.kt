package io.tripventory.compose

import kotlin.test.Test
import kotlin.test.assertEquals

class OfflineConflictMessageTest {
    @Test
    fun `conflict detail prefers the stored server message over the generic review prompt`() {
        assertEquals(
            "Flight changed on another device. Refresh it before applying this correction.",
            offlineConflictDetailMessage(
                "Flight changed on another device. Refresh it before applying this correction.",
                "Review this edit"
            )
        )
    }

    @Test
    fun `conflict detail falls back when the stored message is blank or missing`() {
        assertEquals("Review this edit", offlineConflictDetailMessage(null, "Review this edit"))
        assertEquals("Review this edit", offlineConflictDetailMessage("   ", "Review this edit"))
        assertEquals("Review this edit", offlineConflictDetailMessage("", "Review this edit"))
    }
}
