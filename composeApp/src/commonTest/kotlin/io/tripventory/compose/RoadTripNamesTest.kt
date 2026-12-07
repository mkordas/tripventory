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
        assertFalse(isDraftSavable("2026-07-01", "", "", ""))
        assertFalse(isDraftSavable("2026-07-01", "2026-07-0", "", ""))
        assertFalse(isDraftSavable("2026-07-01", "2026-07-04", "09:00", ""))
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
        assertEquals(9, selectableTravelModes.size)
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
}
