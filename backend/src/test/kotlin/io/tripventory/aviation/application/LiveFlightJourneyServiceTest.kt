package io.tripventory.aviation.application

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.tripventory.aviation.domain.FlightActivity
import io.tripventory.aviation.domain.FlightCandidate
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightTime
import io.tripventory.aviation.infrastructure.jdbc.StoredLiveFlightTrack
import io.tripventory.common.ServiceUnavailableException
import io.tripventory.geography.application.AirportCatalog
import io.tripventory.geography.domain.Airport
import io.tripventory.shared.domain.ActivityInterval
import io.tripventory.shared.domain.ActivityRelation
import io.tripventory.shared.flight.journey.PositionSource
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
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
        override fun findForRarity(ids: Set<UUID>, languageTag: String): List<Airport> = airports.values.filter { it.geoEntityId in ids }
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

    private class FakeFlightRepo(
        items: List<FlightActivity>,
        private val dateOnlyItems: List<io.tripventory.aviation.domain.DateOnlyFlight> = emptyList(),
        private val physicalIds: Triple<UUID, UUID, UUID?>? = null
    ) : FlightActivityRepository {
        private val byId = items.associateBy { it.userId to it.id }.toMutableMap()
        override fun lockUserTimeline(userId: UUID) {}
        override fun findByProviderCandidate(userId: UUID, providerCode: String, candidateId: String): FlightActivity? = null
        override fun findActiveTimelineIntervals(userId: UUID): List<ActivityInterval> = emptyList()
        override fun findRelationsForUser(userId: UUID): List<ActivityRelation> = emptyList()
        override fun save(activity: FlightActivity): FlightActivity = activity.also { byId[activity.userId to activity.id] = it }
        override fun findAllForUser(userId: UUID): List<FlightActivity> = byId.values.filter { it.userId == userId }
        override fun findByIdForUser(userId: UUID, flightId: UUID): FlightActivity? = byId[userId to flightId]
        override fun journeyAirportIds(userId: UUID, flightId: UUID): Triple<UUID, UUID, UUID?>? = physicalIds
        override fun scheduledAirportIds(userId: UUID, flightId: UUID): Pair<UUID, UUID>? =
            physicalIds?.takeIf { byId.containsKey(userId to flightId) }?.let { it.first to it.second }
        override fun findDateOnlyForUser(userId: UUID): List<io.tripventory.aviation.domain.DateOnlyFlight> =
            dateOnlyItems.filter { it.userId == userId }
    }

    private class FakeTrackStore : LiveFlightTrackStore {
        private val rows = ConcurrentHashMap<String, StoredLiveFlightTrack>()
        override fun findByKey(key: LiveFlightKey, includePoints: Boolean): StoredLiveFlightTrack? = rows[key.cacheKey()]
        override fun upsert(
            track: StoredLiveFlightTrack,
            newPoints: List<TrackPointSnapshot>,
        ): StoredLiveFlightTrack {
            val prev = rows[track.key.cacheKey()]
            val mergedPts = (prev?.points.orEmpty() + newPoints).distinctBy { it.recordedAt }.sortedBy { it.recordedAt }
            val stored = track.copy(points = mergedPts)
            rows[track.key.cacheKey()] = stored
            return stored
        }
    }

    @Test
    fun `missing saved physical airport never falls back to current IATA holder or spends provider quota`() {
        val owner = UUID.randomUUID()
        val item = flight(owner)
        val missing = UUID.randomUUID()
        val calls = AtomicInteger()
        val provider = object : LiveFlightTrackingProvider {
            override val enabled = true
            override val providerCode = "AERODATABOX"
            override fun fetch(context: LiveFlightLookupContext): LiveFlightObservation? {
                calls.incrementAndGet()
                return null
            }
        }
        val service = LiveFlightJourneyService(
            FakeFlightRepo(listOf(item), physicalIds = Triple(missing, hel.geoEntityId, null)),
            catalog, FakeTrackStore(), provider, SimpleMeterRegistry(),
            Clock.fixed(Instant.parse("2026-12-22T12:00:00Z"), ZoneOffset.UTC)
        )
        val dto = service.getJourney(owner, item.id)
        assertNull(dto.origin)
        assertNotNull(dto.destination)
        assertEquals(PositionSource.UNAVAILABLE.name, dto.positionSource)
        assertNull(dto.pollAfterSeconds)
        assertEquals(0, calls.get())
    }

    @Test
    fun `timed historical flight retains saved airport and original ticket code after reassignment`() {
        val owner = UUID.randomUUID()
        val item = flight(owner, status = FlightStatus.COMPLETED)
        val oldAirport = bcn.copy(geoEntityId = UUID.randomUUID(), iataCode = null, name = "Historic terminal", lifecycleStatus = "CLOSED")
        val historicalCatalog = object : AirportCatalog by catalog {
            override fun findForRarity(ids: Set<UUID>, languageTag: String): List<Airport> =
                listOf(oldAirport, hel).filter { it.geoEntityId in ids }
        }
        val service = LiveFlightJourneyService(
            FakeFlightRepo(listOf(item), physicalIds = Triple(oldAirport.geoEntityId, hel.geoEntityId, null)),
            historicalCatalog, FakeTrackStore(), NoOpLiveFlightTrackingProvider(), SimpleMeterRegistry(),
            Clock.fixed(Instant.parse("2026-12-22T16:00:00Z"), ZoneOffset.UTC)
        )
        val origin = assertNotNull(service.getJourney(owner, item.id).origin)
        assertEquals("Historic terminal", origin.name)
        assertEquals("BCN", origin.iataCode)
    }

    @Test
    fun `missing saved diverted destination never substitutes scheduled destination`() {
        val owner = UUID.randomUUID()
        val item = flight(owner, FlightStatus.DIVERTED).copy(actualDestinationIata = "BCN")
        val service = LiveFlightJourneyService(
            FakeFlightRepo(listOf(item), physicalIds = Triple(bcn.geoEntityId, hel.geoEntityId, UUID.randomUUID())),
            catalog, FakeTrackStore(), NoOpLiveFlightTrackingProvider(), SimpleMeterRegistry(),
            Clock.fixed(Instant.parse("2026-12-22T16:00:00Z"), ZoneOffset.UTC)
        )
        val dto = service.getJourney(owner, item.id)
        assertNull(dto.actualDestination)
        assertEquals(PositionSource.UNAVAILABLE.name, dto.positionSource)
        assertNull(dto.progress.totalDistanceKm)
    }

    @Test
    fun `completed Wingbits flight never fetches history on read or without archival rights`() {
        val owner = UUID.randomUUID()
        val completed = flight(owner, FlightStatus.COMPLETED)
        var requests = 0
        val provider = object : LiveFlightTrackingProvider {
            override val enabled = true
            override val providerCode = "WINGBITS"
            override fun fetch(context: LiveFlightLookupContext): LiveFlightObservation? {
                requests++
                return null
            }
        }
        val service = LiveFlightJourneyService(
            FakeFlightRepo(listOf(completed)), catalog, FakeTrackStore(), provider, SimpleMeterRegistry(),
            Clock.fixed(Instant.parse("2026-12-22T16:00:00Z"), ZoneOffset.UTC)
        )
        assertEquals("NONE", service.getJourney(owner, completed.id).archiveState)
        assertEquals("RESTRICTED", service.getJourney(owner, completed.id, download = true).archiveState)
        assertEquals(0, requests)
    }

    @Test
    fun `cold outage and delayed history both reserve a retry window`() {
        val owner = UUID.randomUUID()
        for (history in listOf(false, true)) {
            val item = flight(owner, if (history) FlightStatus.COMPLETED else FlightStatus.PLANNED)
            val now = Instant.parse(if (history) "2026-12-22T15:00:00Z" else "2026-12-22T12:00:00Z")
            val store = FakeTrackStore()
            var attempts = 0
            val provider = object : LiveFlightTrackingProvider {
                override val providerCode = "TEST_LIVE"
                override val enabled = true
                override fun fetch(context: LiveFlightLookupContext): LiveFlightObservation? {
                    attempts++
                    if (!history) throw ServiceUnavailableException("Outage")
                    return null
                }
            }
            fun read(at: Instant) = LiveFlightJourneyService(
                FakeFlightRepo(listOf(item)), catalog, store, provider, SimpleMeterRegistry(), Clock.fixed(at, ZoneOffset.UTC)
            ).getJourney(owner, item.id)
            read(now)
            read(now.plusSeconds(60))
            assertEquals(1, attempts)
            read(now.plusSeconds(1801))
            assertEquals(2, attempts)
        }
    }

    @Test
    fun `two users viewing same flight share cache and coalesce concurrent upstream calls`() {
        val now = Instant.parse("2026-12-22T12:00:00Z")
        val u1 = UUID.randomUUID()
        val u2 = UUID.randomUUID()
        val f1 = flight(u1)
        val f2 = flight(u2)
        val pollCount = AtomicInteger(0)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val provider = object : LiveFlightTrackingProvider {
            override val providerCode = "TEST_LIVE"
            override val enabled = true
            override fun fetch(context: LiveFlightLookupContext): LiveFlightObservation {
                pollCount.incrementAndGet()
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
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

        var res1: String? = null
        var res2: String? = null
        val t1 = Thread { res1 = service.getJourney(u1, f1.id).positionSource }
        val t2 = Thread { res2 = service.getJourney(u2, f2.id).positionSource }
        t1.start()
        check(entered.await(5, TimeUnit.SECONDS))
        t2.start()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (t2.state != Thread.State.BLOCKED && System.nanoTime() < deadline) Thread.onSpinWait()
        release.countDown()
        t1.join(5000)
        t2.join(5000)
        assertEquals(PositionSource.LIVE_OBSERVED.name, res1)
        assertEquals(PositionSource.LIVE_OBSERVED.name, res2)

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

        // Wingbits has no live cache. Switching to it must not resurrect the previous provider.
        val historyOnly = object : LiveFlightTrackingProvider {
            override val enabled = true
            override val providerCode = "WINGBITS"
            override fun fetch(context: LiveFlightLookupContext): LiveFlightObservation? = error("Unexpected poll")
        }
        val switched = LiveFlightJourneyService(
            FakeFlightRepo(listOf(f)), catalog, store, historyOnly, SimpleMeterRegistry(), clock
        ).getJourney(user, f.id)
        assertEquals(PositionSource.ESTIMATED.name, switched.positionSource)
        assertNull(switched.providerCode)
        assertTrue(switched.flownTrack.isEmpty())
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
    fun `completed delayed flight forwards actual times without changing scheduled identity`() {
        val user = UUID.randomUUID()
        val planned = flight(user, status = FlightStatus.COMPLETED)
        val dep = planned.candidate.scheduledDeparture.instant.plusSeconds(10_800)
        val arr = planned.candidate.scheduledArrival.instant.plusSeconds(10_800)
        fun utcTime(at: Instant) = FlightTime(LocalDateTime.ofInstant(at, ZoneOffset.UTC), ZoneId.of("UTC"), ZoneOffset.UTC, at)
        val item = planned.copy(actualDeparture = utcTime(dep), actualArrival = utcTime(arr))
        var seen: LiveFlightLookupContext? = null
        val provider = object : LiveFlightTrackingProvider {
            override val providerCode = "TEST_LIVE"
            override val enabled = true
            override fun fetch(context: LiveFlightLookupContext): LiveFlightObservation? {
                seen = context
                return null
            }
        }
        LiveFlightJourneyService(FakeFlightRepo(listOf(item)), catalog, FakeTrackStore(), provider,
            SimpleMeterRegistry(), Clock.fixed(arr.plusSeconds(3600), ZoneOffset.UTC)).getJourney(user, item.id)
        val matched = assertNotNull(seen)
        assertTrue(matched.historical)
        assertEquals(planned.candidate.scheduledDeparture.instant, matched.key.scheduledDepartureAt)
        assertEquals(dep, matched.actualDepartureAt)
        assertEquals(arr, matched.actualArrivalAt)
    }

    @Test
    fun `completed journey reuses confirmed cached detail without a paid refresh`() {
        val user = UUID.randomUUID()
        val item = flight(user, FlightStatus.COMPLETED)
        val actual = item.candidate.scheduledArrival.instant.minusSeconds(480)
        val repo = FakeFlightRepo(listOf(item), physicalIds = Triple(bcn.geoEntityId, hel.geoEntityId, null))
        val detailCalls = AtomicInteger()
        val trackCalls = AtomicInteger()
        val detail = FlightDetailTimes(repo, listOf(FlightDetailTimesProvider {
            detailCalls.incrementAndGet()
            io.tripventory.shared.api.FlightDetailTimesDto(
                scheduledDeparture = item.candidate.scheduledDeparture.localDateTime.toString(),
                scheduledDepartureUtc = item.candidate.scheduledDeparture.instant.toString(),
                confirmedRunwayArrivalUtc = actual.toString(), operationalStatus = "ARRIVED",
            )
        }))
        val provider = object : LiveFlightTrackingProvider {
            override val enabled = true
            override val providerCode = "AERODATABOX"
            override fun fetch(context: LiveFlightLookupContext): LiveFlightObservation? {
                trackCalls.incrementAndGet()
                return null
            }
        }
        val service = LiveFlightJourneyService(repo, catalog, FakeTrackStore(), provider,
            SimpleMeterRegistry(), Clock.fixed(actual.plusSeconds(3600), ZoneOffset.UTC), detailTimes = detail)
        assertNull(service.getJourney(user, item.id).actualArrivalUtc)
        assertEquals(0, detailCalls.get())
        detail.refresh(user, item.id)
        assertEquals(actual.toString(), service.getJourney(user, item.id).actualArrivalUtc)
        assertEquals(1, detailCalls.get())
        assertEquals(0, trackCalls.get())
        // No provider retention has been authorized for durable personal history.
        // A fresh cache must not pretend to have a confirmation or make a paid call.
        val coldDetail = FlightDetailTimes(repo, listOf(FlightDetailTimesProvider {
            error("A completed journey must not refresh detail automatically")
        }))
        val coldService = LiveFlightJourneyService(repo, catalog, FakeTrackStore(), provider,
            SimpleMeterRegistry(), Clock.fixed(actual.plusSeconds(3600), ZoneOffset.UTC), detailTimes = coldDetail)
        assertNull(coldService.getJourney(user, item.id).actualArrivalUtc)
        val changed = item.copy(candidate = item.candidate.copy(
            scheduledDeparture = FlightTime.resolve(item.candidate.scheduledDeparture.localDateTime.plusMinutes(5), ZoneOffset.UTC)))
        repo.save(changed)
        assertNull(service.getJourney(user, item.id).actualArrivalUtc)
        assertEquals(1, detailCalls.get())
        val manual = actual.plusSeconds(60)
        repo.save(item.copy(actualArrival = FlightTime.resolve(LocalDateTime.ofInstant(manual, ZoneOffset.UTC), ZoneOffset.UTC)))
        assertEquals(manual.toString(), service.getJourney(user, item.id).actualArrivalUtc)
        assertEquals(manual.toString(), coldService.getJourney(user, item.id).actualArrivalUtc)
        assertEquals(0, trackCalls.get())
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

    @Test
    fun `date-only COMPLETED and DIVERTED flights report honest phases and replay eligibility`() {
        val now = Instant.parse("2026-12-22T12:00:00Z")
        val u = UUID.randomUUID()
        val completed = io.tripventory.aviation.domain.DateOnlyFlight(
            id = UUID.randomUUID(), userId = u, candidateId = "c1", flightNumber = "AY1", carrierCode = "AY",
            originIata = "BCN", destinationIata = "HEL",
            departureDate = java.time.LocalDate.of(2025, 6, 1), arrivalDate = java.time.LocalDate.of(2025, 6, 1),
            createdAt = now, status = FlightStatus.COMPLETED
        )
        val diverted = completed.copy(id = UUID.randomUUID(), candidateId = "c2", status = FlightStatus.DIVERTED, actualDestinationIata = "BCN")
        val service = LiveFlightJourneyService(
            FakeFlightRepo(emptyList(), listOf(completed, diverted)), catalog, FakeTrackStore(),
            NoOpLiveFlightTrackingProvider(), SimpleMeterRegistry(), Clock.fixed(now, ZoneOffset.UTC)
        )
        val completedDto = service.getJourney(u, completed.id)
        assertEquals("LANDED", completedDto.phase)
        assertEquals(PositionSource.ESTIMATED_HISTORICAL_ROUTE.name, completedDto.positionSource)
        assertEquals(true, completedDto.replayAvailable)

        val divertedDto = service.getJourney(u, diverted.id)
        assertEquals("DIVERTED", divertedDto.phase)
    }

    @Test
    fun `pre-departure flight outside 3h window skips upstream poll and CANCELLED timed flight never polls`() {
        val now = Instant.parse("2026-12-22T06:00:00Z")
        val u = UUID.randomUUID()
        val farFuture = flight(u, depUtc = now.plusSeconds(4 * 3600L), arrUtc = now.plusSeconds(6 * 3600L))
        val cancelled = flight(u, status = FlightStatus.CANCELLED, depUtc = now, arrUtc = now.plusSeconds(3600L))
        val calls = AtomicInteger(0)
        val provider = object : LiveFlightTrackingProvider {
            override val providerCode = "TEST_LIVE"
            override val enabled = true
            override fun fetch(context: LiveFlightLookupContext): LiveFlightObservation? {
                calls.incrementAndGet()
                return null
            }
        }
        val service = LiveFlightJourneyService(
            FakeFlightRepo(listOf(farFuture, cancelled)), catalog, FakeTrackStore(), provider, SimpleMeterRegistry(), Clock.fixed(now, ZoneOffset.UTC)
        )
        assertEquals(PositionSource.ESTIMATED.name, service.getJourney(u, farFuture.id).positionSource)
        assertEquals("CANCELLED", service.getJourney(u, cancelled.id).phase)
        assertEquals(0, calls.get())
    }
}
