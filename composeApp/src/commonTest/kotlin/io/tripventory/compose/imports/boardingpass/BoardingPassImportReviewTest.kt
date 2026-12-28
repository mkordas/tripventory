package io.tripventory.compose.imports.boardingpass

import io.tripventory.compose.imports.RouteLegDraft
import io.tripventory.compose.imports.routeLegsToCsv
import io.tripventory.compose.imports.ImportSourceKind
import io.tripventory.compose.imports.routeImportText
import io.tripventory.shared.domain.bcbp.PassFields
import io.tripventory.shared.domain.bcbp.PassengerHint
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BoardingPassImportReviewTest {
    private val today = LocalDate(2027, 6, 15)
    private fun pass(from: String? = "AAA", to: String? = "BBB", flight: String? = "ZZ123", day: Int? = 73) = PassFields(from, to, flight, day)
    private fun PassReview.year(index: Int, year: Int?) = edit(index) { it.copy(year = year) }
    private fun PassReview.fly(index: Int) = setFlown(index, true, today)
    private fun PassReview.mine() = copy(passengerConfirmed = true)

    @Test
    fun nothingIsImpliedByAScanNotEvenByAMatchingName() {
        for (hint in PassengerHint.entries) {
            val scanned = assertNotNull(reviewOf(pass(), passenger = hint))
            assertFalse(scanned.passengerConfirmed)
            assertFalse(scanned.legs.single().flown)
            assertNull(scanned.legs.single().date, "A day of the year is not a date")
            val dated = scanned.year(0, 2027)
            assertEquals(LocalDate(2027, 3, 14), dated.legs.single().date)
            for (partial in listOf(scanned, dated, dated.mine(), dated.fly(0), scanned.mine().fly(0))) {
                assertFalse(partial.canContinue(today))
                assertNull(partial.toCsv(today))
            }
            assertEquals("Date,From,To,Flight_Number\n2027-03-14,AAA,BBB,ZZ123\n", dated.mine().fly(0).toCsv(today))
        }
    }

    @Test
    fun handoffIsRecognisedAsCsv() {
        val csv = assertNotNull(assertNotNull(reviewOf(pass(flight = null))).year(0, 2026).mine().fly(0).toCsv(today))
        assertEquals("Date,From,To,Flight_Number\n2026-03-14,AAA,BBB,\n", csv)
        assertEquals(ImportSourceKind.CSV, routeImportText(csv))
    }

    @Test
    fun disagreementStaysOpenUntilTheUserChooses() {
        val scanned = assertNotNull(reviewOf(pass(), printed = PassFields("AAA", "CCC", "ZZ128", 78)))
        val leg = scanned.legs.single()
        assertEquals(PassSource.BOTH, leg.origin.chosen?.source)
        for (field in listOf(leg.destination, leg.flight, leg.ordinal)) {
            assertTrue(field.conflict)
            assertNull(field.value)
            assertEquals(listOf(PassSource.BARCODE, PassSource.PRINTED), field.readings.map { it.source })
        }
        assertEquals(listOf(PassProblem.READINGS_DIFFER), leg.problems(today))
        val chosen = scanned.edit(0) { it.copy(destination = it.destination.set("CCC")) }
            .edit(0) { it.copy(flight = it.flight.set("ZZ129")) }
        assertEquals(PassSource.PRINTED, chosen.legs.single().destination.chosen?.source)
        assertEquals(PassSource.USER, chosen.legs.single().flight.chosen?.source)
        assertFalse(chosen.fly(0).legs.single().flown, "The day still disagrees")
        val byDate = chosen.edit(0) { it.copy(pickedDate = LocalDate(2027, 3, 20)) }
        assertTrue(byDate.legs.single().problems(today).isEmpty(), "An exact date settles the day")
        val byDay = chosen.edit(0) { it.copy(ordinal = it.ordinal.set(78)) }
        assertEquals(listOf(PassProblem.DATE_MISSING), byDay.legs.single().problems(today))
    }

    @Test
    fun printedTextNeverReachesAPassWithSeveralFlights() {
        assertNull(reviewOf(pass(), pass("BBB", "CCC"), printed = pass()))
        assertNull(reviewOf())
        val filled = assertNotNull(reviewOf(pass(from = null), printed = PassFields(origin = "AAA"))).legs.single()
        assertEquals(PassSource.PRINTED, filled.origin.chosen?.source)
        assertEquals(PassSource.BARCODE, filled.destination.chosen?.source)
        val several = assertNotNull(reviewOf(pass(from = null), pass("BBB", "CCC", null, null)))
        assertNull(several.legs[0].origin.value, "One flight must not complete another")
        assertNull(several.legs[1].flight.value)
        assertNull(several.legs[1].ordinal.value)
    }

    @Test
    fun anyEditWithdrawsOnlyThatFlightsConfirmation() {
        val both = assertNotNull(reviewOf(pass(), pass("BBB", "CCC", "ZZ124", 74))).year(0, 2027).year(1, 2027).mine().fly(0).fly(1)
        assertTrue(both.canContinue(today))
        val edits = listOf<(PassLeg) -> PassLeg>(
            { it.copy(origin = it.origin.set("DDD")) }, { it.copy(destination = it.destination.set("DDD")) },
            { it.copy(flight = it.flight.set(null)) }, { it.copy(year = 2026) }, { it.copy(pickedDate = LocalDate(2027, 1, 2)) },
        )
        for (change in edits) {
            val edited = both.edit(0, change)
            assertEquals(listOf(false, true), edited.legs.map { it.flown })
            assertEquals("Date,From,To,Flight_Number\n2027-03-15,BBB,CCC,ZZ124\n", edited.toCsv(today))
        }
        assertEquals(both, both.edit(0) { it.copy(year = 2027) }, "Nothing changed, nothing withdrawn")
    }

    @Test
    fun leapDayAndFutureDatesAreRefused() {
        val leap = assertNotNull(reviewOf(pass(day = 366)))
        assertEquals(LocalDate(2024, 12, 31), leap.year(0, 2024).legs.single().date)
        assertEquals(listOf(PassProblem.DAY_NOT_IN_YEAR), leap.year(0, 2025).legs.single().problems(today))
        val later = assertNotNull(reviewOf(pass(day = 167)))
        assertEquals(LocalDate(2027, 6, 16), later.year(0, 2027).legs.single().date)
        assertEquals(listOf(PassProblem.DATE_IN_FUTURE), later.year(0, 2027).legs.single().problems(today))
        assertFalse(later.year(0, 2027).fly(0).legs.single().flown)
        assertTrue(assertNotNull(reviewOf(pass(day = 166))).year(0, 2027).legs.single().problems(today).isEmpty())
    }

    @Test
    fun aConfirmedReviewIsCheckedAgainWhenHandedOver() {
        val confirmed = assertNotNull(reviewOf(pass(day = 166))).year(0, 2027).mine().fly(0)
        assertNotNull(confirmed.toCsv(today))
        assertNull(confirmed.toCsv(LocalDate(2027, 6, 14)))
        assertNull(confirmed.copy(passengerConfirmed = false).toCsv(today))
    }

    @Test
    fun rolloverIsOfferedButNeverApplied() {
        val trip = assertNotNull(reviewOf(pass(day = 365), pass("BBB", "CCC", "ZZ124", 1), pass("CCC", "AAA", "ZZ125", 200)))
        assertNull(trip.suggestedDate(0, today))
        assertNull(trip.suggestedDate(1, today))
        val first = trip.year(0, 2026)
        assertEquals(LocalDate(2027, 1, 1), first.suggestedDate(1, today))
        assertNull(first.legs[1].date)
        val second = first.year(1, 2026)
        assertTrue(second.datedBeforePrevious(1))
        assertEquals(listOf("AAA", "BBB", "CCC"), second.legs.map { it.origin.value }, "Order on the pass is kept")
        assertNull(first.year(1, 2027).suggestedDate(2, today), "Months later is not obvious")
        val dateLine = assertNotNull(reviewOf(pass(day = 1), pass("BBB", "CCC", "ZZ124", 365))).year(0, 2027)
        assertEquals(LocalDate(2026, 12, 31), dateLine.suggestedDate(1, today))
    }

    @Test
    fun finalStructuredBoundaryRejectsMalformedRouteAndFlightCodes() {
        val confirmed = assertNotNull(reviewOf(pass())).year(0, 2027).mine().fly(0)
        for (invalid in listOf("AAA,BBB", "AA", "aaA", "A\nA", "123")) {
            val changed = confirmed.edit(0) { it.copy(origin = it.origin.set(invalid)) }.fly(0)
            assertFalse(changed.canContinue(today))
            assertNull(changed.toCsv(today))
            assertNull(routeLegsToCsv(listOf(RouteLegDraft(invalid, "BBB", "2027-03-14", "ZZ123"))))
        }
        for (invalid in listOf("ZZ12,3", "ZZ1\n23", "zz123")) {
            val changed = confirmed.edit(0) { it.copy(flight = it.flight.set(invalid)) }.fly(0)
            assertFalse(changed.canContinue(today))
            assertNull(changed.toCsv(today))
            assertNull(routeLegsToCsv(listOf(RouteLegDraft("AAA", "BBB", "2027-03-14", invalid))))
        }
    }

    @Test
    fun invalidValuesAndDuplicatesAreFlagged() {
        val twice = assertNotNull(reviewOf(pass(), pass()))
        assertNull(twice.duplicateOf(1), "Undated flights are not compared")
        assertEquals(0, twice.year(0, 2027).year(1, 2027).duplicateOf(1))
        assertNull(twice.year(0, 2027).year(1, 2026).duplicateOf(1))
        fun problems(change: (PassLeg) -> PassLeg) = twice.year(0, 2027).edit(0, change).legs[0].problems(today)
        assertEquals(listOf(PassProblem.SAME_AIRPORT), problems { it.copy(destination = it.destination.set("AAA")) })
        assertEquals(listOf(PassProblem.ROUTE_MISSING), problems { it.copy(origin = it.origin.set(null)) })
        assertEquals(listOf(PassProblem.NUMBER_INVALID), problems { it.copy(flight = it.flight.set("ZZ")) })
    }
}
