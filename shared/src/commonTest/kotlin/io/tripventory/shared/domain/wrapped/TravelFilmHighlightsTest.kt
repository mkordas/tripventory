package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.FlightCandidateDto
import io.tripventory.shared.api.FlightTimeDto
import io.tripventory.shared.domain.wrapped.TravelFilmHighlightKind.DISTANCE
import io.tripventory.shared.domain.wrapped.TravelFilmHighlightKind.LONGEST_FLIGHT
import io.tripventory.shared.domain.wrapped.TravelFilmHighlightKind.NEW_PLACES
import io.tripventory.shared.domain.wrapped.TravelFilmHighlightKind.PEAK_MONTH
import io.tripventory.shared.domain.wrapped.TravelFilmHighlightKind.TOP_AIRPORT
import io.tripventory.shared.domain.wrapped.TravelFilmHighlightKind.TOP_ROUTE
import io.tripventory.shared.flight.FlightAirspace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Synthetic records between public places; nothing here belongs to a person. */
class TravelFilmHighlightsTest {
    private fun airport(code: String, city: String?, country: String?, lat: Double?, lon: Double?) =
        AirportSnapshotEntryDto(code, code, name = "$code Airport", cityName = city, countryName = country, latitude = lat, longitude = lon, lifecycleStatus = "ACTIVE")
    private val airports = listOf(
        airport("KRK", "Kraków", "Poland", 50.08, 19.78), airport("WAW", "Warsaw", "Poland", 52.17, 20.97), airport("GDN", "Gdańsk", "Poland", 54.38, 18.47),
        airport("FRA", "Frankfurt", "Germany", 50.03, 8.57), airport("MUC", "Munich", "Germany", 48.35, 11.79), airport("LHR", "London", "United Kingdom", 51.47, -0.45),
        airport("LGW", "London", "United Kingdom", 51.15, -0.19), airport("CDG", "Paris", "France", 49.01, 2.55), airport("LIM", "Lima", "Peru", -12.02, -77.11),
        airport("AKL", "Auckland", "New Zealand", -37.0, 174.8), airport("HNL", "Honolulu", "United States", 21.32, -157.92),
        airport("XXA", "Nowhere", null, 10.0, 10.0), airport("NOP", "Unplaced", "Poland", null, null), airport("ODS", "Odesa", "Ukraine", 46.43, 30.68),
    )
    private val countries = listOf("Poland" to "POL", "Germany" to "DEU", "United Kingdom" to "GBR", "France" to "FRA", "Peru" to "PER").map { (name, key) ->
        CountryItemDto(key, name, mapKey = key, flagEmoji = "flag-$key")
    }
    private val airspace = FlightAirspace.parse("group\tid\tlat\tlon\tcore\touter\nUA\tU\t47.5\t32.0\t200\t500\nRU\tR\t62\t95\t500\t900\nBY\tB\t53.5\t28\t0\t100\nKP\tK\t40\t127\t0\t100\n",
        "from\tscope\tcodes\n2022-03-01\tRU\tLO\n", "from\tthrough\tscope\tregions\teffect\tsource\n2022-02-24\t-\tALL\tUA\tavoid\ttest\n")

    private var next = 0
    private fun time(local: String) = FlightTimeDto(local, "UTC", "+00:00", "${local}Z")
    private fun flight(from: String, to: String, day: String, status: String = "COMPLETED", hours: Int = 2, actual: String? = null, id: String = "f${next++}") =
        FlightActivityDto(id, status, FlightCandidateDto("p", "c", "XX1", null, null, from, to, time("${day}T08:00:00"), time("${day}T${(8 + hours).toString().padStart(2, '0')}:00:00"), null, "q"),
            createdAt = "2025-01-01T00:00:00Z", actualDestinationIata = actual)
    private fun plan(vararg timed: FlightActivityDto, dateOnly: List<DateOnlyFlightDto> = emptyList()) =
        TravelFilmPlanner.plan(timed.toList(), dateOnly, emptyList(), airports, countries, airspace)
    private fun TravelFilmHistory.film(year: Int, kind: TravelFilmHighlightKind) = highlights[year].orEmpty().firstOrNull { it.highlight?.kind == kind }
    private fun TravelFilmData?.routes() = this?.legs?.map { "${it.from.code}-${it.to.code}" }

    @Test
    fun thePeakMonthHasOnlyItsOwnCompletedFlights() {
        val history = plan(flight("KRK", "FRA", "2025-11-02"), flight("FRA", "KRK", "2025-11-30"), flight("KRK", "WAW", "2025-11-05"), flight("KRK", "LHR", "2025-03-01"),
            flight("LHR", "KRK", "2025-03-04"), flight("KRK", "CDG", "2025-03-05", "PLANNED"), flight("KRK", "CDG", "2025-03-06", "CANCELLED"), flight("KRK", "FRA", "2024-11-01"))
        val peak = assertNotNull(history.film(2025, PEAK_MONTH))
        assertEquals(11, peak.highlight?.month)
        assertEquals(listOf("KRK-FRA", "KRK-WAW", "FRA-KRK"), peak.routes())
        assertEquals("peak-month-2025-11", peak.slug)
        assertNull(history.film(2024, PEAK_MONTH), "One flight makes no month.")
        assertEquals(5, history.films.getValue(2025).legs.size, "The film of the year stays whole.")
        assertTrue(history.films.getValue(2025).let { film -> film.highlight == null && film.legs.all { it.from.code != null } })
    }

    @Test
    fun equalMonthsAreDecidedByDistanceThenTimeThenDate() {
        fun month(vararg flights: FlightActivityDto) = plan(*flights).film(2025, PEAK_MONTH)?.highlight?.month
        assertEquals(6, month(flight("KRK", "WAW", "2025-02-01"), flight("WAW", "KRK", "2025-02-02"), flight("KRK", "LHR", "2025-06-01"), flight("LHR", "KRK", "2025-06-02")))
        assertEquals(6, month(flight("KRK", "WAW", "2025-02-01"), flight("WAW", "KRK", "2025-02-02"), flight("KRK", "WAW", "2025-06-01", hours = 3), flight("WAW", "KRK", "2025-06-02")))
        assertEquals(2, month(flight("KRK", "WAW", "2025-06-01"), flight("WAW", "KRK", "2025-06-02"), flight("KRK", "WAW", "2025-02-01"), flight("WAW", "KRK", "2025-02-02")))
    }

    @Test
    fun aMonthThatCannotBeProvenIsNotClaimed() {
        val flights = arrayOf(flight("KRK", "FRA", "2025-11-02"), flight("FRA", "KRK", "2025-11-30"), flight("KRK", "WAW", "2025-03-05"))
        val year = DateOnlyFlightDto("y", timePrecision = "YEAR", originIata = "KRK", destinationIata = "FRA", departureSpanStart = "2025-01-01", departureSpanEnd = "2025-12-31")
        val month = DateOnlyFlightDto("m", timePrecision = "MONTH", originIata = "KRK", destinationIata = "FRA", departureSpanStart = "2025-11-01", departureSpanEnd = "2025-11-30")
        assertNull(plan(*flights, dateOnly = listOf(year)).film(2025, PEAK_MONTH), "The undated flight could make March equal.")
        assertEquals(3, plan(*flights, dateOnly = listOf(year, month)).film(2025, PEAK_MONTH)?.legs?.size, "Three against at most two.")
        assertNull(plan(flight("KRK", "FRA", "2025-11-02"), flight("FRA", "KRK", "2025-11-30")).film(2025, PEAK_MONTH), "The month would be the whole year again.")
    }

    @Test
    fun theLongestFlightIsOneFlightWithItsDate() {
        val history = plan(flight("KRK", "CDG", "2025-10-30"), flight("CDG", "LIM", "2025-11-02"), flight("LIM", "CDG", "2025-11-20", hours = 3), flight("CDG", "KRK", "2025-11-21"))
        val longest = assertNotNull(history.film(2025, LONGEST_FLIGHT))
        assertEquals(listOf("LIM-CDG"), longest.routes(), "Equal distances: the flight that took longer.")
        assertEquals(11 to 20, longest.highlight?.let { it.month to it.day })
        assertEquals("longest-flight-lim-cdg-2025", longest.slug)
        assertEquals(10_250.0, longest.legs.single().distanceKm ?: 0.0, 60.0)
        val same = plan(flight("KRK", "WAW", "2025-01-01"), flight("WAW", "KRK", "2025-01-02"), flight("KRK", "FRA", "2025-02-02"), flight("KRK", "FRA", "2025-03-02"))
        assertEquals(2 to 2, same.film(2025, LONGEST_FLIGHT)?.highlight?.let { it.month to it.day }, "Then the earlier one.")
        assertNull(plan(flight("KRK", "WAW", "2025-01-01"), flight("WAW", "KRK", "2025-01-02")).film(2025, LONGEST_FLIGHT), "Nothing to compare with.")
        assertNull(plan(flight("KRK", "WAW", "2025-01-01"), flight("KRK", "ODS", "2025-01-02")).film(2025, LONGEST_FLIGHT), "A flight without a route is not replaced by a shorter one.")
        val month = DateOnlyFlightDto("m", timePrecision = "MONTH", originIata = "KRK", destinationIata = "LIM", departureSpanStart = "2025-06-01", departureSpanEnd = "2025-06-30")
        assertEquals(6 to null, plan(flight("KRK", "WAW", "2025-01-01"), dateOnly = listOf(month)).film(2025, LONGEST_FLIGHT)?.highlight?.let { it.month to it.day })
    }

    @Test
    fun newPlacesAreComparedOnlyWithThePast() {
        val history = plan(flight("KRK", "FRA", "2023-05-01"), flight("FRA", "KRK", "2023-05-03"),
            flight("KRK", "MUC", "2024-01-01"), flight("MUC", "LHR", "2024-01-02"), flight("LHR", "KRK", "2024-01-03"), flight("KRK", "LHR", "2024-02-01"), flight("LGW", "FRA", "2024-02-05"),
            flight("KRK", "LGW", "2025-01-01"), flight("LHR", "FRA", "2025-01-02"), flight("KRK", "LIM", "2026-01-01"), flight("LIM", "KRK", "2026-01-09"))
        assertNull(history.film(2023, NEW_PLACES), "In the first recorded year everything would be new.")
        val film = assertNotNull(history.film(2024, NEW_PLACES))
        assertEquals(listOf("MUC", "LHR", "LGW"), film.highlight?.places?.map { it.code })
        assertEquals(listOf("GBR"), film.highlight?.newCountries?.map { it.countryKey }, "Germany was already known by another airport.")
        assertEquals(listOf("KRK-MUC", "MUC-LHR", "LGW-FRA"), film.routes(), "Only the first flight to every new airport.")
        assertNull(history.film(2025, NEW_PLACES))
        assertEquals(listOf("LIM"), history.film(2026, NEW_PLACES)?.highlight?.places?.map { it.code })
        val timeline = TravelFilmTimeline(film)
        assertEquals(listOf(true, true, false), film.legs.map { timeline.names(it.to) })
    }

    @Test
    fun newPlacesStayHonestAboutGaps() {
        val past = flight("KRK", "FRA", "2023-05-01")
        val year = arrayOf(flight("KRK", "MUC", "2024-01-01"), flight("MUC", "CDG", "2024-01-02"))
        assertEquals(emptyList(), plan(past, flight("KRK", "MUC", "2024-01-01"), flight("MUC", "KRK", "2024-01-02")).film(2024, NEW_PLACES)?.highlight?.newCountries)
        val undated = DateOnlyFlightDto("u", originIata = "KRK", destinationIata = "CDG")
        val careful = plan(past, *year, dateOnly = listOf(undated)).film(2024, NEW_PLACES)
        assertEquals(listOf("MUC"), careful?.highlight?.places?.map { it.code }, "Paris may have been earlier.")
        assertNull(careful?.highlight?.newCountries)
        assertNull(plan(past, flight("KRK", "XXA", "2023-06-01"), *year).film(2024, NEW_PLACES)?.highlight?.newCountries, "An earlier airport without a country.")
        assertNull(plan(past, flight("KRK", "NOP", "2024-01-01"), flight("NOP", "KRK", "2024-01-02")).film(2024, NEW_PLACES), "Nothing to show on the map.")
    }

    @Test
    fun airportsAndRoutesNeedARealHabit() {
        val history = plan(flight("KRK", "FRA", "2025-01-01"), flight("FRA", "KRK", "2025-01-05"), flight("KRK", "FRA", "2025-02-01"), flight("KRK", "LHR", "2025-03-01"), flight("LHR", "CDG", "2025-03-05"))
        val hub = assertNotNull(history.film(2025, TOP_AIRPORT))
        assertEquals(listOf("KRK"), hub.highlight?.places?.map { it.code })
        assertEquals(4, hub.legs.size)
        val route = assertNotNull(history.film(2025, TOP_ROUTE))
        assertEquals(listOf("KRK-FRA", "FRA-KRK", "KRK-FRA"), route.routes())
        assertEquals("top-route-krk-fra-2025", route.slug)
        val once = plan(flight("KRK", "FRA", "2025-01-01"), flight("FRA", "KRK", "2025-01-05"), flight("WAW", "LHR", "2025-01-06"))
        assertNull(once.film(2025, TOP_AIRPORT))
        assertNull(once.film(2025, TOP_ROUTE), "There and back is not a habit.")
        val shuttle = plan(*Array(6) { flight(if (it % 2 == 0) "KRK" else "WAW", if (it % 2 == 0) "WAW" else "KRK", "2025-01-0${it + 1}") })
        assertNull(shuttle.film(2025, TOP_AIRPORT), "One connection is a route, not a hub.")
        assertEquals(6, shuttle.film(2025, TOP_ROUTE)?.legs?.size)
    }

    @Test
    fun distanceNeedsACompleteTotal() {
        val far = arrayOf(flight("KRK", "CDG", "2025-01-01"), flight("CDG", "LIM", "2025-01-02"), flight("LIM", "CDG", "2025-02-02"))
        assertEquals(3, plan(*far).film(2025, DISTANCE)?.legs?.size)
        assertNull(plan(*far, flight("KRK", "NOP", "2025-03-01")).film(2025, DISTANCE))
        assertNull(plan(flight("KRK", "WAW", "2025-01-01"), flight("WAW", "GDN", "2025-01-02"), flight("GDN", "KRK", "2025-01-03")).film(2025, DISTANCE), "Three short hops are no distance record.")
    }

    @Test
    fun smallHistoriesGetNoEmptyHighlights() {
        assertTrue(plan().highlights.isEmpty())
        assertTrue(plan(flight("KRK", "LIM", "2025-01-01")).highlights.isEmpty())
        val order = plan(flight("KRK", "FRA", "2024-01-01"), *Array(4) { flight("KRK", "LIM", "2025-01-0${it + 1}") }, flight("KRK", "AKL", "2025-02-01"), flight("AKL", "HNL", "2025-02-03")).highlights.getValue(2025).map { it.highlight?.kind }
        assertEquals(TravelFilmHighlightKind.entries - TravelFilmHighlightKind.SINGLE_FLIGHT, order)
    }

    @Test
    fun aRecordInTwoCachesCountsOnce() {
        val copy = DateOnlyFlightDto("same", originIata = "KRK", destinationIata = "FRA", departureDate = "2025-11-02")
        val history = plan(flight("KRK", "FRA", "2025-11-02", id = "same"), flight("FRA", "KRK", "2025-11-03"), flight("KRK", "WAW", "2025-01-03"), dateOnly = listOf(copy))
        assertEquals(2, history.film(2025, PEAK_MONTH)?.legs?.size)
    }

    @Test
    fun highlightFilmsHaveTheirOwnPace() {
        val place = TravelFilmPoint("A", latitude = 0.0, longitude = 0.0, code = "AAA")
        fun film(kind: TravelFilmHighlightKind, legs: Int, km: Double) = TravelFilmTimeline(TravelFilmData(2025, List(legs) { TravelFilmLeg(TravelFilmKind.FLIGHT, place, place, km) },
            highlight = TravelFilmHighlight(kind, month = 11, places = listOf(place, place))))
        for (kind in TravelFilmHighlightKind.entries) for (legs in if (kind == LONGEST_FLIGHT) listOf(1) else listOf(3, 5, 14, 60, 400)) {
            val timeline = film(kind, legs, 1_200.0)
            assertTrue(timeline.totalMicros in 8_000_000L..22_000_000L, "$kind with $legs: ${timeline.totalMicros}")
            assertEquals(legs, timeline.beats.size)
            assertTrue(timeline.beats.zipWithNext().all { (a, b) -> a.endMicros < b.startMicros })
            assertTrue(timeline.totalMicros - timeline.finaleMicros >= 3_000_000, "The last picture can be read.")
        }
        val origin = film(LONGEST_FLIGHT, 1, 10_000.0).beats.single()
        assertTrue(assertNotNull(origin.originLabelMicros).let { it.second - it.first } <= 1_500_000 && origin.endMicros - origin.startMicros > 5_000_000)
    }

    @Test
    fun aHighlightTravelsInTheFilmFile() {
        val history = plan(flight("KRK", "FRA", "2024-01-01"), *Array(4) { flight("KRK", "LIM", "2025-01-0${it + 1}") }, flight("KRK", "AKL", "2025-02-01"), flight("AKL", "HNL", "2025-02-03"))
        for (film in history.highlights.getValue(2025)) {
            val text = TravelFilmFile.encode("pl", film)
            assertEquals(film, TravelFilmFile.decode(text)?.film)
            assertFalse("XX1" in text || "2025-0" in text || "\"f1\"" in text)
        }
        val route = TravelFilmFile.encode("pl", history.highlights.getValue(2025).first { it.highlight?.kind == TOP_ROUTE })
        for ((from, to) in listOf("\"code\":\"KRK\"" to "\"code\":\"../x\"", "\"kind\":\"TOP_ROUTE\"" to "\"kind\":\"OTHER\"", "\"kind\":\"TOP_ROUTE\"" to "\"kind\":\"PEAK_MONTH\"")) {
            assertTrue(from in route)
            assertNull(TravelFilmFile.decode(route.replace(from, to)), to)
        }
        val signed = TravelFilmFile.encode("pl", history.films.getValue(2025), signature = "some.traveller")
        assertEquals("some.traveller", TravelFilmFile.decode(signed)?.signature)
        assertNull(TravelFilmFile.decode(signed.replace("some.traveller", "../x")))
        assertEquals("a_b.c", TravelFilmFile.signature(" @a_b.c "))
        for (name in listOf("", "@", "a b", "ż", "a".repeat(31))) assertNull(TravelFilmFile.signature(name), name)
        val sunset = TravelFilmFile.encode("pl", history.films.getValue(2025), look = TravelFilmLook(TravelFilmTheme.SUNSET, flags = true))
        assertEquals("travel-film-2025-sunset", TravelFilmFile.decode(sunset)?.slug)
        assertEquals(true, TravelFilmFile.decode(sunset)?.look?.flags)
        assertNull(TravelFilmFile.decode(sunset.replace("SUNSET", "PAPER")))
        val year = TravelFilmFile.encode("pl", history.films.getValue(2025))
        val old = year.replace(Regex(""","look":\{[^}]*\}"""), "")
        assertFalse("look" in old)
        assertEquals("travel-film-2025" to TravelFilmLook(), TravelFilmFile.decode(old)?.let { it.slug to it.look }, "Files saved before the themes stay valid.")
        assertFalse("highlight" in year || "month" in year, "The film of the year has no dates.")
    }

    @Test
    fun everyFlightThatIsNotCancelledHasItsOwnFilm() {
        val timed = listOf(flight("KRK", "FRA", "2025-11-02", id = "flown"), flight("KRK", "LHR", "2027-03-01", "PLANNED", id = "planned"), flight("KRK", "LHR", "2025-04-01", "CANCELLED", id = "cancelled"),
            flight("KRK", "LHR", "2025-05-01", "DIVERTED", actual = "CDG", id = "diverted"), flight("KRK", "LHR", "2025-05-02", "DIVERTED", id = "unknown end"),
            flight("KRK", "NOP", "2025-06-01", id = "no position"), flight("KRK", "KRK", "2025-06-02", id = "same place"))
        fun film(id: String, dateOnly: List<DateOnlyFlightDto> = emptyList(), model: FlightAirspace? = airspace) =
            TravelFilmPlanner.flight(id, timed, dateOnly, airports, countries, model).films.values.singleOrNull()
        val flown = assertNotNull(film("flown"))
        assertEquals(listOf("KRK-FRA"), flown.routes())
        assertEquals(listOf(11, 2), flown.highlight?.let { listOf(it.month, it.day) })
        assertEquals("flight-krk-fra-2025-11-02", flown.slug)
        assertEquals(flown, TravelFilmFile.decode(TravelFilmFile.encode("pl", flown))?.film)
        assertEquals(2027, film("planned")?.year)
        assertEquals(listOf("KRK-CDG"), film("diverted").routes(), "The film ends where the flight ended.")
        for (id in listOf("cancelled", "unknown end", "no position", "same place", "missing")) assertNull(film(id), id)
        assertNull(film("flown", model = null), "Without the airspace model there is no line to draw.")
        assertTrue(plan(*timed.toTypedArray()).highlights.values.flatten().none { it.highlight?.kind == TravelFilmHighlightKind.SINGLE_FLIGHT }, "Wrapped does not offer it.")
    }
}
