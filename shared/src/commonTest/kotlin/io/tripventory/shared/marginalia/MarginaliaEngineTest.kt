package io.tripventory.shared.marginalia

import io.tripventory.shared.domain.footprint.FlightPrecision
import io.tripventory.shared.domain.footprint.LandingClass
import io.tripventory.shared.domain.journey.JourneyAircraft
import io.tripventory.shared.domain.journey.JourneyAirport
import io.tripventory.shared.domain.journey.JourneyFactsFixture
import io.tripventory.shared.domain.journey.JourneyFlight
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MarginaliaEngineTest {
    private val today = LocalDate(2026, 12, 12)
    private val d0 = LocalDate(2025, 1, 1)
    private val fx = JourneyFactsFixture

    private fun ap(id: String, lat: Double = 0.0, lon: Double = 0.0, iata: String? = id, elevation: Int? = null, pax: Long? = null,
                   closedOn: LocalDate? = null, iataOnDate: String? = iata, holder: String? = id) =
        fx.airport(id, iata, lat, lon, elevation, annualPassengers = pax, closedOn = closedOn, iataOnDate = iataOnDate, holderId = holder)

    private fun fl(id: String, a: JourneyAirport, b: JourneyAirport, date: LocalDate = d0, aircraft: JourneyAircraft? = null, landing: LandingClass = LandingClass.STAY,
                   dateOnly: Boolean = false, diverted: Boolean = false, dep: Long? = null, arr: Long? = null) =
        fx.flight(id, a, b, date, departUtcMs = dep, arriveUtcMs = arr, landing = landing, aircraft = aircraft, dateOnly = dateOnly, diverted = diverted)

    private fun run(flights: List<JourneyFlight>, values: MarginaliaCatalogueValues = MarginaliaCatalogueValues(today), presence: List<io.tripventory.shared.domain.journey.JourneyPresence> = emptyList()) =
        MarginaliaEngine.facts(fx.facts(flights, presence), values).associateBy { it.id }

    private fun num(f: MarginFact, key: String) = (f.values.getValue(key) as MarginValue.Number).value
    private fun text(f: MarginFact, key: String) = (f.values.getValue(key) as MarginValue.Text).value
    private val o = ap("O")

    // 1 deg of equatorial arc is about 111.2 km.
    private fun repeat(n: Int, a: JourneyAirport, b: JourneyAirport) = (1..n).map { fl("f$it", a, b, d0.let { d -> LocalDate(2025, 1, 1 + (it % 28)) }) }

    @Test fun zeroFlightsReturnNothing() = assertTrue(MarginaliaEngine.facts(fx.facts(), MarginaliaCatalogueValues(today)).isEmpty())

    @Test fun repeatedRoutesUseExactHistoricalCoordinatesAndKeepEvidenceOrder() {
        val a = ap("A", lon = 170.0)
        val b = ap("B", lon = -170.0)
        val moved = b.copy(longitude = 160.0)
        val unknown = b.copy(longitude = null)
        val result = run(listOf(fl("first", a, b), fl("second", a, b),
            fl("moved", a, moved), fl("unknown", a, unknown)))
        assertEquals(2.0, num(result.getValue("DATE_LINE"), "n"))
        assertEquals(listOf("first", "second"), result.getValue("DATE_LINE").evidence.map { it.id })
        assertEquals(listOf(MarginNote("distanceShare", 3, 4)), result.getValue("DATE_LINE").notes)
    }

    @Test fun earthLapsThreshold() {
        assertNull(run(listOf(fl("a", o, ap("B", lon = 90.0))))["EARTH_LAPS"]) // 10,008 km < 0.25 laps
        val f = run(listOf(fl("a", o, ap("C", lon = 91.0))))["EARTH_LAPS"]
        assertNotNull(f)
        assertEquals(0.3, num(f, "laps"))
        assertEquals(listOf(MarginEvidence(EvidenceKind.FLIGHT, "a")), f.evidence)
    }

    @Test fun moonWayVariantsAndThreshold() {
        val far = ap("F", lon = 170.0) // 18,905 km each
        assertNull(run(repeat(2, o, far))["MOON_WAY"]) // 9.8%
        val three = run(repeat(3, o, far))["MOON_WAY"]!!
        assertEquals(15.0, num(three, "pct")); assertNull(three.variant)
        assertEquals("moon", run(repeat(21, o, far))["MOON_WAY"]!!.variant)
        assertEquals("moonback", run(repeat(41, o, far))["MOON_WAY"]!!.variant)
        assertEquals(3, three.evidence.size)
    }

    @Test fun lightSecondsNeedsTenThousandKm() {
        assertNull(run(listOf(fl("a", o, ap("B", lon = 80.0))))["LIGHT_SECONDS"])
        assertEquals(0.033, num(run(listOf(fl("a", o, ap("B", lon = 90.0))))["LIGHT_SECONDS"]!!, "s"))
    }

    private fun timed(id: String, hours: Long, startMs: Long = 0, depOffset: String = "+00:00", arrOffset: String = "+00:00"): JourneyFlight {
        val base = fl(id, o, ap("T$id", lon = 1.0), dep = startMs, arr = startMs + hours * 3_600_000)
        return base.copy(departure = base.departure.copy(utcOffset = depOffset), arrival = base.arrival.copy(utcOffset = arrOffset))
    }

    @Test fun timeAloftIgnoresDateOnlyAndSaysSo() {
        assertNull(run(listOf(timed("a", 23)))["TIME_ALOFT"])
        val f = run(listOf(timed("a", 20), timed("b", 28), fl("c", o, ap("Z", lon = 1.0), dateOnly = true)))["TIME_ALOFT"]!!
        assertEquals(2.0, num(f, "days")); assertEquals(0.0, num(f, "hours"))
        assertEquals(listOf(MarginNote("timedShare", 2, 3)), f.notes)
        assertEquals("b", f.evidence.first().id)
        assertNull(run(listOf(fl("c", o, ap("Z", lon = 1.0), dateOnly = true)))["TIME_ALOFT"])
    }

    @Test fun clockShiftSumsOffsetChangesOfTimedFlights() {
        assertNull(run(listOf(timed("a", 5, arrOffset = "+11:00")))["CLOCK_SHIFT"])
        val f = run(listOf(timed("a", 5, arrOffset = "+11:00"), timed("b", 5, depOffset = "-05:30", arrOffset = "+00:00")))["CLOCK_SHIFT"]!!
        assertEquals(16.5, num(f, "h"))
        // An unreadable offset is unknown, never zero: only flight b counts, and exactly 12 hours shows.
        assertEquals(12.0, num(run(listOf(timed("a", 5, arrOffset = "bogus"), timed("b", 5, arrOffset = "+12:00")))["CLOCK_SHIFT"]!!, "h"))
        assertNull(run(listOf(timed("a", 5, arrOffset = "bogus"), timed("b", 5, arrOffset = "+11:59")))["CLOCK_SHIFT"])
    }

    @Test fun dateLineCrossesOnlyWhenArcMeetsAntimeridian() {
        assertNull(run(listOf(fl("a", ap("A", lon = 10.0), ap("B", lon = 170.0))))["DATE_LINE"])
        assertEquals(1.0, num(run(listOf(fl("a", ap("A", lon = 179.0), ap("B", lon = -179.0))))["DATE_LINE"]!!, "n"))
        assertEquals(1.0, num(run(listOf(fl("a", ap("A", lon = -170.0), ap("B", lon = 170.0))))["DATE_LINE"]!!, "n"))
        assertNull(run(listOf(fl("a", ap("A", lon = -10.0), ap("B", lon = 10.0))))["DATE_LINE"])
    }

    @Test fun equatorNeedsOppositeHemispheres() {
        assertNull(run(listOf(fl("a", ap("A", lat = 0.0), ap("B", lat = 10.0))))["EQUATOR_CROSSINGS"])
        assertNull(run(listOf(fl("a", ap("A", lat = 5.0), ap("B", lat = 10.0))))["EQUATOR_CROSSINGS"])
        assertEquals(1.0, num(run(listOf(fl("a", ap("A", lat = 10.0), ap("B", lat = -10.0))))["EQUATOR_CROSSINGS"]!!, "n"))
    }

    @Test fun takeoffRhythmNeedsTenFlights() {
        val b = ap("B", lon = 1.0)
        assertNull(run((1..9).map { fl("f$it", o, b) })["TAKEOFF_RHYTHM"])
        val f = run((1..10).map { fl("f$it", o, b) })["TAKEOFF_RHYTHM"]!!
        assertEquals(10.0, num(f, "n")); assertEquals("2025", text(f, "year"))
        assertEquals(71.0, num(f, "d")) // 710 days / 10
    }

    @Test fun longestFlight() {
        assertNull(run(listOf(fl("a", o, ap("B", lon = 50.0))))["LONGER_THAN_EARTH"]) // 5,560 km
        val partial = run(listOf(fl("a", o, ap("B", lon = 70.0))))["LONGER_THAN_EARTH"]!!
        assertEquals("pct", partial.variant); assertEquals(61.0, num(partial, "pct")); assertEquals("O–B", text(partial, "route"))
        val wide = run(listOf(fl("a", o, ap("C", lon = 115.0))))["LONGER_THAN_EARTH"]!!
        assertNull(wide.variant); assertNull(wide.values["pct"])
    }

    @Test fun shortestFlightUnderAMarathonIgnoresZeroDistance() {
        assertNull(run(listOf(fl("a", o, ap("B", lon = 0.4))))["SHORTER_THAN_MARATHON"])
        assertNull(run(listOf(fl("a", o, ap("B", lon = 0.0))))["SHORTER_THAN_MARATHON"])
        assertEquals("O–B", text(run(listOf(fl("a", o, ap("B", lon = 0.2))))["SHORTER_THAN_MARATHON"]!!, "route"))
    }

    @Test fun nightShareUsesLocalDepartureTime() {
        fun at(id: String, utcHour: Int, offset: String = "+00:00") = timed(id, 1, startMs = utcHour * 3_600_000L, depOffset = offset)
        val day = (1..4).map { at("d$it", 12) }
        assertNull(run(day + at("n", 21))["NIGHT_SHARE"]) // 21:00 is not night
        val f = run(day + at("n", 23))["NIGHT_SHARE"]!!
        assertEquals(20.0, num(f, "pct"))
        assertEquals(listOf(MarginNote("timedShare", 5, 5)), f.notes)
        assertNotNull(run(day + at("n", 16, "+08:00"))["NIGHT_SHARE"]) // 16:00 UTC is 00:00 local
        assertNull(run((1..4).map { at("n$it", 23) })["NIGHT_SHARE"]) // fewer than 5 timed flights
        assertNull(run(day + fl("x", o, ap("B", lon = 1.0), dateOnly = true) + at("m", 12))["NIGHT_SHARE"])
    }

    private fun onDays(vararg days: Int) = days.mapIndexed { i, day -> fl("w$i", o, ap("B", lon = 1.0), LocalDate(2026, 12, day)) }

    @Test fun favouriteWeekdayNeedsClearLeaderOfTenFlights() {
        // Dec 7/14/21 are Mondays, 8/15 Tuesdays, 9/16 Wednesdays, 10 Thursday, 11 Friday, 12 Saturday.
        val f = run(onDays(7, 14, 21, 8, 15, 9, 16, 10, 11, 12))["FAVOURITE_WEEKDAY"]!!
        assertEquals(MarginValue.Weekday(1), f.values["weekday"]); assertEquals(30.0, num(f, "pct"))
        assertNull(run(onDays(7, 14, 8, 15, 9, 16, 10, 11, 12, 13))["FAVOURITE_WEEKDAY"]) // three-way tie of two
        assertNull(run(onDays(7, 14, 21, 8, 15, 9, 16, 10, 11))["FAVOURITE_WEEKDAY"]) // 9 flights
    }

    @Test fun busiestDay() {
        assertNull(run(onDays(7, 7, 8))["BUSIEST_DAY"])
        val f = run(onDays(7, 7, 7, 8, 8))["BUSIEST_DAY"]!!
        assertEquals(3.0, num(f, "n")); assertEquals(MarginValue.Date(LocalDate(2026, 12, 7)), f.values["date"])
    }

    private fun plane(icao: String, produced: Int?, maker: String? = null, propulsion: String? = null) = JourneyAircraft(icao, maker, propulsion, produced)

    @Test fun rarestAirframe() {
        val b = ap("B", lon = 1.0)
        assertNull(run(listOf(fl("a", o, b, aircraft = plane("X1", 501))))["RAREST_AIRFRAME"])
        assertNull(run(listOf(fl("a", o, b, aircraft = plane("X1", null))))["RAREST_AIRFRAME"])
        val f = run(listOf(fl("a", o, b, aircraft = plane("X1", 3000)), fl("b", o, b, aircraft = plane("CON", 500))), MarginaliaCatalogueValues(today, aircraftNames = mapOf("CON" to "Concorde")))["RAREST_AIRFRAME"]!!
        assertEquals("Concorde", text(f, "type")); assertEquals(500.0, num(f, "produced")); assertEquals("b", f.evidence.single().id)
    }

    @Test fun propellersAndManufacturers() {
        val b = ap("B", lon = 1.0)
        val flights = listOf(
            fl("a", o, b, aircraft = plane("A", 1, "Airbus", "JET")), fl("b", o, b, aircraft = plane("B", 1, "Boeing", "TURBOPROP")),
            fl("c", o, b, aircraft = plane("C", 1, "ATR", "piston")), fl("d", o, b, aircraft = plane("D", 1, "airbus", "JET")),
        )
        assertEquals(2.0, num(run(flights)["PROPELLERS"]!!, "n"))
        assertNull(run(flights)["MANUFACTURERS"]) // Airbus, Boeing, ATR = 3
        assertEquals(4.0, num(run(flights + fl("e", o, b, aircraft = plane("E", 1, "Embraer")))["MANUFACTURERS"]!!, "n"))
        assertNull(run(listOf(fl("a", o, b, aircraft = plane("A", 1, "Airbus", "JET"))))["PROPELLERS"])
    }

    @Test fun vanishedAirports() {
        val closed = LocalDate(2008, 10, 1)
        val gone = ap("TXL", lon = 2.0, closedOn = closed)
        assertEquals(1.0, num(run(listOf(fl("a", o, gone, LocalDate(2008, 9, 30))))["VANISHED_AIRPORTS"]!!, "n"))
        assertNull(run(listOf(fl("a", o, gone, closed)))["VANISHED_AIRPORTS"]) // on or after closure
        assertNull(run(listOf(fl("a", o, ap("FUT", lon = 2.0, closedOn = LocalDate(2030, 1, 1)), LocalDate(2026, 1, 1))))["VANISHED_AIRPORTS"])
    }

    @Test fun ghostCodeUsesFirstFlightWhoseDatedCodeNowNamesAnotherAirport() {
        val old = ap("OLD", lon = 2.0, iata = "XYZ", holder = "NEW")
        val names = MarginaliaCatalogueValues(today, airportNames = mapOf("OLD" to "Old Field"))
        val f = run(listOf(fl("later", o, old, LocalDate(2019, 1, 1)), fl("first", o, old, LocalDate(2012, 5, 5))), names)["GHOST_CODE"]!!
        assertEquals("2012", text(f, "year")); assertEquals("XYZ", text(f, "code")); assertEquals("Old Field", text(f, "oldName"))
        assertNull(run(listOf(fl("a", o, ap("SAME", lon = 2.0, iata = "XYZ", holder = "SAME"))))["GHOST_CODE"])
    }

    @Test fun multipleGhostCodesAreDeduplicatedByHistoricAirportAndCode() {
        val a = ap("OLD1", iata = "ABC", holder = "NEW1")
        val b = ap("OLD2", iata = "DEF", holder = "NEW2")
        val fact = run(listOf(fl("a", o, a), fl("duplicate", o, a), fl("b", o, b)))["GHOST_CODE"]!!
        assertEquals("multiple", fact.variant)
        assertEquals(2.0, num(fact, "n"))
        assertEquals(2, fact.evidence.size)
    }

    @Test fun quietestRunway() {
        val names = MarginaliaCatalogueValues(today, airportNames = mapOf("Q" to "Quiet Strip"))
        val f = run(listOf(fl("a", o, ap("Q", lon = 1.0, pax = 38_412))), names)["QUIETEST_RUNWAY"]!!
        assertEquals(38_000.0, num(f, "pax")); assertEquals("Quiet Strip", text(f, "airport"))
        assertNull(run(listOf(fl("a", o, ap("Q", lon = 1.0, pax = 100_000))))["QUIETEST_RUNWAY"])
        assertNull(run(listOf(fl("a", o, ap("Q", lon = 1.0, pax = null))))["QUIETEST_RUNWAY"])
    }

    @Test fun monthAndYearBoundsCannotManufactureCalendarOrClosureFacts() {
        val origin = ap("ORG", closedOn = LocalDate(2025, 1, 15))
        val dest = ap("DST", lon = 120.0, holder = "other")
        val coarse = List(10) { i ->
            val end = if (i == 0) LocalDate(2025, 12, 31) else LocalDate(2025, 1, 31)
            fx.flight("coarse$i", origin, dest, d0, end).copy(
                precision = if (i == 0) FlightPrecision.YEAR else FlightPrecision.MONTH,
            )
        }
        val alone = run(coarse)
        for (id in listOf("FAVOURITE_WEEKDAY", "BUSIEST_DAY", "TAKEOFF_RHYTHM", "VANISHED_AIRPORTS", "LAST_TICKET", "GHOST_CODE")) {
            assertNull(alone[id], id)
        }
        assertNotNull(alone["EARTH_LAPS"])
        val exact = List(29) { fl("day$it", o, dest, LocalDate(2025, 1, it + 2), dateOnly = true) }
        assertNull(run(coarse + exact)["CALENDAR_COLLECTION"])
        val mixed = run(coarse + List(3) { fl("exact$it", o, dest, LocalDate(2025, 2, 1), dateOnly = true) })
        assertEquals(MarginValue.Date(LocalDate(2025, 2, 1)), mixed.getValue("BUSIEST_DAY").values["date"])
        assertEquals(3.0, num(mixed.getValue("BUSIEST_DAY"), "n"))
        assertNull(mixed["TAKEOFF_RHYTHM"])
    }

    @Test fun changedPlanesOnlyCountsUnsteppedCountries() {
        val hub = ap("HUB", lon = 1.0)
        val values = MarginaliaCatalogueValues(today, airportCountryIds = mapOf("HUB" to "DE"))
        val transit = listOf(fl("a", o, hub, landing = LandingClass.TRANSIT))
        assertEquals(1.0, num(run(transit, values)["CHANGED_PLANES_ONLY"]!!, "n"))
        assertNull(run(transit, values, listOf(fx.presence("v", "DE")))["CHANGED_PLANES_ONLY"])
        assertNull(run(transit + fl("stay", o, hub), values)["CHANGED_PLANES_ONLY"])
        assertNull(run(transit)["CHANGED_PLANES_ONLY"]) // unknown country is never guessed
        assertNull(run(listOf(fl("a", o, hub)), values)["CHANGED_PLANES_ONLY"])
    }

    @Test fun diversions() {
        val b = ap("B", lon = 1.0)
        assertNull(run(listOf(fl("a", o, b)))["DIVERSIONS"])
        assertEquals(1.0, num(run(listOf(fl("a", o, b, diverted = true), fl("b", o, b)))["DIVERSIONS"]!!, "n"))
    }

    private fun lettered(n: Int) = ('A'..'Z').take(n).map { ap("AP$it", lon = 1.0, iata = "${it}XX") }
    private val digitHome = ap("HOME", iata = "0HM") // a digit initial never counts as a letter
    private fun covering(n: Int) = lettered(n).mapIndexed { i, a -> fl("f$i", digitHome, a) }

    @Test fun alphabetProgressBetweenFifteenAndTwentyFive() {
        assertNull(run(covering(14))["ALPHABET_PROGRESS"])
        val f = run(covering(15))["ALPHABET_PROGRESS"]!!
        assertEquals(15.0, num(f, "n"))
        assertEquals("P, Q, R, S, T, U, V, W, X, Y, Z", text(f, "letters"))
        assertEquals(25.0, num(run(covering(25))["ALPHABET_PROGRESS"]!!, "n"))
        assertEquals("complete", run(covering(26))["ALPHABET_PROGRESS"]!!.variant)
    }

    @Test fun runwayAltitudeNeedsFifteenHundredMetres() {
        fun alt(high: Int) = run(listOf(fl("a", ap("L", lon = 1.0, elevation = 4), ap("H", lon = 2.0, elevation = high))))["RUNWAY_ALTITUDE"]
        assertNull(alt(1_503))
        val f = alt(1_504)!!
        assertEquals(MarginValue.Meters(1_500), f.values["range"]); assertEquals(MarginValue.Meters(4), f.values["low"])
        assertEquals(listOf("L", "H"), f.evidence.map { it.id })
    }

    @Test fun everyFactCarriesOneToThreeEvidenceLinks() {
        val facts = MarginaliaEngine.facts(
            fx.facts(covering(15) + repeat(41, o, ap("F", lon = 170.0))), MarginaliaCatalogueValues(today),
        )
        assertTrue(facts.isNotEmpty())
        facts.forEach { assertTrue(it.evidence.size in 1..3, it.id) }
    }

    @Test fun orderIsEditorialAndDeterministic() {
        val facts = MarginaliaEngine.facts(fx.facts(repeat(41, o, ap("F", lon = 170.0))), MarginaliaCatalogueValues(today))
        val ids = facts.map { it.id }
        assertEquals(ids, MarginaliaEngine.facts(fx.facts(repeat(41, o, ap("F", lon = 170.0))), MarginaliaCatalogueValues(today)).map { it.id })
        // The foundational distance fact precedes the second distance comparison.
        assertTrue(ids.indexOf("EARTH_LAPS") < ids.indexOf("MOON_WAY"))
    }

    @Test fun countFactsUseTheSingularVariantForExactlyOne() {
        val b = ap("B", lon = 1.0)
        assertEquals("one", run(listOf(fl("a", o, b, diverted = true)))["DIVERSIONS"]!!.variant)
        assertNull(run(listOf(fl("a", o, b, diverted = true), fl("b", o, b, diverted = true)))["DIVERSIONS"]!!.variant)
    }

    @Test fun distanceFactsSayHowManyFlightsHadKnownPositions() {
        val unknown = ap("U", lat = 0.0, lon = 0.0).copy(latitude = null, longitude = null)
        val f = run(listOf(fl("a", o, ap("C", lon = 91.0)), fl("b", o, unknown)))["EARTH_LAPS"]!!
        assertEquals(listOf(MarginNote("distanceShare", 1, 2)), f.notes)
        assertTrue(run(listOf(fl("a", o, ap("C", lon = 91.0))))["EARTH_LAPS"]!!.notes.isEmpty())
    }

    @Test fun routeNetworkCountsDistinctDirectionsAndReverseFlights() {
        val outbound = covering(5)
        val f = run(outbound)
        assertEquals(5.0, num(f["ONE_WAY_ROUTES"]!!, "n"))
        assertEquals(5.0, num(f["PERSONAL_HUB"]!!, "n"))
        assertNull(run(outbound.dropLast(1))["PERSONAL_HUB"])
        val reverse = fl("reverse", outbound.first().arrival.airport, digitHome)
        assertNull(run(outbound + reverse)["ONE_WAY_ROUTES"])
        val repeated = (1..5).map { i -> fl("r$i", o, ap("B", lon = 1.0)) }
        assertNull(run(repeated.dropLast(1))["REPEAT_ROUTE"])
        assertEquals(5.0, num(run(repeated)["REPEAT_ROUTE"]!!, "n"))
    }

    @Test fun calendarCollectionCountsMonthDayNotYear() {
        val b = ap("B", lon = 1.0)
        val dates = (1..30).map { fl("c$it", o, b, LocalDate(2025, 1, it)) }
        assertNull(run(dates.dropLast(1))["CALENDAR_COLLECTION"])
        assertEquals(30.0, num(run(dates + fl("same", o, b, LocalDate(2024, 1, 1)))["CALENDAR_COLLECTION"]!!, "n"))
    }

    @Test fun lastTicketOnlyUsesPastClosureAndDeparture() {
        val a = ap("OLD", closedOn = LocalDate(2025, 2, 1))
        val b = ap("B", lon = 1.0)
        assertNull(run(listOf(fl("a", a, b, LocalDate(2025, 1, 1))))["LAST_TICKET"])
        assertEquals(30.0, num(run(listOf(fl("a", a, b, LocalDate(2025, 1, 2))))["LAST_TICKET"]!!, "days"))
        assertEquals("one", run(listOf(fl("a", a, b, LocalDate(2025, 1, 31))))["LAST_TICKET"]!!.variant)
        assertNull(run(listOf(fl("a", b, a, LocalDate(2025, 1, 31))))["LAST_TICKET"])
    }

    @Test fun rareFleetRequiresThreeDistinctKnownTypes() {
        val b = ap("B", lon = 1.0)
        val fleet = (1..3).map { fl("r$it", o, b, aircraft = plane("P$it", 500)) }
        assertNull(run(fleet.dropLast(1))["RARE_FLEET"])
        assertEquals(1500.0, num(run(fleet)["RARE_FLEET"]!!, "n"))
        assertNull(run(fleet.dropLast(1) + fl("r4", o, b, aircraft = plane("P4", 501)))["RARE_FLEET"])
    }

    @Test fun nextDayArrivalRequiresTimedPositiveDuration() {
        val flights = (1..3).map { i ->
            val f = timed("n$i", 8)
            f.copy(arrival = f.arrival.copy(localDate = LocalDate(2025, 1, 2)))
        }
        assertNull(run(flights.dropLast(1))["NEXT_DAY_ARRIVAL"])
        assertEquals(3.0, num(run(flights)["NEXT_DAY_ARRIVAL"]!!, "n"))
    }

    @Test fun moonVariantFollowsTheShownPercentage() {
        val far = ap("F", lon = 170.0)
        val atLimit = MarginaliaEngine.facts(fx.facts(repeat(20, o, far)), MarginaliaCatalogueValues(today)).first { it.id == "MOON_WAY" }
        assertEquals(98.0, num(atLimit, "pct")); assertNull(atLimit.variant)
    }

    @Test fun alphabetTwinsUseDistinctDatedThreeLetterCodes() {
        val a = ap("A", iata = "ABC", iataOnDate = "LHR")
        val b = ap("B", iata = "DEF", iataOnDate = "HRL")
        val fact = run(listOf(fl("twins", a, b)))["ALPHABET_TWINS"]!!
        assertEquals("LHR–HRL", text(fact, "route"))
        assertEquals("twins", fact.evidence.single().id)
        assertNull(run(listOf(fl("same", a, b.copy(iataOnDate = "LHR"))))["ALPHABET_TWINS"])
        assertNull(run(listOf(fl("sameAirport", a, b.copy(airportId = "A"))))["ALPHABET_TWINS"])
        assertNull(run(listOf(fl("unknown", a, b.copy(iataOnDate = null))))["ALPHABET_TWINS"])
        assertNull(run(listOf(fl("other", a, b.copy(iataOnDate = "HLL"))))["ALPHABET_TWINS"])
    }

    @Test fun timeTravellerRequiresPositiveUtcDurationAndEarlierLocalDateTime() {
        val date = LocalDate(2025, 1, 2)
        val utc = date.toEpochDays().toLong() * 86_400_000L + 10 * 3_600_000L
        val base = fl("paradox", o, ap("B"), date, dep = utc, arr = utc + 8 * 3_600_000L)
        val paradox = base.copy(
            departure = base.departure.copy(utcOffset = "+09:00"),
            arrival = base.arrival.copy(utcOffset = "-08:00", localDate = date),
        )
        assertEquals("paradox", run(listOf(paradox))["TIME_TRAVELLER"]!!.evidence.single().id)
        assertNull(run(listOf(paradox.copy(arrival = paradox.arrival.copy(utcOffset = "+09:00", localDate = LocalDate(2025, 1, 3)))))["TIME_TRAVELLER"])
        assertNull(run(listOf(paradox.copy(arrival = paradox.arrival.copy(utcOffset = null))))["TIME_TRAVELLER"])
        assertNull(run(listOf(paradox.copy(arrival = paradox.arrival.copy(utcOffset = "-0:8:00"))))["TIME_TRAVELLER"])
        assertNull(run(listOf(paradox.copy(arrival = paradox.arrival.copy(utcMs = utc))))["TIME_TRAVELLER"])
        assertNull(run(listOf(paradox.copy(arrival = paradox.arrival.copy(localDate = LocalDate(2025, 1, 1)))))["TIME_TRAVELLER"])
        assertNull(run(listOf(paradox.copy(precision = io.tripventory.shared.domain.footprint.FlightPrecision.DATE_ONLY)))["TIME_TRAVELLER"])
    }

    @Test fun leapDayUsesDepartureDateIncludingDateOnlyAndSelectsEarliest() {
        val b = ap("B")
        val older = fl("old", o, b, LocalDate(2020, 2, 29), dateOnly = true)
        val later = fl("new", o, b, LocalDate(2024, 2, 29))
        val fact = run(listOf(later, older))["LEAP_DAY"]!!
        assertEquals("2020", text(fact, "year"))
        assertEquals("old", fact.evidence.single().id)
        assertNull(run(listOf(fl("no", o, b, LocalDate(2024, 2, 28))))["LEAP_DAY"])
        val arrivalOnly = fl("arrival", o, b, LocalDate(2024, 2, 28))
        assertNull(run(listOf(arrivalOnly.copy(arrival = arrivalOnly.arrival.copy(localDate = LocalDate(2024, 2, 29)))))["LEAP_DAY"])
    }

    @Test fun airportGeographyUsesDistinctAirportsAndValidCoordinates() {
        val north = ap("N", lat = 60.0, lon = 20.0)
        val south = ap("S", lat = -60.0, lon = -160.0)
        val northwest = ap("NW", lat = 60.1, lon = -150.0)
        val southeast = ap("SE", lat = -50.0, lon = 30.0)
        val f = run(listOf(fl("1", north, south), fl("2", northwest, southeast)))
        assertNotNull(f["ALMOST_ANTIPODES"])
        assertNotNull(f["FOUR_CORNERS_OF_EARTH"])
        assertTrue(kotlin.math.abs(120.1 - num(f["POLE_TO_POLE"]!!, "degrees")) < 0.0001)
        assertNotNull(f["LATITUDE_TWINS"])
        assertNotNull(f["MIRROR_AIRPORTS"])
        assertNull(run(listOf(fl("1", north, south)))["FOUR_CORNERS_OF_EARTH"])
        assertNull(run(listOf(fl("1", north, south.copy(latitude = null))))["ALMOST_ANTIPODES"])
    }

    @Test fun lonelyAirportRequiresCompletePositionsAndThreeDistinctAirports() {
        val a = ap("A", lon = 0.0)
        val b = ap("B", lon = 1.0)
        val c = ap("C", lon = 30.0)
        val result = run(listOf(fl("1", a, b), fl("2", b, c)))["LONELY_AIRPORT"]!!
        assertEquals("C", text(result, "airport"))
        assertNull(run(listOf(fl("1", a, b)))["LONELY_AIRPORT"])
        assertNull(run(listOf(fl("1", a, b), fl("2", b, c.copy(longitude = null))))["LONELY_AIRPORT"])
    }

    @Test fun airportWordFactsUseDatedCodesAndEveryLetterNotJustInitials() {
        val codes = listOf("ABC", "DEF", "GHI", "JKL", "MNO", "PQR", "STU", "VWX", "YZZ")
        val flights = codes.mapIndexed { i, code -> fl("s$i", o, ap("s$i", iata = code)) }
        assertNotNull(run(flights)["AIRPORT_SCRABBLE"])
        assertNull(run(flights.dropLast(1))["AIRPORT_SCRABBLE"])
        val a = ap("A", iata = "ABC")
        val b = ap("B", iata = "ABD")
        assertNotNull(run(listOf(fl("one", a, b)))["ONE_LETTER_APART"])
        assertNull(run(listOf(fl("same", a, b.copy(iataOnDate = "ABC"))))["ONE_LETTER_APART"])
        assertNull(run(listOf(fl("two", a, b.copy(iataOnDate = "AXD"))))["ONE_LETTER_APART"])
        assertEquals("CAT", text(run(listOf(fl("word", a, b.copy(iataOnDate = "CAT"))))["AIRPORT_WORDSMITH"]!!, "word"))
        assertNull(run(listOf(fl("word", a, b.copy(iataOnDate = null))))["AIRPORT_WORDSMITH"])
    }

    @Test fun connectedSequencesRequireRealTimedLinksAndVerifiedIslandIds() {
        val airports = (0..5).map { ap("I$it") }
        val endpoints = airports + airports.first()
        val flights = endpoints.zipWithNext().mapIndexed { i, (a, b) ->
            fl("leg$i", a, b, dep = i * 7_200_000L, arr = i * 7_200_000L + 3_600_000L)
        }
        assertEquals(5.0, num(run(flights)["BOOMERANG"]!!, "n"))
        assertNull(run(flights.dropLast(1))["BOOMERANG"])
        assertNull(run(flights.filterIndexed { i, _ -> i != 2 })["BOOMERANG"])
        assertNull(run(flights)["ISLAND_HOPPER"])
        val values = MarginaliaCatalogueValues(today, airportIslandIds = airports.associate { it.airportId to it.airportId })
        assertEquals(5.0, num(run(flights, values)["ISLAND_HOPPER"]!!, "n"))
        assertNull(run(flights, values.copy(airportIslandIds = values.airportIslandIds - airports[2].airportId - airports[4].airportId))["ISLAND_HOPPER"])
    }

    @Test fun repeatedFlightsBetweenTwoAirportsNeverFormABoomerang() {
        val a = ap("A")
        val b = ap("B")
        val flights = (0 until 40).map { i ->
            fl("leg$i", if (i % 2 == 0) a else b, if (i % 2 == 0) b else a,
                dep = i * 7_200_000L, arr = i * 7_200_000L + 3_600_000L)
        }
        assertNull(run(flights)["BOOMERANG"])
    }

    @Test fun twoWorldsOneCityRequiresVerifiedCityAndPhysicalContinentIds() {
        val a = ap("A", iata = "IST")
        val b = ap("B", iata = "SAW")
        val flights = listOf(fl("1", a, b))
        val values = MarginaliaCatalogueValues(today, airportCityIds = mapOf("A" to "city", "B" to "city"),
            airportContinentIds = mapOf("A" to "EU", "B" to "AS"))
        val fact = run(flights, values)["TWO_WORLDS_ONE_CITY"]!!
        assertEquals("IST / SAW", text(fact, "pair"))
        assertEquals(listOf("A", "B"), fact.evidence.map { it.id })
        assertNull(run(flights)["TWO_WORLDS_ONE_CITY"])
        assertNull(run(flights, values.copy(airportCityIds = mapOf("A" to "city", "B" to "other")))["TWO_WORLDS_ONE_CITY"])
        assertNull(run(flights, values.copy(airportContinentIds = mapOf("A" to "EU", "B" to "EU")))["TWO_WORLDS_ONE_CITY"])
        assertNull(run(flights, values.copy(airportContinentIds = mapOf("A" to "EU")))["TWO_WORLDS_ONE_CITY"])
    }

    @Test fun longitudeTwinsUseCircularLongitudeDifferenceAndMinimumDistance() {
        val a = ap("A", lat = 60.0, lon = 179.8)
        val b = ap("B", lat = -60.0, lon = -179.8)
        val fact = run(listOf(fl("1", a, b)))["LONGITUDE_TWINS"]!!
        assertEquals("A / B", text(fact, "pair"))
        assertTrue((fact.values.getValue("km") as MarginValue.Distance).km > 13000.0)
        assertNull(run(listOf(fl("1", a, b.copy(longitude = -179.6))))["LONGITUDE_TWINS"])
        assertNull(run(listOf(fl("1", a, b.copy(latitude = 59.0))))["LONGITUDE_TWINS"])
        assertNull(run(listOf(fl("1", a, b.copy(latitude = -90.0))))["LONGITUDE_TWINS"])
        assertNull(run(listOf(fl("1", a, b.copy(longitude = null))))["LONGITUDE_TWINS"])
    }

    @Test fun diagonalEarthRequiresBothHemisphereSignsToChange() {
        val ne = ap("NE", lat = 20.0, lon = 30.0)
        val sw = ap("SW", lat = -20.0, lon = -30.0)
        assertEquals("NE–SW", text(run(listOf(fl("1", ne, sw)))["DIAGONAL_EARTH"]!!, "route"))
        assertNotNull(run(listOf(fl("1", sw, ne, dateOnly = true)))["DIAGONAL_EARTH"])
        assertNotNull(run(listOf(fl("1", ne.copy(longitude = -30.0), sw.copy(longitude = 30.0))))["DIAGONAL_EARTH"])
        assertNull(run(listOf(fl("1", ne, sw.copy(longitude = 30.0))))["DIAGONAL_EARTH"])
        assertNull(run(listOf(fl("1", ne, sw.copy(latitude = 0.0))))["DIAGONAL_EARTH"])
        assertNull(run(listOf(fl("1", ne, sw.copy(longitude = -180.0))))["DIAGONAL_EARTH"])
        assertNull(run(listOf(fl("1", ne, sw.copy(latitude = null))))["DIAGONAL_EARTH"])
    }
}
