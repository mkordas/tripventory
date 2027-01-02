package io.tripventory.shared.domain.briefing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class LoungeVisitIdentityTest {
    @Test
    fun linkedVisitReceiptIsStableAndSeparatesCardFlightAndBranch() {
        val id = linkedLoungeVisitId("card", "flight", "lounge")
        assertTrue(id.matches(Regex("[0-9a-f]{8}-[0-9a-f]{4}-8[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")))
        assertEquals(id, linkedLoungeVisitId("card", "flight", "lounge"))
        assertNotEquals(id, linkedLoungeVisitId("other", "flight", "lounge"))
        assertNotEquals(id, linkedLoungeVisitId("card", "other", "lounge"))
        assertNotEquals(id, linkedLoungeVisitId("card", "flight", "other"))
        assertNotEquals(linkedLoungeVisitId("a", "bc", "d"), linkedLoungeVisitId("ab", "c", "d"))
    }
}
