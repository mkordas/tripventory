package io.tripventory.compose

import io.tripventory.shared.flight.FlightEnd
import io.tripventory.shared.flight.ManualFlightProblem
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ManualFlightDateOnlyProblemTextTest {
    private val strings = UiStrings(UiLanguages.fromTag("en"))

    @Test
    fun `a blank date asks only for a date`() {
        val text = problemText(strings, ManualFlightProblem.DateFormat(FlightEnd.ARRIVAL), arrivalBlank = true)
        assertTrue("date" in text)
        assertFalse("time" in text.lowercase(), text)
    }

    @Test
    fun `date-only problems have their own copy`() {
        val future = problemText(strings, ManualFlightProblem.DateInFuture)
        val apart = problemText(strings, ManualFlightProblem.DatesTooFarApart)
        val carrier = problemText(strings, ManualFlightProblem.CarrierInvalid)
        assertTrue(setOf(future, apart, carrier, problemText(strings, ManualFlightProblem.TooLong), problemText(strings, ManualFlightProblem.FlightNumberInvalid)).size == 5)
    }
}
