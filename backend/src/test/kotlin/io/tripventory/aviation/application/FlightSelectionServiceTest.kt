package io.tripventory.aviation.application

import io.tripventory.aviation.domain.FlightActivity
import io.tripventory.aviation.domain.FlightCandidate
import io.tripventory.aviation.domain.FlightSearchCriteria
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightTime
import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.geography.application.AirportCatalog
import io.tripventory.geography.application.AirportCatalogService
import io.tripventory.geography.domain.Airport
import io.tripventory.shared.domain.ActivityId
import io.tripventory.shared.domain.ActivityInterval
import io.tripventory.shared.domain.ActivityKind
import io.tripventory.shared.domain.ActivityRelation
import io.tripventory.shared.domain.ActivityStatus
import io.tripventory.shared.domain.TemporalRange
import io.tripventory.shared.domain.UserId
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FlightSelectionServiceTest {
    private val userId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val candidate = demoCandidate()

    @Test
    fun `selection locks timeline and creates a planned flight`() {
        val repository = FakeFlightRepository()
        val service = service(repository)

        val saved = service.select(userId, candidate.providerCode, candidate.candidateId)

        assertTrue(repository.lockedUsers.contains(userId))
        assertEquals(FlightStatus.PLANNED, saved.status)
        assertEquals(candidate.candidateId, saved.candidate.candidateId)
        assertEquals(1, repository.saved.size)
    }

    @Test
    fun `get returns only the owner's flight and hides everyone else's`() {
        val repository = FakeFlightRepository()
        val service = service(repository)
        val saved = service.select(userId, candidate.providerCode, candidate.candidateId)

        assertEquals(saved.id, service.get(userId, saved.id).id)
        assertFailsWith<NotFoundException> { service.get(UUID.randomUUID(), saved.id) }
        assertFailsWith<NotFoundException> { service.get(userId, UUID.randomUUID()) }
    }

    @Test
    fun `same provider candidate is idempotent and is not saved twice`() {
        val repository = FakeFlightRepository()
        val service = service(repository)

        val first = service.select(userId, candidate.providerCode, candidate.candidateId)
        val second = service.select(userId, candidate.providerCode, candidate.candidateId)

        assertEquals(first.id, second.id)
        assertEquals(1, repository.saved.size)
        assertEquals(2, repository.lockCount)
    }

    @Test
    fun `unexplained overlap is rejected before repository save`() {
        val existing = ActivityInterval(
            id = ActivityId("car-trip-1"),
            userId = UserId(userId.toString()),
            kind = ActivityKind.CAR_TRIP,
            status = ActivityStatus.COMPLETED,
            range = TemporalRange(
                candidate.scheduledDeparture.instant.toEpochMilli() - 60_000,
                candidate.scheduledArrival.instant.toEpochMilli() + 60_000
            )
        )
        val repository = FakeFlightRepository(intervals = listOf(existing))
        val service = service(repository)

        assertFailsWith<ConflictException> {
            service.select(userId, candidate.providerCode, candidate.candidateId)
        }
        assertTrue(repository.saved.isEmpty())
    }

    @Test
    fun `another user's overlapping activity does not block flight`() {
        val otherUserActivity = ActivityInterval(
            id = ActivityId("other-users-car"),
            userId = UserId("22222222-2222-4222-8222-222222222222"),
            kind = ActivityKind.CAR_TRIP,
            status = ActivityStatus.COMPLETED,
            range = TemporalRange(
                candidate.scheduledDeparture.instant.toEpochMilli() - 60_000,
                candidate.scheduledArrival.instant.toEpochMilli() + 60_000
            )
        )
        val repository = FakeFlightRepository(intervals = listOf(otherUserActivity))

        val saved = service(repository).select(userId, candidate.providerCode, candidate.candidateId)

        assertEquals(FlightStatus.PLANNED, saved.status)
        assertEquals(1, repository.saved.size)
    }

    @Test
    fun `unknown or expired candidate is not saved`() {
        val repository = FakeFlightRepository()
        val missingProvider = FakeFlightProvider(candidate.copy(candidateId = "another-candidate"))
        val service = service(repository, missingProvider)

        assertFailsWith<io.tripventory.common.NotFoundException> {
            service.select(userId, candidate.providerCode, candidate.candidateId)
        }
        assertTrue(repository.saved.isEmpty())
    }

    private fun service(
        repository: FakeFlightRepository,
        provider: FakeFlightProvider = FakeFlightProvider(candidate)
    ): FlightSelectionService {
        val airportCatalog = object : AirportCatalog {
            private val airports = listOf(airport("KRK"), airport("FRA")).associateBy { it.iataCode }
            override fun findByIataCode(iataCode: String): Airport? = airports[iataCode]
            override fun search(query: String, limit: Int, languageTag: String): List<Airport> = airports.values.filter { it.iataCode?.contains(query, ignoreCase = true) == true }.take(limit)
        }
        val searchService = FlightSearchService(AirportCatalogService(airportCatalog), listOf(provider))
        return FlightSelectionService(searchService, repository)
    }

    private fun airport(code: String) = Airport(
        geoEntityId = UUID.nameUUIDFromBytes(code.toByteArray()),
        iataCode = code,
        icaoCode = null,
        name = "$code Airport",
        cityName = null,
        countryName = null,
        latitude = null,
        longitude = null,
        lifecycleStatus = "ACTIVE"
    )

    private fun demoCandidate(): FlightCandidate {
        val departure = FlightTime.resolve(LocalDateTime.parse("2027-06-15T06:30:00"), ZoneId.of("Europe/Warsaw"))
        val arrival = FlightTime.resolve(LocalDateTime.parse("2027-06-15T08:05:00"), ZoneId.of("Europe/Berlin"))
        return FlightCandidate(
            providerCode = "UNIT_TEST",
            candidateId = "unit:TV1001:2027-06-15",
            flightNumber = "TV1001",
            marketingCarrierCode = "TV",
            operatingCarrierCode = "TV",
            originIata = "KRK",
            destinationIata = "FRA",
            scheduledDeparture = departure,
            scheduledArrival = arrival,
            aircraftTypeCode = "A320",
            dataQualityLabel = "TEST_FIXTURE"
        )
    }

    private class FakeFlightProvider(private val candidate: FlightCandidate) : FlightSearchProvider {
        override val providerCode: String = candidate.providerCode
        override fun search(criteria: FlightSearchCriteria): List<FlightCandidate> =
            if (candidate.originIata == criteria.originIata && candidate.destinationIata == criteria.destinationIata && candidate.localDepartureDate() == criteria.departureDate) listOf(candidate) else emptyList()
        override fun resolve(candidateId: String): FlightCandidate? = candidate.takeIf { it.candidateId == candidateId }
    }

    private class FakeFlightRepository(
        private val intervals: List<ActivityInterval> = emptyList()
    ) : FlightActivityRepository {
        val saved = mutableListOf<FlightActivity>()
        val lockedUsers = mutableListOf<UUID>()
        var lockCount = 0

        override fun lockUserTimeline(userId: UUID) {
            lockedUsers += userId
            lockCount++
        }

        override fun findByProviderCandidate(userId: UUID, providerCode: String, candidateId: String): FlightActivity? =
            saved.firstOrNull { it.userId == userId && it.candidate.providerCode == providerCode && it.candidate.candidateId == candidateId }

        override fun findActiveTimelineIntervals(userId: UUID): List<ActivityInterval> =
            intervals.filter { it.userId.value == userId.toString() } + saved
                .filter { it.userId == userId }
                .map {
                    ActivityInterval(
                        ActivityId(it.id.toString()), UserId(it.userId.toString()), ActivityKind.FLIGHT,
                        ActivityStatus.valueOf(it.status.name),
                        TemporalRange(it.candidate.scheduledDeparture.instant.toEpochMilli(), it.candidate.scheduledArrival.instant.toEpochMilli())
                    )
                }

        override fun findRelationsForUser(userId: UUID): List<ActivityRelation> = emptyList()

        override fun save(activity: FlightActivity): FlightActivity {
            saved += activity
            return activity
        }

        override fun findAllForUser(userId: UUID): List<FlightActivity> = saved.filter { it.userId == userId }

        override fun findByIdForUser(userId: UUID, flightId: UUID): FlightActivity? =
            saved.firstOrNull { it.userId == userId && it.id == flightId }
    }
}
