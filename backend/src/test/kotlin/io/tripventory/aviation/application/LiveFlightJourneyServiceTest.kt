package io.tripventory.aviation.application

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.tripventory.aviation.domain.FlightActivity
import io.tripventory.aviation.domain.FlightCandidate
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightTime
import io.tripventory.aviation.infrastructure.jdbc.StoredLiveFlightTrack
import io.tripventory.backend.LivePreviewFlightConfiguration
import io.tripventory.backend.LocalDemoData
import io.tripventory.backend.localDemoCandidateId
import io.tripventory.common.ServiceUnavailableException
import io.tripventory.geography.application.AirportCatalog
import io.tripventory.geography.domain.Airport
import io.tripventory.shared.domain.ActivityInterval
import io.tripventory.shared.domain.ActivityRelation
import io.tripventory.shared.flight.journey.PositionSource
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveFlightJourneyServiceTest {
    private val bcn = Airport(UUID.randomUUID(), "BCN", "LEBL", "El Prat", "Barcelona", "Spain", 41.2974, 2.0833, "ACTIVE", "Europe/Madrid")
    private val hel = Airport(UUID.randomUUID(), "HEL", "EFHK", "Helsinki", "Helsinki", "Finland", 60.3172, 24.9633, "ACTIVE", "Europe/Helsinki")
    private val airports = mapOf("BCN" to bcn, "HEL" to hel)

    private val catalog = object : AirportCatalog {
        override fun findByIataCode(iataCode: String): Airport? = airports[iataCode]
        override fun search(query: String, limit: Int, languageTag: String): List<Airport> = airports.values.toList()
    }

    private fun flight(
        userId: UUID,
        status: FlightStatus = FlightStatus.PLANNED,
        depUtc: Instant = Instant.parse("2026-12-22T10:00:00Z"),
        arrUtc: Instant = Instant.parse("2026-12-22T14:00:00Z")
    ): FlightActivity {
        val id = UUID.randomUUID()
        val depLocal = LocalDateTime.ofInstant(depUtc, ZoneOffset.UTC)
        val arrLocal = LocalDateTime.ofInstant(arrUtc, ZoneOffset.UTC)
        return FlightActivity(
            id = id,
            userId = userId,
            status = status,
            createdAt = depUtc.minusSeconds(86400),
            candidate = FlightCandidate(
                providerCode = "MANUAL",
                candidateId = id.toString(),
                flightNumber = "AY1654",
                marketingCarrierCode = "AY",
                operatingCarrierCode = "AY",
                originIata = "BCN",
                destinationIata = "HEL",
                scheduledDeparture = FlightTime(depLocal, ZoneId.of("UTC"), ZoneOffset.UTC, depUtc),
                scheduledArrival = FlightTime(arrLocal, ZoneId.of("UTC"), ZoneOffset.UTC, arrUtc),
                aircraftTypeCode = "A321",
                dataQualityLabel = "MANUAL"
            )
        )
    }

    private class FakeFlightRepo(items: List<FlightActivity>) : FlightActivityRepository {
        private val byId = items.associateBy { it.userId to it.id }.toMutableMap()
        override fun lockUserTimeline(userId: UUID) {}
        override fun findByProviderCandidate(userId: UUID, providerCode: String, candidateId: String): FlightActivity? = null
        override fun findActiveTimelineIntervals(userId: UUID): List<ActivityInterval> = emptyList()
        override fun findRelationsForUser(userId: UUID): List<ActivityRelation> = emptyList()
        override fun save(activity: FlightActivity): FlightActivity = activity.also { byId[activity.userId to activity.id] = it }
        override fun findAllForUser(userId: UUID): List<FlightActivity> = byId.values.filter { it.userId == userId }
        override fun findByIdForUser(userId: UUID, flightId: UUID): FlightActivity? = byId[userId to flightId]
    }

    private class FakeTrackStore : LiveFlightTrackStore {
        private val rows = ConcurrentHashMap<String, StoredLiveFlightTrack>()
        override fun findByKey(key: LiveFlightKey, includePoints: Boolean): StoredLiveFlightTrack? = rows[key.cacheKey()]
        override fun upsert(
            track: StoredLiveFlightTrack,
            newPoints: List<TrackPointSnapshot>,
            replacePoints: Boolean
        ): StoredLiveFlightTrack {
            val prev = if (replacePoints) null else rows[track.key.cacheKey()]
            val mergedPts = (prev?.points.orEmpty() + newPoints).distinctBy { it.recordedAt }.sortedBy { it.recordedAt }
            val stored = track.copy(points = mergedPts)
            rows[track.key.cacheKey()] = stored
            return stored
        }
    }

    @Test
    fun `one-flight preview spends only on the exact designated owner record and never on fixtures`() {
        val user = UUID.randomUUID()
        val departure = OffsetDateTime.parse("2026-12-22T10:00:00Z")
        val arrival = OffsetDateTime.parse("2026-12-22T14:00:00Z")
        val selected = DesignatedFlight(user, "AY1654", "BCN", "HEL", departure, arrival)
        val ordinary = flight(user)
        val target = flight(user).let { it.copy(candidate = it.candidate.copy(candidateId = selected.candidateId.toString())) }
        val spoofedOwner = flight(UUID.randomUUID()).let { it.copy(candidate = target.candidate) }
        val demoId = LocalDemoData.previewFlights().first().localDemoCandidateId()
        val synthetic = flight(user).let { it.copy(candidate = it.candidate.copy(candidateId = demoId.toString())) }
        val moved = flight(user, depUtc = departure.toInstant().plusSeconds(120)).let {
            it.copy(candidate = it.candidate.copy(candidateId = selected.candidateId.toString()))
        }
        val repo = FakeFlightRepo(listOf(target, ordinary, synthetic, spoofedOwner, moved))
        val classifier = LivePreviewFlightConfiguration().syntheticFlightClassifier()
        val selection = LivePreviewFlightSelection.exactly(selected)
        val calls = AtomicInteger()
        val provider = object : LiveFlightTrackingProvider {
            override val enabled = true
            override val providerCode = "AERODATABOX"
            override val automaticRefresh = false
            override fun fetch(context: LiveFlightLookupContext): LiveFlightObservation {
                calls.incrementAndGet()
                return LiveFlightObservation(providerCode, observedAt = departure.toInstant().plusSeconds(3600),
                    latitude = 49.0, longitude = 10.0, groundSpeedKmh = 760)
            }
        }
        fun read(activity: FlightActivity, time: Instant, scope: LivePreviewFlightSelection = selection) =
            LiveFlightJourneyService(repo, catalog, FakeTrackStore(), provider, SimpleMeterRegistry(),
                Clock.fixed(time, ZoneOffset.UTC), scope, classifier).getJourney(activity.userId, activity.id)
        val now = departure.toInstant().plusSeconds(3600)
        assertTrue(classifier.isSynthetic(synthetic))
        for (flight in listOf(ordinary, synthetic, spoofedOwner, moved)) {
            assertNull(read(flight, now).providerCode)
        }
        assertNull(read(synthetic, now, LivePreviewFlightSelection.unrestricted()).providerCode)
        assertNull(read(target, departure.toInstant().minusSeconds(10_801)).providerCode)
        assertNull(read(target, arrival.toInstant().plusSeconds(5_401)).providerCode)
        assertEquals(0, calls.get())
        val result = read(target, now)
        assertEquals("AERODATABOX", result.providerCode)
        assertEquals(PositionSource.LIVE_OBSERVED.name, result.positionSource)
        assertNull(result.pollAfterSeconds)
        assertEquals(1, calls.get())
        assertEquals(FlightStatus.PLANNED, selected.command().status)
    }

    @Test
    fun `two users viewing same flight share cache and coalesce concurrent upstream calls`() {
        val now = Instant.parse("2026-12-22T12:00:00Z")
        val u1 = UUID.randomUUID()
        val u2 = UUID.randomUUID()
        val f1 = flight(u1)
        val f2 = flight(u2)
        val pollCount = AtomicInteger(0)
        val provider = object : LiveFlightTrackingProvider {
            override val providerCode = "TEST_LIVE"
            override val enabled = true
            override fun fetch(context: LiveFlightLookupContext): LiveFlightObservation {
                pollCount.incrementAndGet()
                Thread.sleep(50)
                return LiveFlightObservation(
                    providerCode = providerCode,
                    operationalStatus = "ENROUTE",
                    latitude = 49.0, longitude = 10.0,
                    altitudeMeters = 10800, groundSpeedKmh = 830, headingDegrees = 40.0,
                    observedAt = now.minusSeconds(30)
                )
            }
        }
        val metrics = SimpleMeterRegistry()
        val service = LiveFlightJourneyService(
            FakeFlightRepo(listOf(f1, f2)), catalog, FakeTrackStore(), provider, metrics, Clock.fixed(now, ZoneOffset.UTC)
        )

        val latch = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val future1 = pool.submit<String> { latch.await(); service.getJourney(u1, f1.id).positionSource }
        val future2 = pool.submit<String> { latch.await(); service.getJourney(u2, f2.id).positionSource }
        latch.countDown()
        assertEquals(PositionSource.LIVE_OBSERVED.name, future1.get(5, TimeUnit.SECONDS))
        assertEquals(PositionSource.LIVE_OBSERVED.name, future2.get(5, TimeUnit.SECONDS))
        pool.shutdown()

        assertEquals(1, pollCount.get(), "Concurrent requests for the same leg must coalesce to one upstream poll")
        assertEquals(1.0, metrics.counter("tripventory.flight.journey.cache_hits").count())
    }

    @Test
    fun `stale observation is classified as LAST_KNOWN and outage degrades gracefully`() {
        val now = Instant.parse("2026-12-22T12:00:00Z")
        val u = UUID.randomUUID()
        val f = flight(u)
        val store = FakeTrackStore()
        store.upsert(
            StoredLiveFlightTrack(
                id = UUID.randomUUID(),
                key = LiveFlightKey("AY1654", f.candidate.scheduledDeparture.instant.atZone(ZoneOffset.UTC).toLocalDate(), "BCN", "HEL", f.candidate.scheduledDeparture.instant),
                providerCode = "TEST_LIVE",
                operationalStatus = "ENROUTE",
                phase = "CRUISING",
                latitude = 49.0, longitude = 10.0,
                altitudeMeters = 10500, groundSpeedKmh = 800, headingDegrees = 42.0, verticalSpeedMps = 0.0,
                observedAt = now.minusSeconds(600), // 10 min old -> stale
                revisedDepartureAt = null, revisedArrivalAt = null, runwayDepartureAt = null, runwayArrivalAt = null,
                actualDestinationIata = null, aircraftRegistration = null,
                lastPolledAt = now.minusSeconds(600),
                nextPollAfter = now.minusSeconds(60), // due for poll
                trackingStopped = false
            ),
            emptyList()
        )
        val failingProvider = object : LiveFlightTrackingProvider {
            override val providerCode = "TEST_LIVE"
            override val enabled = true
            override fun fetch(context: LiveFlightLookupContext): LiveFlightObservation {
                throw ServiceUnavailableException("Upstream outage")
            }
        }
        val metrics = SimpleMeterRegistry()
        val service = LiveFlightJourneyService(
            FakeFlightRepo(listOf(f)), catalog, store, failingProvider, metrics, Clock.fixed(now, ZoneOffset.UTC)
        )

        val dto = service.getJourney(u, f.id)
        assertEquals(PositionSource.LAST_KNOWN.name, dto.positionSource)
        assertEquals(600L, dto.currentPosition?.freshnessSeconds)
        assertNull(dto.currentPosition?.groundSpeedKmh)
        assertNull(dto.currentPosition?.altitudeMeters)
        assertEquals(1.0, metrics.counter("tripventory.flight.journey.degraded", "reason", "provider_unavailable").count())
    }

    @Test
    fun `disabled provider falls back to honest ESTIMATED position without fabricated altitude or speed`() {
        val now = Instant.parse("2026-12-22T12:00:00Z")
        val u = UUID.randomUUID()
        val f = flight(u)
        val service = LiveFlightJourneyService(
            FakeFlightRepo(listOf(f)), catalog, FakeTrackStore(), NoOpLiveFlightTrackingProvider(),
            SimpleMeterRegistry(), Clock.fixed(now, ZoneOffset.UTC)
        )

        val dto = service.getJourney(u, f.id)
        assertEquals(PositionSource.ESTIMATED.name, dto.positionSource)
        assertNotNull(dto.currentPosition)
        assertNull(dto.currentPosition?.altitudeMeters)
        assertNull(dto.currentPosition?.groundSpeedKmh)
        assertNull(dto.pollAfterSeconds)
    }

    @Test
    fun `a response without coordinates cannot refresh an older sample timestamp`() {
        val now = Instant.parse("2026-12-22T12:00:00Z")
        val user = UUID.randomUUID()
        val f = flight(user)
        val store = FakeTrackStore()
        var sample = LiveFlightObservation("TEST_LIVE", latitude = 49.0, longitude = 10.0,
            groundSpeedKmh = 800, altitudeMeters = 10500, observedAt = now)
        val provider = object : LiveFlightTrackingProvider {
            override val enabled = true
            override val providerCode = "TEST_LIVE"
            override fun fetch(context: LiveFlightLookupContext) = sample
        }
        fun read(at: Instant) = LiveFlightJourneyService(
            FakeFlightRepo(listOf(f)), catalog, store, provider, SimpleMeterRegistry(), Clock.fixed(at, ZoneOffset.UTC)
        ).getJourney(user, f.id)

        assertEquals(PositionSource.LIVE_OBSERVED.name, read(now).positionSource)
        val later = now.plusSeconds(600)
        sample = LiveFlightObservation("TEST_LIVE", observedAt = later)
        val stale = read(later)
        assertEquals(PositionSource.LAST_KNOWN.name, stale.positionSource)
        assertEquals(600L, stale.currentPosition?.freshnessSeconds)
        assertNull(stale.currentPosition?.groundSpeedKmh)
    }

    @Test
    fun `same numbered route on the same UTC day keeps different scheduled legs isolated`() {
        val now = Instant.parse("2026-12-22T12:00:00Z")
        val user = UUID.randomUUID()
        val first = flight(user)
        val second = flight(user, depUtc = Instant.parse("2026-12-22T11:00:00Z"), arrUtc = Instant.parse("2026-12-22T15:00:00Z"))
        val calls = AtomicInteger()
        val provider = object : LiveFlightTrackingProvider {
            override val enabled = true
            override val providerCode = "TEST_LIVE"
            override fun fetch(context: LiveFlightLookupContext): LiveFlightObservation {
                val count = calls.incrementAndGet()
                return LiveFlightObservation(providerCode, latitude = 49.0 + count, longitude = 10.0, observedAt = now)
            }
        }
        val service = LiveFlightJourneyService(
            FakeFlightRepo(listOf(first, second)), catalog, FakeTrackStore(), provider, SimpleMeterRegistry(), Clock.fixed(now, ZoneOffset.UTC)
        )
        assertEquals(50.0, service.getJourney(user, first.id).currentPosition?.latitude)
        assertEquals(51.0, service.getJourney(user, second.id).currentPosition?.latitude)
        assertEquals(50.0, service.getJourney(user, first.id).currentPosition?.latitude)
        assertEquals(2, calls.get())
    }

    @Test
    fun `future sample and disabled provider never produce live telemetry or infer arrival`() {
        val now = Instant.parse("2026-12-22T15:00:00Z")
        val user = UUID.randomUUID()
        val f = flight(user)
        val store = FakeTrackStore()
        val key = LiveFlightKey("AY1654", f.candidate.scheduledDeparture.instant.atZone(ZoneOffset.UTC).toLocalDate(), "BCN", "HEL", f.candidate.scheduledDeparture.instant)
        val track = StoredLiveFlightTrack(
            id = UUID.randomUUID(), key = key, providerCode = "TEST_LIVE", operationalStatus = "ENROUTE",
            phase = "CRUISING", latitude = 49.0, longitude = 10.0, altitudeMeters = 10500,
            groundSpeedKmh = 800, headingDegrees = 42.0, verticalSpeedMps = 0.0, observedAt = now.plusSeconds(10),
            revisedDepartureAt = null, revisedArrivalAt = null, runwayDepartureAt = null, runwayArrivalAt = null,
            actualDestinationIata = null, aircraftRegistration = null, lastPolledAt = now,
            nextPollAfter = now.plusSeconds(60), trackingStopped = false
        )
        store.upsert(track, emptyList())
        val clock = Clock.fixed(now, ZoneOffset.UTC)
        val enabledProvider = object : LiveFlightTrackingProvider {
            override val enabled = true
            override val providerCode = "TEST_LIVE"
            override fun fetch(context: LiveFlightLookupContext): LiveFlightObservation? = error("Fresh cache must not poll")
        }
        val enabled = LiveFlightJourneyService(FakeFlightRepo(listOf(f)), catalog, store, enabledProvider, SimpleMeterRegistry(), clock)
        val future = enabled.getJourney(user, f.id)
        assertEquals(PositionSource.ESTIMATED.name, future.positionSource)
        assertEquals("UNKNOWN", future.phase)
        assertNull(future.currentPosition?.groundSpeedKmh)

        store.upsert(track.copy(observedAt = now.minusSeconds(30)), emptyList())
        val disabled = LiveFlightJourneyService(
            FakeFlightRepo(listOf(f)), catalog, store, NoOpLiveFlightTrackingProvider(), SimpleMeterRegistry(), clock
        ).getJourney(user, f.id)
        assertEquals(PositionSource.LAST_KNOWN.name, disabled.positionSource)
        assertNull(disabled.currentPosition?.groundSpeedKmh)
        assertNull(disabled.currentPosition?.altitudeMeters)
    }

    @Test
    fun `rejects future and reversed runway times but retains valid observed milestones`() {
        val now = Instant.parse("2026-12-22T12:00:00Z")
        val user = UUID.randomUUID()
        val f = flight(user, status = FlightStatus.DIVERTED)
        val store = FakeTrackStore()
        val dep = now.minusSeconds(600)
        val arr = now.plusSeconds(660)
        var sample = LiveFlightObservation("TEST_LIVE", operationalStatus = "DIVERTED",
            runwayDepartureAt = dep, runwayArrivalAt = dep.minusSeconds(1))
        val provider = object : LiveFlightTrackingProvider {
            override val enabled = true
            override val providerCode = "TEST_LIVE"
            override fun fetch(context: LiveFlightLookupContext) = sample
        }
        fun read(at: Instant) = LiveFlightJourneyService(
            FakeFlightRepo(listOf(f)), catalog, store, provider, SimpleMeterRegistry(), Clock.fixed(at, ZoneOffset.UTC)
        ).getJourney(user, f.id)

        val first = read(now)
        assertEquals(dep.toString(), first.actualDepartureUtc)
        assertNull(first.actualArrivalUtc)
        assertNotNull(first.pollAfterSeconds)

        sample = sample.copy(runwayDepartureAt = null, runwayArrivalAt = now.plusSeconds(10_000))
        val second = read(now.plusSeconds(600))
        assertEquals(dep.toString(), second.actualDepartureUtc)
        assertNull(second.actualArrivalUtc)

        sample = sample.copy(runwayArrivalAt = arr)
        val third = read(now.plusSeconds(1200))
        assertEquals(arr.toString(), third.actualArrivalUtc)

        sample = sample.copy(runwayArrivalAt = null)
        val fourth = read(now.plusSeconds(1800))
        assertEquals(dep.toString(), fourth.actualDepartureUtc)
        assertEquals(arr.toString(), fourth.actualArrivalUtc)
    }

    @Test
    fun `completed flight stops polling permanently after initial fetch`() {
        val now = Instant.parse("2026-12-25T12:00:00Z")
        val u = UUID.randomUUID()
        val f = flight(u, status = FlightStatus.COMPLETED)
        val calls = AtomicInteger(0)
        val provider = object : LiveFlightTrackingProvider {
            override val providerCode = "TEST_LIVE"
            override val enabled = true
            override fun fetch(context: LiveFlightLookupContext): LiveFlightObservation {
                calls.incrementAndGet()
                return LiveFlightObservation(
                    providerCode = providerCode,
                    operationalStatus = "ARRIVED",
                    historicalTrack = listOf(
                        TrackPointSnapshot(Instant.parse("2026-12-22T10:00:00Z"), bcn.latitude!!, bcn.longitude!!, 0, 250, 35.0),
                        TrackPointSnapshot(Instant.parse("2026-12-22T14:00:00Z"), hel.latitude!!, hel.longitude!!, 0, 240, 35.0)
                    )
                )
            }
        }
        val service = LiveFlightJourneyService(
            FakeFlightRepo(listOf(f)), catalog, FakeTrackStore(), provider, SimpleMeterRegistry(), Clock.fixed(now, ZoneOffset.UTC)
        )

        val first = service.getJourney(u, f.id)
        val second = service.getJourney(u, f.id)
        assertEquals(1, calls.get())
        assertEquals(PositionSource.RECORDED_TRAJECTORY.name, first.positionSource)
        assertEquals(PositionSource.RECORDED_TRAJECTORY.name, second.positionSource)
        assertTrue(first.replayAvailable)
        assertNull(first.pollAfterSeconds)
    }

    @Test
    fun `airborne diverted flight continues polling and does not report completed`() {
        val now = Instant.parse("2026-12-22T12:00:00Z")
        val u = UUID.randomUUID()
        val f = flight(u, status = FlightStatus.PLANNED)
        val provider = object : LiveFlightTrackingProvider {
            override val providerCode = "TEST_LIVE"
            override val enabled = true
            override fun fetch(context: LiveFlightLookupContext): LiveFlightObservation = LiveFlightObservation(
                providerCode = providerCode,
                operationalStatus = "DIVERTED",
                actualDestinationIata = "HEL",
                latitude = 49.0, longitude = 10.0,
                altitudeMeters = 9000, groundSpeedKmh = 780, headingDegrees = 45.0,
                observedAt = now.minusSeconds(20)
            )
        }
        val service = LiveFlightJourneyService(
            FakeFlightRepo(listOf(f)), catalog, FakeTrackStore(), provider, SimpleMeterRegistry(), Clock.fixed(now, ZoneOffset.UTC)
        )
        val dto = service.getJourney(u, f.id)
        assertEquals(PositionSource.LIVE_OBSERVED.name, dto.positionSource)
        assertNotNull(dto.pollAfterSeconds, "Airborne diverted flight must keep polling until landing")
        assertTrue((dto.progress.distanceRemainingKm ?: 0.0) > 0.0)
    }
}
