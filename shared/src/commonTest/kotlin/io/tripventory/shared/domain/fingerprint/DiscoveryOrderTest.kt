package io.tripventory.shared.domain.fingerprint

import io.tripventory.shared.domain.analytics.AnalyticsEvidence
import io.tripventory.shared.domain.analytics.AnalyticsKind
import io.tripventory.shared.domain.analytics.AnalyticsSource
import io.tripventory.shared.domain.wrapped.WrappedSpan
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DiscoveryOrderTest {
    private fun event(id: String, span: WrappedSpan?, exact: Boolean = true) =
        AnalyticsEvidence(id, AnalyticsKind.COUNTRY, span, exact, AnalyticsSource(AnalyticsKind.COUNTRY, "$id-$span"))
    private fun days(from: String, to: String = from) = WrappedSpan(LocalDate.parse(from), LocalDate.parse(to))
    private fun order(vararg events: AnalyticsEvidence) = DiscoveryOrder.of(events.toList(), events.map { it.entityId }.toSet())

    @Test
    fun repeatVisitsKeepOneLayerAtTheFirstOne() {
        val result = order(event("b", days("2019-05-01")), event("a", days("2020-01-01")), event("b", days("2021-01-01")), event("a", days("2018-03-04", "2018-03-09")))
        assertEquals(listOf("a", "b"), result.map { it.entityId })
        assertEquals(LocalDate(2018, 3, 4), result[0].from)
        assertEquals(result[0].from, result[0].until)
        assertTrue(result.all { it.orderCertain })
    }

    @Test
    fun undatedCountriesComeFirstAndMakeEveryNumberUncertain() {
        val result = order(event("a", days("2018-03-04")), event("z", null, false))
        assertEquals(listOf("z", "a"), result.map { it.entityId })
        assertTrue(result.none { it.orderCertain })
    }

    @Test
    fun aVagueYearIsNotOrderedAgainstDaysInsideIt() {
        val result = order(event("a", days("2018-06-04")), event("b", WrappedSpan.year(2018), false), event("c", days("2019-01-02")))
        assertEquals(listOf("b", "a", "c"), result.map { it.entityId })
        assertEquals(listOf(false, false, true), result.map { it.orderCertain })
        assertEquals(LocalDate(2018, 12, 31), result[0].until)
    }

    @Test
    fun oneDayTwoCountriesIsStableButNotCertain() {
        val events = listOf(event("b", days("2018-06-04")), event("a", days("2018-06-04")), event("c", days("2018-06-05")))
        val result = DiscoveryOrder.of(events, setOf("a", "b", "c"))
        assertEquals(result, DiscoveryOrder.of(events.reversed(), setOf("c", "b", "a")))
        assertEquals(listOf("a", "b", "c"), result.map { it.entityId })
        assertEquals(listOf(false, false, true), result.map { it.orderCertain })
    }

    @Test
    fun anUndatedVisitCanBeTheRealFirstOne() {
        val result = order(event("a", days("2018-06-04")), event("a", null, false), event("b", days("2019-06-04")))
        assertTrue(result[0].earlierPossible)
        assertFalse(result[1].earlierPossible)
        assertTrue(result.none { it.orderCertain })
    }

    @Test
    fun onlyCountedCountriesAndCountryEvidenceTakePart() {
        val city = event("x", days("2010-01-01")).copy(kind = AnalyticsKind.CITY)
        assertEquals(listOf("a"), DiscoveryOrder.of(listOf(city, event("a", days("2018-06-04")), event("hidden", days("2017-01-01"))), setOf("a")).map { it.entityId })
        assertTrue(DiscoveryOrder.of(emptyList(), emptySet()).isEmpty())
    }
}
