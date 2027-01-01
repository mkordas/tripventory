package io.tripventory.shared.connect

import kotlinx.datetime.LocalDate
import kotlin.test.*

class ItineraryTest {
    private val today = LocalDate(2027, 1, 1)
    private val start = LocalDate(2027, 2, 13)
    private val rules = RoamingRules.parse("EU\t2027-03-31\tPOL ITA ESP\nEEA\t2027-03-31\tNOR ISL\nEXTENSION\t2027-03-31\tUKR\nCHECK\t2027-03-31\tCHE\nOCT\t2027-03-31\tSABA")
    private val trip = Visit("UGA", start, "POL", plannedMb = 1000)
    private val pack = Allowance("POL", setOf("UGA"), today, LocalDate(2027, 1, 20), 1000, today)

    @Test fun explicitDatesPreserveTheGapBeforeAReturn() {
        val later = LocalDate(2027, 2, 23)
        val route = rules.evaluateRoute(listOf(DataRequest("UGA", 1, 1, localDay = start),
            DataRequest("UGA", 1, 1, localDay = later)), trip, today)
        assertEquals(240L, route.last().startHour!! - route.first().startHour!!)
    }

    @Test fun futureCoverageAndReturn() {
        fun status(end: LocalDate) = rules.forStay(trip.copy(allowance = pack.copy(through = end)), today, 8).verdict
        assertNotEquals(Verdict.INCLUDED, status(pack.through))
        assertEquals(Verdict.CHECK, status(LocalDate(2027, 2, 19)))
        assertEquals(Verdict.INCLUDED, status(LocalDate(2027, 2, 20)))
        val requests = listOf(DataRequest("UGA", 1, 1), DataRequest("ITA", 10, 1), DataRequest("UGA", 1, 1))
        val route = rules.evaluateRoute(requests, trip.copy(allowance = pack.copy(through = LocalDate(2027, 3, 1))), today)
        assertEquals(listOf(true, true, false), route.map { it.covered })
        assertEquals(264L, route.last().startHour!! - route.first().startHour!!)
        val plan = MobileOffer("AIRALO","TEST", setOf("UGA"), "https://test.example", 5, 7, true, 1, "PLN", 2, 5, 5, 5, 5)
        assertEquals(1, compareMobilePlans(rules.evaluateRoute(requests, trip, today), listOf(plan), 1, false, false).gaps.size)
    }

    @Test fun earlierReturnConsumesBalanceFirst() {
        val later = DataRequest("UGA", 1, 1, 480, localDay = LocalDate(2027, 1, 15))
        val earlier = later.copy(startHour = 240, localDay = LocalDate(2027, 1, 5))
        val result = rules.evaluateRoute(listOf(later, earlier), trip.copy(allowance = pack), today)
        assertEquals(240L, result.single { it.covered }.startHour)
        assertEquals(480L, result.single { !it.covered }.startHour)
    }

    @Test fun uncoveredStopsNeverDebitTheSharedAllowance() {
        val short = pack.copy(remainingMb = 5000)
        val tooLarge = DataRequest("UGA", 1, 6, 24, localDay = LocalDate(2027, 1, 2))
        val fits = DataRequest("UGA", 1, 2, 72, localDay = LocalDate(2027, 1, 4))
        val final = rules.evaluateRoute(listOf(tooLarge, fits), trip.copy(allowance = short), today)
        assertEquals(listOf(false, true), final.map { it.covered })

        val shortValidity = DataRequest("UGA", 9, 4, 288, localDay = LocalDate(2027, 1, 13))
        val beforeExpiry = DataRequest("UGA", 1, 2, 312, localDay = LocalDate(2027, 1, 14))
        val expiredStay = rules.evaluateRoute(listOf(shortValidity, beforeExpiry), trip.copy(allowance = short), today)
        assertEquals(listOf(false, true), expiredStay.map { it.covered })
    }

    @Test fun domesticAndEea() {
        val route = listOf("POL", "ITA", "UGA", "RWA", "ESP").map { DataRequest(it, 2, 1) }
        assertEquals(listOf("UGA", "RWA"), rules.evaluateRoute(route, trip, today).filterNot { it.covered }.map { it.key })
        assertEquals(Verdict.INCLUDED, rules.decide(Visit("ISL", today, "NOR"), today).verdict)
        assertEquals(Verdict.UNKNOWN, rules.decide(Visit("POL", today, "POL"), today).verdict)
    }

    @Test fun separateCurrenciesAndRepeatedPurchases() {
        val stops = listOf(DataStop("UGA", 0, 24, 100), DataStop("UGA", 240, 264, 100))
        val usd = Plan("a", setOf("UGA"), 5000, 168, 50, "USD", 5, 5, 5, 5, approved = true, repeatable = true)
        val pln = usd.copy(sku = "b", currency = "PLN", minor = 120)
        val result = selectPlans(stops, listOf(usd, pln), 1, true)
        assertEquals(result, selectPlans(stops, listOf(pln, usd), 1, true))
        assertEquals(240L, result.totalMinor)
        assertEquals(100L, result.alternatives.single().totalMinor)
        assertEquals(2, result.installations)
    }
}
