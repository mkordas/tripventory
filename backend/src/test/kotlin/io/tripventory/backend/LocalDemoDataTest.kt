package io.tripventory.backend

import io.tripventory.shared.domain.TravelMode
import io.tripventory.visits.domain.VisitDatePrecision
import io.tripventory.visits.domain.VisitDateRange
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocalDemoDataTest {
    private val today = LocalDate.of(2026, 12, 7)
    private val places = LocalDemoData.places()
    private val airports = places.filter { it.iata != null }.associateBy { it.iata!! } + mapOf(
        "KRK" to DemoPlace("Kraków", "PL", 50.0777, 19.7848, "KRK", "EPKK", null, "Europe/Warsaw", null, null),
        "FRA" to DemoPlace("Frankfurt", "DE", 50.0379, 8.5622, "FRA", "EDDF", null, "Europe/Berlin", null, null),
        "CDG" to DemoPlace("Paris", "FR", 49.0097, 2.5479, "CDG", "LFPG", null, "Europe/Paris", null, null)
    )

    @Test
    fun extraAirportsServeExistingCitiesWithUniqueCodes() {
        val extra = LocalDemoData.extraAirports()
        val cities = places.map { it.city to it.iso2 }.toSet()
        val existingCodes = places.mapNotNull { it.iata }.toSet()
        assertEquals(setOf("FMN", "LGW", "STN", "LTN", "LCY", "SEN", "BQH", "WMI", "CDG", "ORY", "BZG", "KTW", "WRO", "POZ", "SZZ", "LUZ", "DUB", "NAP", "MLA", "MUC", "EWR", "HND", "HER", "OPO", "EIN", "HAN", "RAK", "GCI", "JER", "FUK", "PUS", "AUH", "MCT", "KUT", "RIX", "YUL"), extra.map { it.iata }.toSet())
        extra.forEach {
            assertTrue(it.city to it.iso2 in cities || it.city.isNotBlank(), "${it.iata}: unknown city ${it.city}")
            assertTrue(it.iata !in existingCodes, "${it.iata} already exists in demo-places.tsv")
            assertTrue(Regex("[A-Z]{3}").matches(it.iata) && Regex("[A-Z]{4}").matches(it.icao), it.iata)
            ZoneId.of(it.timeZone)
        }
        assertEquals(extra.size, extra.map { it.iata }.toSet().size)
        assertEquals(false, extra.single { it.iata == "BQH" }.scheduledService)
    }

    @Test
    fun enplanementOnlyDemoAirportCarriesBoardingsButNoVerifiedTotal() {
        val fmn = LocalDemoData.extraAirports().single { it.iata == "FMN" }
        assertEquals(7643L, fmn.annualEnplanements)
        assertEquals(2025, fmn.enplanementsYear)
        assertNull(fmn.annualPassengers, "boardings must never be written as a passenger total")
        assertEquals(false, fmn.scheduledService)
        assertNull(LocalDemoData.extraAirports().single { it.iata == "BQH" }.annualEnplanements)
    }

    @Test
    fun airportReferencePointsAreCompleteAndIndependentOfCityCentres() {
        val codes = places.mapNotNull { it.iata }.toSet() + LocalDemoData.extraAirports().map { it.iata } + setOf("KRK", "FRA")
        val coordinates = LocalDemoData.airportCoordinates()
        assertEquals(codes, coordinates.keys)
        coordinates.forEach { (code, position) ->
            assertTrue(position.first in -90.0..90.0 && position.second in -180.0..180.0, code)
        }
        val london = airports.getValue("LHR")
        val (lat, lon) = LocalDemoData.airportPosition(london)
        assertTrue(LocalDemoData.distanceKm(lat, lon, 51.5082, -0.0762) in 26.0..28.0)
        assertTrue(LocalDemoData.distanceKm(lat, lon, london.latitude, london.longitude) > 20.0)
        val narita = airports.getValue("NRT")
        val (naritaLat, naritaLon) = LocalDemoData.airportPosition(narita)
        assertTrue(LocalDemoData.distanceKm(naritaLat, naritaLon, narita.latitude, narita.longitude) > 50.0)
    }

    @Test
    fun placesAreWellFormed() {
        assertTrue(places.size >= 60)
        assertEquals(places.size, places.map { it.city to it.iso2 }.toSet().size)
        places.filter { it.iata != null }.forEach {
            assertTrue(Regex("[A-Z]{3}").matches(it.iata!!), it.iata)
            assertTrue(Regex("[A-Z]{4}").matches(it.icao!!), it.icao)
            try {
                ZoneId.of(it.timeZone!!)
            } catch (error: Exception) {
                throw AssertionError("${it.iata}: ${error.message}")
            }
        }
        assertEquals(places.mapNotNull { it.iata }.size, places.mapNotNull { it.iata }.toSet().size)
    }

    @Test
    fun bothDemoProfilesIncludeSeveralFlownAircraftTypes() {
        for (flights in listOf(LocalDemoData.flights(), LocalDemoData.previewFlights())) {
            val types = flights.filter { it.departureDate(today) < today }.mapNotNull { it.aircraftType }.toSet()
            assertTrue(types.size >= 4)
            assertTrue(types.all { it.matches(Regex("[A-Z0-9]{3,4}")) })
        }
    }

    @Test
    fun flightsReferenceKnownAirportsAndNeverOverlapOrTeleport() {
        val flights = LocalDemoData.flights()
        assertTrue(flights.size >= 90)
        val legs = flights.map { f ->
            val from = airports[f.origin] ?: error("unknown ${f.origin}")
            val to = airports[f.destination] ?: error("unknown ${f.destination}")
            val dep = f.departureLocal(today).atZone(ZoneId.of(from.timeZone!!)).toInstant()
            Triple(f, dep, dep.plus(Duration.ofMinutes(LocalDemoData.blockMinutes(from, to))))
        }.sortedBy { it.second }
        legs.zipWithNext().forEach { (a, b) ->
            assertTrue(!b.second.isBefore(a.third), "${a.first.flightNumber} overlaps ${b.first.flightNumber}")
            // A traveller can only take off from where they last landed, unless a non-flight leg (not modelled) bridged the gap.
            if (Duration.between(a.third, b.second) < Duration.ofHours(24)) {
                assertEquals(a.first.destination, b.first.origin, "${a.first.flightNumber} -> ${b.first.flightNumber}")
            }
        }
    }

    @Test
    fun roadTripsUseKnownCitiesAndModesAndAvoidFlights() {
        val cities = places.map { it.city }.toSet() + setOf("Kraków", "Frankfurt", "Paris")
        val flightDays = LocalDemoData.flights().filter { !it.date.startsWith("+") }.map { it.departureDate(today) }.toSet()
        LocalDemoData.roadTrips().forEach { trip ->
            TravelMode.valueOf(trip.travelMode)
            assertTrue(trip.cities.all { it.city in cities }, trip.cities.toString())
            if (trip.startTime != null) assertTrue(trip.startsOn !in flightDays && trip.endsOn !in flightDays)
        }
    }

    @Test
    fun litePreviewHasTenNonOverlappingFlightsAndSmallRepresentativeHistory() {
        val flights = LocalDemoData.previewFlights()
        assertEquals(10, flights.size)
        assertEquals(2, flights.count { it.departureDate(today).isAfter(today) })
        assertEquals(2, flights.count { it.date.startsWith("-") })
        val intervals = flights.map { flight ->
            val from = airports.getValue(flight.origin)
            val to = airports.getValue(flight.destination)
            val departure = flight.departureLocal(today).atZone(ZoneId.of(from.timeZone!!)).toInstant()
            departure to departure.plus(Duration.ofMinutes(LocalDemoData.blockMinutes(from, to)))
        }.sortedBy { it.first }
        intervals.zipWithNext().forEach { (left, right) -> assertTrue(!right.first.isBefore(left.second)) }
        val visits = LocalDemoData.previewVisits()
        assertEquals(6, visits.size)
        assertEquals(setOf("UNKNOWN", "YEAR", "MONTH", "DATE_RANGE", "EXACT_DAY"), visits.map { it.precision }.toSet())
        visits.forEach { visit ->
            VisitDateRange.normalize(VisitDatePrecision.valueOf(visit.precision), visit.startsOn, visit.endsOn)
        }
        val trips = LocalDemoData.previewRoadTrips()
        assertEquals(2, trips.size)
        assertTrue(trips.any { trip -> trip.cities.any { it.transit } })
        assertTrue(trips.flatMap { it.cities }.all { stop -> stop.city == "Kraków" || places.any { it.city == stop.city } })
    }

    @Test
    fun visitsPointAtKnownPlaces() {
        val cities = places.map { it.city }.toSet() + setOf("Kraków")
        LocalDemoData.visits().forEach { v ->
            if (v.kind == 'K') assertTrue(v.key in cities, v.key) else assertTrue(Regex("[A-Z][A-Z_]+").matches(v.key), v.key)
        }
    }
}
