package io.tripventory.countries.application

import io.tripventory.shared.domain.analytics.AnalyticsEvidence
import io.tripventory.shared.domain.analytics.AnalyticsKind
import io.tripventory.shared.domain.analytics.AnalyticsSource
import io.tripventory.shared.domain.footprint.EvidenceSourceKind
import io.tripventory.shared.domain.wrapped.WrappedSpan
import kotlinx.datetime.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FirstRecordedVisitStarsTest {
    @Test
    fun `an undated visit does not withhold a dated trip star`() {
        val stars = FirstRecordedVisitStars.byCountry(
            listOf(
                visitDay(null, "undated"),
                trip("2019-03-01", "2019-03-10", "stop"),
            ),
        )
        assertEquals(setOf("stop"), stars.getValue(COUNTRY).stopIds)
        assertTrue(stars.getValue(COUNTRY).flightIds.isEmpty())
    }

    @Test
    fun `a definitely earlier dated visit withholds the later trip star`() {
        val stars = FirstRecordedVisitStars.byCountry(
            listOf(
                visitDay("2015-06-01", "2015"),
                trip("2024-05-01", "2024-05-04", "lisbon"),
            ),
        )
        assertTrue(stars.isEmpty())
    }

    @Test
    fun `a month visit and a landing in that month share the earliest-window star`() {
        val stars = FirstRecordedVisitStars.byCountry(
            listOf(
                visit(WrappedSpan.month(2019, 3), "march", exact = false),
                flight("2019-03-04", "landing"),
            ),
        )
        assertEquals(setOf("landing"), stars.getValue(COUNTRY).flightIds)
    }

    @Test
    fun `a confirmed February visit removes the March shared star`() {
        val stars = FirstRecordedVisitStars.byCountry(
            listOf(
                visitDay("2019-02-10", "february"),
                visit(WrappedSpan.month(2019, 3), "march", exact = false),
                flight("2019-03-04", "landing"),
            ),
        )
        assertTrue(stars.isEmpty())
    }

    @Test
    fun `a trip that holds a landing in its span gets the star`() {
        val stars = FirstRecordedVisitStars.byCountry(
            listOf(
                trip("2019-03-01", "2019-03-10", "stop"),
                flight("2019-03-04", "landing"),
            ),
        )
        assertEquals(setOf("stop"), stars.getValue(COUNTRY).stopIds)
        assertEquals(setOf("landing"), stars.getValue(COUNTRY).flightIds)
    }

    @Test
    fun `a landing and a trip that start on the same day both get the star`() {
        val stars = FirstRecordedVisitStars.byCountry(
            listOf(
                trip("2019-03-04", "2019-03-10", "stop"),
                flight("2019-03-04", "landing"),
            ),
        )
        assertEquals(setOf("stop"), stars.getValue(COUNTRY).stopIds)
        assertEquals(setOf("landing"), stars.getValue(COUNTRY).flightIds)
    }

    @Test
    fun `transitive overlap does not make a definitely later source earliest`() {
        val stars = FirstRecordedVisitStars.byCountry(listOf(
            trip("2019-03-01", "2019-03-05", "early"),
            trip("2019-03-04", "2019-03-10", "overlap"),
            trip("2019-03-08", "2019-03-12", "late"),
        )).getValue(COUNTRY)
        assertEquals(setOf("early", "overlap"), stars.stopIds)
    }

    @Test
    fun `many same-day landings preserve every possible earliest source`() {
        val rows = (1..2000).map { flight("2019-03-04", "flight-$it") }
        val stars = FirstRecordedVisitStars.byCountry(rows).getValue(COUNTRY)
        assertEquals((1..2000).mapTo(linkedSetOf()) { "flight-$it" }, stars.flightIds)
    }

    @Test
    fun `a wholly undated source cannot earn a dated star`() {
        val stars = FirstRecordedVisitStars.byCountry(listOf(trip(null, null, "undated-stop")))
        assertTrue(stars.isEmpty())
    }

    private fun visitDay(day: String?, id: String, exact: Boolean = true) =
        visitSpan(day?.let { WrappedSpan.day(LocalDate.parse(it)) }, id, exact)

    private fun visit(span: WrappedSpan?, id: String, exact: Boolean = true) = visitSpan(span, id, exact)

    private fun visitSpan(span: WrappedSpan?, id: String, exact: Boolean = true) = AnalyticsEvidence(
        COUNTRY, AnalyticsKind.COUNTRY, span, exact && span != null,
        AnalyticsSource(AnalyticsKind.COUNTRY, id, EvidenceSourceKind.DIRECT_VISIT),
    )

    private fun trip(start: String?, end: String?, id: String) = AnalyticsEvidence(
        COUNTRY, AnalyticsKind.COUNTRY,
        if (start != null && end != null) WrappedSpan(LocalDate.parse(start), LocalDate.parse(end)) else null,
        start != null && end != null,
        AnalyticsSource(AnalyticsKind.COUNTRY, id, EvidenceSourceKind.TRIP_STOP),
    )

    private fun flight(day: String, id: String) = AnalyticsEvidence(
        COUNTRY, AnalyticsKind.COUNTRY, WrappedSpan.day(LocalDate.parse(day)), true,
        AnalyticsSource(AnalyticsKind.COUNTRY, id, EvidenceSourceKind.FLIGHT),
    )

    private companion object {
        const val COUNTRY = "pt"
    }
}
