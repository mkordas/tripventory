package io.tripventory.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.tripventory.compose.flight.preview.FlownPastContent
import io.tripventory.compose.flight.preview.FlownPastModel
import io.tripventory.compose.flight.preview.FlownPastPanel
import io.tripventory.compose.flight.preview.loadFlownPast
import io.tripventory.compose.flight.preview.observedTelemetryAt
import io.tripventory.compose.flight.journey.preparedJourney
import io.tripventory.compose.flight.journey.InitialPreparedJourneyRead
import io.tripventory.compose.flight.journey.journeyActionCanStart
import io.tripventory.compose.flight.journey.removePreparedJourney
import io.tripventory.compose.flight.journey.writeJourney
import io.tripventory.compose.flight.journey.authorizeJourneyResponse
import io.tripventory.compose.flight.journey.recordJourneyDenial
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import io.tripventory.compose.flight.preview.windowDeadline
import io.tripventory.shared.api.ExploreEdition
import io.tripventory.shared.api.ExploreMetadata
import io.tripventory.shared.api.FlightJourneyAirportDto
import io.tripventory.shared.api.FlightJourneyDto
import io.tripventory.shared.api.FlightJourneyProgressDto
import io.tripventory.shared.api.FlightTrackPointDto
import io.tripventory.shared.api.PlaceSnapshotDto
import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.store.LocalWriteResult
import io.tripventory.shared.offline.places.PlaceCatalogSync
import io.tripventory.shared.offline.places.PlaceLocalStore
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class FlownPastCardJvmTest {
    @BeforeTest fun setup() = registerSkikoComposeImplementation()
    @AfterTest fun cleanup() = clearSkikoComposeImplementation()

    private val strings = UiStrings(UiLanguages.fromTag("en"))
    private val origin = FlightJourneyAirportDto("ZRH", "Zurich", latitude = 47.4647, longitude = 8.5492, timeZoneId = "Europe/Zurich")
    private val destination = FlightJourneyAirportDto("NCE", "Nice", latitude = 43.6584, longitude = 7.2159, timeZoneId = "Europe/Paris")
    private val divertedDest = FlightJourneyAirportDto("LYS", "Lyon", latitude = 45.7256, longitude = 5.0811, timeZoneId = "Europe/Paris")

    private fun memoryStorage(): Pair<MutableMap<String, String>, OfflineCacheStorage> {
        val data = mutableMapOf<String, String>()
        val storage = object : OfflineCacheStorage {
            override fun getStringOrNull(key: String) = data[key]
            override fun putString(key: String, value: String) { data[key] = value }
            override fun remove(key: String) { data.remove(key) }
        }
        return data to storage
    }

    private fun catalogueOf(storage: OfflineCacheStorage, places: List<PlaceSnapshotEntryDto>): PlaceOfflineCatalogue {
        val store = PlaceLocalStore(storage)
        store.save(
            PlaceSnapshotDto(
                version = "TEST-FP",
                places = places,
                exploreEdition = ExploreEdition(
                    activeAttractionCount = places.size,
                    unescoKindsByRef = places.mapNotNull { it.explore?.unescoRef?.let { ref -> ref to "NATURAL" } }.toMap(),
                ),
            ),
        )
        return PlaceOfflineCatalogue(store, PlaceCatalogSync({ error("Unexpected network fetch") }, store))
    }

    private fun peakDto(id: String, name: String, lat: Double, lon: Double, prominence: Int = 200) =
        PlaceSnapshotEntryDto(
            geoEntityId = id,
            entityType = "ATTRACTION",
            name = name,
            latitude = lat,
            longitude = lon,
            categoryCode = "PEAK",
            worldSetCodes = listOf("WORLD_UNESCO"),
            explore = ExploreMetadata(prominence = prominence, unescoRef = "REF-$id", unescoKind = "NATURAL"),
        )

    private fun journey(
        flightId: String = "TEST-1",
        status: String = "COMPLETED",
        archiveState: String = "SAVED",
        positionSource: String = "RECORDED_TRAJECTORY",
        isSynthetic: Boolean = false,
        dest: FlightJourneyAirportDto = destination,
        actualDest: FlightJourneyAirportDto? = null,
        track: List<FlightTrackPointDto> = completeAlpineTrack(),
        scheduledDep: String = "2026-06-15T10:00:00Z",
        actualArr: String? = "2026-06-15T11:05:00Z",
    ) = FlightJourneyDto(
        flightId = flightId,
        flightNumber = "LX562",
        status = status,
        positionSource = positionSource,
        phase = "LANDED",
        providerCode = "WINGBITS",
        origin = origin,
        destination = dest,
        actualDestination = actualDest,
        flownTrack = track,
        scheduledDepartureUtc = scheduledDep,
        scheduledArrivalUtc = "2026-06-15T11:00:00Z",
        actualArrivalUtc = actualArr,
        progress = FlightJourneyProgressDto(distanceBasis = "RECORDED_TRACK"),
        evaluatedAtUtc = "2026-06-15T11:10:00Z",
        archiveState = archiveState,
        isSynthetic = isSynthetic,
    )

    private fun savedFlight(
        id: String = "TEST-1",
        status: String = "COMPLETED",
        destIata: String = "NCE",
        actualDestIata: String? = null,
        scheduledDep: String? = "2026-06-15T10:00:00Z",
        actualArrLocal: String? = "2026-06-15T13:05",
    ) = SavedFlightOption(
        id = id,
        flightNumber = "LX562",
        routeLabel = "ZRH → ${actualDestIata ?: destIata}",
        status = status,
        departureZone = "Europe/Zurich",
        arrivalZone = "Europe/Paris",
        originIata = "ZRH",
        destinationIata = destIata,
        actualDestinationIata = actualDestIata,
        scheduledDepartureInstant = scheduledDep,
        scheduledArrivalInstant = "2026-06-15T11:00:00Z",
        actualArrivalLocal = actualArrLocal,
        actualArrivalOffset = "+02:00".takeIf { actualArrLocal != null },
    )

    private fun completeAlpineTrack(altitudeMeters: Int? = 10_200): List<FlightTrackPointDto> = listOf(
        FlightTrackPointDto("2026-06-15T10:05:00Z", 47.4647, 8.5492, altitudeMeters = altitudeMeters),
        FlightTrackPointDto("2026-06-15T10:12:00Z", 47.0500, 8.4000, altitudeMeters = altitudeMeters),
        FlightTrackPointDto("2026-06-15T10:20:00Z", 46.5500, 8.2100, altitudeMeters = altitudeMeters),
        FlightTrackPointDto("2026-06-15T10:28:00Z", 46.0000, 7.9900, altitudeMeters = altitudeMeters),
        FlightTrackPointDto("2026-06-15T10:36:00Z", 45.4500, 7.7800, altitudeMeters = altitudeMeters),
        FlightTrackPointDto("2026-06-15T10:44:00Z", 44.8000, 7.5600, altitudeMeters = altitudeMeters),
        FlightTrackPointDto("2026-06-15T10:52:00Z", 44.1500, 7.3600, altitudeMeters = altitudeMeters),
        FlightTrackPointDto("2026-06-15T11:00:00Z", 43.6584, 7.2159, altitudeMeters = altitudeMeters),
    )

    private fun alpinePlaces(): List<PlaceSnapshotEntryDto> = listOf(
        peakDto("eiger", "Eiger", 46.5775, 8.0053, prominence = 202),
        peakDto("jungfrau", "Jungfrau", 46.5369, 7.9625, prominence = 203),
        peakDto("matterhorn", "Matterhorn", 45.9766, 7.6585, prominence = 13),
        peakDto("mont-blanc", "Mont Blanc", 45.8326, 6.8652, prominence = 197),
        peakDto("monte-rosa", "Monte Rosa", 45.9369, 7.8669, prominence = 240),
        peakDto("piz-bernina", "Piz Bernina", 46.3822, 9.9081, prominence = 280),
        peakDto("grand-combin", "Grand Combin", 45.9375, 7.2994, prominence = 230),
    )

    @Test
    fun completeTrackCapsAtFiveSightsAndWritesNothing() = runBlocking {
        val (data, storage) = memoryStorage()
        val cache = OfflineReadCache(storage)
        val catalogue = catalogueOf(storage, alpinePlaces())
        cache.saveConfirmedPack(OfflineReadCache.KEY_FLIGHT_PACKS, ListSerializer(FlightJourneyDto.serializer()), listOf(journey()))
        val before = data.toMap()

        val model = assertNotNull(loadFlownPast(savedFlight(), cache, catalogue, "en"))
        assertFalse(model.hasGaps)
        assertTrue(model.hasObservedAltitude)
        val sights = assertNotNull(model.sights)
        assertEquals(5, sights.size)
        assertTrue(sights.zipWithNext().all { (a, b) -> a.score >= b.score })
        assertEquals(before, data)

        // Verify BestWindowCard stays hidden once landed even if status is still PLANNED.
        assertNull(savedFlight(status = "PLANNED", actualArrLocal = "2026-06-15T13:05").windowDeadline("UTC", null))
    }

    @Test
    fun exactArchiveIdentityRejectsCorrectedClocksAndUnsupportedSource() = runBlocking {
        val (_, storage) = memoryStorage()
        val cache = OfflineReadCache(storage)
        val catalogue = catalogueOf(storage, alpinePlaces())
        val serializer = ListSerializer(FlightJourneyDto.serializer())
        val flight = savedFlight()
        cache.saveConfirmedPack(OfflineReadCache.KEY_FLIGHT_PACKS, serializer, listOf(journey()))
        assertNotNull(loadFlownPast(flight, cache, catalogue, "en"))
        for (corrected in listOf(
            flight.copy(flightNumber = "LX563"),
            flight.copy(scheduledDepartureInstant = null),
            flight.copy(scheduledArrivalInstant = "2026-06-15T12:00:00Z"),
            flight.copy(actualArrivalLocal = "2026-06-15T13:06"),
            flight.copy(actualArrivalOffset = null),
            flight.copy(actualDepartureLocal = "2026-06-15T12:00", actualDepartureOffset = "+02:00"),
        )) assertNull(loadFlownPast(corrected, cache, catalogue, "en"))
        for (unsupported in listOf(journey().copy(providerCode = "OTHER"), journey(positionSource = "UNKNOWN"))) {
            cache.saveConfirmedPack(OfflineReadCache.KEY_FLIGHT_PACKS, serializer, listOf(unsupported))
            assertNull(loadFlownPast(flight, cache, catalogue, "en"))
        }
    }

    @Test
    fun interiorPassRequiresBothObservedHeightsAndValidRecordedClock() {
        val a = FlightTrackPointDto("2026-06-15T10:00:00Z", 47.0, 8.0, altitudeMeters = 10_000)
        val b = FlightTrackPointDto("2026-06-15T10:10:00Z", 46.5, 8.0, altitudeMeters = 6_000)
        val distance = Geodesic.distanceMeters(GeoPoint(a.latitude, a.longitude), GeoPoint(b.latitude, b.longitude))
        assertEquals(9_000.0, observedTelemetryAt(listOf(a,b), distance / 4).first)
        assertEquals(Instant.parse("2026-06-15T10:02:30Z"), observedTelemetryAt(listOf(a,b), distance / 4).second)
        assertNull(observedTelemetryAt(listOf(a,b.copy(altitudeMeters = null)), distance / 4).first)
        assertNull(observedTelemetryAt(listOf(a.copy(altitudeMeters = null),b), distance * 3 / 4).first)
        assertNull(observedTelemetryAt(listOf(a,b.copy(altitudeMeters = 0)), distance / 4).first)
        assertEquals(10_000.0, observedTelemetryAt(listOf(a,b.copy(altitudeMeters = null)), 0.0).first)
        assertEquals(6_000.0, observedTelemetryAt(listOf(a.copy(altitudeMeters = null),b), distance).first)
        assertEquals(null to null, observedTelemetryAt(listOf(a,b.copy(recordedAtUtc = "invalid")), distance / 2))
        assertEquals(null to null, observedTelemetryAt(listOf(a,b.copy(recordedAtUtc = "2026-06-15T10:11:00Z")), distance / 2))
    }

    @Test
    fun revokedHistoryAndRemovedArchiveInvalidateRecordedProjection() = runBlocking {
        val (_, storage) = memoryStorage()
        val cache = OfflineReadCache(storage)
        val catalogue = catalogueOf(storage, alpinePlaces())
        val serializer = ListSerializer(FlightJourneyDto.serializer())
        cache.saveConfirmedPack(OfflineReadCache.KEY_FLIGHT_PACKS, serializer, listOf(journey()))
        assertNotNull(loadFlownPast(savedFlight(), cache, catalogue, "en"))
        val pack = cache.flightPackAccess.value
        val stamp = cache.privateReadRevocations.value
        val scope = OfflineReadCache.KEY_FLIGHTS
        assertTrue(cache.resolvePrivateRead(scope, cache.beginPrivateRead(scope), false, listOf(scope)))
        assertNull(loadFlownPast(savedFlight(), cache, catalogue, "en"))
        val grant = cache.beginPrivateRead(scope)
        assertTrue(cache.grantTimedFlightHistory(grant, emptyList()))
        assertFalse(stamp.currentFor(cache.privateReadRevocations.value, scope))
        // Archive data itself is preserved across a history denial, but a retained projection
        // is not current. Explicit archive removal additionally invalidates its generation.
        cache.remove(OfflineReadCache.KEY_FLIGHT_PACKS)
        assertFalse(cache.flightPackAccess.value.allowed)
        assertTrue(pack != cache.flightPackAccess.value)
        assertNull(loadFlownPast(savedFlight(), cache, catalogue, "en"))
    }

    private suspend fun OfflineReadCache.saveConfirmedPack(
        key: String, serializer: kotlinx.serialization.KSerializer<List<FlightJourneyDto>>, value: List<FlightJourneyDto>,
    ) {
        assertEquals(LocalWriteResult.Stored, save(key, serializer, value))
        assertFalse(flightPackAccess.value.allowed)
        assertTrue(confirmsPersisted(key, serializer, value))
    }

    @Test
    fun journeyAccessDenialRetainsOtherAndOwnArchiveBytesAcrossRestart() = runBlocking {
        val (_, storage) = memoryStorage()
        val cache = OfflineReadCache(storage)
        val catalogue = catalogueOf(storage, alpinePlaces())
        val serializer = ListSerializer(FlightJourneyDto.serializer())
        val first = journey()
        val other = journey(flightId = "OTHER")
        cache.saveConfirmedPack(OfflineReadCache.KEY_FLIGHT_PACKS, serializer, listOf(first, other))
        val scope = OfflineReadCache.flightJourneyReadScope(first.flightId)
        assertTrue(cache.recordJourneyDenial(first.flightId, cache.beginPrivateRead(scope), ApiCallException(404, "absent")))
        assertNull(cache.preparedJourney(first.flightId))
        assertEquals(other, cache.preparedJourney(other.flightId))
        assertTrue(cache.authorizeJourneyResponse(first.flightId, cache.beginPrivateRead(scope), first))
        assertFalse(cache.authorizeJourneyResponse(first.flightId, cache.beginPrivateRead(scope), null))
        assertNull(cache.preparedJourney(first.flightId))
        assertTrue(cache.recordJourneyDenial(first.flightId, cache.beginPrivateRead(scope), ApiCallException(403, "denied")))
        assertNull(cache.preparedJourney(first.flightId))
        assertEquals(other, cache.preparedJourney(other.flightId))
        val restarted = OfflineReadCache(storage)
        assertNull(loadFlownPast(savedFlight(), restarted, catalogue, "en"))
        assertEquals(listOf(first, other), restarted.load(OfflineReadCache.KEY_FLIGHT_PACKS, serializer))
        assertFalse(restarted.authorizeJourneyResponse(first.flightId, restarted.beginPrivateRead(scope), other))
        assertNull(restarted.preparedJourney(first.flightId))
        assertFalse(restarted.authorizeJourneyResponse(first.flightId, restarted.beginPrivateRead(scope), first) { false })
        assertNull(restarted.preparedJourney(first.flightId))
        assertTrue(restarted.authorizeJourneyResponse(first.flightId, restarted.beginPrivateRead(scope), first))
        assertNotNull(loadFlownPast(savedFlight(), restarted, catalogue, "en"))
        removePreparedJourney(restarted, first.flightId)
        assertNull(restarted.preparedJourney(first.flightId))
        assertEquals(other, OfflineReadCache(storage).preparedJourney(other.flightId))
    }

    @Test
    fun coldPreparedRouteWaitsForHistoryHydrationButNeverReopensAfterDenialOrCorrection() = runBlocking<Unit> {
        val (_, storage) = memoryStorage()
        val writer = OfflineReadCache(storage)
        val flight = journey()
        writer.saveConfirmedPack(OfflineReadCache.KEY_FLIGHT_PACKS, ListSerializer(FlightJourneyDto.serializer()), listOf(flight))
        val reopened = OfflineReadCache(storage)
        val cold = InitialPreparedJourneyRead(reopened, flight.flightId)
        var authorized = false
        assertNull(cold.take({ authorized }, pendingCorrection = false))
        authorized = true
        val restored = assertNotNull(cold.take({ authorized }, pendingCorrection = false))
        assertEquals(flight, restored.journey)
        assertEquals(reopened.flightPackAccess.value.generation, restored.generation)
        assertEquals(reopened.privateReadRevocations.value, restored.stamp)
        // Initial restore is one-shot. It cannot reopen old bytes after a later denial/regrant.
        assertNull(cold.take({ authorized }, pendingCorrection = false))
        val pending = InitialPreparedJourneyRead(reopened, flight.flightId)
        assertNull(pending.take({ false }, pendingCorrection = true))
        assertNull(pending.take({ true }, pendingCorrection = false))
        val retired = InitialPreparedJourneyRead(reopened, flight.flightId)
        assertNull(retired.take({ false }, pendingCorrection = false))
        val scope = OfflineReadCache.flightJourneyReadScope(flight.flightId)
        assertTrue(reopened.recordJourneyDenial(flight.flightId, reopened.beginPrivateRead(scope), ApiCallException(403, "denied")))
        assertTrue(reopened.authorizeJourneyResponse(flight.flightId, reopened.beginPrivateRead(scope), flight))
        assertNull(retired.take({ true }, pendingCorrection = false), "A coalesced refusal/grant cannot re-stamp an old cold reader")
        assertNotNull(InitialPreparedJourneyRead(reopened, flight.flightId).take({ true }, pendingCorrection = false))
    }

    @Test
    fun capturedPreparedActionRejectsRetiredGenerationBeforeRecomposition() = runBlocking {
        val (_, storage) = memoryStorage()
        val cache = OfflineReadCache(storage)
        val serializer = ListSerializer(FlightJourneyDto.serializer())
        val first = journey()
        val other = journey(flightId = "OTHER")
        cache.saveConfirmedPack(OfflineReadCache.KEY_FLIGHT_PACKS, serializer, listOf(first, other))
        val originalGeneration = cache.flightPackAccess.value.generation
        var transportStarts = 0
        var saves = 0
        suspend fun capturedAction(generation: Long, flight: FlightJourneyDto) {
            if (!journeyActionCanStart(cache, true, generation, routeAllowed = true)) return
            transportStarts++
            if (cache.writeJourney(flight.flightId, flight)) saves++
        }
        // Real storage replacement has been staged, but the last rendered callback
        // still holds the old generation. It must not start network or write.
        assertEquals(LocalWriteResult.Stored, cache.save(OfflineReadCache.KEY_FLIGHT_PACKS, serializer, listOf(other)))
        capturedAction(originalGeneration, first)
        assertEquals(0, transportStarts)
        assertEquals(0, saves)
        assertTrue(cache.confirmsPersisted(OfflineReadCache.KEY_FLIGHT_PACKS, serializer, listOf(other)))
        assertNull(cache.preparedJourney(first.flightId))
        capturedAction(cache.flightPackAccess.value.generation, other)
        assertEquals(1, transportStarts)
        assertEquals(1, saves)
        assertEquals(other, cache.preparedJourney(other.flightId))
    }

    @Test
    fun disposingJourneyDuringRemovalKeepsOtherArchiveReadableAfterRestart() = runBlocking {
        val (_, backing) = memoryStorage()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var hold = false
        val storage = object : OfflineCacheStorage by backing {
            override suspend fun awaitPersistence() {
                if (hold) {
                    started.complete(Unit)
                    release.await()
                }
            }
        }
        val first = journey()
        val other = journey(flightId = "OTHER")
        val writer = OfflineReadCache(storage)
        writer.saveConfirmedPack(OfflineReadCache.KEY_FLIGHT_PACKS, ListSerializer(FlightJourneyDto.serializer()), listOf(first, other))
        hold = true
        val route = launch { writer.writeJourney(first.flightId, null) }
        started.await()
        assertFalse(writer.flightPackAccess.value.allowed)
        route.cancel()
        release.complete(Unit)
        route.join()
        val reopened = OfflineReadCache(storage)
        assertNull(reopened.preparedJourney(first.flightId))
        assertEquals(other, reopened.preparedJourney(other.flightId))
    }

    @Test
    fun failedPackReplacementNeverDiscardsOtherStoredArchivesOnRetry() = runBlocking {
        val (_, backing) = memoryStorage()
        var fail = false
        val key = OfflineReadCache.KEY_FLIGHT_PACKS
        val storage = object : OfflineCacheStorage by backing {
            override fun putString(key: String, value: String) {
                if (fail && key.contains(OfflineReadCache.KEY_FLIGHT_PACKS) && !key.contains("retirement")) error("Cannot replace pack")
                backing.putString(key, value)
            }
        }
        val first = journey()
        val other = journey(flightId = "OTHER")
        val serializer = ListSerializer(FlightJourneyDto.serializer())
        val writer = OfflineReadCache(storage)
        writer.saveConfirmedPack(key, serializer, listOf(first, other))
        fail = true
        assertFalse(writer.writeJourney(first.flightId, null))
        fail = false
        val reopened = OfflineReadCache(storage)
        assertFalse(reopened.flightPackAccess.value.allowed)
        // Cannot seed a single new archive while the old multi-pack replacement is uncertain.
        assertFalse(reopened.writeJourney("NEW", journey(flightId = "NEW")))
        // Explicit complete repair retains the distinct archive.
        reopened.saveConfirmedPack(key, serializer, listOf(other))
        assertEquals(other, OfflineReadCache(storage).preparedJourney(other.flightId))
    }

    @Test
    fun failedPhysicalArchiveRemovalNeverRepublishesOldTrackAfterRestart() = runBlocking<Unit> {
        val (data, backing) = memoryStorage()
        var refuse = false
        val storage = object : OfflineCacheStorage by backing {
            override fun remove(key: String) {
                if (refuse && key.contains(OfflineReadCache.KEY_FLIGHT_PACKS)) error("Synthetic storage refusal")
                backing.remove(key)
            }
        }
        val cache = OfflineReadCache(storage)
        val catalogue = catalogueOf(storage, alpinePlaces())
        val serializer = ListSerializer(FlightJourneyDto.serializer())
        cache.saveConfirmedPack(OfflineReadCache.KEY_FLIGHT_PACKS, serializer, listOf(journey()))
        assertNotNull(loadFlownPast(savedFlight(), cache, catalogue, "en"))
        refuse = true
        cache.remove(OfflineReadCache.KEY_FLIGHT_PACKS)
        assertTrue(data.keys.any { it.contains(OfflineReadCache.KEY_FLIGHT_PACKS) })
        assertFalse(cache.flightPackAccess.value.allowed)
        assertNull(loadFlownPast(savedFlight(), cache, catalogue, "en"))
        val restarted = OfflineReadCache(storage)
        assertFalse(restarted.flightPackAccess.value.allowed)
        assertNull(loadFlownPast(savedFlight(), restarted, catalogue, "en"))
        // Only a new independently confirmed replacement may reauthorize this local archive.
        assertEquals(LocalWriteResult.Stored, restarted.save(OfflineReadCache.KEY_FLIGHT_PACKS, serializer, listOf(journey())))
        assertFalse(restarted.flightPackAccess.value.allowed)
        assertTrue(restarted.confirmsPersisted(OfflineReadCache.KEY_FLIGHT_PACKS, serializer, listOf(journey())))
        assertNotNull(loadFlownPast(savedFlight(), OfflineReadCache(storage), catalogue, "en"))
    }

    @Test
    fun gapOverBestSightOmitsItAndShowsGapNotice() = runBlocking {
        val (_, storage) = memoryStorage()
        val cache = OfflineReadCache(storage)
        val places = listOf(
            // Best sight sits right beside the missing middle leg (46.60 -> 45.40, > 10 min gap).
            peakDto("best-in-gap", "Gap Peak", 46.0000, 7.8000, prominence = 10),
            peakDto("south-ok", "South Peak", 44.5000, 7.7500, prominence = 200),
        )
        val catalogue = catalogueOf(storage, places)
        val gappedTrack = listOf(
            FlightTrackPointDto("2026-06-15T10:00:00Z", 47.4647, 8.5492, altitudeMeters = 10_000),
            FlightTrackPointDto("2026-06-15T10:08:00Z", 46.6500, 8.2300, altitudeMeters = 10_000),
            // 25-minute gap crossing lat 46.00 (Gap Peak must NOT be bridged or listed!)
            FlightTrackPointDto("2026-06-15T10:33:00Z", 45.3500, 7.7500, altitudeMeters = 10_000),
            FlightTrackPointDto("2026-06-15T10:41:00Z", 44.5000, 7.4500, altitudeMeters = 10_000),
            FlightTrackPointDto("2026-06-15T10:49:00Z", 43.6584, 7.2159, altitudeMeters = 10_000),
        )
        cache.saveConfirmedPack(OfflineReadCache.KEY_FLIGHT_PACKS, ListSerializer(FlightJourneyDto.serializer()), listOf(journey(track = gappedTrack)))

        val model = assertNotNull(loadFlownPast(savedFlight(), cache, catalogue, "en"))
        assertTrue(model.hasGaps)
        val ids = assertNotNull(model.sights).map { it.place.id }
        assertFalse("best-in-gap" in ids, "Sight inside track gap must not be bridged")
        assertTrue("south-ok" in ids, "Sight along intact contiguous part should still appear")
    }

    @Test
    fun divertedFlightUsesActualDestinationAndTrack() = runBlocking {
        val (_, storage) = memoryStorage()
        val cache = OfflineReadCache(storage)
        val catalogue = catalogueOf(storage, listOf(peakDto("divert-peak", "Divert Peak", 46.20, 6.45, prominence = 100)))
        val divertedTrack = listOf(
            FlightTrackPointDto("2026-06-15T10:00:00Z", 47.4647, 8.5492, altitudeMeters = 8_000),
            FlightTrackPointDto("2026-06-15T10:10:00Z", 46.8500, 7.3500, altitudeMeters = 8_000),
            FlightTrackPointDto("2026-06-15T10:20:00Z", 46.2500, 6.2000, altitudeMeters = 8_000),
            FlightTrackPointDto("2026-06-15T10:30:00Z", 45.7256, 5.0811, altitudeMeters = 8_000),
        )
        cache.saveConfirmedPack(
            OfflineReadCache.KEY_FLIGHT_PACKS,
            ListSerializer(FlightJourneyDto.serializer()),
            listOf(journey(status = "DIVERTED", actualDest = divertedDest, track = divertedTrack)),
        )
        val flight = savedFlight(status = "DIVERTED", destIata = "NCE", actualDestIata = "LYS")
        val model = assertNotNull(loadFlownPast(flight, cache, catalogue, "en"))
        assertEquals(listOf("divert-peak"), assertNotNull(model.sights).map { it.place.id })

        // Mismatched actual destination rejects stale saved track.
        assertNull(loadFlownPast(flight.copy(actualDestinationIata = "GVA"), cache, catalogue, "en"))
        assertNull(loadFlownPast(flight.copy(actualDestinationIata = null), cache, catalogue, "en"))
        cache.saveConfirmedPack(OfflineReadCache.KEY_FLIGHT_PACKS, ListSerializer(FlightJourneyDto.serializer()),
            listOf(journey(status = "DIVERTED", actualDest = null, track = divertedTrack)))
        assertNull(loadFlownPast(flight, cache, catalogue, "en"))
        assertNull(loadFlownPast(flight.copy(actualDestinationIata = null), cache, catalogue, "en"))
    }

    @Test
    fun restrictedEstimatedSyntheticAndMissingTrackReturnNull() = runBlocking {
        val (_, storage) = memoryStorage()
        val cache = OfflineReadCache(storage)
        val catalogue = catalogueOf(storage, alpinePlaces())
        val flight = savedFlight()

        // No saved track
        assertNull(loadFlownPast(flight, cache, catalogue, "en"))

        val rejected = listOf(
            journey(archiveState = "RESTRICTED"),
            journey(archiveState = "SESSION"),
            journey(archiveState = "NONE"),
            journey(positionSource = "ESTIMATED_HISTORICAL_ROUTE"),
            journey(positionSource = "LIVE_OBSERVED"),
            journey(positionSource = "LAST_KNOWN"),
            journey(positionSource = "ESTIMATED"),
            journey(positionSource = "UNAVAILABLE"),
            journey(isSynthetic = true),
            journey(track = completeAlpineTrack().take(1)),
            journey(status = "CANCELLED"),
        )
        for (pack in rejected) {
            cache.saveConfirmedPack(OfflineReadCache.KEY_FLIGHT_PACKS, ListSerializer(FlightJourneyDto.serializer()), listOf(pack))
            assertNull(loadFlownPast(flight, cache, catalogue, "en"), "Expected null for $pack")
        }

        // Not landed yet
        cache.saveConfirmedPack(
            OfflineReadCache.KEY_FLIGHT_PACKS,
            ListSerializer(FlightJourneyDto.serializer()),
            listOf(journey(status = "IN_FLIGHT", actualArr = null).copy(phase = "CRUISE")),
        )
        assertNull(loadFlownPast(flight.copy(status = "PLANNED", actualArrivalLocal = null, actualArrivalOffset = null), cache, catalogue, "en"))
    }

    @Test
    fun observedHeightIsNeverReplacedWithAssumedCruiseHeight() = runBlocking {
        val (_, storage) = memoryStorage()
        val cache = OfflineReadCache(storage)
        // Peak ~90 km right of ZRH-NCE corridor. Horizon at 500 m is ~79.8 km (< 90 km).
        val catalogue = catalogueOf(storage, listOf(peakDto("far-peak", "Far Peak", 46.15, 6.86, prominence = 100)))

        // Low observed altitude: horizon < 90 km so sight is absent.
        cache.saveConfirmedPack(
            OfflineReadCache.KEY_FLIGHT_PACKS,
            ListSerializer(FlightJourneyDto.serializer()),
            listOf(journey(track = completeAlpineTrack(altitudeMeters = 500))),
        )
        val low = assertNotNull(loadFlownPast(savedFlight(), cache, catalogue, "en"))
        assertTrue(assertNotNull(low.sights).isEmpty())

        // High observed altitude: horizon > 120 km so sight is included.
        cache.saveConfirmedPack(
            OfflineReadCache.KEY_FLIGHT_PACKS,
            ListSerializer(FlightJourneyDto.serializer()),
            listOf(journey(track = completeAlpineTrack(altitudeMeters = 10_200))),
        )
        val high = assertNotNull(loadFlownPast(savedFlight(), cache, catalogue, "en"))
        assertEquals(listOf("far-peak"), assertNotNull(high.sights).map { it.place.id })

        // Missing observed altitude: never substituted with typical cruise height.
        cache.saveConfirmedPack(
            OfflineReadCache.KEY_FLIGHT_PACKS,
            ListSerializer(FlightJourneyDto.serializer()),
            listOf(journey(track = completeAlpineTrack(altitudeMeters = null))),
        )
        val missing = assertNotNull(loadFlownPast(savedFlight(), cache, catalogue, "en"))
        assertFalse(missing.hasObservedAltitude)
        assertTrue(assertNotNull(missing.sights).isEmpty())
    }

    @Test
    fun switchingFlightDiscardsPendingLoad() {
        val first = savedFlight(id = "TEST-1")
        val selected = mutableStateOf(first)
        val pending = CompletableDeferred<FlownPastModel>()
        val scene = ImageComposeScene(width = 360, height = 900, density = Density(1f)) {
            val flight = selected.value
            TripventoryTheme {
                FlownPastContent(flight, strings, null) {
                    if (flight == first) pending.await() else null
                }
            }
        }
        try {
            scene.render(0L).close()
            selected.value = first.copy(id = "TEST-2")
            scene.render(32_000_000L).close()
            pending.complete(FlownPastModel(emptyList(), hasGaps = false, hasObservedAltitude = true))
            scene.render(64_000_000L).close()
            assertNull(findByTag(scene, "flight-flown-past"))
        } finally {
            scene.close()
        }
    }

    @Test
    fun wordingCopyAndAllSevenLocalesMatchContract() {
        val requiredKeys = listOf(
            "flown_past.title",
            "flown_past.empty",
            "flown_past.gaps",
            "flown_past.missing_altitude",
            "flown_past.note",
        )
        val forbiddenEn = Regex("\\b(saw|seen|visited|visit)\\b", RegexOption.IGNORE_CASE)
        for (lang in UiLanguages.supported) {
            val s = UiStrings(lang)
            for (key in requiredKeys) {
                val value = s.text(key)
                assertTrue(value.isNotBlank() && value != key, "Missing $key in ${lang.code}")
                if (lang.code == "en") {
                    assertFalse(forbiddenEn.containsMatchIn(value), "Forbidden word in EN $key: $value")
                }
            }
        }
        assertTrue(strings.text("flown_past.title").contains("flew past", ignoreCase = true))
    }

    @Test
    fun rendersCompleteGappedAndLargeTextCards() = runBlocking {
        val (_, storage) = memoryStorage()
        val cache = OfflineReadCache(storage)
        val catalogue = catalogueOf(storage, alpinePlaces())
        cache.saveConfirmedPack(OfflineReadCache.KEY_FLIGHT_PACKS, ListSerializer(FlightJourneyDto.serializer()), listOf(journey()))
        val complete = assertNotNull(loadFlownPast(savedFlight(), cache, catalogue, "en"))
        val gapped = complete.copy(hasGaps = true)
        val emptyNoAlt = FlownPastModel(emptyList(), hasGaps = false, hasObservedAltitude = false)

        val en = UiStrings(UiLanguages.fromTag("en"))
        val pl = UiStrings(UiLanguages.fromTag("pl"))
        val de = UiStrings(UiLanguages.fromTag("de"))

        val cases = listOf(
            Triple("complete-en", complete, en),
            Triple("gapped-en", gapped, en),
            Triple("missing-alt-en", emptyNoAlt, en),
            Triple("complete-pl", complete, pl),
            Triple("gapped-de", gapped, de),
        )
        var opened: String? = null
        for ((name, model, localeStrings) in cases) {
            for ((width, scale) in listOf(412 to 1f, 360 to 2f)) {
                val density = Density(1f, scale)
                val canvasHeight = if (scale > 1f) 1400 else 640
                val scene = ImageComposeScene(width = width, height = canvasHeight, density = density) {
                    TripventoryTheme {
                        CompositionLocalProvider(LocalDensity provides density) {
                            Box(
                                Modifier
                                    .padding(16.dp),
                            ) {
                                FlownPastPanel(model, localeStrings) { opened = it }
                            }
                        }
                    }
                }
                try {
                    scene.render(0L).close()
                    scene.render(32_000_000L).use { frame ->
                        val card = assertNotNull(findByTag(scene, "flight-flown-past")).boundsInRoot
                        assertTrue(card.left >= 16 && card.right <= width - 16 && card.bottom < canvasHeight - 16)
                        if (model.sights.orEmpty().isNotEmpty() || model.hasObservedAltitude) {
                            val note = assertNotNull(findByTag(scene, "flight-flown-past-note")).boundsInRoot
                            assertTrue(note.bottom < card.bottom)
                        } else {
                            assertNull(findByTag(scene, "flight-flown-past-note"))
                        }
                        val text = semanticText(assertNotNull(findByTag(scene, "flight-flown-past")))
                        if (localeStrings.language.code == "en") {
                            assertFalse(Regex("\\b(saw|seen|visited|visit)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text))
                            assertFalse("%" in text, "Must not render score percentages: $text")
                        }
                        if (model.hasGaps) {
                            assertNotNull(findByTag(scene, "flight-flown-past-gaps"))
                        }
                        val firstSight = model.sights?.firstOrNull()
                        if (firstSight != null && name == "complete-en" && scale == 1f) {
                            val row = assertNotNull(findByTag(scene, "flight-flown-past-sight-${firstSight.place.id}"))
                            row.config[SemanticsActions.OnClick].action?.invoke()
                            assertEquals(firstSight.place.id, opened)
                            val desc = row.config[SemanticsProperties.ContentDescription].single()
                            assertTrue(desc.contains(firstSight.place.name) && desc.contains("km"))
                        }
                        System.getenv("TRIPVENTORY_FLOWN_PAST_PREVIEW_DIR")?.takeIf { it.isNotBlank() }?.let { dir ->
                            val png = checkNotNull(frame.encodeToData(EncodedImageFormat.PNG))
                            png.use {
                                File(dir).apply { mkdirs() }.resolve("$name-$width-${scale.toInt()}x.png").writeBytes(it.bytes)
                            }
                        }
                    }
                } finally {
                    scene.close()
                }
            }
        }
    }

    private fun semanticText(node: SemanticsNode): String =
        (node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" ") { it.text } +
            " " + node.children.joinToString(" ") { semanticText(it) }).trim()

    private fun findByTag(scene: ImageComposeScene, tag: String): SemanticsNode? =
        scene.semanticsOwners.firstNotNullOfOrNull { findByTag(it.unmergedRootSemanticsNode, tag) }

    private fun findByTag(node: SemanticsNode, tag: String): SemanticsNode? {
        if (node.config.getOrNull(SemanticsProperties.TestTag) == tag) return node
        for (child in node.children) {
            findByTag(child, tag)?.let { return it }
        }
        return null
    }
}
