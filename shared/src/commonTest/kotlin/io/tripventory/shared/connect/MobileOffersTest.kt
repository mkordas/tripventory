package io.tripventory.shared.connect

import kotlin.test.*

class MobileOffersTest {
    private val offer = MobileOffer("AIRALO", "TEST", setOf("UGA", "RWA"), "https://airalo.example/test",
        5, 7, true, 5900, "PLN", 2, 10, 20, 30, 40)
    private val request = listOf(DataRequest("UGA", 3, 2), DataRequest("RWA", 3, 2))

    @Test fun destinationLinksPreserveGapsAndNeverSubstituteIslands() {
        val route = listOf("UGA", "SABA", "SABA", "RWA").map { DataRequest(it, 1, 1) }
        val selection = compareMobilePlans(route, listOf(offer), 1, false, false)
        val link = offer.copy(sku = "TEST_LINK", destinations = setOf("SABA"), gb = null, days = null,
            hotspot = null, priceMinor = null, currency = null, decimals = null, priceUntil = 0)
        val other = link.copy(partner = "MOBIMATTER", url = "https://mobi.example/test")
        val rows = listOf(other, link, link.copy(sku = "TEST_UGA", destinations = setOf("UGA")),
            link.copy(sku = "TEST_BQ", destinations = setOf("BONAIRE")), link.copy(sku = "TEST_LINK_2"))
        assertEquals(listOf(link, other), selection.destinationLinks(rows, 1, false))
        assertEquals(listOf(link, other), selection.destinationLinks(rows.reversed(), 1, false))
        assertEquals(listOf("SABA", "SABA"), selection.gaps.map { it.key })
        assertTrue(selection.destinationLinks(rows, 20, false).isEmpty())
        assertTrue(selection.destinationLinks(rows, 1, true).isEmpty())
        assertTrue(selection.destinationLinks(listOf(link, link.copy(url = "https://airalo.example/other")), 1, false).isEmpty())
    }

    @Test fun exactValidityAcrossMidHourFlightsAndReturnVisits() {
        val dayPass = offer.copy(days = 1)
        val start = 10L * 3600 + 2400
        val stop = DataRequest("UGA", 2, 1, arrivalSecond = start, departureSecond = start + 86400)
        fun compare(vararg stops: DataRequest) = compareMobilePlans(stops.toList(), listOf(dayPass), 1, false, false)
        assertTrue(compare(stop).gaps.isEmpty())
        assertEquals(1, compare(stop.copy(departureSecond = start + 86401)).gaps.size)
        val first = stop.copy(departureSecond = start + 3000)
        val second = stop.copy(key = "RWA", arrivalSecond = start + 8000)
        assertEquals(1, compare(second, first).installations)
        assertTrue(compare(second, first).gaps.isEmpty())
        assertEquals(1, compare(first, second.copy(departureSecond = start + 86401)).gaps.size)
        assertEquals(1, compare(DataRequest("UGA", 1, 1, localDay = kotlinx.datetime.LocalDate(2027, 2, 13)),
            DataRequest("RWA", 1, 1, localDay = kotlinx.datetime.LocalDate(2027, 2, 20))).gaps.size)
    }

    @Test fun regionalPlanOnlyWhenValid() {
        fun compare(now: Long, product: MobileOffer = offer) =
            compareMobilePlans(request, listOf(product), now, hotspot = true, fewest = false)
        assertEquals(5900L, compare(0).totalMinor)
        assertNull(compare(10).totalMinor)
        assertEquals(2, compare(20).gaps.size)
        assertEquals(1, compare(0, offer.copy(gb = 3)).gaps.size)
        assertEquals(2, compare(0, offer.copy(hotspot = null)).gaps.size)
        assertEquals(2, compare(0, offer.copy(gb = null, days = null)).gaps.size)
    }

    @Test fun estimatesExpireSeparatelyAndOriginalCurrenciesRemainAvailable() {
        val euro = offer.copy(sku = "EUR", currency = "EUR", priceMinor = 1000,
            estimate = PlnEstimate(4300, "2027-01-01", "TEST", 5))
        val excluded = offer.copy(sku = "USD", currency = "USD", hotspot = false)
        assertEquals(4300L, compareMobilePlans(request, listOf(euro, excluded, offer), 0, true, false).totalMinor)
        for (pair in listOf(listOf(offer, euro), listOf(euro, offer))) {
            fun pick(t: Long) = compareMobilePlans(request, pair, t, false, false)
            assertEquals(4300L, pick(4).totalMinor)
            assertEquals("PLN", pick(4).currency)
            assertEquals(setOf("EUR","PLN"), (listOf(pick(5)) + pick(5).alternatives).map { it.currency }.toSet())
        }
    }

    @Test fun singleStopIncludesComparableAlternativesWithoutUnrelatedIslands() {
        val air = offer.copy(destinations = setOf("SABA"), priceMinor = 1000)
        val other = air.copy(partner = "MOBIMATTER", priceMinor = 1200)
        val onlyBonaire = other.copy(sku = "BONAIRE", destinations = setOf("BONAIRE"), priceMinor = 100)
        val noHotspot = air.copy(sku = "NO-HOTSPOT", hotspot = false, priceMinor = 500)
        val route = listOf(DataRequest("SABA", 3, 1))
        val products = listOf(other, onlyBonaire, air, noHotspot)
        val best = compareMobilePlans(route, products, 0, true, false)
        assertEquals(air.id, best.assignments.single())
        assertEquals(other.id, best.alternatives.single().assignments.single())
        assertEquals(best, compareMobilePlans(route, products.reversed(), 0, true, false))
    }

    @Test fun checkoutRevalidatesProductButNotIndicativeConversion() {
        val shown = offer.copy(estimate = PlnEstimate(5900, "2027-01-01", "TEST", 5))
        assertTrue(shown.confirmedBy(listOf(offer), 6))
        assertFalse(shown.confirmedBy(listOf(offer.copy(priceMinor = 6000)), 6))
        assertFalse(shown.confirmedBy(listOf(offer.copy(destinations = setOf("UGA"))), 6))
        assertFalse(shown.confirmedBy(listOf(offer.copy(url = "https://new.example/test")), 6))
        assertFalse(shown.confirmedBy(listOf(offer), 10))
        assertFalse(shown.confirmedBy(listOf(offer, offer), 6))
        assertFalse(shown.confirmedBy(emptyList(), 6))
    }

    @Test fun comparableForeignWinnerKeepsOtherSellersUntilQuoteExpiry() {
        val euro = offer.copy(sku = "EUR", currency = "EUR", priceMinor = 1000,
            estimate = PlnEstimate(4300, "2027-01-01", "TEST", 5))
        val second = euro.copy(partner = "MOBIMATTER", priceMinor = 1100,
            estimate = PlnEstimate(4730, "2027-01-01", "TEST", 5))
        val products = listOf(second, offer, euro)
        fun choices(t: Long): List<Selection> {
            val best = compareMobilePlans(request.take(1), products, t, false, false)
            return listOf(best) + best.alternatives
        }
        assertEquals(listOf(4300L, 4730L, 5900L), choices(4).map { requireNotNull(it.totalMinor) })
        assertEquals(listOf("EUR", "PLN"), choices(5).map { requireNotNull(it.currency) })
    }

    @Test fun independentDeadlinesAndRepeatPermission() {
        val plan = offer.copy(priceUntil = 62, linkUntil = 80, availableUntil = 90, coverageUntil = 100)
        for (time in 59L..61L) assertEquals(plan, plan.current(time))
        assertNull(plan.current(62)?.priceMinor)
        assertNull(plan.current(80))
        val stops = listOf(DataRequest("UGA", 2, 1, 0), DataRequest("UGA", 2, 1, 12 * 24L))
        fun pick(allowed: Boolean) = compareMobilePlans(stops, listOf(plan.copy(repeatable = allowed)), 0, false, false)
        assertEquals(1, pick(false).gaps.size)
        assertEquals(2, pick(true).installations)
        assertEquals(11800L, pick(true).totalMinor)
        val repeated = List(97) { DataRequest("UGA", 2, 1, it * 12 * 24L) }
        val selection = compareMobilePlans(repeated, listOf(plan.copy(repeatable = true)), 0, false, false)
        assertEquals(97, selection.installations)
        assertTrue(selection.gaps.isEmpty())
    }
}
