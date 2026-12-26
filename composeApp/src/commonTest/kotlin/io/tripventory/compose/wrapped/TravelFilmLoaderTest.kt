package io.tripventory.compose.wrapped

import io.tripventory.compose.wrapped.film.loadTravelFilms
import io.tripventory.shared.api.AchievementsDto
import io.tripventory.shared.api.AirportSnapshotDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.FlightCandidateDto
import io.tripventory.shared.api.FlightTimeDto
import io.tripventory.shared.api.RoadTripCityStopDto
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.domain.wrapped.TravelFilmKind
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportCatalogSync
import io.tripventory.shared.offline.airports.AirportLocalStore
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.airports.AirportSnapshotFetch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TravelFilmLoaderTest {
    private fun airport(code: String, city: String, country: String, lat: Double, lon: Double) =
        AirportSnapshotEntryDto(code, code, name = "$code Airport", cityName = city, countryName = country, latitude = lat, longitude = lon, lifecycleStatus = "ACTIVE")
    private val airports = listOf(airport("WAW", "Warsaw", "Poland", 52.17, 20.97), airport("TBS", "Tbilisi", "Georgia", 41.67, 44.95), airport("FRA", "Frankfurt", "Germany", 50.03, 8.57))
    private fun flight(id: String, from: String, to: String, day: String) = FlightTimeDto("${day}T10:00:00", "UTC", "+00:00", "${day}T10:00:00Z").let {
        FlightActivityDto(id, "COMPLETED", FlightCandidateDto("p", "c", "XX1", null, null, from, to, it, it, null, "TEST"), "")
    }
    private val timed = listOf(flight("a", "WAW", "TBS", "2025-03-01"), flight("b", "TBS", "WAW", "2021-03-01"))
    private val dateOnly = listOf(DateOnlyFlightDto("c", originIata = "WAW", destinationIata = "FRA", departureDate = "2025-05-01"))
    private val ferry = RoadTripDto("f", "f", "t", "MANUAL", "COMPLETED", startsOn = "2025-07-01", rowVersion = 1, createdAt = "", travelMode = "FERRY", cityStops = listOf(
        RoadTripCityStopDto("1", 0, "g1", "Gdynia", countryNames = listOf("Poland"), latitude = 54.52, longitude = 18.53),
        RoadTripCityStopDto("2", 1, "g2", "Karlskrona", countryNames = listOf("Sweden"), latitude = 56.16, longitude = 15.59),
    ))

    @Test
    fun cachedHistoryBecomesFilmsWithTheRoutesOfTheFlightMaps() = runTest {
        val cache = OfflineReadCache(MemoryStorage())
        assertFalse(loadTravelFilms(cache, timed, dateOnly, airports).ferriesAvailable)
        cache.save(OfflineReadCache.KEY_ROAD_TRIPS, ListSerializer(RoadTripDto.serializer()), listOf(ferry))
        val history = loadTravelFilms(cache, timed, dateOnly, airports)
        assertTrue(history.routesAvailable && history.flightsAvailable && history.ferriesAvailable)
        val film = history.films.getValue(2025)
        assertEquals(listOf("Tbilisi", "Frankfurt", "Karlskrona"), film.legs.map { it.to.name })
        assertEquals(listOf("GEO", "DEU", "SWE"), film.legs.map { it.to.countryKey })
        val detour = film.legs.first()
        assertTrue(detour.track.size > 2 && detour.track.none { it.latitude in 46.5..51.0 && it.longitude in 26.0..38.0 }, "Around Ukraine")
        assertTrue(history.films.getValue(2021).legs.single().track.isEmpty(), "The airspace was open in 2021.")
        // The film tells exactly the flights that the figures of the other Wrapped video count.
        val counts = completedVideoFlightCounts(timed, dateOnly).orEmpty()
        for ((year, count) in counts) assertEquals(count.toInt(), history.films.getValue(year).legs.count { it.kind == TravelFilmKind.FLIGHT })
    }

    @Test
    fun theStudioInputCarriesTheFilmsAndSmallCardsDoNot() = runTest {
        val cache = OfflineReadCache(MemoryStorage())
        cache.save(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()), timed)
        assertEquals(setOf(2021, 2025), loadWrappedInput(AchievementsDto(), cache, null).travelFilms?.films?.keys)
        assertFalse(loadWrappedInput(AchievementsDto(), cache, null).travelFilms?.flightsAvailable ?: true, "Date-only flights were never read.")
        assertNull(loadWrappedInput(AchievementsDto(), cache, null, worldmark = WorldmarkPlaces()).travelFilms)
    }

    @Test
    fun aCatalogueThatArrivesLaterGivesTheFilmItsRoutes() = runTest {
        val cache = OfflineReadCache(MemoryStorage())
        cache.save(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()), timed)
        cache.save(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer()), dateOnly)
        val store = AirportLocalStore(MemoryStorage())
        val catalogue = AirportOfflineCatalogue(store, AirportCatalogSync({ AirportSnapshotFetch.Updated(AirportSnapshotDto("v1", airports)) }, store))
        val opened = loadWrappedInput(AchievementsDto(), cache, catalogue).travelFilms!!
        assertTrue(opened.films.values.all { film -> film.legs.none { it.hasPositions } })
        catalogue.refresh()
        val later = loadTravelFilms(cache, catalogue)
        assertEquals(opened.films.keys, later.films.keys)
        assertTrue(later.films.values.all { film -> film.legs.all { it.hasPositions } })
        assertTrue(later.films.getValue(2025).legs.first().track.size > 2, "The late film also goes around Ukraine")
    }

    private class MemoryStorage : OfflineCacheStorage {
        private val entries = mutableMapOf<String, String>()
        override fun getStringOrNull(key: String) = entries[key]
        override fun putString(key: String, value: String) { entries[key] = value }
        override fun remove(key: String) { entries.remove(key) }
    }
}
