package io.tripventory.connect.application.tools

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.UUID

class PlaceVisitFilterTest {
    private val milan = UUID.randomUUID()
    private val duomo = UUID.randomUUID()
    private val other = UUID.randomUUID()

    @Test
    fun `Milan has both visited and new sights independent of city presence`() {
        val history = setOf(milan, duomo)
        val seen = PlaceVisitFilter(true, false, true) { history }
        val fresh = PlaceVisitFilter(false, true, true) { history }
        assertTrue(seen.matches(duomo, milan, milan))
        assertFalse(seen.matches(other, milan, milan))
        assertFalse(fresh.matches(duomo, milan, milan))
        assertTrue(fresh.matches(other, milan, milan))
        assertFalse(fresh.matches(other, UUID.randomUUID(), milan))
        assertFalse(fresh.matches(other, null, milan))
        assertTrue(seen.matches(duomo, null, null))
    }

    @Test
    fun `discovery alone never reads history or invents a negative status`() {
        val catalog = PlaceVisitFilter(false, false, false) { error("unexpected read") }
        assertNull(catalog.status(duomo))
        assertTrue(catalog.matches(duomo, milan, milan))
        assertThrows<IllegalArgumentException> { PlaceVisitFilter(true, false, false) { error("unexpected read") } }
        assertThrows<IllegalArgumentException> { PlaceVisitFilter(false, true, false) { error("unexpected read") } }
        assertThrows<IllegalArgumentException> { PlaceVisitFilter(true, true, true) { error("unexpected read") } }
    }
}
