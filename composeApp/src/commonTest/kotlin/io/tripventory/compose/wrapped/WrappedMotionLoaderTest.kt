package io.tripventory.compose.wrapped

import io.tripventory.shared.api.AchievementsDto
import io.tripventory.shared.api.AirportSnapshotDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.offline.airports.AirportCatalogSync
import io.tripventory.shared.offline.airports.AirportLocalStore
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.api.CountryCategoryProgressDto
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.FlightCandidateDto
import io.tripventory.shared.api.FlightTimeDto
import io.tripventory.shared.domain.motion.MotionFactValue
import io.tripventory.shared.domain.wrapped.WrappedInput
import io.tripventory.shared.domain.wrapped.WrappedMotionSnapshot
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WrappedMotionLoaderTest {
    @Test
    fun cachedProjectionUsesLocalDepartureYearAndSelectedCountryReplacements() = runTest {
        val cache = OfflineReadCache(MemoryStorage())
        val serializer = ListSerializer(FlightActivityDto.serializer())
        val departure = FlightTimeDto("2025-01-01T00:30:00", "Europe/Warsaw", "+01:00", "2024-12-31T23:30:00Z")
        val candidate = FlightCandidateDto("provider", "candidate", "XX123", null, null, "WAW", "LHR", departure, departure, null, "TEST")
        val completed = FlightActivityDto("flight-id", "COMPLETED", candidate, "")
        val achievements = AchievementsDto()

        assertEquals(MotionFactValue.Unknown, facts(loadWrappedInput(achievements, cache, null), 2025).first().value)
        cache.save(OfflineReadCache.KEY_FLIGHTS, serializer, emptyList())
        assertEquals(MotionFactValue.Count(0), facts(loadWrappedInput(achievements, cache, null), 2025).first().value)
        cache.save(OfflineReadCache.KEY_FLIGHTS, serializer, listOf(completed, completed.copy(id = "planned", status = "PLANNED")))
        cache.save(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer(), CountryProgressDto(
            visitedCount = 1,
            categoryProgress = listOf("UN", "UK_SPLIT").map { CountryCategoryProgressDto(it, "", "", 1, 1, true) },
            countries = listOf(
                CountryItemDto("uk", "United Kingdom", mapKey = "GB", categoryCodes = listOf("UN"),
                    visited = true, replacedByCategories = listOf("UK_SPLIT")),
                CountryItemDto("eng", "England", mapKey = "GB-ENG", categoryCodes = listOf("UK_SPLIT"), visited = true)
            )
        ))

        val input = loadWrappedInput(achievements, cache, null)
        assertEquals(MotionFactValue.Count(0), facts(input, 2024).first().value)
        assertEquals(MotionFactValue.Count(1), facts(input, 2025).first().value)
        assertEquals(MotionFactValue.Count(1, 1), facts(input, null)[2].value)
        assertTrue(WrappedMotionSnapshot.build(input, 2025, "en", "catalogue-2026.12").usesCachedReads)
    }

    @Test
    fun cachedAchievementsAreAccountPartitionedAndClearedOnReset() {
        val storage = MemoryStorage()
        val cache = OfflineReadCache(storage, namespace = "a")
        val other = OfflineReadCache(storage, namespace = "b")
        val dto = AchievementsDto(explorerRank = "TEST")
        cache.save(OfflineReadCache.KEY_WRAPPED_ACHIEVEMENTS, AchievementsDto.serializer(), dto)
        assertEquals(dto, cache.load(OfflineReadCache.KEY_WRAPPED_ACHIEVEMENTS, AchievementsDto.serializer()))
        assertEquals(null, other.load(OfflineReadCache.KEY_WRAPPED_ACHIEVEMENTS, AchievementsDto.serializer()))
        cache.clearAll()
        assertEquals(null, cache.load(OfflineReadCache.KEY_WRAPPED_ACHIEVEMENTS, AchievementsDto.serializer()))
    }

    private fun facts(input: WrappedInput, year: Int?) =
        WrappedMotionSnapshot.build(input, year, "en", "catalogue-2026.12").snapshot.facts

    @Test
    fun worldmarkUsesDistinctAirportIdentitiesFromTheVerifiedSnapshot() = runTest {
        val storage = MemoryStorage()
        val cache = OfflineReadCache(storage)
        val store = AirportLocalStore(storage)
        val catalogue = AirportOfflineCatalogue(store, AirportCatalogSync({ error("offline") }, store))
        val airport = AirportSnapshotEntryDto("a", "AAA", name = "Alpha", lifecycleStatus = "ACTIVE")
        assertTrue(store.save(AirportSnapshotDto("v1", listOf(airport, airport, airport.copy(geoEntityId = "b", iataCode = "BBB")))))
        cache.save(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()), emptyList())
        cache.save(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer()), emptyList())
        cache.save(OfflineReadCache.KEY_VISIT_TIMELINE, ListSerializer(VisitTimelineEntryDto.serializer()), emptyList())
        val ring = loadWrappedInput(AchievementsDto(), cache, catalogue, worldmark = WorldmarkPlaces()).worldmarkAirportRing!!
        assertEquals(2, ring.total)
        assertEquals(0f, ring.fraction)
        val diverted = DateOnlyFlightDto("test", "DIVERTED", originIata = "AAA", destinationIata = "ZZZ", actualDestinationIata = "BBB")
        cache.save(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer()), listOf(diverted))
        val places = WorldmarkPlaces()
        val updated = loadWrappedInput(AchievementsDto(), cache, catalogue, worldmark = places).worldmarkAirportRing!!
        assertEquals(1f, updated.fraction)
        assertEquals(setOf("a", "b"), places.airports.map { it.geoEntityId }.toSet())
    }

    private class MemoryStorage : OfflineCacheStorage {
        private val entries = mutableMapOf<String, String>()
        override fun getStringOrNull(key: String) = entries[key]
        override fun putString(key: String, value: String) { entries[key] = value }
        override fun remove(key: String) { entries.remove(key) }
    }
}
