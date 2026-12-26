package io.tripventory.compose

import io.tripventory.shared.api.RoadTripCityStopDto
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.domain.TravelMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RoadTripNamesTest {
    private val en = UiStrings(UiLanguages.fromTag("en"))
    private val pl = UiStrings(UiLanguages.fromTag("pl"))

    private fun stop(city: String, ordinal: Int) = RoadTripCityStopDto(id = "s$ordinal", ordinal = ordinal, geoEntityId = "g$ordinal", cityName = city)

    private fun trip(
        title: String = "Stored", custom: Boolean = false, mode: String = "CAR", capture: String = "HISTORICAL_CITIES",
        stops: List<RoadTripCityStopDto> = emptyList(), startsOn: String? = null, endsOn: String? = null, startedAt: String? = null
    ) = RoadTripDto(
        id = "t", activityId = "a", title = title, captureMode = capture, status = "COMPLETED", startsOn = startsOn, endsOn = endsOn,
        startedAt = startedAt, rowVersion = 0, createdAt = "2026-03-04T10:00:00Z", cityStops = stops, travelMode = mode, customTitle = custom
    )

    @Test
    fun `a typed name wins over the calculated one`() {
        val named = trip(title = "Summer drive", custom = true, stops = listOf(stop("Paris", 0), stop("Lyon", 1)))
        assertEquals("Summer drive", roadTripDisplayName(named, en))
    }

    @Test
    fun `an unnamed city trip is named after its stops in the reader language`() {
        val unnamed = trip(title = "Stored canonical", stops = listOf(stop("Paryż", 0), stop("Lyon", 1)))
        assertEquals("Paryż → Lyon", roadTripDisplayName(unnamed, pl))
    }

    @Test
    fun `an unnamed GPS recording is named after its mode and day`() {
        val gps = trip(capture = "GPS_RECORDING", mode = "BICYCLE", startedAt = "2026-06-15T08:30:00Z")
        assertEquals("Bicycle · June 15, 2026", roadTripDisplayName(gps, en))
    }

    @Test
    fun `dates collapse to one day for a single day trip and stay empty without dates`() {
        assertEquals("October 10, 2026", roadTripDateLabel(trip(startsOn = "2026-10-10", endsOn = "2026-10-10"), en))
        assertEquals("July 1, 2026 – July 4, 2026", roadTripDateLabel(trip(startsOn = "2026-07-01", endsOn = "2026-07-04"), en))
        assertEquals("", roadTripDateLabel(trip(), en))
    }

    @Test
    fun `every mode has its own vector and accent`() {
        assertEquals(TravelMode.entries.size, TravelMode.entries.map { it.icon() }.toSet().size)
        assertEquals(TravelMode.entries.size, TravelMode.entries.map { it.accent() }.toSet().size)
    }

    @Test
    fun `a draft is savable only with complete dates and a complete pair of hours`() {
        assertTrue(isDraftSavable("", "", "", ""))
        assertTrue(isDraftSavable("2026-07-01", "2026-07-04", "", ""))
        assertTrue(isDraftSavable("2026-07-01", "2026-07-04", "09:00", "17:30"))
        assertTrue(isDraftSavable("2026-07-01", "", "", ""))
        assertTrue(isDraftSavable("", "2026-07-04", "", ""))
        assertTrue(isDraftSavable("2026-07-01", "", "09:00", ""))
        assertTrue(isDraftSavable("2026-07-01", "2026-07-04", "", "17:30"))
        assertFalse(isDraftSavable("2026-07-04", "2026-07-01", "", ""))
        assertFalse(isDraftSavable("2026-07-01", "2026-07-0", "", ""))
        assertFalse(isDraftSavable("2026-07-01", "", "", "17:30"))
        assertFalse(isDraftSavable("2026-07-01", "2026-07-04", "9:0", ""))
        assertFalse(isDraftSavable("", "", "09:00", "17:30"))
    }

    private fun place(name: String, lat: Double?, lon: Double?) =
        io.tripventory.shared.api.PlaceDto(geoEntityId = name, entityType = "CITY", name = name, lifecycleStatus = "ACTIVE", latitude = lat, longitude = lon)

    @Test
    fun `live distance sums straight-line legs and skips places without coordinates`() {
        val paris = place("Paris", 48.8566, 2.3522)
        val frankfurt = place("Frankfurt", 50.1109, 8.6821)
        val unknown = place("Unknown", null, null)
        val two = routeDistance(listOf(paris, frankfurt))
        assertEquals(1, two.measuredLegs)
        assertTrue(two.totalKm in 460.0..490.0, "Paris-Frankfurt is about 478 km, was ${two.totalKm}")
        val gap = routeDistance(listOf(paris, unknown, frankfurt))
        assertEquals(0, gap.measuredLegs)
        assertEquals(0.0, gap.totalKm)
        assertEquals(0.0, routeDistance(listOf(paris)).totalKm)
    }

    @Test
    fun `on foot is not offered because hiking covers it`() {
        assertFalse(TravelMode.WALKING in selectableTravelModes)
        assertTrue(TravelMode.HIKING in selectableTravelModes)
        assertTrue(TravelMode.UNKNOWN in selectableTravelModes)
        assertEquals(TravelMode.entries.filterNot { it == TravelMode.WALKING }, selectableTravelModes)
    }

    @Test
    fun `trips are grouped by year newest first with undated trips last`() {
        val groups = groupTripsByYear(listOf(
            trip(startsOn = "2025-03-01", endsOn = "2025-03-02"),
            trip(startsOn = "2026-07-01", endsOn = "2026-07-04").copy(id = "b"),
            trip().copy(id = "c"),
            trip(startsOn = "2026-09-10", endsOn = "2026-09-10").copy(id = "d")
        ))
        assertEquals(listOf("2026", "2025", null), groups.map { it.year })
        assertEquals(listOf("d", "b"), groups[0].trips.map { it.id })
    }

    private fun stopIn(city: String, country: String, ordinal: Int, transit: Boolean = false) =
        RoadTripCityStopDto(id = "s$ordinal$city", ordinal = ordinal, geoEntityId = "g$city", cityName = city, countryNames = listOf(country), transit = transit)

    @Test
    fun `a long route keeps its ends and counts the places between`() {
        assertEquals("Paris → Lyon", routeName(listOf("Paris", "Lyon")))
        assertEquals("Paris → Nice +2", routeName(listOf("Paris", "Lyon", "Aix", "Nice")))
        val unnamed = trip(stops = listOf(stop("Paris", 0), stop("Lyon", 1), stop("Nice", 2)))
        assertEquals("Paris → Nice +1", roadTripDisplayName(unnamed, en))
    }

    @Test
    fun `highlights pick the longest trip, the favourite mode and the best year`() {
        val a = trip(startsOn = "2025-01-01", endsOn = "2025-01-02", mode = "TRAIN", stops = listOf(stopIn("Paris", "France", 0))).copy(id = "a", distanceKm = 300.0)
        val b = trip(startsOn = "2026-01-01", endsOn = "2026-01-02", mode = "TRAIN", stops = listOf(stopIn("Berlin", "Germany", 0), stopIn("Prague", "Czechia", 1))).copy(id = "b", distanceKm = 900.0)
        val c = trip(startsOn = "2026-03-01", endsOn = "2026-03-02", mode = "CAR", stops = listOf(stopIn("Vienna", "Austria", 0))).copy(id = "c")
        val result = tripHighlights(listOf(a, b, c))
        assertEquals("b", result.longest?.id)
        assertEquals(TravelMode.TRAIN, result.favouriteMode)
        assertEquals(2, result.favouriteModeTrips)
        assertEquals("2026", result.bestYear)
        assertEquals(3, result.bestYearCountries)
        assertEquals(null, tripHighlights(emptyList()).favouriteMode)
    }

    @Test
    fun `the share summary lists name, dates, countries, distance and the places in order`() {
        val t = trip(mode = "FERRY", startsOn = "2026-07-01", endsOn = "2026-07-04", stops = listOf(stopIn("Paris", "France", 0), stopIn("Frankfurt", "Germany", 1)))
            .copy(distanceKm = 477.9, countriesVisited = listOf("France", "Germany"), countryFlags = listOf("F", "G"))
        val text = roadTripSummary(t, en)
        assertTrue(text.startsWith("Paris → Frankfurt\nFerry · July 1, 2026 – July 4, 2026\nF G France, Germany\n"), text)
        assertTrue("1. Paris (France)" in text && "2. Frankfurt (Germany)" in text)
        assertTrue(text.trimEnd().endsWith("Tripventory"))
    }

    @Test
    fun `a long GPS track is thinned but keeps both ends`() {
        val track = (0 until 5000).map { io.tripventory.shared.domain.GeoCoordinate(it / 100.0 % 80, it / 50.0 % 170) }
        val thin = io.tripventory.compose.map.thinTrack(track, 600)
        assertEquals(600, thin.size)
        assertEquals(track.first(), thin.first())
        assertEquals(track.last(), thin.last())
        assertEquals(track.take(10), io.tripventory.compose.map.thinTrack(track.take(10), 600))
    }

    @Test
    fun `clock values round trip through the time picker format`() {
        assertEquals(9 to 5, clockParts("09:05"))
        assertEquals(null, clockParts("25:00"))
        assertEquals(null, clockParts(""))
        assertEquals("07:30", formatClock(7, 30))
    }

    @Test
    fun `each country appears once and only first-time ones are starred`() {
        val trip = trip(stops = listOf(stop("Rome", 0), stop("Vatican", 1))).copy(countriesVisited = listOf("Italy", "Vatican City"), firstTimeCountries = listOf("Vatican City"))
        assertEquals(listOf("Italy" to false, "Vatican City" to true), tripCountryEntries(trip))
    }

    @Test
    fun `country display follows the route once without marking transit as a first visit`() {
        val route = listOf(
            stopIn("Basel", "Switzerland", 0), stopIn("Freiburg", "Germany", 1).copy(transit = true),
            stopIn("Strasbourg", "France", 2), stopIn("Zurich", "Switzerland", 3)
        )
        val trip = trip(stops = route).copy(
            countriesVisited = listOf("France", "Germany", "Switzerland", "France"),
            firstTimeCountries = listOf("France", "Germany")
        )
        assertEquals(listOf("Switzerland" to false, "Germany" to false, "France" to true), tripCountryEntries(trip))
        val realVisit = trip.copy(cityStops = route + stopIn("Munich", "Germany", 4))
        assertEquals(listOf("Switzerland" to false, "Germany" to true, "France" to true), tripCountryEntries(realVisit))
    }

    @Test
    fun `missing distances do not turn into zero and measured portions stay qualified`() {
        val missing = trip()
        val full = missing.copy(distanceKm = 0.0, distanceMethodology = io.tripventory.shared.api.RoadTripDistanceMethodology.HAVERSINE)
        val partial = missing.copy(distanceKm = 12.0, distanceMethodology = io.tripventory.shared.api.RoadTripDistanceMethodology.PARTIAL_HAVERSINE)
        assertEquals(null, listOf(missing).measuredTripDistanceKm())
        assertEquals(0.0, listOf(full).measuredTripDistanceKm())
        assertEquals(12.0, listOf(missing, full, partial).measuredTripDistanceKm())
        assertTrue(listOf(full, partial).any { it.hasIncompleteDistance() })
        assertEquals("12 km (part of the route)", roadTripDistanceLabel(12.0, partial.hasPartialDistance(), en, decimals = 0))
    }
}
