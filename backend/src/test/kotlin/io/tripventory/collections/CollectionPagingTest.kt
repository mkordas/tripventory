package io.tripventory.collections

import io.tripventory.collections.application.MemberFilter
import io.tripventory.collections.application.PageCursor
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.util.UUID

class CollectionPagingTest {
    private val id = UUID.fromString("55555555-5555-4555-8555-555555555327")

    @Test
    fun `cursor round-trips name with separator and id`() {
        val cursor = PageCursor.encode(MemberFilter.MISSING, 7L, "Ngorongoro | crater", id)
        val position = PageCursor.decode(cursor, MemberFilter.MISSING, 7L)
        assertEquals("Ngorongoro | crater", position.canonicalName)
        assertEquals(id, position.geoEntityId)
    }

    @Test
    fun `cursor is rejected after a filter change`() {
        val cursor = PageCursor.encode(MemberFilter.MISSING, 7L, "Alpha", id)
        assertThrows(IllegalArgumentException::class.java) { PageCursor.decode(cursor, MemberFilter.COLLECTED, 7L) }
    }

    @Test
    fun `cursor is rejected after an edition change`() {
        val cursor = PageCursor.encode(MemberFilter.ALL, 7L, "Alpha", id)
        assertThrows(IllegalArgumentException::class.java) { PageCursor.decode(cursor, MemberFilter.ALL, 8L) }
    }

    @Test
    fun `malformed cursor is a bad request`() {
        assertThrows(IllegalArgumentException::class.java) { PageCursor.decode("!!not-base64!!", MemberFilter.ALL, 1L) }
    }

    @Test
    fun `filter parsing is case-insensitive and rejects unknown values`() {
        assertEquals(MemberFilter.COLLECTED, MemberFilter.parse("collected"))
        assertThrows(IllegalArgumentException::class.java) { MemberFilter.parse("VISITED") }
        assertThrows(IllegalArgumentException::class.java) { MemberFilter.parse(null) }
    }
}
