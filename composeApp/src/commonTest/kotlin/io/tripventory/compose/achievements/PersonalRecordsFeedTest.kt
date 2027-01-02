package io.tripventory.compose

import io.tripventory.shared.api.RarestFindsCacheDto
import io.tripventory.shared.api.RarestFindsDto
import androidx.compose.ui.focus.FocusRequester
import io.tripventory.shared.api.AchievementElevationExtremaDto
import io.tripventory.shared.api.AchievementElevationExtremeDto
import io.tripventory.shared.api.AchievementElevationSiteDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.CountryCategoryProgressDto
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.FlightCandidateDto
import io.tripventory.shared.api.FlightTimeDto
import io.tripventory.shared.api.RoadTripDistanceMethodology
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.records.Extreme
import io.tripventory.shared.domain.records.RecordDistanceBasis
import io.tripventory.shared.domain.records.PersonalRecords
import io.tripventory.shared.domain.records.RecordEntry
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.builtins.ListSerializer
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.compose.autovisit.MapSettings
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PersonalRecordsFeedTest {
    @Test
    fun `record projection is account-bound and only hides revoked dependencies`() = runTest {
        val cache = OfflineReadCache(MapSettings(), "records-account-a")
        val other = OfflineReadCache(MapSettings(), "records-account-b")
        val initial = cache.privateReadRevocations.value
        val record = RecordEntry("private")
        val data = PersonalRecords(
            airportExtremes = mapOf(Extreme.NORTH to record), placeExtremes = mapOf(Extreme.NORTH to record),
            observedElevations = mapOf(Extreme.HIGHEST to record), rarestCountry = record, rarestAirport = record,
            rarestPlace = record, rarestAircraft = record, longestFlight = record, shortestFlight = record,
            mostFlownRoute = record, mostFlownAircraft = record, mostFlownTail = record, mostFlownAirline = record,
            busiestMonth = record, busiestYear = record, longestTrip = record,
        )
        val projected = PersonalRecordProjection(cache, initial, emptyMap(), data, flightHistoryKnown = true)
        fun visible() = projected.visible(cache, cache.privateReadDenials.value, cache.privateReadRevocations.value)
        assertEquals(data, visible())
        assertNull(projected.visible(other, other.privateReadDenials.value, other.privateReadRevocations.value))
        val flights = OfflineReadCache.KEY_FLIGHTS
        assertTrue(cache.resolvePrivateRead(flights, cache.beginPrivateRead(flights), false, listOf(flights)))
        assertNull(visible()?.longestFlight)
        assertTrue(visible()?.airportExtremes.orEmpty().isEmpty())
        assertEquals(record, visible()?.longestTrip)
        assertEquals(record, visible()?.rarestPlace)
        val granted = cache.beginPrivateRead(flights)
        assertFalse(cache.resolvePrivateRead(flights, granted, true, listOf(flights)))
        assertTrue(cache.privateReadDenied(flights))
        assertTrue(cache.grantTimedFlightHistory(granted, emptyList()))
        assertFalse(cache.privateReadDenied(flights))
        assertNull(visible()?.longestFlight, "rapid regrant never resurrects the earlier retained projection")
        val timeline = OfflineReadCache.KEY_VISIT_TIMELINE
        assertTrue(cache.resolvePrivateRead(timeline, cache.beginPrivateRead(timeline), false, listOf(timeline)))
        assertTrue(visible()?.placeExtremes.orEmpty().isEmpty())
        assertTrue(visible()?.observedElevations.orEmpty().isEmpty())
        assertEquals(record, visible()?.longestTrip)
        cache.clearAll()
        assertNull(visible(), "same cache instance after erasure cannot expose an older result")
    }

    @Test
    fun `missing flight lane is not an empty all-time history`() = runTest {
        val cache = OfflineReadCache(MapSettings(), "records-known-history")
        val departure = FlightTimeDto("2024-06-01T08:00", "UTC", "+00:00", "2024-06-01T08:00:00Z")
        val arrival = FlightTimeDto("2024-06-01T10:00", "UTC", "+00:00", "2024-06-01T10:00:00Z")
        val timed = FlightActivityDto("timed", "COMPLETED",
            FlightCandidateDto("MANUAL", "c", "LH1", "LH", null, "KRK", "FRA",
                departure, arrival, null, "MANUAL"), "2024-06-01")
        val historical = DateOnlyFlightDto("historical", originIata = "KRK", destinationIata = "FRA",
            departureDate = "2024-06-02", carrierCode = "LH")
        val timedSerializer = ListSerializer(FlightActivityDto.serializer())
        val dateOnlySerializer = ListSerializer(DateOnlyFlightDto.serializer())
        fun visible(): PersonalRecords? {
            val history = readRecordFlightHistory(cache)
            val stamp = cache.privateReadRevocations.value
            val records = buildPersonalRecords(emptyList(), emptySet(), history.timed.orEmpty(), emptyList(), null,
                emptyList(), emptyList(), emptyList(), dateOnlyFlights = history.dateOnly.orEmpty())
            return PersonalRecordProjection(cache, stamp, emptyMap(), records, flightHistoryKnown = history.complete)
                .visible(cache, cache.privateReadDenials.value, cache.privateReadRevocations.value)
        }

        cache.save(OfflineReadCache.KEY_FLIGHTS, timedSerializer, listOf(timed))
        assertFalse(readRecordFlightHistory(cache).complete)
        assertNull(visible()?.mostFlownRoute)
        assertNull(visible()?.busiestMonth)
        cache.save(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, dateOnlySerializer, emptyList())
        assertTrue(readRecordFlightHistory(cache).complete)
        assertEquals(1.0, visible()?.mostFlownRoute?.value)
        assertEquals(1.0, visible()?.busiestYear?.value)

        cache.remove(OfflineReadCache.KEY_FLIGHTS)
        cache.save(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, dateOnlySerializer, listOf(historical))
        assertFalse(readRecordFlightHistory(cache).complete)
        assertNull(visible()?.mostFlownAirline)
        cache.save(OfflineReadCache.KEY_FLIGHTS, timedSerializer, emptyList())
        assertTrue(readRecordFlightHistory(cache).complete)
        assertEquals(1.0, visible()?.mostFlownAirline?.value)
        cache.save(OfflineReadCache.KEY_FLIGHTS, timedSerializer, listOf(timed))
        assertEquals(2.0, visible()?.mostFlownRoute?.value)
        assertEquals(2.0, visible()?.busiestMonth?.value)
    }

    @Test
    fun `legacy-only denial recovery refreshes identical local record sources`() = runTest {
        val cache = OfflineReadCache(MapSettings(), "records-legacy-refresh")
        val timed = ListSerializer(FlightActivityDto.serializer())
        val dates = ListSerializer(DateOnlyFlightDto.serializer())
        cache.save(OfflineReadCache.KEY_FLIGHTS, timed, emptyList())
        cache.save(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, dates, emptyList())
        val stamp = cache.privateReadRevocations.value
        setBriefingHistoryDenied(cache, true)
        val rows = emptyList<FlightActivityDto>()
        val pending = recordFlightRefreshKey(rows, historyKnown = true, pairAllowed = false)
        assertFalse(readRecordFlightHistory(cache).complete)
        setBriefingHistoryDenied(cache, false)
        assertEquals(stamp, cache.privateReadRevocations.value)
        assertTrue(readRecordFlightHistory(cache).complete)
        assertFalse(pending == recordFlightRefreshKey(rows, historyKnown = true, pairAllowed = true))
    }

    @Test
    fun `fleet and lifetime records require the fresh flight pair and never revive old aircraft`() = runTest {
        val cache = OfflineReadCache(MapSettings(), "records-flight-pair")
        val timedCodec = ListSerializer(FlightActivityDto.serializer())
        val dateCodec = ListSerializer(DateOnlyFlightDto.serializer())
        val dep = FlightTimeDto("2024-06-01T08:00", "UTC", "+00:00", "2024-06-01T08:00:00Z")
        val arr = FlightTimeDto("2024-06-01T10:00", "UTC", "+00:00", "2024-06-01T10:00:00Z")
        val timed = FlightActivityDto("same", "COMPLETED",
            FlightCandidateDto("MANUAL", "c", "LH1", "LH", null, "KRK", "FRA", dep, arr, "A320", "MANUAL"),
            "2024-06-01", actualAircraftRegistration = "D-OLD", rowVersion = 1)
        val historical = DateOnlyFlightDto("same", status = "CANCELLED", originIata = "KRK", destinationIata = "FRA",
            departureDate = "2024-06-01", rowVersion = 2)
        val record = RecordEntry("private airport")
        val data = io.tripventory.shared.domain.records.PersonalRecordsCalculator.compute(
            emptyList(), emptyList(), emptyList(), emptyList(),
        ).copy(airportExtremes = mapOf(Extreme.NORTH to record), longestFlight = record, longestTrip = record)
        fun projection(records: PersonalRecords = data) = PersonalRecordProjection(cache, cache.privateReadRevocations.value,
            emptyMap(), records, flightHistoryKnown = readRecordFlightHistory(cache).complete)
        fun visible(p: PersonalRecordProjection) = p.visible(cache, cache.privateReadDenials.value, cache.privateReadRevocations.value)
        cache.save(OfflineReadCache.KEY_FLIGHTS, timedCodec, listOf(timed))
        assertNull(fleetFlightFacts(readRecordFlightHistory(cache)), "Missing historical lane cannot prove fleet")
        cache.save(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, dateCodec, emptyList())
        assertEquals(listOf(io.tripventory.shared.flight.FlownAircraft("A320", "D-OLD")), fleetFlightFacts(readRecordFlightHistory(cache)))
        val old = projection()
        assertEquals(record, visible(old)?.longestFlight)
        val pair = OfflineReadCache.KEY_FLIGHT_BRIEFING_HISTORY_SCOPE
        assertTrue(cache.resolvePrivateRead(pair, cache.beginPrivateRead(pair), false, listOf(OfflineReadCache.KEY_FLIGHT_BRIEFINGS)))
        assertNull(fleetFlightFacts(readRecordFlightHistory(cache)))
        assertNull(visible(old)?.longestFlight)
        assertTrue(visible(old)?.airportExtremes.orEmpty().isEmpty())
        assertEquals(record, visible(old)?.longestTrip)
        val airport = AirportSnapshotEntryDto("airport", "KRK", name = "Krakow", lifecycleStatus = "ACTIVE",
            annualPassengers = 100_000, rarityTier = "RARE")
        val positiveOnly = buildOverviewAirportProjection(listOf(airport), setOf(airport.geoEntityId),
            historyKnown = true, recordsAuthorized = false)
        assertEquals(1, positiveOnly.sets.single().done)
        assertNull(positiveOnly.rarest)
        assertTrue(positiveOnly.recordVisited.isEmpty())
        val pairAttempt = cache.beginPrivateRead(pair)
        val timedAttempt = cache.beginPrivateRead(OfflineReadCache.KEY_FLIGHTS)
        val dateAttempt = cache.beginPrivateRead(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS)
        val newFlight = timed.copy(id = "fresh", flight = timed.flight.copy(aircraftTypeCode = "A321"), actualAircraftRegistration = "D-NEW")
        val freshTimed = listOf(timed, newFlight)
        assertTrue(cache.grantTimedFlightHistory(timedAttempt, freshTimed))
        assertTrue(cache.grantDateOnlyFlightHistory(dateAttempt, listOf(historical)))
        assertNull(fleetFlightFacts(readRecordFlightHistory(cache)), "Direct grants do not authorize the pair")
        assertNull(visible(old)?.longestFlight)
        assertTrue(cache.grantFlightBriefingHistory(pairAttempt, timedAttempt, dateAttempt, freshTimed, listOf(historical)))
        assertEquals(listOf(io.tripventory.shared.flight.FlownAircraft("A321", "D-NEW")),
            fleetFlightFacts(readRecordFlightHistory(cache)), "Newer cancellation removes previous timed aircraft")
        assertEquals(emptyList<io.tripventory.shared.flight.FlownAircraft>(), fleetFlightFacts(RecordFlightHistory(listOf(timed), listOf(historical.copy(status = "COMPLETED")))),
            "A newer historical correction cannot borrow old timed aircraft metadata")
        assertEquals(listOf(io.tripventory.shared.flight.FlownAircraft("A320", "D-OLD")),
            fleetFlightFacts(RecordFlightHistory(listOf(timed.copy(rowVersion = 3)), listOf(historical))))
        assertNull(visible(old)?.longestFlight, "Pair regrant never resurrects the old projection")
        assertTrue(visible(old)?.airportExtremes.orEmpty().isEmpty())
        assertNull(positiveOnly.rarest, "No retained winner computed under denial can reappear when the marker clears")
        assertTrue(positiveOnly.recordVisited.isEmpty())
        assertEquals(airport, buildOverviewAirportProjection(listOf(airport), setOf(airport.geoEntityId),
            historyKnown = true, recordsAuthorized = true).rarest)
        val freshHistory = readRecordFlightHistory(cache)
        val freshData = buildPersonalRecords(emptyList(), emptySet(), freshHistory.timed.orEmpty(), emptyList(), null,
            emptyList(), emptyList(), emptyList(), dateOnlyFlights = freshHistory.dateOnly.orEmpty())
        assertEquals("A321", visible(projection(freshData))?.mostFlownAircraft?.label)
        assertNull(visible(projection(freshData))?.longestFlight)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `overlapping denied record source cannot be republished by a stale success`() = runTest {
        val cache = OfflineReadCache(MapSettings(), "record-race-account")
        val key = OfflineReadCache.KEY_RAREST_FINDS
        val serializer = RarestFindsCacheDto.serializer()
        fun snapshot(day: Int) = RarestFindsCacheDto("en", "2026-01-0${day}T00:00:00Z", RarestFindsDto(emptyList()))
        cache.save(key, serializer, snapshot(1))
        val old = CompletableDeferred<RarestFindsCacheDto>()
        val pending = async { readRecordPrivateSource(cache, key, serializer, snapshot(1)) { old.await() } }
        runCurrent()
        val denied = readRecordPrivateSource(cache, key, serializer, snapshot(1)) {
            throw ApiCallException(403, "denied")
        }
        assertNull(denied.value)
        assertTrue(cache.privateReadDenied(key))
        old.complete(snapshot(2))
        assertNull(pending.await().value)
        assertNull(cache.load(key, serializer))
        // An ordinary successful read must not undo the durable denial.
        assertNull(readRecordPrivateSource(cache, key, serializer, null) { snapshot(3) }.value)
        assertTrue(cache.privateReadDenied(key))
        val restored = readRecordPrivateSource(cache, key, serializer, null, grantFresh = cache::grantRarestFinds) {
            snapshot(4)
        }
        assertEquals(snapshot(4), restored.value)
        assertFalse(cache.privateReadDenied(key))
        assertEquals(cache.privateReadRevocations.value, restored.freshRevocation)
        assertEquals(snapshot(4), cache.load(key, serializer))
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `received elevation refusal survives cancellation only for its current owner and attempt`() = runTest {
        val key = OfflineReadCache.KEY_OBSERVED_ELEVATIONS
        val serializer = AchievementElevationExtremaDto.serializer()
        val old = AchievementElevationExtremaDto(highest = AchievementElevationExtremeDto(1900, 1,
            listOf(AchievementElevationSiteDto("old", "Old"))))
        val fresh = AchievementElevationExtremaDto(highest = AchievementElevationExtremeDto(0, 1,
            listOf(AchievementElevationSiteDto("fresh", "Fresh"))))
        for (supersede in listOf("none", "attempt", "account")) {
            val storage = MapSettings()
            val namespace = "observed-refusal-$supersede"
            val cache = OfflineReadCache(storage, namespace)
            val timelineKey = OfflineReadCache.KEY_VISIT_TIMELINE
            val timelineSerializer = ListSerializer(VisitTimelineEntryDto.serializer())
            cache.save(key, serializer, old)
            cache.save(timelineKey, timelineSerializer, emptyList())
            val reply = CompletableDeferred<Unit>()
            val entered = CompletableDeferred<Unit>()
            val pending = async {
                readRecordPrivateSource(cache, key, serializer, old, grantFresh = cache::grantObservedElevations) {
                    entered.complete(Unit)
                    reply.await()
                    // Model a received HTTP refusal concurrent with retiring the
                    // composition's child; the response itself is not a cancellation.
                    currentCoroutineContext().cancel()
                    throw ApiCallException(403, "denied")
                }
            }
            runCurrent()
            assertTrue(entered.isCompleted)
            when (supersede) {
                "attempt" -> assertTrue(cache.grantObservedElevations(cache.beginPrivateRead(key), fresh))
                "account" -> {
                    cache.clearAll()
                    assertTrue(cache.grantObservedElevations(cache.beginPrivateRead(key), fresh))
                }
            }
            reply.complete(Unit)
            pending.join()
            assertTrue(pending.isCancelled)
            val restarted = OfflineReadCache(storage, namespace)
            if (supersede == "none") {
                assertTrue(cache.privateReadDenied(key))
                assertTrue(restarted.privateReadDenied(key))
                assertNull(cache.load(key, serializer))
                assertNull(restarted.load(key, serializer))
                assertEquals(emptyList(), restarted.load(timelineKey, timelineSerializer))
            } else {
                assertFalse(cache.privateReadDenied(key))
                assertFalse(restarted.privateReadDenied(key))
                assertEquals(fresh, cache.load(key, serializer))
                assertEquals(fresh, restarted.load(key, serializer))
            }
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `same-subject relogin retires held record success and refusal without poisoning fresh reads`() = runTest {
        val key = OfflineReadCache.KEY_TOP_SIGHTS
        val serializer = ListSerializer(SightCatalogItemDto.serializer())
        val old = listOf(SightCatalogItemDto(catalogEntryId = "c1", geoEntityId = "old", rank = 1,
            categoryCode = "PEAK", name = "Old sight", visited = true, latitude = 46.0, longitude = 8.0))
        val fresh = listOf(old.single().copy(geoEntityId = "fresh", name = "Fresh sight", visited = false))
        for (refused in listOf(false, true)) {
            val storage = MapSettings()
            val cache = OfflineReadCache(storage, "same-subject-record-$refused")
            val retired = GoogleLoginGeneration("same-owner")
            var current = retired
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val pending = async {
                readRecordPrivateSource(cache, key, serializer, null,
                    grantFresh = { attempt, value -> cache.grantTopSights(attempt, value) { current === retired } },
                    ownerCurrent = { current === retired }) {
                    entered.complete(Unit)
                    release.await()
                    if (refused) throw ApiCallException(403, "denied")
                    old
                }
            }
            entered.await()
            current = GoogleLoginGeneration(retired.subject)
            // No new cache or attempt: the old login alone must retire the result.
            release.complete(Unit)
            assertNull(pending.await().value)
            assertFalse(cache.privateReadDenied(key))
            assertNull(cache.load(key, serializer))
            val newLogin = current
            val allowed = readRecordPrivateSource(cache, key, serializer, null,
                grantFresh = { attempt, value -> cache.grantTopSights(attempt, value) { current === newLogin } },
                ownerCurrent = { current === newLogin }) { fresh }
            assertEquals(fresh, allowed.value)
            assertEquals(fresh, OfflineReadCache(storage, "same-subject-record-$refused").load(key, serializer))
        }
    }

    @Test
    fun `received top sights refusal survives cancellation only for its current owner and attempt`() = runTest {
        val key = OfflineReadCache.KEY_TOP_SIGHTS
        val serializer = ListSerializer(SightCatalogItemDto.serializer())
        val old = listOf(SightCatalogItemDto(catalogEntryId = "c1", geoEntityId = "old", rank = 1,
            categoryCode = "PEAK", name = "Old sight", visited = true, latitude = 46.0, longitude = 8.0))
        val fresh = listOf(old.single().copy(geoEntityId = "fresh", name = "Fresh sight", visited = false))
        for (supersede in listOf("none", "attempt", "account")) {
            val storage = MapSettings()
            val namespace = "top-sights-refusal-$supersede"
            val cache = OfflineReadCache(storage, namespace)
            val timelineKey = OfflineReadCache.KEY_VISIT_TIMELINE
            val timelineSerializer = ListSerializer(VisitTimelineEntryDto.serializer())
            val payloadPrefix = "tripventory.store.cache.$namespace.$key."
            val legacyKey = "tripventory.cache.$namespace.$key"
            fun payloadKeys() = storage.keys.filter { it.startsWith(payloadPrefix) || it == legacyKey }
            assertTrue(cache.grantTopSights(cache.beginPrivateRead(key), old))
            cache.save(timelineKey, timelineSerializer, emptyList())
            assertEquals(old, cache.load(key, serializer))
            assertTrue(payloadKeys().isNotEmpty())
            val reply = CompletableDeferred<Unit>()
            val entered = CompletableDeferred<Unit>()
            val pending = async {
                readRecordPrivateSource(cache, key, serializer, old, grantFresh = cache::grantTopSights) {
                    entered.complete(Unit)
                    reply.await()
                    // A real authoritative refusal can arrive as the old composition retires.
                    currentCoroutineContext().cancel()
                    throw ApiCallException(403, "denied")
                }
            }
            runCurrent()
            assertTrue(entered.isCompleted)
            when (supersede) {
                "attempt" -> assertTrue(cache.grantTopSights(cache.beginPrivateRead(key), fresh))
                "account" -> {
                    cache.clearAll()
                    assertTrue(cache.grantTopSights(cache.beginPrivateRead(key), fresh))
                }
            }
            reply.complete(Unit)
            pending.join()
            assertTrue(pending.isCancelled)
            val restarted = OfflineReadCache(storage, namespace)
            if (supersede == "none") {
                assertTrue(cache.privateReadDenied(key))
                assertTrue(restarted.privateReadDenied(key))
                assertNull(cache.load(key, serializer))
                assertNull(restarted.load(key, serializer))
                assertTrue(payloadKeys().isEmpty(), "Denied top sights' physical payload must be removed")
                assertEquals(emptyList(), restarted.load(timelineKey, timelineSerializer))
                // Only a subsequent fresh typed response can authorize this scope again.
                val recovered = readRecordPrivateSource(restarted, key, serializer, null,
                    grantFresh = restarted::grantTopSights) { fresh }
                assertEquals(fresh, recovered.value)
                assertFalse(restarted.privateReadDenied(key))
                val recoveredCold = OfflineReadCache(storage, namespace)
                assertFalse(recoveredCold.privateReadDenied(key))
                assertEquals(fresh, recoveredCold.load(key, serializer))
            } else {
                assertFalse(cache.privateReadDenied(key))
                assertFalse(restarted.privateReadDenied(key))
                assertEquals(fresh, cache.load(key, serializer))
                assertEquals(fresh, restarted.load(key, serializer))
            }
        }
    }

    @Test
    fun `automatic record timeline never retries durable refusal`() = runTest {
        val storage = MapSettings()
        val cache = OfflineReadCache(storage, "records-timeline-denied")
        val key = OfflineReadCache.KEY_VISIT_TIMELINE
        val serializer = ListSerializer(VisitTimelineEntryDto.serializer())
        var calls = 0
        val refusal = readRecordPrivateSource(cache, key, serializer, emptyList(), grantFresh = cache::grantVisitTimeline) {
            calls++
            throw ApiCallException(403, "denied")
        }
        assertNull(refusal.value)
        val restarted = OfflineReadCache(storage, "records-timeline-denied")
        assertTrue(restarted.privateReadDenied(key))
        val repeated = readRecordPrivateSource(restarted, key, serializer, emptyList(), grantFresh = restarted::grantVisitTimeline) {
            calls++
            emptyList()
        }
        assertNull(repeated.value)
        assertEquals(1, calls)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `late record read after account reset cannot repopulate old or new account`() = runTest {
        val storage = MapSettings()
        val oldCache = OfflineReadCache(storage, "record-old-account")
        val newCache = OfflineReadCache(storage, "record-new-account")
        val key = OfflineReadCache.KEY_VISIT_TIMELINE
        val serializer = String.serializer()
        val oldReply = CompletableDeferred<String>()
        val initialEpoch = oldCache.privateReadRevocations.value.accountEpoch
        val old = async { readRecordPrivateSource(oldCache, key, serializer, null) { oldReply.await() } }
        runCurrent()
        oldCache.clearAll()
        assertEquals("new account visit", readRecordPrivateSource(newCache, key, serializer, null) { "new account visit" }.value)
        oldReply.complete("old account visit")
        assertNull(old.await().value)
        var subsequentRead = false
        val blocked = readRecordPrivateSource(oldCache, key, serializer, null, expectedAccountEpoch = initialEpoch) {
            subsequentRead = true
            "old loader's next source"
        }
        assertNull(blocked.value)
        assertFalse(subsequentRead)
        assertNull(oldCache.load(key, serializer))
        assertEquals("new account visit", newCache.load(key, serializer))
    }

    @Test
    fun `Overview balances records across complete rows`() {
        assertEquals(listOf(4, 4, 4, 4), overviewRowSizes(16, 5))
        assertEquals(listOf(5, 4, 4, 4), overviewRowSizes(17, 5))
        for (columns in 1..5) for (count in 0..40) {
            val rows = overviewRowSizes(count, columns)
            assertEquals(count, rows.sum())
            assertTrue(rows.all { it in 1..columns })
        }
    }

    @Test
    fun `overview adds only missing lifetime records and keeps the specific month and year`() {
        val tags = listOf("longest-flight", "shortest-flight", "airline", "route", "rarest-airport",
            "rarest-country", "busiest-month", "busiest-year", "aircraft", "tail")
        val tiles = tags.map { RecordTileData(it, it, it) }
        val shown = setOf("overview-stat-longest", "overview-stat-shortest", "overview-stat-top-airline",
            "overview-stat-top-route", "overview-stat-rarest-airport", "overview-stat-rarest", "overview-stat-busiest-month")
        assertEquals(tags.drop(6), additionalRecords(tiles, shown).map { it.tag })
        assertEquals(tiles, additionalRecords(tiles, emptySet()))
        val oneFlight = shown.toList() - "overview-stat-shortest"
        assertEquals(shown, coveredLifetimeStats(oneFlight, lifetime = true, tied = true))
        assertEquals(setOf("overview-stat-rarest-airport"), coveredLifetimeStats(oneFlight, lifetime = false, tied = true))
    }

    @Test
    fun `rarest airport tile carries All time label outside lifetime view`() {
        val en = UiStrings(UiLanguages.fromTag("en"))
        assertNull(rarestAirportCaption(en, isVaulted = false, lifetime = true))
        assertEquals("All time", rarestAirportCaption(en, isVaulted = false, lifetime = false))
        val vaulted = en.text(UiTextAviation.AIRPORT_RARITY_VAULTED)
        assertEquals(vaulted, rarestAirportCaption(en, isVaulted = true, lifetime = true))
        assertEquals("$vaulted · All time", rarestAirportCaption(en, isVaulted = true, lifetime = false))
    }

    @Test
    fun `record focus requesters survive hydration and reordering without exposing removed actions`() {
        val cache = mutableMapOf<String, FocusRequester>()
        val initial = recordFocusRequesters(listOf("airport-north", "airport-south"), cache)
        val expanded = recordFocusRequesters(listOf("airport-north", "place-north", "airport-south", "observed-highest"), cache)
        assertSame(initial["airport-north"], expanded["airport-north"])
        assertSame(initial["airport-south"], expanded["airport-south"])
        assertEquals(listOf("airport-north", "place-north", "airport-south", "observed-highest"), expanded.keys.toList())
        val reduced = recordFocusRequesters(listOf("observed-highest", "airport-north"), cache)
        assertEquals(listOf("observed-highest", "airport-north"), reduced.keys.toList())
        assertSame(initial["airport-north"], reduced["airport-north"])
        assertSame(expanded["observed-highest"], reduced["observed-highest"])
    }

    @Test
    fun `record keyboard order includes only real canonical links in displayed order`() {
        val place = "11111111-2222-4333-8444-555555555555"
        val tiles = listOf(
            RecordTileData("airport", "Airport", "KRK", sourceId = place),
            RecordTileData("plain", "A count", "5"),
            RecordTileData("unknown", "Unknown", "Somewhere", sourceId = "not-a-canonical-id"),
            RecordTileData("observed-highest", "Highest", "0 m", sourceId = place),
            RecordTileData("observed-lowest", "Lowest", "-430 m", sourceId = place),
        )
        assertEquals(listOf("airport", "observed-highest", "observed-lowest"), actionableRecordTags(tiles, true))
        assertEquals(emptyList(), actionableRecordTags(tiles, false))
    }


    @Test
    fun `untimed flights count in lifetime records without inventing a month or destination`() {
        val history = listOf(
            DateOnlyFlightDto("day", originIata = "KRK", destinationIata = "FRA", departureDate = "2024-06-01", carrierCode = "LH"),
            DateOnlyFlightDto("month", timePrecision = "MONTH", originIata = "KRK", destinationIata = "FRA",
                departureSpanStart = "2024-06-01", departureSpanEnd = "2024-06-30", carrierCode = "LH"),
            DateOnlyFlightDto("year", timePrecision = "YEAR", originIata = "KRK", destinationIata = "FRA",
                departureSpanStart = "2024-01-01", departureSpanEnd = "2024-12-31", carrierCode = "LH"),
            DateOnlyFlightDto("diverted", status = "DIVERTED", originIata = "KRK", destinationIata = "CDG",
                departureDate = "2024-06-02", actualDestinationIata = "FRA", carrierCode = "LH"),
            DateOnlyFlightDto("cancelled", status = "CANCELLED", originIata = "KRK", destinationIata = "FRA", departureDate = "2024-06-01"),
            DateOnlyFlightDto("invalid", timePrecision = "YEAR", originIata = "KRK", destinationIata = "FRA",
                departureSpanStart = "2024-06-01", departureSpanEnd = "2024-12-31"),
        )
        val records = buildPersonalRecords(emptyList(), emptySet(), emptyList(), emptyList(), null,
            emptyList(), emptyList(), emptyList(), dateOnlyFlights = history)
        assertEquals("2024", records.busiestYear?.label)
        assertEquals(4.0, records.busiestYear?.value)
        assertEquals("2024-06", records.busiestMonth?.label)
        assertEquals(3.0, records.busiestMonth?.value)
        assertEquals("KRK → FRA", records.mostFlownRoute?.label)
        assertEquals(4.0, records.mostFlownRoute?.value)
        assertEquals("LH", records.mostFlownAirline?.label)
        assertEquals(4.0, records.mostFlownAirline?.value)
        val airports = listOf(
            AirportSnapshotEntryDto("a1", "KRK", name = "Krakow", latitude = 50.08, longitude = 19.78, lifecycleStatus = "ACTIVE"),
            AirportSnapshotEntryDto("a2", "KRK", name = "Historical code", latitude = -10.0, longitude = 20.0, lifecycleStatus = "CLOSED"),
            AirportSnapshotEntryDto("a3", "FRA", name = "Frankfurt", latitude = 50.0, longitude = 8.57, lifecycleStatus = "ACTIVE"),
        )
        val ambiguousDistance = buildPersonalRecords(airports, emptySet(), emptyList(), emptyList(), null,
            emptyList(), emptyList(), emptyList(), dateOnlyFlights = history)
        assertNull(ambiguousDistance.longestFlight)
        assertEquals(4.0, ambiguousDistance.mostFlownRoute?.value)
        val yearOnly = buildPersonalRecords(emptyList(), emptySet(), emptyList(), emptyList(), null,
            emptyList(), emptyList(), emptyList(), dateOnlyFlights = listOf(history[2]))
        assertEquals("2024", yearOnly.busiestYear?.label)
        assertNull(yearOnly.busiestMonth)
    }

    @Test
    fun `newer corrected flight wins across cache lanes and actual local date wins over scheduled`() {
        val scheduled = FlightTimeDto("2023-12-31T23:30", "UTC", "+00:00", "2023-12-31T23:30:00Z")
        val actual = FlightTimeDto("2024-01-01T01:00", "UTC", "+00:00", "2024-01-01T01:00:00Z")
        val candidate = FlightCandidateDto("MANUAL", "c", "LH1", "LH", null, "KRK", "FRA",
            scheduled, actual, null, "MANUAL")
        val timed = FlightActivityDto("a", "COMPLETED", candidate, "2024-01-01", rowVersion = 2,
            actualDeparture = actual)
        val coarse = DateOnlyFlightDto("a", timePrecision = "YEAR", originIata = "KRK", destinationIata = "FRA",
            departureSpanStart = "2024-01-01", departureSpanEnd = "2024-12-31", rowVersion = 3)
        fun records(a: FlightActivityDto, b: DateOnlyFlightDto) =
            buildPersonalRecords(emptyList(), emptySet(), listOf(a), emptyList(), null,
                emptyList(), emptyList(), emptyList(), dateOnlyFlights = listOf(b))
        val historicalWins = records(timed, coarse)
        assertEquals(1.0, historicalWins.busiestYear?.value)
        assertNull(historicalWins.busiestMonth)
        val exactWins = records(timed.copy(rowVersion = 4), coarse)
        assertEquals(1.0, exactWins.busiestYear?.value)
        assertEquals("2024-01", exactWins.busiestMonth?.label)
        val cancelled = records(timed, coarse.copy(status = "CANCELLED"))
        assertNull(cancelled.busiestYear)
        assertNull(cancelled.mostFlownRoute)
    }

    @Test
    fun `unknown diverted destinations keep time and carrier records but never fabricate routes or distances`() {
        val scheduled = FlightTimeDto("2024-06-01T08:00", "UTC", "+00:00", "2024-06-01T08:00:00Z")
        val arrival = FlightTimeDto("2024-06-01T10:00", "UTC", "+00:00", "2024-06-01T10:00:00Z")
        val candidate = FlightCandidateDto("MANUAL", "c", "LH1", "LH", null, "KRK", "FRA",
            scheduled, arrival, null, "MANUAL")
        val timed = FlightActivityDto("timed", "DIVERTED", candidate, "2024-06-01")
        val historical = DateOnlyFlightDto("historical", status = "DIVERTED", originIata = "KRK",
            destinationIata = "FRA", departureDate = "2024-06-02", carrierCode = "LH")
        val airports = listOf(
            AirportSnapshotEntryDto("a1", "KRK", name = "Krakow", latitude = 50.08, longitude = 19.78, lifecycleStatus = "ACTIVE"),
            AirportSnapshotEntryDto("a2", "FRA", name = "Frankfurt", latitude = 50.0, longitude = 8.57, lifecycleStatus = "ACTIVE"),
            AirportSnapshotEntryDto("a3", "CDG", name = "Paris", latitude = 49.0, longitude = 2.55, lifecycleStatus = "ACTIVE"),
        )
        fun records(a: FlightActivityDto, b: DateOnlyFlightDto) =
            buildPersonalRecords(airports, emptySet(), listOf(a), emptyList(), null,
                emptyList(), emptyList(), emptyList(), dateOnlyFlights = listOf(b))

        for (missing in listOf(null, "   ")) {
            val unknown = records(timed.copy(actualDestinationIata = missing),
                historical.copy(actualDestinationIata = missing))
            assertEquals("2024", unknown.busiestYear?.label)
            assertEquals(2.0, unknown.busiestYear?.value)
            assertEquals("2024-06", unknown.busiestMonth?.label)
            assertEquals(2.0, unknown.busiestMonth?.value)
            assertEquals("LH", unknown.mostFlownAirline?.label)
            assertEquals(2.0, unknown.mostFlownAirline?.value)
            assertNull(unknown.mostFlownRoute)
            assertNull(unknown.longestFlight)
            assertNull(unknown.shortestFlight)
        }

        val known = records(timed.copy(actualDestinationIata = "CDG"),
            historical.copy(actualDestinationIata = "CDG"))
        assertEquals("KRK → CDG", known.mostFlownRoute?.label)
        assertEquals(2.0, known.mostFlownRoute?.value)
        assertEquals("KRK → CDG", known.longestFlight?.label)
        assertEquals("KRK → CDG", known.shortestFlight?.label)
    }

    @Test
    fun `airport elevation feeds Highest airport while unknown elevation is omitted`() {
        val airports = listOf(
            AirportSnapshotEntryDto("a1", "LPB", name = "El Alto", latitude = -16.51, longitude = -68.19, lifecycleStatus = "ACTIVE", elevationMeters = 4061),
            AirportSnapshotEntryDto("a2", "KRK", name = "Krakow", latitude = 50.08, longitude = 19.78, lifecycleStatus = "ACTIVE", elevationMeters = 241),
            AirportSnapshotEntryDto("a3", "ZZZ", name = "Unknown", latitude = 10.0, longitude = 10.0, lifecycleStatus = "ACTIVE", elevationMeters = null)
        )
        val records = buildPersonalRecords(
            airports = airports, visitedAirportIds = setOf("a1", "a2", "a3"),
            flights = emptyList(), aircraftTypes = emptyList(), countryProgress = null,
            sights = emptyList(), timeline = emptyList(), trips = emptyList()
        )
        assertEquals("LPB", records.airportExtremes[Extreme.HIGHEST]?.label)
        assertEquals(4061.0, records.airportExtremes[Extreme.HIGHEST]?.value)

        val onlyUnknown = buildPersonalRecords(
            airports = airports, visitedAirportIds = setOf("a3"),
            flights = emptyList(), aircraftTypes = emptyList(), countryProgress = null,
            sights = emptyList(), timeline = emptyList(), trips = emptyList()
        )
        assertNull(onlyUnknown.airportExtremes[Extreme.HIGHEST])
    }

    @Test
    fun `visited sights and attraction timeline entries feed place extremes, elevation and rarity`() {
        val sights = listOf(
            SightCatalogItemDto(
                catalogEntryId = "c1", geoEntityId = "p-matterhorn", rank = 1, categoryCode = "PEAK",
                name = "Matterhorn", visited = true, latitude = 45.976, longitude = 7.658,
                elevationMeters = 4478, rarityTier = "UNCOMMON"
            ),
            SightCatalogItemDto(
                catalogEntryId = "c2", geoEntityId = "p-unvisited", rank = 2, categoryCode = "PEAK",
                name = "Everest", visited = false, latitude = 27.988, longitude = 86.925,
                elevationMeters = 8849, rarityTier = "MYTHIC"
            )
        )
        val timeline = listOf(
            VisitTimelineEntryDto(
                id = "visit:1", eventType = "VISIT", activityId = "act1", geoEntityId = "p-denali",
                placeName = "Denali", precision = "EXACT_DAY", source = "MANUAL_USER", confidence = "USER_RECORDED",
                entityType = "ATTRACTION", latitude = 63.069, longitude = -151.007, elevationMeters = 6190, rarityTier = "EPIC"
            ),
            VisitTimelineEntryDto(
                id = "visit:2", eventType = "VISIT", activityId = "act2", geoEntityId = "city-1",
                placeName = "La Paz", precision = "EXACT_DAY", source = "MANUAL_USER", confidence = "USER_RECORDED",
                entityType = "CITY", latitude = -16.5, longitude = -68.15, elevationMeters = 3640, rarityTier = "LEGENDARY"
            )
        )
        val records = buildPersonalRecords(
            airports = emptyList(), visitedAirportIds = emptySet(),
            flights = emptyList(), aircraftTypes = emptyList(), countryProgress = null,
            sights = sights, timeline = timeline, trips = emptyList()
        )
        assertEquals("Denali", records.placeExtremes[Extreme.NORTH]?.label)
        assertEquals("Matterhorn", records.placeExtremes[Extreme.SOUTH]?.label)
        assertEquals("Denali", records.placeExtremes[Extreme.HIGHEST]?.label)
        assertEquals(6190.0, records.placeExtremes[Extreme.HIGHEST]?.value)
        assertEquals("Denali", records.rarestPlace?.label)
        assertEquals(RarityTier.EPIC, records.rarestPlace?.tier)
    }

    @Test
    fun `record tiles group holder extremes and soften common rarity`() {
        val strings = UiStrings(UiLanguages.fromTag("en"))
        val matterhorn = RecordEntry("Matterhorn", value = 4478.0, sourceId = "p-matterhorn")
        val records = PersonalRecords(
            airportExtremes = emptyMap(),
            placeExtremes = mapOf(
                Extreme.NORTH to matterhorn,
                Extreme.HIGHEST to matterhorn,
            ),
            observedElevations = emptyMap(),
            rarestCountry = RecordEntry("France", tier = RarityTier.COMMON),
            rarestAirport = null,
            rarestPlace = null,
            rarestAircraft = null,
            longestFlight = null,
            shortestFlight = null,
            mostFlownRoute = null,
            mostFlownAircraft = null,
            mostFlownTail = null,
            mostFlownAirline = null,
            busiestMonth = null,
            busiestYear = null,
            longestTrip = null,
        )

        val tiles = recordTiles(records, strings)
        val holderTile = tiles.single { it.sourceId == "p-matterhorn" }
        assertEquals("place-north", holderTile.tag)
        assertEquals("Places · Northernmost, Highest", holderTile.label)
        assertEquals("Matterhorn", holderTile.value)
        assertEquals("4478 m · place height from the catalogue", holderTile.note)
        val overview = holderTile.asStatTile(null)
        assertEquals("record-place-north", overview.tag)
        assertEquals(holderTile.value, overview.value)
        assertEquals(holderTile.label, overview.label)
        assertEquals(holderTile.note, overview.caption)
        assertEquals("${holderTile.note} · All time", holderTile.asStatTile("All time").caption)

        val rarest = tiles.single { it.tag == "rarest-country" }
        assertEquals("Rarest country", rarest.label)
        assertEquals("France", rarest.value)
        assertNull(rarest.note)
        assertEquals(RarityTier.COMMON,rarest.rarity)
        assertEquals(RarityTier.COMMON,rarest.asStatTile(null).rarity)
        assertNull(rarest.asStatTile(null).caption)
        assertEquals("All time",rarest.asStatTile("All time").caption)
    }

    @Test
    fun `visited countries respect included categories and feed rarest country`() {
        val progress = CountryProgressDto(
            visitedCount = 2,
            categoryProgress = listOf(
                CountryCategoryProgressDto("UN_SOVEREIGN", "UN", "desc", totalCount = 193, visitedCount = 2, included = true),
                CountryCategoryProgressDto("TERRITORY", "Territories", "desc", totalCount = 50, visitedCount = 1, included = false)
            ),
            countries = listOf(
                CountryItemDto("c-fr", "France", "FR", mapKey = "FR", categoryCodes = listOf("UN_SOVEREIGN"), visited = true, annualVisitors = 89_000_000),
                CountryItemDto("c-tv", "Tuvalu", "TV", mapKey = "TV", categoryCodes = listOf("UN_SOVEREIGN"), visited = true, annualVisitors = 3_000),
                CountryItemDto("c-aq", "Excluded Territory", "AQ", mapKey = "AQ", categoryCodes = listOf("TERRITORY"), visited = true, annualVisitors = 500),
                CountryItemDto("c-nr", "Nauru", "NR", mapKey = "NR", categoryCodes = listOf("UN_SOVEREIGN"), visited = false, annualVisitors = 200)
            )
        )
        val records = buildPersonalRecords(
            airports = emptyList(), visitedAirportIds = emptySet(),
            flights = emptyList(), aircraftTypes = emptyList(), countryProgress = progress,
            sights = emptyList(), timeline = emptyList(), trips = emptyList()
        )
        assertEquals("Tuvalu", records.rarestCountry?.label)
        assertEquals(RarityTier.MYTHIC, records.rarestCountry?.tier)
    }

    @Test
    fun `completed road trips feed longest trip with GPS vs straight-line basis`() {
        val trips = listOf(
            roadTrip("t1", "Alpine GPS", "COMPLETED", 420.5, RoadTripDistanceMethodology.GPS_TRACK),
            roadTrip("t2", "Coastal Estimate", "COMPLETED", 810.0, RoadTripDistanceMethodology.HAVERSINE),
            roadTrip("t3", "Live Recording", "RECORDING", 9999.0, RoadTripDistanceMethodology.GPS_TRACK),
            roadTrip("t4", "No Coordinates", "COMPLETED", 5000.0, RoadTripDistanceMethodology.UNAVAILABLE)
        )
        val estimateWins = buildPersonalRecords(
            airports = emptyList(), visitedAirportIds = emptySet(),
            flights = emptyList(), aircraftTypes = emptyList(), countryProgress = null,
            sights = emptyList(), timeline = emptyList(), trips = trips
        )
        assertEquals("Coastal Estimate", estimateWins.longestTrip?.label)
        assertEquals(810.0, estimateWins.longestTrip?.value)
        assertEquals(RecordDistanceBasis.STRAIGHT_LINE_ESTIMATE, estimateWins.longestTrip?.basis)

        val gpsWins = buildPersonalRecords(
            airports = emptyList(), visitedAirportIds = emptySet(),
            flights = emptyList(), aircraftTypes = emptyList(), countryProgress = null,
            sights = emptyList(), timeline = emptyList(), trips = listOf(trips[0])
        )
        assertEquals("Alpine GPS", gpsWins.longestTrip?.label)
        assertEquals(420.5, gpsWins.longestTrip?.value)
        assertEquals(RecordDistanceBasis.GPS_RECORDED, gpsWins.longestTrip?.basis)
    }

    private fun roadTrip(id: String, title: String, status: String, km: Double?, methodology: String) = RoadTripDto(
        id = id, activityId = "act-$id", title = title, captureMode = "HISTORICAL_CITIES",
        status = status, rowVersion = 1, createdAt = "2026-01-01T00:00:00Z",
        distanceKm = km, distanceMethodology = methodology, customTitle = true
    )

    @Test
    fun observedElevationFeedsSeparateRecordsAndUnavailableStaysAbsent() {
        val sights = listOf(
            SightCatalogItemDto(
                catalogEntryId = "c1", geoEntityId = "p-peak", rank = 1, categoryCode = "PEAK",
                name = "Peak", visited = true, latitude = 46.0, longitude = 8.0, elevationMeters = 2500
            )
        )
        fun records(observed: AchievementElevationExtremaDto?) = buildPersonalRecords(
            airports = emptyList(), visitedAirportIds = emptySet(), flights = emptyList(), aircraftTypes = emptyList(),
            countryProgress = null, sights = sights, timeline = emptyList(), trips = emptyList(), observedElevations = observed
        )
        val site = { id: String, name: String -> AchievementElevationSiteDto(id, name) }
        val full = records(
            AchievementElevationExtremaDto(
                highest = AchievementElevationExtremeDto(1900, 3, listOf(site("p-peak", "Peak"), site("p-b", "Ridge"))),
                lowest = AchievementElevationExtremeDto(-430, 1, listOf(site("p-sea", "Dead Sea")))
            )
        )
        assertEquals(2500.0, full.placeExtremes[Extreme.HIGHEST]?.value)
        assertEquals(1900.0, full.observedElevations[Extreme.HIGHEST]?.value)
        assertEquals(3, full.observedElevations[Extreme.HIGHEST]?.tieCount)
        assertEquals("p-peak", full.observedElevations[Extreme.HIGHEST]?.sourceId)
        assertEquals(-430.0, full.observedElevations[Extreme.LOWEST]?.value)

        assertTrue(records(null).observedElevations.isEmpty(), "unavailable read shows no personal elevation")
        assertTrue(records(AchievementElevationExtremaDto()).observedElevations.isEmpty(), "known-empty shows none, never 0 m")
        val zero = records(AchievementElevationExtremaDto(highest = AchievementElevationExtremeDto(0, 1, listOf(site("p-shore", "Shore")))))
        assertEquals(0.0, zero.observedElevations[Extreme.HIGHEST]?.value)
    }
}
