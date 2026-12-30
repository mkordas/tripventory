package io.tripventory.compose.wrapped

import io.tripventory.compose.wrapped.film.loadTravelFilms
import io.tripventory.compose.wrapped.film.loadAuthorizedTravelFilms
import io.tripventory.compose.wrapped.film.TravelFilmViewLifetime
import io.tripventory.shared.api.AchievementsDto
import io.tripventory.shared.api.AirportSnapshotDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.FlightCandidateDto
import io.tripventory.shared.api.FlightTimeDto
import io.tripventory.shared.api.RoadTripCityStopDto
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.domain.wrapped.TravelFilmCraft
import io.tripventory.shared.domain.wrapped.TravelFilmKind
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.store.MigratingStorage
import io.tripventory.shared.offline.airports.AirportCatalogSync
import io.tripventory.shared.offline.airports.AirportLocalStore
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.airports.AirportSnapshotFetch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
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
    fun theAircraftTypeOfAFlightChoosesItsSilhouette() = runTest {
        val studio = kotlin.test.assertNotNull(io.tripventory.compose.aircraft.AircraftStudio.open())
        fun travelFilmCraft(code: String?) = io.tripventory.compose.aircraft.AircraftFlights.craft(studio, code)
        val expected = mapOf("DHC6" to TravelFilmCraft.LIGHT_AIRCRAFT, "bn2p" to TravelFilmCraft.LIGHT_AIRCRAFT, "C172" to TravelFilmCraft.LIGHT_AIRCRAFT, "AT76" to TravelFilmCraft.TURBOPROP,
            "DH8D" to TravelFilmCraft.TURBOPROP, "A20N" to TravelFilmCraft.JET, "CRJ9" to TravelFilmCraft.JET, "B789" to TravelFilmCraft.WIDE_BODY, "A388" to TravelFilmCraft.WIDE_BODY)
        for ((code, craft) in expected) assertEquals(craft, travelFilmCraft(code), code)
        for (code in listOf(null, "", "ZZZZ")) assertNull(travelFilmCraft(code), "An unknown type leaves the choice to the distance.")
    }

    @Test
    fun onlyAuthorizedStudioLoaderCarriesPrivateFilms() = runTest {
        val cache = OfflineReadCache(MemoryStorage())
        cache.save(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()), timed)
        assertNull(loadWrappedInput(AchievementsDto(), cache, null).travelFilms)
        val films = loadAuthorizedTravelFilms(cache, null, cache.privateReadRevocations.value)?.visible(cache)
        assertEquals(setOf(2021, 2025), films?.films?.keys)
        assertFalse(films?.flightsAvailable ?: true, "Date-only flights were never read.")
        assertNull(loadWrappedInput(AchievementsDto(), cache, null, worldmark = WorldmarkPlaces()).travelFilms)
    }

    @Test
    fun aCatalogueThatArrivesLaterGivesTheFilmItsRoutes() = runTest {
        val cache = OfflineReadCache(MemoryStorage())
        cache.save(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()), timed)
        cache.save(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer()), dateOnly)
        val store = AirportLocalStore(MemoryStorage())
        val catalogue = AirportOfflineCatalogue(store, AirportCatalogSync({ AirportSnapshotFetch.Updated(AirportSnapshotDto("v1", airports)) }, store))
        val opened = loadAuthorizedTravelFilms(cache, catalogue, cache.privateReadRevocations.value)!!.visible(cache)!!
        assertTrue(opened.films.values.all { film -> film.legs.none { it.hasPositions } })
        catalogue.refresh()
        val later = loadAuthorizedTravelFilms(cache, catalogue, cache.privateReadRevocations.value)!!.visible(cache)!!
        assertEquals(opened.films.keys, later.films.keys)
        assertTrue(later.films.values.all { film -> film.legs.all { it.hasPositions } })
        assertTrue(later.films.getValue(2025).legs.first().track.size > 2, "The late film also goes around Ukraine")
    }

    @Test
    fun oldFilmCannotSurviveHistoryChangeOrCoalescedRegrantOrAccountChange() = runTest {
        val flightsKey = OfflineReadCache.KEY_FLIGHTS
        val cache = OfflineReadCache(MemoryStorage(), "owner")
        val serializer = ListSerializer(FlightActivityDto.serializer())
        cache.save(flightsKey, serializer, timed)
        val stamp = cache.privateReadRevocations.value
        val revision = cache.travelFilmHistoryRevision.value
        val opened = loadAuthorizedTravelFilms(cache, null, stamp, revision)!!
        assertEquals(setOf(2021, 2025), opened.visible(cache)?.films?.keys)
        cache.save(flightsKey, serializer, timed)
        assertEquals(revision, cache.travelFilmHistoryRevision.value)
        cache.save(flightsKey, serializer, listOf(timed.first()))
        assertNull(opened.visible(cache), "Deleted history cannot remain in playback or export.")
        assertNull(loadAuthorizedTravelFilms(cache, null, stamp, revision), "Superseded capture cannot start a load.")
        val current = loadAuthorizedTravelFilms(cache, null, stamp)!!
        assertEquals(setOf(2025), current.visible(cache)?.films?.keys)
        val deny = cache.beginPrivateRead(flightsKey)
        assertTrue(cache.resolvePrivateRead(flightsKey, deny, false, listOf(flightsKey)))
        assertNull(current.visible(cache))
        assertNull(loadAuthorizedTravelFilms(cache, null, cache.privateReadRevocations.value))
        assertTrue(cache.grantTimedFlightHistory(cache.beginPrivateRead(flightsKey), listOf(timed.last())))
        assertNull(current.visible(cache), "A rapid deny/regrant may be coalesced by Compose, but an epoch never is.")
        assertNull(loadAuthorizedTravelFilms(cache, null, stamp))
        val fresh = loadAuthorizedTravelFilms(cache, null, cache.privateReadRevocations.value)!!
        assertEquals(setOf(2021), fresh.visible(cache)?.films?.keys)
        assertNull(fresh.visible(OfflineReadCache(MemoryStorage(), "other")))
    }

    @Test
    fun pairOrLegacyRefusalAndRetiredOwnerNeverExposeAFormerFilm() = runTest {
        val cache = OfflineReadCache(MemoryStorage(), "owner")
        cache.save(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()), timed)
        val stamp = cache.privateReadRevocations.value
        var ownerCurrent = true
        val owner = TravelFilmViewLifetime { ownerCurrent }
        val opened = loadAuthorizedTravelFilms(cache, null, stamp, lifetime = owner)!!
        ownerCurrent = false
        assertNull(opened.visible(cache))
        ownerCurrent = true
        assertNull(opened.visible(cache), "An obsolete owner cannot be resurrected by a later login.")
        val nextOwner = TravelFilmViewLifetime { true }
        val next = loadAuthorizedTravelFilms(cache, null, stamp, lifetime = nextOwner)!!
        nextOwner.retire()
        assertNull(next.visible(cache), "Disposal closes queued native export callbacks.")

        val current = loadAuthorizedTravelFilms(cache, null, stamp)!!
        val legacy = OfflineReadCache.KEY_FLIGHT_BRIEFING_DENIED
        cache.save(legacy, Boolean.serializer(), true)
        assertNull(current.visible(cache))
        assertNull(loadAuthorizedTravelFilms(cache, null, stamp))
        cache.remove(legacy)
        assertNull(current.visible(cache), "Even a legacy-only denial/regrant invalidates the old film revision.")
        val permitted = loadAuthorizedTravelFilms(cache, null, stamp)!!
        val pair = OfflineReadCache.KEY_FLIGHT_BRIEFING_HISTORY_SCOPE
        assertTrue(cache.resolvePrivateRead(pair, cache.beginPrivateRead(pair), false))
        assertNull(permitted.visible(cache))
        assertNull(loadAuthorizedTravelFilms(cache, null, cache.privateReadRevocations.value))
    }

    @Test
    fun failedReplacementOfEitherSourceRetiresFilmUntilEachFreshSaveSucceeds() = runTest {
        val storage = MemoryStorage()
        val cache = OfflineReadCache(storage, "owner")
        val timedKey = OfflineReadCache.KEY_FLIGHTS
        val datesKey = OfflineReadCache.KEY_DATE_ONLY_FLIGHTS
        val timedSerializer = ListSerializer(FlightActivityDto.serializer())
        val datesSerializer = ListSerializer(DateOnlyFlightDto.serializer())
        cache.save(timedKey, timedSerializer, timed)
        cache.save(datesKey, datesSerializer, dateOnly)
        val stamp = cache.privateReadRevocations.value
        val previous = loadAuthorizedTravelFilms(cache, null, stamp)!!
        // Both actual store attempts fail; ChunkedLocalStore restores its old readable copy.
        storage.failWrites(timedKey)
        assertFalse(cache.save(timedKey, timedSerializer, emptyList()) == io.tripventory.shared.offline.store.LocalWriteResult.Stored)
        assertEquals(timed, cache.load(timedKey, timedSerializer))
        val coldTimedFailure = OfflineReadCache(storage, "owner")
        assertNull(loadAuthorizedTravelFilms(coldTimedFailure, null, coldTimedFailure.privateReadRevocations.value),
            "An old physical copy restored after a changed write is not proof of current authority.")
        assertNull(previous.visible(cache))
        assertNull(loadAuthorizedTravelFilms(cache, null, stamp))
        storage.failWrites(datesKey)
        assertFalse(cache.save(datesKey, datesSerializer, emptyList()) == io.tripventory.shared.offline.store.LocalWriteResult.Stored)
        assertEquals(dateOnly, cache.load(datesKey, datesSerializer))
        cache.save(timedKey, timedSerializer, emptyList())
        assertNull(loadAuthorizedTravelFilms(cache, null, stamp), "The failed date-only source remains blocked.")
        val coldDateFailure = OfflineReadCache(storage, "owner")
        assertNull(loadAuthorizedTravelFilms(coldDateFailure, null, coldDateFailure.privateReadRevocations.value))
        cache.save(datesKey, datesSerializer, emptyList())
        assertTrue(cache.travelFilmHistoryWritesCurrent)
        assertNull(previous.visible(cache))
        val fresh = loadAuthorizedTravelFilms(cache, null, stamp)!!.visible(cache)!!
        assertTrue(fresh.films.isEmpty())
        val coldRecovered = OfflineReadCache(storage, "owner")
        assertTrue(loadAuthorizedTravelFilms(coldRecovered, null, coldRecovered.privateReadRevocations.value)!!
            .visible(coldRecovered)!!.films.isEmpty())
    }

    @Test
    fun independentSettingsWitnessSurvivesPrimaryReplacementFailure() = runTest {
        val primary = MemoryStorage()
        val settings = MemoryStorage()
        val key = OfflineReadCache.KEY_FLIGHTS
        val serializer = ListSerializer(FlightActivityDto.serializer())
        val cache = OfflineReadCache(MigratingStorage(primary, settings), "owner")
        cache.save(key, serializer, timed)
        val stamp = cache.privateReadRevocations.value
        val previous = loadAuthorizedTravelFilms(cache, null, stamp)!!
        primary.failWrites(key)
        cache.save(key, serializer, emptyList())
        assertEquals(timed, cache.load(key, serializer))
        assertNull(previous.visible(cache))
        val cold = OfflineReadCache(MigratingStorage(primary, settings), "owner")
        assertNull(loadAuthorizedTravelFilms(cold, null, cold.privateReadRevocations.value))
        cold.save(key, serializer, emptyList())
        assertTrue(loadAuthorizedTravelFilms(cold, null, cold.privateReadRevocations.value)!!
            .visible(cold)!!.films.isEmpty())
        val recovered = OfflineReadCache(MigratingStorage(primary, settings), "owner")
        assertTrue(loadAuthorizedTravelFilms(recovered, null, recovered.privateReadRevocations.value)!!
            .visible(recovered)!!.films.isEmpty())
    }

    @Test
    fun failedWitnessRetiresOldBytesAndDoesNotClaimCurrentOfflineCopy() = runTest {
        val storage = MemoryStorage()
        val key = OfflineReadCache.KEY_FLIGHTS
        val serializer = ListSerializer(FlightActivityDto.serializer())
        val cache = OfflineReadCache(storage, "owner")
        cache.save(key, serializer, timed)
        val stamp = cache.privateReadRevocations.value
        val previous = loadAuthorizedTravelFilms(cache, null, stamp)!!
        storage.rejectWitness = true
        storage.failWrites(key)
        cache.save(key, serializer, emptyList())
        assertNull(previous.visible(cache))
        assertFalse(cache.travelFilmHistoryWritesCurrent)
        assertNull(cache.load(key, serializer), "The former payload was retired when the witness write failed.")
        val cold = OfflineReadCache(storage, "owner")
        assertNull(loadAuthorizedTravelFilms(cold, null, cold.privateReadRevocations.value))
    }

    private class MemoryStorage : OfflineCacheStorage {
        private var failedKey: String? = null
        private var remainingFailures = 0
        var rejectWitness = false
        fun failWrites(key: String) {
            failedKey = key
            remainingFailures = 2
        }
        private val entries = mutableMapOf<String, String>()
        override fun getStringOrNull(key: String) = entries[key]
        override fun putString(key: String, value: String) {
            if (rejectWitness && ".film-source-witness." in key) error("synthetic Settings write failure")
            if (remainingFailures > 0 && key.startsWith("tripventory.store.cache.owner.${failedKey}.g")) {
                remainingFailures--
                throw IllegalStateException("synthetic quota failure")
            }
            entries[key] = value
        }
        override fun remove(key: String) { entries.remove(key) }
    }
}
