package io.tripventory.compose.wrapped

import io.tripventory.compose.timeline.selectableActivities
import io.tripventory.shared.api.LogbookEntryDto
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.api.AchievementsDto
import io.tripventory.shared.api.AirportSnapshotDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.DateOnlyFlightDto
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
import io.tripventory.shared.domain.wrapped.WrappedRange
import io.tripventory.shared.domain.wrapped.WrappedSpan
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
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
        assertEquals(setOf("flight-id"), cache.journeyActivities().keys)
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

    @Test
    fun onlyDistinctDatedStudioActivitiesEnableJourneySelection() = runTest {
        val cache = OfflineReadCache(MemoryStorage())
        val day = "2025-03-08"
        val visit = VisitTimelineEntryDto("visit:1", "VISIT", "sight", "1", "Museum", day,
            precision = "EXACT_DAY", source = "MANUAL", confidence = "CONFIRMED", entityType = "ATTRACTION")
        val trip = RoadTripDto("trip-id", "trip", "Route", "HISTORICAL_CITIES", "COMPLETED", day, endsOn = day,
            rowVersion = 1, createdAt = day)
        val rows = listOf("sight", "sight", "city", "derived", "missing", "unknown").map {
            LogbookEntryDto(it, "VISIT", day, title = it)
        } + listOf("trip", "recording").map { LogbookEntryDto(it, "TRIP", day, endsOn = day, title = it) }
        assertTrue(rows.selectableActivities(cache.journeyActivities()).isEmpty())
        cache.save(OfflineReadCache.KEY_VISIT_TIMELINE, ListSerializer(VisitTimelineEntryDto.serializer()), listOf(
            visit, visit.copy(activityId = "city", entityType = "CITY"),
            visit.copy(activityId = "derived", source = "DERIVED_PROPAGATION"),
            visit.copy(activityId = "unknown", precision = "UNKNOWN")
        ))
        assertEquals(setOf("sight"), rows.selectableActivities(cache.journeyActivities()).keys)
        cache.save(OfflineReadCache.KEY_ROAD_TRIPS, ListSerializer(RoadTripDto.serializer()), listOf(
            trip, trip.copy(activityId = "recording", status = "RECORDING")
        ))
        val selected = rows.selectableActivities(cache.journeyActivities())
        assertEquals(setOf("sight", "trip"), selected.keys)
        val studio = loadWrappedInput(AchievementsDto(), cache, null)
        assertEquals(studio.trips.single().span, selected["trip"])
        assertEquals(2, studio.places.size) // Undated places remain in the lifetime deck.
        assertEquals(studio.places.mapNotNull { it.span }.single(), selected["sight"])
        assertTrue(listOf(rows.first().copy(occurredOn = "2025-03-09")).selectableActivities(cache.journeyActivities()).isEmpty())
    }

    @Test
    fun journeySelectionAndStudioUseTheSameCorrectedLocalFlightBounds() = runTest {
        val cache = OfflineReadCache(MemoryStorage())
        val departure = FlightTimeDto("2024-12-31T23:00", "Europe/Warsaw", "+01:00", "2024-12-31T22:00:00Z")
        val arrival = FlightTimeDto("2024-12-31T23:50", "Europe/London", "+00:00", "2024-12-31T23:50:00Z")
        val candidate = FlightCandidateDto("provider", "candidate", "XX123", null, null, "WAW", "LHR", departure, arrival, null, "TEST")
        val delayed = FlightActivityDto("delayed", "COMPLETED", candidate, "",
            actualArrival = arrival.copy(localDateTime = "2025-01-01T00:50", instantUtc = "2025-01-01T00:50:00Z"))
        val corrected = delayed.copy(id = "corrected",
            actualDeparture = departure.copy(localDateTime = "2025-01-01T00:10", instantUtc = "2024-12-31T23:10:00Z"))
        val broken = delayed.copy(id = "broken", actualArrival = arrival.copy(localDateTime = ""))
        cache.save(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()), listOf(delayed, corrected, broken))
        val selected = cache.journeyActivities()
        assertEquals(mapOf(
            "delayed" to WrappedSpan.of("2024-12-31", "2025-01-01"),
            "corrected" to WrappedSpan.of("2025-01-01"),
        ), selected)
        val day = requireNotNull(WrappedRange.parse("2025-01-01", "2025-01-01"))
        assertFalse(day.contains(selected["delayed"]))
        assertTrue(day.contains(selected["corrected"]))
        val studio = loadWrappedInput(AchievementsDto(), cache, null)
        assertEquals(listOf(selected["delayed"], selected["corrected"], null), studio.flights.map { it.span })
    }

    @Test
    fun incompleteTripsAndRangeVisitsStayOutOfJourneySelection() = runTest {
        val cache = OfflineReadCache(MemoryStorage())
        val day = "2025-03-08"
        val visit = VisitTimelineEntryDto("visit:1", "VISIT", "sight", "1", "Museum", day,
            precision = "DATE_RANGE", source = "MANUAL", confidence = "CONFIRMED", entityType = "ATTRACTION")
        val trip = RoadTripDto("trip-id", "trip", "Route", "HISTORICAL_CITIES", "COMPLETED", day,
            rowVersion = 1, createdAt = day)
        cache.save(OfflineReadCache.KEY_VISIT_TIMELINE, ListSerializer(VisitTimelineEntryDto.serializer()), listOf(visit))
        cache.save(OfflineReadCache.KEY_ROAD_TRIPS, ListSerializer(RoadTripDto.serializer()), listOf(trip))
        assertTrue(cache.journeyActivities().isEmpty())
        val studio = loadWrappedInput(AchievementsDto(), cache, null)
        assertNull(studio.trips.single().span)
        assertNull(studio.places.single().span)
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
