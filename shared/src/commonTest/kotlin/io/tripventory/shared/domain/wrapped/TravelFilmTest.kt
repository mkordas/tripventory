package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.FlightCandidateDto
import io.tripventory.shared.api.FlightTimeDto
import io.tripventory.shared.api.RoadTripCityStopDto
import io.tripventory.shared.api.RoadTripDistanceMethodology
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.api.RoadTripTrackPointDto
import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionOutputProfile
import io.tripventory.shared.flight.FlightAirspace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Synthetic records between public places; nothing here belongs to a person. */
class TravelFilmTest {
    private fun airport(code: String, city: String?, country: String, lat: Double?, lon: Double?, id: String = code) =
        AirportSnapshotEntryDto(id, code, name = "$code Airport", cityName = city, countryName = country, latitude = lat, longitude = lon, lifecycleStatus = "ACTIVE")
    private val airports = listOf(
        airport("KRK", "Kraków", "Poland", 50.08, 19.78), airport("FRA", "Frankfurt", "Germany", 50.03, 8.57),
        airport("LHR", "London", "United Kingdom", 51.47, -0.45), airport("LGW", "London", "United Kingdom", 51.15, -0.19),
        airport("AKL", "Auckland", "New Zealand", -37.0, 174.8), airport("NOP", null, "Poland", null, null),
        airport("TBS", "Tbilisi", "Georgia", 41.67, 44.95), airport("ODS", "Odesa", "Ukraine", 46.43, 30.68), airport("DUP", "First", "Poland", 1.0, 1.0, "a"), airport("DUP", "Second", "Germany", 2.0, 2.0, "b"),
    )
    private val countries = listOf("Poland" to "POL", "Germany" to "DEU", "United Kingdom" to "GBR").map { (name, key) ->
        CountryItemDto(key, name, mapKey = key, flagEmoji = "flag-$key", flagAssetKey = key)
    }

    private fun time(local: String, utc: String = "${local}Z") = FlightTimeDto(local, "UTC", "+00:00", utc)
    private fun flight(id: String, from: String, to: String, at: String, status: String = "COMPLETED", actual: String? = null, utc: String = "${at}Z") =
        FlightActivityDto(id, status, FlightCandidateDto("p", "c", "XX1", null, null, from, to, time(at, utc), time(at, utc), null, "q"),
            createdAt = "2025-01-01T00:00:00Z", actualDestinationIata = actual)
    private fun ferry(id: String, on: String?, stops: List<RoadTripCityStopDto>, status: String = "COMPLETED", mode: String = "FERRY",
                      track: List<RoadTripTrackPointDto> = emptyList(), km: Double? = null, method: String = RoadTripDistanceMethodology.HAVERSINE) =
        RoadTripDto(id, id, "t", "MANUAL", status, startsOn = on, rowVersion = 1, createdAt = "2025-01-01T00:00:00Z", cityStops = stops,
            travelMode = mode, trackPoints = track, distanceKm = km, distanceMethodology = method)
    private fun stop(n: Int, city: String, country: String, lat: Double?, lon: Double?) =
        RoadTripCityStopDto("s$n", n, "g$n", city, countryNames = listOf(country), latitude = lat, longitude = lon)
    private fun point(i: Long, lat: Double, lon: Double) = RoadTripTrackPointDto("$i", "$i", i, "2025-07-01T00:00:00Z", lat, lon, 5.0)
    private fun plan(timed: List<FlightActivityDto>? = emptyList(), dateOnly: List<DateOnlyFlightDto>? = emptyList(), trips: List<RoadTripDto>? = emptyList()) =
        TravelFilmPlanner.plan(timed, dateOnly, trips, airports, countries, airspace)
    /** One closed circle between Kraków and Tbilisi, for everybody and since 2022. */
    private val airspace = FlightAirspace.parse("group\tid\tlat\tlon\tcore\touter\nUA\tU\t47.5\t32.0\t200\t500\nRU\tR\t62\t95\t500\t900\nBY\tB\t53.5\t28\t0\t100\nKP\tK\t40\t127\t0\t100\n", "from\tscope\tcodes\n2022-03-01\tEU\tLO\n",
        "from\tthrough\tscope\tregions\teffect\tsource\n2022-02-24\t-\tALL\tUA\tavoid\ttest\n")
    private fun names(film: TravelFilmData?) = film?.legs?.map { "${it.from.name}-${it.to.name}" }

    private val gdynia = stop(0, "Gdynia", "Poland", 54.52, 18.53)
    private val karlskrona = stop(1, "Karlskrona", "Sweden", 56.16, 15.59)

    @Test
    fun onlyCompletedAndDivertedJourneysOfTheYearQualify() {
        val history = plan(
            timed = listOf(flight("a", "KRK", "FRA", "2025-03-01T10:00:00"), flight("b", "FRA", "KRK", "2025-03-05T10:00:00", "PLANNED"),
                flight("c", "KRK", "LHR", "2024-12-31T23:30:00", utc = "2025-01-01T04:30:00Z"), flight("d", "KRK", "FRA", "2025-04-01T10:00:00", "CANCELLED")),
            dateOnly = listOf(DateOnlyFlightDto("e", originIata = "FRA", destinationIata = "LHR", departureDate = "2025-05-01")),
            trips = listOf(ferry("f", "2025-07-01", listOf(gdynia, karlskrona)), ferry("g", "2025-07-02", listOf(gdynia, karlskrona), status = "DRAFT"),
                ferry("h", "2025-07-03", listOf(gdynia, karlskrona), mode = "TRAIN")),
        )
        assertEquals(listOf("Kraków-Frankfurt", "Frankfurt-London", "Gdynia-Karlskrona"), names(history.films[2025]))
        assertEquals(listOf("Kraków-London"), names(history.films[2024]), "The local departure day decides the year.")
        assertEquals(setOf(2024, 2025), history.films.keys)
        assertFalse(history.films.getValue(2025).approximateOrder)
    }

    @Test
    fun drivesAndHelicopterRidesJoinTheYearWithoutBecomingFlights() {
        val track = listOf(point(1, 54.52, 18.53), point(2, 55.0, 17.0), point(3, 56.16, 15.59))
        val history = plan(
            timed = listOf(flight("a", "KRK", "FRA", "2025-03-01T10:00:00")),
            trips = listOf(
                ferry("c", "2025-07-01", listOf(gdynia, karlskrona, stop(2, "Rønne", "Denmark", 55.1, 14.7)), mode = "CAR"),
                ferry("h", "2025-07-05", listOf(gdynia, karlskrona), mode = "HELICOPTER"),
                ferry("r", "2025-07-06", listOf(gdynia, karlskrona), mode = "CAR", track = track, km = 512.0, method = RoadTripDistanceMethodology.GPS_TRACK),
                // One place is no leg, and an undated record without a leg is not worth a note.
                ferry("x", "2025-07-07", listOf(gdynia), mode = "CAR"), ferry("y", null, listOf(gdynia), mode = "HELICOPTER"), ferry("z", "2025-07-08", listOf(gdynia, karlskrona), mode = "BUS"),
            ),
        )
        val film = history.films.getValue(2025)
        assertEquals(listOf(TravelFilmKind.FLIGHT, TravelFilmKind.CAR, TravelFilmKind.CAR, TravelFilmKind.HELICOPTER, TravelFilmKind.CAR), film.legs.map { it.kind })
        assertEquals(0, history.undated)
        val stats = TravelFilmStats.of(film)
        assertEquals(listOf(1, 0, 3, 1), listOf(stats.flights, stats.ferries, stats.drives, stats.helicopters))
        assertEquals(film.legs.first().distanceKm, stats.air?.km, "A helicopter adds nothing to the kilometres of the flights.")
        assertTrue(film.estimatedCrossings)
        // The straight line says nothing about the length of a road, so it is measured or not shown at all.
        assertEquals(listOf(null, null, 512.0), film.legs.filter { it.kind == TravelFilmKind.CAR }.map { it.shownKm })
        assertNotNull(film.legs[3].shownKm)
        assertEquals(film, TravelFilmFile.decode(TravelFilmFile.encode("pl", film, TravelFilmOutput()))?.film)
    }

    @Test
    fun aMotorcycleRideOverABorderIsShownFromCloseAndNeverCounted() {
        val foz = stop(0, "Foz do Iguaçu", "Brazil", -25.547, -54.588)
        val este = stop(1, "Ciudad del Este", "Paraguay", -25.510, -54.611)
        val film = plan(trips = listOf(ferry("a", "2025-07-01", listOf(foz, este), mode = "MOTORCYCLE"),
            ferry("b", "2025-07-02", listOf(este.copy(ordinal = 0), foz.copy(ordinal = 1)), mode = "MOTORCYCLE"),
            ferry("c", "2025-07-03", listOf(gdynia, karlskrona), mode = "MOTORCYCLE"))).films.getValue(2025)
        assertEquals(listOf(TravelFilmKind.MOTORCYCLE), film.legs.map { it.kind }.distinct())
        assertEquals(listOf("Foz do Iguaçu-Ciudad del Este", "Ciudad del Este-Foz do Iguaçu", "Gdynia-Karlskrona"), names(film))
        assertEquals(listOf(true, true, false), film.legs.map { it.crossing }, "Only a short ride brings the camera down.")
        assertTrue(film.legs.all { it.shownKm == null && it.drawnCraft == null })
        val stats = TravelFilmStats.of(film)
        assertEquals(listOf(0, 0, 3, 0), listOf(stats.flights, stats.ferries, stats.drives, stats.helicopters))
        assertEquals(film, TravelFilmFile.decode(TravelFilmFile.encode("pl", film))?.film)
    }

    @Test
    fun theCraftFollowsTheRecordedTypeAndOtherwiseTheDistance() {
        fun drawn(kind: TravelFilmKind, km: Double?) = TravelFilmLeg(kind, at(0.0, 0.0), at(1.0, 1.0), km).drawnCraft
        assertEquals(listOf(TravelFilmCraft.LIGHT_AIRCRAFT, TravelFilmCraft.JET, TravelFilmCraft.WIDE_BODY, TravelFilmCraft.JET),
            listOf(46.0, 900.0, 9_000.0, null).map { drawn(TravelFilmKind.FLIGHT, it) })
        assertEquals(listOf(TravelFilmCraft.BOAT, TravelFilmCraft.CATAMARAN, TravelFilmCraft.SHIP, TravelFilmCraft.SHIP),
            listOf(7.0, 50.0, 300.0, null).map { drawn(TravelFilmKind.FERRY, it) })
        val known = TravelFilmPlanner.plan(listOf(flight("a", "KRK", "FRA", "2025-03-01T10:00:00")), emptyList(), emptyList(), airports, countries, airspace,
            craft = { TravelFilmCraft.TURBOPROP }).films.getValue(2025)
        assertEquals(TravelFilmCraft.TURBOPROP, known.legs.single().drawnCraft)
        assertEquals(known, TravelFilmFile.decode(TravelFilmFile.encode("pl", known))?.film)
        assertFailsWith<IllegalArgumentException> { TravelFilmFile.encode("pl", known.copy(legs = known.legs.map { it.copy(craft = TravelFilmCraft.BOAT) })) }
        val typed = known.copy(legs = known.legs.map { it.copy(aircraftType = "A388") })
        assertEquals("A388", TravelFilmFile.decode(TravelFilmFile.encode("pl", typed))?.film?.legs?.first()?.aircraftType)
        // Files saved before the types were kept still open.
        assertNull(assertNotNull(TravelFilmFile.decode(TravelFilmFile.encode("pl", typed).replace(",\"aircraftType\":\"A388\"", ""))).film.legs.first().aircraftType)
        assertFailsWith<IllegalArgumentException> { TravelFilmFile.encode("pl", known.copy(legs = known.legs.map { it.copy(aircraftType = "../x") })) }
    }

    @Test
    fun modelAndLegacyPictureTypeRemainCompatibleWithoutInventingAircraft() {
        val leg = TravelFilmLeg(TravelFilmKind.FLIGHT, at(0.0, 0.0), at(1.0, 1.0), 900.0)
        fun roundTrip(value: TravelFilmLeg) = assertNotNull(TravelFilmFile.decode(
            TravelFilmFile.encode("en", TravelFilmData(2026, listOf(value))))).film.legs.single()
        assertNull(roundTrip(leg).pictureAircraftType)
        val old = roundTrip(leg.copy(aircraftType = "A388"))
        assertEquals("A388", old.pictureAircraftType)
        assertNull(old.aircraft)
        val model = TravelFilmAircraft("A388", "emirates")
        assertEquals("A388", roundTrip(leg.copy(aircraft = model)).pictureAircraftType)
        assertEquals(model, roundTrip(leg.copy(aircraft = model, aircraftType = "A388")).aircraft)
        assertFailsWith<IllegalArgumentException> { roundTrip(leg.copy(aircraft = model, aircraftType = "B788")) }
        assertFailsWith<IllegalArgumentException> { roundTrip(leg.copy(kind = TravelFilmKind.FERRY, aircraft = model)) }
    }

    @Test
    fun repeatedRoutesStayAndOneRecordInTwoCachesIsOneJourney() {
        val film = plan(
            timed = listOf(flight("b", "KRK", "FRA", "2025-03-02T10:00:00"), flight("a", "KRK", "FRA", "2025-03-01T10:00:00"), flight("x", "KRK", "FRA", "2025-03-03T10:00:00")),
            dateOnly = listOf(DateOnlyFlightDto("a", originIata = "KRK", destinationIata = "FRA", departureDate = "2025-03-01"),
                DateOnlyFlightDto("x", originIata = "KRK", destinationIata = "LHR", departureDate = "2025-03-03")),
        ).films.getValue(2025)
        assertEquals(listOf("Kraków-Frankfurt", "Kraków-Frankfurt", "Kraków-null"), names(film), "Conflicting copies claim no destination.")
        assertNull(film.legs[2].distanceKm)
        assertEquals(3, TravelFilmStats.of(film).flights)
        assertEquals(1, film.incompleteLegs)
    }

    @Test
    fun missingTimesKeepAStableOrderAndSaySo() {
        val a = DateOnlyFlightDto("a", originIata = "KRK", destinationIata = "FRA", departureDate = "2025-03-01", createdAt = "2")
        val b = DateOnlyFlightDto("b", originIata = "FRA", destinationIata = "LHR", departureDate = "2025-03-01", createdAt = "1")
        val month = DateOnlyFlightDto("m", timePrecision = "MONTH", originIata = "LHR", destinationIata = "KRK", departureSpanStart = "2025-06-01", departureSpanEnd = "2025-06-30")
        val one = plan(dateOnly = listOf(a, b, month)).films.getValue(2025)
        assertEquals(one, plan(dateOnly = listOf(month, b, a)).films.getValue(2025))
        assertEquals(listOf("Frankfurt-London", "Kraków-Frankfurt", "London-Kraków"), names(one))
        assertTrue(one.approximateOrder)
        assertFalse(plan(dateOnly = listOf(a, month)).films.getValue(2025).approximateOrder, "Separate spans are a known order.")
        assertTrue(plan(timed = listOf(flight("t", "KRK", "FRA", "2025-06-10T10:00:00")), dateOnly = listOf(month)).films.getValue(2025).approximateOrder)
    }

    @Test
    fun missingDataIsReportedAndNeverInvented() {
        val history = plan(
            timed = listOf(flight("1", "KRK", "LHR", "2025-01-01T10:00:00", "DIVERTED"), flight("2", "KRK", "LHR", "2025-01-02T10:00:00", "DIVERTED", actual = "FRA"),
                flight("3", "NOP", "FRA", "2025-01-03T10:00:00"), flight("4", "DUP", "ZZZ", "2025-01-04T10:00:00"), flight("5", "KRK", "KRK", "2025-01-05T10:00:00"),
                flight("6", "KRK", "FRA", "soon")),
            trips = listOf(ferry("f", "2025-07-01", listOf(gdynia)), ferry("u", null, listOf(gdynia, karlskrona))),
        )
        val legs = history.films.getValue(2025).legs
        assertEquals(TravelFilmPoint.UNKNOWN, legs[0].to, "The scheduled destination was not reached.")
        assertEquals("Frankfurt", legs[1].to.name)
        assertEquals("NOP Airport", legs[2].from.name)
        assertEquals(listOf("DUP", "ZZZ"), listOf(legs[3].from.name, legs[3].to.name))
        assertNull(legs[3].from.coordinate, "An ambiguous code has no position.")
        assertNull(legs[4].distanceKm, "A return to the same airport is not +0 km.")
        assertEquals("Gdynia", legs[5].from.name)
        assertEquals(6, legs.size)
        assertEquals(2, history.undated)
        val stats = TravelFilmStats.of(history.films.getValue(2025))
        assertFalse(stats.routePlacesComplete)
        assertEquals(false, stats.air?.complete)
        assertNull(stats.sea)
        val unread = plan(timed = null, trips = null)
        assertFalse(unread.flightsAvailable)
        assertFalse(unread.ferriesAvailable)
    }

    @Test
    fun aFerryLineIsRecordedOnlyWhenPositionsWereRecorded() {
        val track = listOf(point(2, 56.1, 15.6), point(0, 54.5, 18.5), point(1, 55.4, 17.0))
        val film = plan(trips = listOf(
            ferry("a", "2025-07-01", listOf(gdynia, karlskrona), km = 300.0),
            ferry("b", "2025-07-02", listOf(gdynia, karlskrona), track = track, km = 341.5, method = RoadTripDistanceMethodology.GPS_TRACK),
            ferry("c", "2025-07-03", listOf(gdynia, karlskrona, stop(2, "Rønne", "Denmark", 55.1, 14.7)), track = track, km = 500.0, method = RoadTripDistanceMethodology.GPS_TRACK),
            ferry("d", "2025-07-04", emptyList(), track = track),
        )).films.getValue(2025)
        val (plain, recorded, first, second, bare) = film.legs
        assertTrue(plain.distanceEstimated && plain.track.isEmpty())
        assertEquals(258.0, plain.distanceKm ?: 0.0, 5.0)
        assertEquals(341.5, recorded.distanceKm)
        assertFalse(recorded.distanceEstimated)
        assertEquals(listOf(54.5, 55.4, 56.1), recorded.track.map { it.latitude })
        assertTrue(first.distanceEstimated && second.track.isEmpty() && second.to.name == "Rønne")
        assertNull(bare.from.name)
        assertNotNull(bare.from.coordinate)
        assertEquals(5, TravelFilmStats.of(film).ferries)
        assertTrue(film.estimatedCrossings)
        val long = plan(trips = listOf(ferry("l", "2025-07-01", listOf(gdynia, karlskrona), track = List(5_000) { point(it.toLong(), 50.0 + it / 1000.0, 10.0) })))
            .films.getValue(2025).legs.single().track
        assertEquals(TravelFilmFile.MAX_TRACK_POINTS, long.size)
        assertEquals(50.0 to 54.999, long.first().latitude to long.last().latitude)
    }

    @Test
    fun airportsAreRoutePlacesAndDistancesAreNotMixed() {
        val stats = TravelFilmStats.of(plan(
            timed = listOf(flight("a", "KRK", "LHR", "2025-01-01T10:00:00"), flight("b", "LGW", "KRK", "2025-01-02T10:00:00")),
            trips = listOf(ferry("f", "2025-07-01", listOf(gdynia, karlskrona))),
        ).films.getValue(2025))
        assertEquals(4, stats.routePlaces, "Kraków, London, Gdynia, Karlskrona")
        assertTrue(stats.routePlacesComplete)
        assertTrue(checkNotNull(stats.air).km > 2_500 && checkNotNull(stats.sea).km < 300)
    }

    private fun at(lat: Double, lon: Double, key: String = "POL") = TravelFilmPoint("P$lat", key, key, latitude = lat, longitude = lon)
    private fun leg(km: Double?, from: TravelFilmPoint = at(0.0, 0.0), to: TravelFilmPoint = at(0.0, 0.0)) = TravelFilmLeg(TravelFilmKind.FLIGHT, from, to, km)
    private fun film(vararg legs: TravelFilmLeg) = TravelFilmTimeline(TravelFilmData(2025, legs.toList()))

    @Test
    fun legLengthFollowsTheSpecification() {
        val timing = TravelFilmTiming()
        val expected = mapOf(600.0 to 550_000L, 4_000.0 to 550_000L, 10_000.0 to 550_000L, 14_000.0 to 700_000L, 20_000.0 to 850_000L, 0.0 to 550_000L, null to 550_000L)
        for ((km, micros) in expected) assertEquals(micros, timing.legMicros(leg(km)), "$km km")
    }

    @Test
    fun aFullYearFitsAMinuteAndShowsEveryLeg() {
        assertEquals(5_400_000, film().totalMicros)
        val usual = film(*Array(80) { leg(900.0) })
        assertEquals(1.0, usual.pace)
        assertEquals(5_400_000L + 80L * 550_000 + 79L * 120_000, usual.totalMicros)
        for (count in listOf(82, 100, 130, 400, 2_000)) {
            val film = film(*Array(count) { leg(if (it % 3 == 0) 18_000.0 else 900.0, from = if (it % 7 == 0) TravelFilmPoint("Nowhere") else at(0.0, 0.0)) })
            assertTrue(film.pace < 1)
            assertTrue(film.totalMicros in 59_900_000..60_000_000, "$count legs: ${film.totalMicros}")
            assertEquals(count, film.beats.size)
            assertTrue(film.beats.zipWithNext().all { (a, b) -> a.startMicros < a.endMicros && a.endMicros < b.startMicros })
            for (fps in listOf(30, 60)) assertTrue(film.frames(fps) <= TravelFilmOutput(fps = fps).profile.maxFrames)
            val named = film.beats.filter { it.named }
            assertTrue(named.all { it.labelEndMicros - it.labelStartMicros >= film.timing.labelReadableMicros })
            assertTrue(named.zipWithNext().all { (a, b) -> a.labelEndMicros < b.labelStartMicros })
            for (frame in 0 until film.totalFrames step 7) film.microsAt(frame).let { t -> assertEquals(named.firstOrNull { t >= it.labelStartMicros && t < it.labelEndMicros }, film.labelAt(t)) }
        }
        val hundred = film(*Array(100) { leg(900.0) })
        assertTrue(hundred.beats.all { it.named }, "A hundred legs can all be named.")
        assertEquals(hundred.microsAt(30, 30), hundred.microsAt(60, 60))
    }

    @Test
    fun flightsGoAroundClosedAirspaceLikeOnTheMaps() {
        fun one(from: String, to: String, on: String) = plan(timed = listOf(flight("a", from, to, "${on}T10:00:00"))).let { it.films.values.single().legs.single() }
        val detour = one("KRK", "TBS", "2025-03-01")
        val back = one("TBS", "KRK", "2025-03-01")
        assertTrue(detour.track.size > 2 && detour.hasRoute)
        assertEquals(detour.track, back.track.asReversed())
        assertEquals(detour.from.coordinate, detour.track.first().let { GeoCoordinate(it.latitude, it.longitude) })
        val closed = GeoCoordinate(47.5, 32.0)
        assertTrue(detour.track.all { FlightDistanceCalculator.greatCircleKm(GeoCoordinate(it.latitude, it.longitude), closed) > 498 })
        assertEquals(one("KRK", "TBS", "2021-03-01").copy(track = detour.track), detour, "The credited distance does not change.")
        assertTrue(one("KRK", "TBS", "2021-03-01").track.isEmpty())
        val withheld = one("KRK", "ODS", "2025-03-01")
        assertTrue(withheld.routeWithheld && withheld.hasPositions && withheld.incomplete && !withheld.hasRoute)
        val missing = TravelFilmPlanner.plan(listOf(flight("a", "KRK", "FRA", "2025-03-01T10:00:00")), emptyList(), emptyList(), airports, countries, null)
        assertFalse(missing.routesAvailable)
        assertTrue(missing.films.getValue(2025).legs.none { it.hasRoute })
    }

    @Test
    fun theCameraFliesOnlyAcrossARealOrUnknownGap() {
        val kmPerDegree = 6371.0088 * kotlin.math.PI / 180
        fun startAfter(from: TravelFilmPoint) = film(leg(500.0), leg(500.0, from = from)).beats.let { it[1].repositioned to it[1].startMicros - it[0].endMicros }
        assertEquals(false to 120_000L, startAfter(at(0.0, 199.99 / kmPerDegree)))
        assertEquals(true to 470_000L, startAfter(at(0.0, 200.01 / kmPerDegree)))
        assertEquals(true to 470_000L, startAfter(TravelFilmPoint("Nowhere")))
        // Exactly the limit is still continuous.
        val exact = travelFilmGreatCircleKm(at(0.0, 0.0), at(0.0, 1.7)) ?: 0.0
        val limit = TravelFilmTimeline(TravelFilmData(2025, listOf(leg(1.0), leg(1.0, from = at(0.0, 1.7)))), TravelFilmTiming(continuityKm = exact))
        assertFalse(limit.beats[1].repositioned)
    }

    @Test
    fun labelsAreReadableAndNeverMeet() {
        val film = film(leg(600.0), leg(20_000.0, to = at(1.0, 1.0, "DEU")), leg(null, from = TravelFilmPoint.UNKNOWN), leg(9_000.0), leg(100.0))
        for ((beat, next) in film.beats.zip(film.beats.drop(1) + null)) {
            assertEquals(150_000, beat.endMicros - beat.labelStartMicros)
            assertTrue(beat.labelEndMicros - beat.labelStartMicros >= film.timing.labelMinMicros, "leg ${beat.index}")
            if (next != null) assertTrue(beat.labelEndMicros < next.labelStartMicros)
        }
        assertEquals(listOf(true, false, true, false, false), film.beats.map { it.originLabelMicros != null })
        for (frame in 0 until film.totalFrames) {
            val t = film.microsAt(frame)
            val origins = film.beats.count { b -> b.originLabelMicros?.let { (from, until) -> t >= from && t < until } == true }
            assertTrue(origins + film.beats.count { t >= it.labelStartMicros && t < it.labelEndMicros } <= 1)
            assertTrue(film.beats.count { t >= it.labelStartMicros && t < it.labelEndMicros } <= 1)
            assertEquals(film.beats.firstOrNull { t >= it.labelStartMicros && t < it.labelEndMicros }, film.labelAt(t))
        }
    }

    @Test
    fun everyCountryIsNamedHoweverFullTheYearIs() {
        val pl = at(0.0, 0.0)
        val trip = listOf(leg(900.0, pl, at(5.0, 5.0, "HKG")), leg(48.0, at(5.0, 5.3, "CHN"), at(5.0, 5.6, "MAC")), leg(9000.0, at(5.0, 5.6, "MAC"), pl))
        for (others in listOf(0, 118, 390)) {
            val film = film(*(List(others) { leg(900.0) } + trip).toTypedArray())
            val shown = film.countries.map { it.point.countryKey }
            // China was reached by land, so only the start of the next leg can name it.
            assertEquals(listOf("HKG", "CHN", "MAC", "POL"), shown.takeLast(4), "$others other legs")
            assertTrue(film.countries.zipWithNext().all { (a, b) -> a.startMicros < a.endMicros && a.endMicros <= b.startMicros })
        }
    }

    @Test
    fun aFerryAndAHelicopterShareOnePaceAndTheCameraGetsTimeToReachThem() {
        val pl = at(0.0, 0.0)
        val film = film(leg(900.0, pl, pl), leg(40.0, pl, pl).copy(kind = TravelFilmKind.FERRY), leg(40.0, pl, pl).copy(kind = TravelFilmKind.HELICOPTER), leg(900.0, pl, pl))
        val times = film.beats.map { it.endMicros - it.startMicros }
        assertEquals(times[1], times[2])
        assertTrue(times[1] < times[0] * 2, "A crossing must not slow the film down.")
        val gaps = film.beats.zipWithNext { a, b -> b.startMicros - a.endMicros }
        assertEquals(listOf(film.timing.gapMicros + film.timing.approachMicros, film.timing.gapMicros, film.timing.gapMicros + film.timing.approachMicros), gaps)
    }

    @Test
    fun theSameCountryStaysWithoutBlinking() {
        val pl = at(0.0, 0.0)
        val de = at(0.5, 0.5, "DEU")
        val film = film(leg(1.0, pl, pl), leg(1.0, pl, de), leg(1.0, de, de), leg(1.0, de, TravelFilmPoint.UNKNOWN), leg(1.0, pl, pl))
        assertEquals(listOf("POL", "DEU", "POL"), film.countries.map { it.point.countryKey })
        assertEquals(film.globeMicros to film.beats[1].labelStartMicros, film.countries[0].let { it.startMicros to it.endMicros })
        assertEquals(film.beats[1].labelStartMicros to film.beats[3].labelStartMicros, film.countries[1].let { it.startMicros to it.endMicros })
        assertNull(film.countryAt(film.beats[3].labelStartMicros), "An unknown destination has no country.")
        assertEquals("DEU", film.countryAt(film.beats[2].endMicros)?.point?.countryKey)
        assertNull(film.countryAt(0))
        assertEquals(1f, film.fade(film.beats[2].endMicros, film.countries[1].startMicros, film.countries[1].endMicros))
    }

    @Test
    fun theFilmFileCarriesOnlyTheFilm() {
        val data = plan(timed = listOf(flight("secret-id", "KRK", "FRA", "2025-03-01T10:00:00"))).films.getValue(2025)
        val text = TravelFilmFile.encode("pl", data)
        for (hidden in listOf("secret-id", "XX1", "2025-03", "10:00")) assertFalse(hidden in text, hidden)
        assertEquals(TravelFilmFile(locale = "pl", film = data), TravelFilmFile.decode(text))
        assertNull(TravelFilmFile.decode(text.replace("\"locale\"", "\"token\":\"x\",\"locale\"")))
        assertNull(TravelFilmFile.decode(text.replace("50.08", "95.0")))
        assertNull(TravelFilmFile.decode(text.replace("travel-film.v1", "travel-film.v2")))
        assertNull(TravelFilmFile.decode("{"))
    }

    @Test
    fun theFilmHasItsOwnProfilesAndLeavesTheOthersAlone() {
        val profiles = TravelFilmQuality.entries.flatMap { quality -> listOf(30, 60).map { TravelFilmOutput(quality, it).profile } }
        assertEquals(listOf("1080x1920@30", "1080x1920@60", "1440x2560@30", "1440x2560@60", "2160x3840@30", "2160x3840@60"), profiles.map { "${it.width}x${it.height}@${it.fps}" })
        assertEquals(6, profiles.map { it.pinHash() }.distinct().size)
        assertTrue(profiles.all { it.silent && it.maxFrames == 60 * it.fps && it !in MotionOutputProfile.allNative })
        assertEquals("travel-film-1080p60-story-9-16", TravelFilmOutput().profile.id)
        assertEquals("native-4k60-story-9-16", MotionOutputProfile.native(MotionFormat.STORY_9_16).id)
        val text = TravelFilmFile.encode("pl", TravelFilmData(2025, listOf(leg(1.0))), TravelFilmOutput(TravelFilmQuality.QUAD_HD, 30, false))
        assertEquals(TravelFilmOutput(TravelFilmQuality.QUAD_HD, 30, false), TravelFilmFile.decode(text)?.output)
        assertNull(TravelFilmFile.decode(text.replace("\"fps\":30", "\"fps\":24")))
    }
}
