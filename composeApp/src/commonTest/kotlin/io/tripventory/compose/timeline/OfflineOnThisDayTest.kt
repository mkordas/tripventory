package io.tripventory.compose.timeline

import io.tripventory.shared.api.OnThisDayEntryDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OfflineOnThisDayTest {
    private fun visit(id: String, date: String, place: String = "place") =
        OnThisDayEntryDto(id, "VISIT", date, 0, place, geoEntityId = place)

    @Test
    fun `local history matches only exact earlier calendar days and deduplicates visits`() {
        val records = listOf(visit("1", "2020-02-29"), visit("2", "2020-02-29"),
            visit("3", "2024-02-29"), visit("4", "2020-02-28"), visit("5", "2028-02-29"))
        val page = localAnniversaryPage("2028-02-29", records)
        assertEquals(listOf("3", "1"), page.entries.map { it.activityId })
        assertEquals(4, page.entries.first().yearsAgo)
        assertEquals(1, page.entries.first().echoCount)
        assertTrue(localAnniversaryPage("2027-03-01", records).entries.isEmpty())
    }

    @Test
    fun `local flights preserve independent records without inventing canonical airport echoes`() {
        val flight = OnThisDayEntryDto("f1", "FLIGHT", "2020-03-01", 0, "WAW → LHR")
        val page = localAnniversaryPage("2025-03-01", listOf(flight, flight.copy(activityId = "f2"), flight.copy(activityId = "f3", occurredOn = "2021-03-01")))
        assertEquals(3, page.entries.size)
        assertTrue(page.entries.all { it.echoes.isEmpty() })
    }
}
