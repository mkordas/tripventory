package io.tripventory.compose

import io.tripventory.shared.api.CountryItemDto
import kotlin.test.Test
import kotlin.test.assertEquals

class UnvisitedCountriesTest {
    private fun c(name: String, visitors: Long?) = CountryItemDto(geoEntityId = name, name = name, isoAlpha2 = null, mapKey = name, annualVisitors = visitors)

    @Test
    fun mostVisitedComeFirstAndUnknownEstimatesLast() {
        val sorted = easiestFirst(listOf(c("Nauru", 300), c("Zed", null), c("France", 90_000_000), c("Italy", 60_000_000), c("Alpha", null)))
        assertEquals(listOf("France", "Italy", "Nauru", "Alpha", "Zed"), sorted.map { it.name })
    }
}

class UnvisitedDuplicatesTest {
    @Test
    fun aCountryListedTwiceAppearsOnce() {
        val a = CountryItemDto(geoEntityId = "x", name = "X", isoAlpha2 = null, mapKey = "X", annualVisitors = 5)
        assertEquals(1, easiestFirst(listOf(a, a.copy(name = "X again"))).size)
    }
}
