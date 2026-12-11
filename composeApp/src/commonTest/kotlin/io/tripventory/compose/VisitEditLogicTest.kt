package io.tripventory.compose

import io.tripventory.compose.explore.WhenPick
import io.tripventory.compose.explore.fromVisit
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.domain.CheckInDates
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VisitEditLogicTest {
    private val today = LocalDate(2026, 12, 11)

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
    fun `a stored visit starts the picker where it was saved`() {
        assertEquals(WhenPick(), WhenPick.fromVisit("UNKNOWN", null, null))
        assertEquals(WhenPick(year = 2023), WhenPick.fromVisit("YEAR", "2023-01-01", "2023-12-31"))
        assertEquals(WhenPick(year = 2024, month = 2), WhenPick.fromVisit("MONTH", "2024-02-01", "2024-02-29"))
        assertEquals(WhenPick(year = 2024, month = 5, day = 2), WhenPick.fromVisit("EXACT_DAY", "2024-05-02", "2024-05-02"))
        assertEquals(
            WhenPick(year = 2024, month = 5, day = 2, endDay = LocalDate(2024, 6, 3)),
            WhenPick.fromVisit("DATE_RANGE", "2024-05-02", "2024-06-03")
        )
    }

    @Test
    fun `an untouched picker keeps the stored dates, a changed one is resolved like a check-in`() {
        val stored = CheckInDates("EXACT_DAY", "2030-01-01", "2030-01-01") // a legacy future date must not block a notes-only edit
        val initial = WhenPick.fromVisit("EXACT_DAY", "2030-01-01", "2030-01-01")
        assertEquals(stored, VisitEditLogic.resolveDates(initial, initial, stored, today))
        assertNull(VisitEditLogic.resolveDates(WhenPick(year = 2030, month = 1, day = 2), initial, stored, today))
        assertEquals(CheckInDates("UNKNOWN", null, null), VisitEditLogic.resolveDates(WhenPick(), initial, stored, today))
        assertEquals(
            CheckInDates("DATE_RANGE", "2024-05-02", "2024-05-09"),
            VisitEditLogic.resolveDates(WhenPick(year = 2024, month = 5, day = 2, endDay = LocalDate(2024, 5, 9)), initial, stored, today)
        )
    }

    @Test
    fun `unknown never carries dates and country sides replace only when given`() {
        val unknown = VisitEditLogic.buildRequest(3, CheckInDates("UNKNOWN", null, null), "", null)
        assertNull(unknown.startsOn)
        assertNull(unknown.endsOn)
        assertEquals(3, unknown.rowVersion)
        val dates = CheckInDates("EXACT_DAY", "2024-05-02", "2024-05-02")
        assertEquals(listOf("c1", "c2"), VisitEditLogic.buildRequest(1, dates, "note", listOf("c1", "c2")).countryGeoEntityIds)
        assertNull(VisitEditLogic.buildRequest(1, dates, "", null).countryGeoEntityIds)
        assertNull(VisitEditLogic.buildRequest(1, dates, "", emptyList()).countryGeoEntityIds)
        assertEquals("note", VisitEditLogic.buildRequest(1, dates, "note", null).notes)
    }

    @Test
    fun `stale means conflict`() {
        assertTrue(VisitEditLogic.isStale(ApiCallException(409, "x")))
        assertFalse(VisitEditLogic.isStale(ApiCallException(500, "x")))
    }
}
