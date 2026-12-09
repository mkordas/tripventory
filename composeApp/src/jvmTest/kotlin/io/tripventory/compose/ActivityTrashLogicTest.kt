package io.tripventory.compose

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class ActivityTrashLogicTest {
    private val now = Instant.parse("2026-12-10T12:00:00Z")

    @Test
    fun `days left rounds a partly used day up and never goes negative`() {
        assertEquals(30, ActivityTrashLogic.daysLeft("2027-01-09T12:00:00Z", now))
        assertEquals(1, ActivityTrashLogic.daysLeft("2026-12-10T12:00:01Z", now))
        assertEquals(2, ActivityTrashLogic.daysLeft("2026-12-12T11:00:00Z", now))
        assertEquals(0, ActivityTrashLogic.daysLeft("2026-12-01T00:00:00Z", now))
        assertNull(ActivityTrashLogic.daysLeft("soon", now))
    }

    @Test
    fun `deleted day and type labels`() {
        assertEquals("2026-12-01", ActivityTrashLogic.deletedDay("2026-12-01T10:00:00Z"))
        assertNull(ActivityTrashLogic.deletedDay("junk"))
        assertEquals(UiTextTrash.TYPE_VISIT, ActivityTrashLogic.typeKey("VISIT"))
        assertEquals(UiTextTrash.TYPE_TRIP, ActivityTrashLogic.typeKey("CAR_TRIP"))
        assertEquals(UiTextTrash.TYPE_OTHER, ActivityTrashLogic.typeKey("STOP"))
    }

    @Test
    fun `server conflict text is passed through and a 404 means expired`() {
        assertEquals("Restoring this would overlap", ActivityTrashLogic.conflictMessage(ApiCallException(409, "Restoring this would overlap")))
        assertNull(ActivityTrashLogic.conflictMessage(ApiCallException(500, "x")))
        assertEquals(true, ActivityTrashLogic.isExpired(ApiCallException(404, "gone")))
    }
}
