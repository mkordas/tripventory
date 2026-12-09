package io.tripventory.compose

import io.tripventory.shared.api.VisitTimelineEntryDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VisitEditLogicTest {
    private fun entry(id: String = "visit:v1", type: String = "VISIT", source: String = "MANUAL_USER") = VisitTimelineEntryDto(
        id = id, eventType = type, activityId = "a1", geoEntityId = "g1", placeName = "Lisbon",
        precision = "EXACT_DAY", source = source, confidence = "USER_RECORDED"
    )

    @Test
    fun `only primary visits are editable`() {
        assertEquals("v1", VisitEditLogic.episodeId(entry()))
        assertTrue(VisitEditLogic.isEditable(entry()))
        assertFalse(VisitEditLogic.isEditable(entry("stop:s1", "TRANSPORT_STOP")))
        assertFalse(VisitEditLogic.isEditable(entry(source = "DERIVED_PROPAGATION")))
    }

    @Test
    fun `unknown precision never carries dates`() {
        val request = VisitEditLogic.buildRequest(3, "UNKNOWN", "2024-05-01", "2024-05-02", "", null)!!
        assertNull(request.startsOn)
        assertNull(request.endsOn)
        assertEquals(3, request.rowVersion)
    }

    @Test
    fun `month and year expand to the whole period and ranges validate order`() {
        assertEquals("2024-02-01" to "2024-02-29", VisitEditLogic.normalizeDates("MONTH", "2024-02-10", ""))
        assertEquals("2025-01-01" to "2025-12-31", VisitEditLogic.normalizeDates("YEAR", "2025-06-15", ""))
        assertEquals("2024-05-02" to "2024-05-02", VisitEditLogic.normalizeDates("EXACT_DAY", "2024-05-02", ""))
        assertNull(VisitEditLogic.normalizeDates("DATE_RANGE", "2024-05-03", "2024-05-02"))
        assertNull(VisitEditLogic.normalizeDates("EXACT_DAY", "", ""))
        assertNull(VisitEditLogic.normalizeDates("EXACT_DAY", "2023-02-29", ""))
    }

    @Test
    fun `country side and notes are forwarded and stale means conflict`() {
        val request = VisitEditLogic.buildRequest(1, "EXACT_DAY", "2024-05-02", "", "", "c1")!!
        assertEquals(listOf("c1"), request.countryGeoEntityIds)
        assertEquals("", request.notes)
        assertNull(VisitEditLogic.buildRequest(1, "EXACT_DAY", "2024-05-02", "", "", null)!!.countryGeoEntityIds)
        assertTrue(VisitEditLogic.isStale(ApiCallException(409, "x")))
        assertFalse(VisitEditLogic.isStale(ApiCallException(500, "x")))
    }
}
