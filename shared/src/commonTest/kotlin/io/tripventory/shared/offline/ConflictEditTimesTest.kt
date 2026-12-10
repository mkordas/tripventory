package io.tripventory.shared.offline

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConflictEditTimesTest {
    private fun conflict(type: String, payload: String) = PendingMutation(
        "123e4567-e89b-42d3-a456-426614174001", type, payload, 3L, 1L, MutationState.CONFLICT, "overlaps another flight"
    )
    private val flight = conflict(
        "FLIGHT_MANUAL_CREATE",
        """{"manualFlight":{"flightNumber":"LO123","originIata":"WAW","destinationIata":"CDG","departure":{"localDateTime":"2026-05-01T09:00","utcOffset":"+02:00"},"arrival":{"localDateTime":"2026-05-01T11:10","utcOffset":"+02:00"},"status":"COMPLETED"}}"""
    )
    private val trip = conflict(
        "TRIP_HISTORICAL_UPSERT",
        """{"tripHistoricalUpsert":{"title":"Alps","startsOn":"2026-05-01","endsOn":"2026-05-03","startTime":"08:00","endTime":"18:30","timeZoneId":"Europe/Zurich","cityStops":[]}}"""
    )

    @Test
    fun `the editor starts from the conflicted payload`() {
        val f = assertNotNull(ConflictResolution.timesDraft(flight))
        assertEquals("2026-05-01T09:00", f.startLocal)
        assertEquals("+02:00", f.endOffset)
        val t = assertNotNull(ConflictResolution.timesDraft(trip))
        assertEquals("2026-05-01T08:00", t.startLocal)
        assertEquals("2026-05-03T18:30", t.endLocal)
        assertEquals("Europe/Zurich", t.zoneId)
    }

    @Test
    fun `edited flight times replace only the times and keep the rest`() {
        val draft = ConflictResolution.timesDraft(flight)!!.copy(startLocal = "2026-05-01T07:30", endLocal = "2026-05-01T09:40")
        val payload = assertNotNull(ConflictResolution.editedPayload(flight, draft))
        assertTrue("T07:30" in payload && "T09:40" in payload && "LO123" in payload && "T09:00" !in payload)
    }

    @Test
    fun `an arrival before departure or a malformed time is refused`() {
        val d = ConflictResolution.timesDraft(flight)!!
        assertNull(ConflictResolution.editedPayload(flight, d.copy(endLocal = "2026-05-01T08:00")))
        assertNull(ConflictResolution.editedPayload(flight, d.copy(startLocal = "2026-05-01 9am")))
        assertNull(ConflictResolution.editedPayload(flight, d.copy(startOffset = "CEST")))
        // One offset alone cannot be ordered against the other.
        assertNull(ConflictResolution.editedPayload(flight, d.copy(startOffset = "+02:00", endOffset = "", endLocal = "2026-05-01T08:00")))
        // Offsets decide the order across zones: 09:00+02:00 is before 08:30+00:00 only when later in UTC.
        assertNotNull(ConflictResolution.editedPayload(flight, d.copy(startLocal = "2026-05-01T09:00", startOffset = "+02:00", endLocal = "2026-05-01T08:30", endOffset = "+00:00")))
        assertNull(ConflictResolution.editedPayload(flight, d.copy(startLocal = "2026-05-01T09:00", startOffset = "+00:00", endLocal = "2026-05-01T08:30", endOffset = "+02:00")))
    }

    @Test
    fun `trip times need a valid zone and a forward range`() {
        val d = ConflictResolution.timesDraft(trip)!!
        val ok = assertNotNull(ConflictResolution.editedPayload(trip, d.copy(startLocal = "2026-05-01T09:15")))
        assertTrue("09:15" in ok && "Europe/Zurich" in ok)
        assertNull(ConflictResolution.editedPayload(trip, d.copy(zoneId = "")))
        assertNull(ConflictResolution.editedPayload(trip, d.copy(zoneId = "Mars/Base")))
        assertNull(ConflictResolution.editedPayload(trip, d.copy(endLocal = "2026-04-30T10:00")))
    }

    @Test
    fun `dropping every time clears the zone and never invents a time`() {
        val d = ConflictResolution.timesDraft(trip)!!
        val payload = assertNotNull(ConflictResolution.editedPayload(trip, d.copy(startLocal = "2026-05-01", endLocal = "2026-05-03")))
        assertTrue("12:00" !in payload && "Europe/Zurich" !in payload)
    }

    @Test
    fun `date-only flights and other mutations have no times to edit`() {
        assertNull(ConflictResolution.timesDraft(conflict("COLLECTION_MEMBER_TOGGLE", "{}")))
        assertNull(ConflictResolution.editedPayload(flight, ConflictResolution.timesDraft(trip)!!))
    }

    @Test
    fun `an open-ended trip keeps its null end date`() {
        val open = conflict("TRIP_HISTORICAL_UPSERT", """{"tripHistoricalUpsert":{"startsOn":"2026-05-01","startTime":"08:00","timeZoneId":"Europe/Zurich","cityStops":[]}}""")
        val payload = assertNotNull(ConflictResolution.editedPayload(open, ConflictResolution.timesDraft(open)!!))
        assertTrue("endsOn" !in payload)
    }
}
