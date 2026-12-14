package io.tripventory.compose.explore

import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.shared.api.AirportContactAirportDto
import io.tripventory.shared.api.AirportContactCountryDto
import io.tripventory.shared.api.AirportContactPageDto
import io.tripventory.shared.api.AirportContactUnresolvedDto
import io.tripventory.shared.api.CountryItemDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AirportContactLogicTest {
    private val strings = UiStrings(UiLanguages.fromCode("en", "en"))

    private fun contact(id: String, dep: Int = 0, transit: Int = 0, stay: Int = 0) = AirportContactCountryDto(
        unitId = id, name = id, departures = dep, transitLandings = transit, stayLandings = stay,
        earliestOn = "2024-01-02", latestOn = "2024-05-06",
        airports = listOf(AirportContactAirportDto("DOH", dep, transit, stay)), links = emptyList()
    )

    private fun page(items: List<AirportContactCountryDto>, number: Int, total: Int, unresolved: Int = 0) =
        AirportContactPageDto(items, number, 10, total, AirportContactUnresolvedDto(unresolved, emptyList()))

    @Test
    fun loadingAndFailedShelvesAreNeverHidden() {
        assertFalse(AirportContactState().hidden)
        assertFalse(AirportContactState(loading = false, failed = true).hidden)
    }

    @Test
    fun emptySettledReadHidesShelfButUnresolvedKeepsIt() {
        assertTrue(AirportContactState().withPage(page(emptyList(), 0, 0)).hidden)
        assertFalse(AirportContactState().withPage(page(emptyList(), 0, 0, unresolved = 2)).hidden)
    }

    @Test
    fun pagesMergeWithoutDuplicates() {
        val first = AirportContactState().withPage(page(listOf(contact("a"), contact("b")), 0, 3))
        assertTrue(first.hasMore)
        assertEquals(1, first.nextPage)
        val second = first.withPage(page(listOf(contact("b"), contact("c")), 1, 3))
        assertEquals(listOf("a", "b", "c"), second.loaded.map { it.unitId })
        assertFalse(second.hasMore)
    }

    @Test
    fun failureKeepsLoadedRows() {
        val state = AirportContactState().withPage(page(listOf(contact("a")), 0, 2)).failedKeepingRows()
        assertEquals(1, state.loaded.size)
        assertTrue(state.failed)
    }

    @Test
    fun summaryNamesDepartureOnlyWithoutClaimingALanding() {
        val parts = contact("a", dep = 2).summaryParts(strings)
        assertEquals(listOf("Departures: 2"), parts)
    }

    @Test
    fun summaryListsEveryRoleWithCounts() {
        assertEquals(
            listOf("Departures: 1", "Transit landings: 4", "Stay-length landings: 2"),
            contact("a", 1, 4, 2).summaryParts(strings)
        )
    }

    @Test
    fun markKeysCoverExactlyLoadedIdsThatHaveAMapKey() {
        val countries = listOf(
            CountryItemDto(geoEntityId = "a", name = "A", mapKey = "AAA"),
            CountryItemDto(geoEntityId = "z", name = "Z", mapKey = "ZZZ"),
        )
        val loaded = listOf(contact("a", dep = 1), contact("tiny", dep = 1))
        val keys = airportContactMapKeys(loaded, countries)
        assertEquals(setOf("AAA"), keys)
    }

    @Test
    fun dateLabelIsOneDayOrASpan() {
        assertEquals(strings.date("2024-01-02"), contact("a", dep = 1).copy(latestOn = "2024-01-02").dateLabel(strings))
        val span = contact("a", dep = 1).dateLabel(strings)
        assertTrue(span.contains(strings.date("2024-01-02")) && span.contains(strings.date("2024-05-06")))
    }
}
