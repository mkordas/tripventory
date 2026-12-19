package io.tripventory.compose.imports

import io.tripventory.compose.explore.WhenPick
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class CountryHistoryImportLogicTest {
    @Test
    fun `country history confirmation selection cannot exceed the API limit`() {
        val full = (1..250).map(Int::toString).toSet()
        assertEquals(full, toggleCountryHistorySelection(full, "251", true))
        val smaller = toggleCountryHistorySelection(full, "1", false)
        assertEquals(249, smaller.size)
        assertEquals(full - "1" + "251", toggleCountryHistorySelection(smaller, "251", true))
    }

    @Test
    fun `country lines preserve blanks duplicates and commas without inventing names`() {
        assertEquals(
            listOf("Poland", "Republic of the Congo", "Poland", "Atlantis"),
            parseCountryNames(" Poland \n\nRepublic of the Congo\nPoland\n   Atlantis   ")
        )
    }

    @Test
    fun `step picker maps only the precision the user selected`() {
        assertEquals(CountryWhen("UNKNOWN", null, null), countryWhen(WhenPick()))
        assertEquals(CountryWhen("YEAR", "2019-01-01", "2019-12-31"), countryWhen(WhenPick(year = 2019)))
        assertEquals(CountryWhen("MONTH", "2019-06-01", "2019-06-30"), countryWhen(WhenPick(year = 2019, month = 6)))
        assertEquals(
            CountryWhen("EXACT_DAY", "2019-06-01", "2019-06-01"),
            countryWhen(WhenPick(year = 2019, month = 6, day = 1))
        )
        assertEquals(CountryWhen("MONTH", "2020-02-01", "2020-02-29"), countryWhen(WhenPick(year = 2020, month = 2)))
        assertEquals(
            CountryWhen("DATE_RANGE", "2019-06-01", "2019-06-08"),
            countryWhen(WhenPick(year = 2019, month = 6, day = 1, endDay = LocalDate(2019, 6, 8)))
        )
    }
}
