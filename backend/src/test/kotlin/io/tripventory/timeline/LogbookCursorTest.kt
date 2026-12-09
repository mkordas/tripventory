package io.tripventory.timeline

import io.tripventory.timeline.application.LogbookCursor
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.LocalDate
import java.util.UUID

class LogbookCursorTest {
    private val id = UUID.fromString("11111111-1111-4111-8111-111111111111")

    @Test
    fun `dated cursor round trips`() {
        val decoded = LogbookCursor.decode(LogbookCursor(LocalDate.parse("2024-02-29"), id).encode())
        assertEquals(LocalDate.parse("2024-02-29"), decoded.date)
        assertEquals(id, decoded.id)
    }

    @Test
    fun `undated cursor round trips without inventing a date`() {
        val decoded = LogbookCursor.decode(LogbookCursor(null, id).encode())
        assertNull(decoded.date)
        assertEquals(id, decoded.id)
    }

    @Test
    fun `garbage cursor is rejected as a bad request`() {
        assertThrows<IllegalArgumentException> { LogbookCursor.decode("not-a-cursor") }
        assertThrows<IllegalArgumentException> { LogbookCursor.decode("") }
    }
}
