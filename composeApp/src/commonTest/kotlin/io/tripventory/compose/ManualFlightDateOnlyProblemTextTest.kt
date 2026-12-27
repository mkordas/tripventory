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
        val periodFormat = problemText(strings, ManualFlightProblem.PeriodFormat)
        val periodFuture = problemText(strings, ManualFlightProblem.PeriodInFuture)
        assertTrue(setOf(future, apart, carrier, periodFormat, periodFuture, problemText(strings, ManualFlightProblem.TooLong), problemText(strings, ManualFlightProblem.FlightNumberInvalid)).size == 7)
    }

    @Test
    fun `month and year precision labels exist in all seven locales`() {
        val keys = listOf(
            UiTextAviation.MF_WHEN,
            UiTextAviation.MF_WHEN_HINT,
            UiTextAviation.MF_SAME_DAY,
            UiTextAviation.MF_CLEAR_TIMES,
            UiTextAviation.MF_SAVE_FAILED,
            UiTextAviation.MF_PRECISION_DAY,
            UiTextAviation.MF_PRECISION_MONTH,
            UiTextAviation.MF_PRECISION_YEAR,
            UiTextAviation.MF_DEPARTURE_MONTH,
            UiTextAviation.MF_DEPARTURE_YEAR,
            UiTextAviation.MF_P_PERIOD_FORMAT,
            UiTextAviation.MF_P_PERIOD_FUTURE,
            UiTextAviation.FLIGHTD_MONTH_ONLY_BADGE,
            UiTextAviation.FLIGHTD_YEAR_ONLY_BADGE,
            UiTextAviation.FLIGHTD_MONTH_ONLY_NOTE,
            UiTextAviation.FLIGHTD_YEAR_ONLY_NOTE,
            UiTextAviation.FLIGHTD_STAY_COARSE_UNCONFIRMED,
            UiTextAviation.IMPACT_THIS_COARSE,
        )
        for (lang in UiLanguages.supported) {
            val localized = UiStrings(lang)
            for (key in keys) {
                val value = localized.text(key, "France")
                assertTrue(value.isNotBlank() && value != key, "Missing $key for ${lang.code}")
            }
        }
    }
}
