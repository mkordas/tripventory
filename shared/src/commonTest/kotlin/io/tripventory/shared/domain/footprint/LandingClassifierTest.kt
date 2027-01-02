package io.tripventory.shared.domain.footprint

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class LandingClassifierTest {
    private val min = 60_000L
    private val d1 = LocalDate(2025, 3, 1)
    private val d2 = LocalDate(2025, 3, 2)

    private fun timed(id: String, from: String, to: String, dep: Long, arr: Long, date: LocalDate = d1, arrDate: LocalDate = date, o: LandingOverride? = null) =
        FlightSegmentFact(id, from, to, FlightPrecision.TIMED, date, arrDate, dep, arr, landingOverride = o)

    private fun dateOnly(id: String, from: String, to: String, dep: LocalDate = d1, arr: LocalDate = dep) =
        FlightSegmentFact(id, from, to, FlightPrecision.DATE_ONLY, dep, arr)

    private fun classify(target: FlightSegmentFact, vararg others: FlightSegmentFact, threshold: Int = 360) =
        LandingClassifier(listOf(target) + others, threshold).classify(target)

    @Test
    fun intervening_departure_elsewhere_then_same_airport_departure_is_stay() {
        val a = timed("a", "X", "Y", 0, 0)
        val elsewhere = timed("b", "Z", "W", 10 * min, 20 * min)
        val back = timed("c", "Y", "X", 30 * min, 40 * min)
        assertEquals(LandingClass.STAY, classify(a, elsewhere, back))
    }

    @Test
    fun date_only_same_day_same_airport_after_intervening_is_transit() {
        val a = dateOnly("a", "X", "Y")
        val elsewhere = dateOnly("b", "Z", "W")
        val back = dateOnly("c", "Y", "X")
        assertEquals(LandingClass.TRANSIT, classify(a, elsewhere, back))
    }

    @Test
    fun timed_landing_with_date_only_same_date_onward_is_transit() {
        val a = timed("a", "X", "Y", 0, 100 * min)
        assertEquals(LandingClass.TRANSIT, classify(a, dateOnly("b", "Y", "X")))
    }

    @Test
    fun next_day_or_no_onward_is_stay() {
        val a = dateOnly("a", "X", "Y", d1)
        assertEquals(LandingClass.STAY, classify(a, dateOnly("b", "Y", "X", d2)))
        assertEquals(LandingClass.STAY, classify(a))
    }

    @Test
    fun threshold_boundary_is_inclusive_to_the_minute() {
        val a = timed("a", "X", "Y", 0, 0)
        fun withStay(m: Long) = classify(a, timed("b", "Y", "X", m * min, m * min + 60 * min), threshold = 360)
        assertEquals(LandingClass.TRANSIT, withStay(359))
        assertEquals(LandingClass.STAY, withStay(360))
        assertEquals(LandingClass.STAY, withStay(361))
    }

    @Test
    fun overrides_win_over_the_default_rule() {
        val other = timed("b", "Y", "X", 10 * min, 20 * min)
        assertEquals(LandingClass.STAY, classify(timed("a", "X", "Y", 0, 0, o = LandingOverride.COUNT), other))
        assertEquals(LandingClass.TRANSIT, classify(timed("a", "X", "Y", 0, 0, o = LandingOverride.TRANSIT)))
    }

    @Test
    fun equal_instant_ties_break_by_id() {
        val a = timed("a", "X", "Y", 0, 0)
        // Both leave at the same instant; "b" (airport Y) sorts before "c" (elsewhere), so the stay is measured.
        assertEquals(LandingClass.TRANSIT, classify(a, timed("c", "Z", "W", 10 * min, 20 * min), timed("b", "Y", "X", 10 * min, 20 * min)))
        assertEquals(LandingClass.STAY, classify(a, timed("b", "Z", "W", 10 * min, 20 * min), timed("c", "Y", "X", 10 * min, 20 * min)))
    }

    @Test
    fun measured_stay_identifies_the_exact_onward_in_an_equal_clock_tie() {
        val arrival = timed("a", "X", "Y", 0, 0)
        val planned = timed("b-planned", "Y", "X", 400 * min, 460 * min).copy(contextOnly = true)
        val completed = timed("c-completed", "Y", "Z", 400 * min, 460 * min)
        val result = LandingClassifier(listOf(arrival, completed, planned), 360).decide(arrival)
        assertEquals(LandingDecision(LandingClass.STAY, 400 * min, "b-planned"), result)
        assertEquals(LandingDecision(LandingClass.STAY, 400 * min, "c-completed"),
            LandingClassifier(listOf(arrival, completed), 360).decide(arrival))
    }

    @Test
    fun unconfirmed_and_cancelled_onward_are_excluded_by_the_caller() {
        // Callers pass only eligible candidates, so an excluded onward leaves a plain stay.
        assertEquals(LandingClass.STAY, classify(timed("a", "X", "Y", 0, 0)))
    }

    @Test
    fun override_keeps_the_measured_stay() {
        val a = timed("a", "X", "Y", 0, 0, o = LandingOverride.COUNT)
        val d = LandingClassifier(listOf(a, timed("b", "Y", "X", 120 * min, 130 * min)), 360).decide(a)
        assertEquals(LandingDecision(LandingClass.STAY, 120 * min, "b"), d)
    }

    @Test
    fun missing_onward_origin_preserves_overrides_and_later_classification() {
        val arrival = timed("one", "X", "Y", 0, 10 * min)
        val onward = timed("two", "X", "Z", 30 * min, 50 * min)
        val candidates = mutableListOf(onward, arrival)
        val classifier = LandingClassifier(candidates, 360)
        candidates.clear()
        assertEquals(LandingDecision(LandingClass.STAY), classifier.decide(arrival))
        assertEquals(LandingDecision(LandingClass.STAY), classifier.decide(dateOnly("date", "X", "Y")))
        assertEquals(LandingDecision(LandingClass.TRANSIT),
            classifier.decide(arrival.copy(landingOverride = LandingOverride.TRANSIT)))
        // The queried arrival need not be in the candidate list.
        assertEquals(LandingDecision(LandingClass.TRANSIT, 20 * min, "two"),
            classifier.decide(timed("external", "W", "X", 0, 10 * min)))
    }

    @Test
    fun onward_scan_preserves_same_day_order_and_measured_stay() {
        val arrival = timed("own", "X", "Y", 0, 60 * min)
        val before = timed("before", "Y", "Z", 30 * min, 45 * min)
        val onward = timed("onward", "Y", "W", 120 * min, 160 * min)
        val later = timed("later", "Z", "Y", 180 * min, 200 * min)
        val classifier = LandingClassifier(listOf(later, arrival, onward, before), 360)
        assertEquals(LandingDecision(LandingClass.TRANSIT, 60 * min, "onward"), classifier.decide(arrival))
        assertEquals(LandingDecision(LandingClass.STAY, null), LandingClassifier(listOf(arrival, before), 360).decide(arrival))
    }

    @Test
    fun indexed_lookup_matches_a_naive_scan_on_seeded_data() {
        val random = kotlin.random.Random(371)
        val airports = listOf("X", "Y", "Z")
        val flights = List(200) { i ->
            val date = LocalDate(2025, 3, 1 + random.nextInt(4))
            val from = airports.random(random)
            val to = airports.filter { it != from }.random(random)
            if (random.nextBoolean()) dateOnly("f%03d".format(i), from, to, date)
            else {
                val dep = random.nextLong(0, 86_400_000)
                timed("f%03d".format(i), from, to, dep, dep + 90 * min, date)
            }
        }
        val classifier = LandingClassifier(flights, 360)
        val order = compareBy<FlightSegmentFact>({ it.departLocalDate }, { it.departUtcMs ?: Long.MAX_VALUE }, { it.id })
        flights.forEach { f ->
            val onward = flights.filter {
                it.id != f.id && it.departLocalDate >= f.arriveLocalDate &&
                    !(it.departUtcMs != null && f.arriveUtcMs != null && it.departUtcMs < f.arriveUtcMs)
            }.minWithOrNull(order)
            val expected = when {
                onward == null -> LandingClass.STAY
                onward.departUtcMs != null && f.arriveUtcMs != null ->
                    if (onward.departureAirportId != f.arrivalAirportId) LandingClass.STAY
                    else if (onward.departUtcMs!! - f.arriveUtcMs!! >= 360 * min) LandingClass.STAY else LandingClass.TRANSIT
                else -> if (flights.any {
                        it.id != f.id && it.departureAirportId == f.arrivalAirportId && it.departLocalDate == f.arriveLocalDate &&
                            !(it.departUtcMs != null && f.arriveUtcMs != null && it.departUtcMs < f.arriveUtcMs)
                    }) LandingClass.TRANSIT else LandingClass.STAY
            }
            assertEquals(expected, classifier.classify(f), f.id)
        }
    }

    @Test
    fun coarse_month_and_year_flights_do_not_credit_country_without_override_and_do_not_interfere_with_exact_flights() {
        val monthFlight = FlightSegmentFact(
            "m1", "X", "Y", FlightPrecision.MONTH, LocalDate(2024, 3, 1), LocalDate(2024, 3, 31)
        )
        val yearFlightCount = FlightSegmentFact(
            "y1", "X", "Z", FlightPrecision.YEAR, LocalDate(2024, 1, 1), LocalDate(2024, 12, 31),
            landingOverride = LandingOverride.COUNT
        )
        val yearFlightTransit = FlightSegmentFact(
            "y2", "X", "W", FlightPrecision.YEAR, LocalDate(2024, 1, 1), LocalDate(2024, 12, 31),
            landingOverride = LandingOverride.TRANSIT
        )
        // Exact-day arrival at X on 2024-03-01 must NOT be turned into TRANSIT by monthFlight starting 2024-03-01.
        val exactArrivalAtX = dateOnly("d1", "Z", "X", LocalDate(2024, 3, 1))
        val classifier = LandingClassifier(listOf(monthFlight, yearFlightCount, yearFlightTransit, exactArrivalAtX), 360)

        assertEquals(LandingDecision(LandingClass.TRANSIT, null), classifier.decide(monthFlight))
        assertEquals(LandingDecision(LandingClass.STAY, null), classifier.decide(yearFlightCount))
        assertEquals(LandingDecision(LandingClass.TRANSIT, null), classifier.decide(yearFlightTransit))
        assertEquals(LandingClass.STAY, classifier.classify(exactArrivalAtX))
    }
}
