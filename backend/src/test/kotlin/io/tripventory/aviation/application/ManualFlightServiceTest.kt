package io.tripventory.aviation.application

import io.tripventory.aviation.domain.FlightActivity
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.geography.application.AirportCatalog
import io.tripventory.geography.application.AirportCatalogService
import io.tripventory.geography.application.AirportCodeLineage
import io.tripventory.geography.application.ConfirmedClosure
import io.tripventory.geography.application.HistoricalAirportResolver
import io.tripventory.geography.application.IataHolding
import io.tripventory.geography.domain.Airport
import io.tripventory.shared.domain.ActivityId
import io.tripventory.shared.domain.ActivityInterval
import io.tripventory.shared.domain.ActivityKind
import io.tripventory.shared.domain.ActivityRelation
import io.tripventory.shared.domain.ActivityStatus
import io.tripventory.shared.domain.TemporalRange
import io.tripventory.shared.domain.UserId
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ManualFlightServiceTest {
    private val userId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val now = Instant.parse("2027-01-10T12:00:00Z")

    private fun command(
        id: UUID = UUID.randomUUID(),
        number: String = "LO 3912",
        origin: String = "KRK",
        destination: String = "FRA",
        dep: ManualFlightMoment = ManualFlightMoment("2026-12-20T06:30"),
        arr: ManualFlightMoment = ManualFlightMoment("2026-12-20T08:05"),
        status: FlightStatus = FlightStatus.COMPLETED
    ) = ManualFlightCommand(id, number, origin, destination, dep, arr, status)

    private class Fixture(intervals: List<ActivityInterval> = emptyList(), now: Instant) {
        val repository = FakeRepository(intervals)
        val service = ManualFlightService(HistoricalAirportResolver(AirportCatalogService(catalog), NoLineage), repository, Clock.fixed(now, ZoneOffset.UTC))
    }

    private fun fixture(intervals: List<ActivityInterval> = emptyList()) = Fixture(intervals, now)

    @Test
    fun `a planned timed flight can be saved without a flight number`() {
        val f = fixture()

        val result = f.service.create(userId, command(number = "", status = FlightStatus.PLANNED))

        assertEquals("", result.activity!!.candidate.flightNumber)
    }

    @Test
    fun `creates a flight with zones from the catalogue and a normalized flight number`() {
        val f = fixture()

        val result = f.service.create(userId, command())

        assertTrue(result.created)
        val c = result.activity!!.candidate
        assertEquals("LO3912", c.flightNumber)
        assertEquals("MANUAL", c.providerCode)
        assertEquals("MANUAL_ENTRY", c.dataQualityLabel)
        assertEquals("Europe/Warsaw", c.scheduledDeparture.zoneId.id)
        assertEquals("Europe/Berlin", c.scheduledArrival.zoneId.id)
        assertEquals(Instant.parse("2026-12-20T05:30:00Z"), c.scheduledDeparture.instant)
        assertEquals(Instant.parse("2026-12-20T07:05:00Z"), c.scheduledArrival.instant)
        assertEquals(FlightStatus.COMPLETED, result.activity.status)
        assertTrue(f.repository.locked.contains(userId))
    }

    @Test
    fun `a completed manual flight records its times as actual times with manual provenance, a planned one does not`() {
        val f = fixture()
        val completed = f.service.create(userId, command()).activity!!
        assertEquals(completed.candidate.scheduledDeparture.instant, completed.actualDeparture?.instant)
        assertEquals(completed.candidate.scheduledArrival.instant, completed.actualArrival?.instant)
        assertEquals("MANUAL_USER", completed.provenance.actualDeparture)
        assertEquals("MANUAL_USER", completed.provenance.actualArrival)

        val planned = f.service.create(userId, command(id = UUID.randomUUID(), dep = ManualFlightMoment("2027-02-20T06:30"), arr = ManualFlightMoment("2027-02-20T08:05"), status = FlightStatus.PLANNED)).activity!!
        assertEquals(null, planned.actualDeparture)
        assertEquals(null, planned.provenance.actualArrival)
    }

    @Test
    fun `a request id whose flight was deleted is a conflict, not a database error`() {
        val f = fixture()
        val id = UUID.randomUUID()
        f.repository.deletedCandidateIds += id.toString()

        assertFailsWith<ConflictException> { f.service.create(userId, command(id = id)) }
        assertTrue(f.repository.saved.isEmpty())
    }

    @Test
    fun `the same request id returns the stored flight without a second write`() {
        val f = fixture()
        val id = UUID.randomUUID()
        val first = f.service.create(userId, command(id))

        val replay = f.service.create(userId, command(id, number = "lo3912"))

        assertFalse(replay.created)
        assertEquals(first.activity!!.id, replay.activity!!.id)
        assertEquals(1, f.repository.saved.size)
    }

    @Test
    fun `a replay is still accepted after the flight was later corrected to another status`() {
        val f = fixture()
        val id = UUID.randomUUID()
        f.service.create(userId, command(id, status = FlightStatus.PLANNED))
        f.repository.saved[0] = f.repository.saved[0].copy(status = FlightStatus.COMPLETED)

        assertFalse(f.service.create(userId, command(id, status = FlightStatus.PLANNED)).created)
    }

    @Test
    fun `the same request id with a different flight is a conflict`() {
        val f = fixture()
        val id = UUID.randomUUID()
        f.service.create(userId, command(id))

        assertFailsWith<ConflictException> { f.service.create(userId, command(id, number = "LO3000")) }
        assertFailsWith<ConflictException> { f.service.create(userId, command(id, arr = ManualFlightMoment("2026-12-20T08:10"))) }
        assertEquals(1, f.repository.saved.size)
    }

    @Test
    fun `an overlap with another activity is a conflict and nothing is saved or shifted`() {
        val existing = ActivityInterval(
            ActivityId("other"), UserId(userId.toString()), ActivityKind.FLIGHT, ActivityStatus.COMPLETED,
            TemporalRange(Instant.parse("2026-12-20T06:00:00Z").toEpochMilli(), Instant.parse("2026-12-20T09:00:00Z").toEpochMilli())
        )
        val f = fixture(listOf(existing))

        assertFailsWith<ConflictException> { f.service.create(userId, command()) }
        assertTrue(f.repository.saved.isEmpty())
    }

    @Test
    fun `status rules - planned in the past is allowed, completed may not land in the future, other statuses are refused`() {
        val f = fixture()
        assertTrue(f.service.create(userId, command(status = FlightStatus.PLANNED)).created)

        val future = command(dep = ManualFlightMoment("2027-03-01T06:30"), arr = ManualFlightMoment("2027-03-01T08:05"), status = FlightStatus.COMPLETED)
        assertFailsWith<IllegalArgumentException> { f.service.create(userId, future) }
        assertTrue(f.service.create(userId, future.copy(clientMutationId = UUID.randomUUID(), status = FlightStatus.PLANNED)).created)

        listOf(FlightStatus.CANCELLED, FlightStatus.DIVERTED, FlightStatus.UNCONFIRMED).forEach {
            assertFailsWith<IllegalArgumentException> { f.service.create(userId, command(status = it)) }
        }
    }

    @Test
    fun `a completed flight landing within the clock tolerance is accepted`() {
        val f = fixture()
        val soon = command(dep = ManualFlightMoment("2027-01-10T14:00"), arr = ManualFlightMoment("2027-01-10T15:30"))
        assertTrue(f.service.create(userId, soon).created)
    }

    @Test
    fun `times must be ordered in real time and a flight cannot be absurdly long`() {
        val f = fixture()
        assertFailsWith<IllegalArgumentException> { f.service.create(userId, command(arr = ManualFlightMoment("2026-12-20T06:30"))) }
        assertFailsWith<IllegalArgumentException> { f.service.create(userId, command(arr = ManualFlightMoment("2026-12-20T05:00"))) }
        assertFailsWith<IllegalArgumentException> { f.service.create(userId, command(arr = ManualFlightMoment("2026-12-22T08:05"))) }
        assertTrue(f.repository.saved.isEmpty())
    }

    @Test
    fun `an ambiguous or missing local time needs an explicit offset and is never guessed`() {
        val f = fixture()
        // 2026-10-25 02:30 happens twice in Poland; 2026-03-29 02:30 does not exist.
        val ambiguous = command(dep = ManualFlightMoment("2026-10-25T02:30"), arr = ManualFlightMoment("2026-10-25T04:30"))
        assertFailsWith<IllegalArgumentException> { f.service.create(userId, ambiguous) }
        assertFailsWith<IllegalArgumentException> {
            f.service.create(userId, command(dep = ManualFlightMoment("2026-03-29T02:30"), arr = ManualFlightMoment("2026-03-29T04:30")))
        }
        val earlier = f.service.create(userId, ambiguous.copy(departure = ManualFlightMoment("2026-10-25T02:30", "+02:00")))
        assertEquals(Instant.parse("2026-10-25T00:30:00Z"), earlier.activity!!.candidate.scheduledDeparture.instant)
        assertFailsWith<IllegalArgumentException> {
            f.service.create(userId, ambiguous.copy(clientMutationId = UUID.randomUUID(), departure = ManualFlightMoment("2026-10-25T02:30", "+05:00")))
        }
    }

    @Test
    fun `airport and field validation`() {
        val f = fixture()
        assertFailsWith<NotFoundException> { f.service.create(userId, command(destination = "ZZZ")) }
        assertFailsWith<IllegalArgumentException> { f.service.create(userId, command(destination = "KRK")) }
        assertFailsWith<IllegalArgumentException> { f.service.create(userId, command(destination = "NOZ")) } // airport without a time zone
        assertFailsWith<IllegalArgumentException> { f.service.create(userId, command(number = "!!")) }
        assertFailsWith<IllegalArgumentException> { f.service.create(userId, command(dep = ManualFlightMoment("20 Dec 2026"))) }
        assertFailsWith<IllegalArgumentException> { f.service.create(userId, command(dep = ManualFlightMoment("2026-12-20T06:30", "banana"))) }
        assertTrue(f.repository.saved.isEmpty())
    }

    private fun dateOnly(
        id: UUID = UUID.randomUUID(), number: String? = null, dep: String = "2019-08-14", arr: String = "2019-08-14",
        status: FlightStatus = FlightStatus.COMPLETED
    ) = ManualFlightCommand(
        id, number, "KRK", "FRA", ManualFlightMoment(dep), ManualFlightMoment(arr), status,
        io.tripventory.aviation.domain.FlightTimePrecision.DATE_ONLY
    )

    @Test
    fun `a date-only flight is stored without times or a number and takes no timeline window`() {
        val f = fixture(listOf(
            ActivityInterval(ActivityId("x"), UserId(userId.toString()), ActivityKind.FLIGHT, ActivityStatus.COMPLETED,
                TemporalRange(Instant.parse("2019-08-14T00:00:00Z").toEpochMilli(), Instant.parse("2019-08-14T23:00:00Z").toEpochMilli()))
        ))

        val result = f.service.create(userId, dateOnly())

        assertTrue(result.created)
        assertEquals(null, result.activity)
        assertEquals(null, result.flightNumber)
        assertEquals(java.time.LocalDate.parse("2019-08-14"), result.dateOnly!!.departureDate)
        assertEquals(1, f.repository.dateOnly.size)
        assertTrue(f.repository.saved.isEmpty(), "no timed flight row, so no fabricated instant")
    }

    @Test
    fun `a date-only replay is idempotent and a different payload under the same id conflicts`() {
        val f = fixture()
        val id = UUID.randomUUID()
        val first = f.service.create(userId, dateOnly(id))

        val replay = f.service.create(userId, dateOnly(id))
        assertFalse(replay.created)
        assertEquals(first.id, replay.id)
        assertFailsWith<ConflictException> { f.service.create(userId, dateOnly(id, dep = "2019-08-15", arr = "2019-08-15")) }
    }

    @Test
    fun `a date-only flight must be completed, ordered, not in the future and without an offset`() {
        val f = fixture()
        assertFailsWith<IllegalArgumentException> { f.service.create(userId, dateOnly(status = FlightStatus.PLANNED)) }
        assertFailsWith<IllegalArgumentException> { f.service.create(userId, dateOnly(dep = "2019-08-15", arr = "2019-08-14")) }
        assertFailsWith<IllegalArgumentException> { f.service.create(userId, dateOnly(dep = "2019-08-14", arr = "2019-08-17")) }
        assertFailsWith<IllegalArgumentException> { f.service.create(userId, dateOnly(dep = "2027-06-01", arr = "2027-06-01")) }
        assertFailsWith<IllegalArgumentException> { f.service.create(userId, dateOnly(dep = "2019-08-14T10:00", arr = "2019-08-14T11:00")) }
        assertFailsWith<IllegalArgumentException> { f.service.create(userId, dateOnly(number = "XX")) }
    }

    @Test
    fun `month and year historical flights persist closed spans without fake dates and reject planned or future uses`() {
        val f = fixture()
        val monthId = UUID.randomUUID()
        val monthResult = f.service.create(
            userId,
            ManualFlightCommand(
                clientMutationId = monthId,
                flightNumber = null,
                originIata = "KRK",
                destinationIata = "FRA",
                departure = null,
                arrival = null,
                status = FlightStatus.COMPLETED,
                timePrecision = io.tripventory.aviation.domain.FlightTimePrecision.MONTH,
                departureSpanStart = "2024-03-01",
                departureSpanEnd = "2024-03-31",
            )
        )
        assertTrue(monthResult.created)
        assertEquals(io.tripventory.aviation.domain.FlightTimePrecision.MONTH, monthResult.dateOnly!!.timePrecision)
        assertEquals(null, monthResult.dateOnly!!.departureDate)
        assertEquals(java.time.LocalDate.parse("2024-03-01"), monthResult.dateOnly!!.departureSpanStart)
        assertEquals(java.time.LocalDate.parse("2024-03-31"), monthResult.dateOnly!!.departureSpanEnd)

        // Idempotent replay succeeds; different span under same mutation ID conflicts.
        assertFalse(f.service.create(userId, ManualFlightCommand(
            monthId, null, "KRK", "FRA", null, null, FlightStatus.COMPLETED,
            io.tripventory.aviation.domain.FlightTimePrecision.MONTH, departureSpanStart = "2024-03-01", departureSpanEnd = "2024-03-31"
        )).created)
        assertFailsWith<ConflictException> {
            f.service.create(userId, ManualFlightCommand(
                monthId, null, "KRK", "FRA", null, null, FlightStatus.COMPLETED,
                io.tripventory.aviation.domain.FlightTimePrecision.MONTH, departureSpanStart = "2024-04-01", departureSpanEnd = "2024-04-30"
            ))
        }

        val yearResult = f.service.create(
            userId,
            ManualFlightCommand(
                clientMutationId = UUID.randomUUID(),
                flightNumber = "LO3912",
                originIata = "KRK",
                destinationIata = "FRA",
                departure = null,
                arrival = null,
                status = FlightStatus.COMPLETED,
                timePrecision = io.tripventory.aviation.domain.FlightTimePrecision.YEAR,
                carrierCode = "LO",
                departureSpanStart = "2024-01-01",
                departureSpanEnd = "2024-12-31",
            )
        )
        assertTrue(yearResult.created)
        assertEquals(io.tripventory.aviation.domain.FlightTimePrecision.YEAR, yearResult.dateOnly!!.timePrecision)

        // Planned, future, non-closed span, and legacy date payloads are rejected.
        assertFailsWith<IllegalArgumentException> {
            f.service.create(userId, ManualFlightCommand(
                UUID.randomUUID(), null, "KRK", "FRA", null, null, FlightStatus.PLANNED,
                io.tripventory.aviation.domain.FlightTimePrecision.MONTH, departureSpanStart = "2024-03-01", departureSpanEnd = "2024-03-31"
            ))
        }
        assertFailsWith<IllegalArgumentException> {
            f.service.create(userId, ManualFlightCommand(
                UUID.randomUUID(), null, "KRK", "FRA", null, null, FlightStatus.COMPLETED,
                io.tripventory.aviation.domain.FlightTimePrecision.MONTH, departureSpanStart = "2024-03-01", departureSpanEnd = "2024-03-15"
            ))
        }
        assertFailsWith<IllegalArgumentException> {
            f.service.create(userId, ManualFlightCommand(
                UUID.randomUUID(), null, "KRK", "FRA", null, null, FlightStatus.COMPLETED,
                io.tripventory.aviation.domain.FlightTimePrecision.YEAR, departureSpanStart = "2028-01-01", departureSpanEnd = "2028-12-31"
            ))
        }
        assertFailsWith<IllegalArgumentException> {
            f.service.create(userId, ManualFlightCommand(
                UUID.randomUUID(), null, "KRK", "FRA", ManualFlightMoment("2024-03-01"), ManualFlightMoment("2024-03-01"), FlightStatus.COMPLETED,
                io.tripventory.aviation.domain.FlightTimePrecision.MONTH, departureSpanStart = "2024-03-01", departureSpanEnd = "2024-03-31"
            ))
        }
    }

    private class FakeRepository(private val intervals: List<ActivityInterval>) : FlightActivityRepository {
        val saved = mutableListOf<FlightActivity>()
        val dateOnly = mutableListOf<io.tripventory.aviation.domain.DateOnlyFlight>()
        val routes = mutableMapOf<UUID, Pair<UUID, UUID>>()
        val locked = mutableListOf<UUID>()
        val deletedCandidateIds = mutableSetOf<String>()
        override fun candidateIdUsed(userId: UUID, providerCode: String, candidateId: String) =
            candidateId in deletedCandidateIds || findByProviderCandidate(userId, providerCode, candidateId) != null
        override fun lockUserTimeline(userId: UUID) { locked += userId }
        override fun findByProviderCandidate(userId: UUID, providerCode: String, candidateId: String) =
            saved.firstOrNull { it.userId == userId && it.candidate.providerCode == providerCode && it.candidate.candidateId == candidateId }
        override fun findActiveTimelineIntervals(userId: UUID) = intervals + saved.filter { it.userId == userId }.map {
            ActivityInterval(
                ActivityId(it.id.toString()), UserId(it.userId.toString()), ActivityKind.FLIGHT, ActivityStatus.valueOf(it.status.name),
                TemporalRange(it.candidate.scheduledDeparture.instant.toEpochMilli(), it.candidate.scheduledArrival.instant.toEpochMilli())
            )
        }
        override fun findRelationsForUser(userId: UUID): List<ActivityRelation> = emptyList()
        override fun findDateOnlyByCandidate(userId: UUID, providerCode: String, candidateId: String) =
            dateOnly.firstOrNull { it.userId == userId && it.candidateId == candidateId }
        override fun saveDateOnly(flight: io.tripventory.aviation.domain.DateOnlyFlight, originAirportId: UUID, destinationAirportId: UUID, providerCode: String, dataQualityLabel: String) =
            flight.also { dateOnly += it; routes[it.id] = originAirportId to destinationAirportId }
        override fun saveWithAirports(activity: FlightActivity, originAirportId: UUID, destinationAirportId: UUID): FlightActivity =
            save(activity).also { routes[it.id] = originAirportId to destinationAirportId }
        override fun scheduledAirportIds(userId: UUID, flightId: UUID): Pair<UUID, UUID>? =
            routes[flightId]?.takeIf { saved.any { it.id == flightId && it.userId == userId } || dateOnly.any { it.id == flightId && it.userId == userId } }
        override fun save(activity: FlightActivity): FlightActivity = activity.also { saved += it }
        override fun findAllForUser(userId: UUID) = saved.filter { it.userId == userId }
        override fun findByIdForUser(userId: UUID, flightId: UUID) = saved.firstOrNull { it.userId == userId && it.id == flightId }
    }

    private object NoLineage : AirportCodeLineage {
        override fun holdings(iata: String) = emptyList<IataHolding>()
        override fun closure(airportId: UUID): ConfirmedClosure? = null
        override fun iataOn(airportId: UUID, date: java.time.LocalDate): String? = null
    }

    private companion object {
        private fun airport(code: String, zone: String?) = Airport(
            UUID.nameUUIDFromBytes(code.toByteArray()), code, null, "$code Airport", null, null, null, null, "ACTIVE", zone
        )
        val catalog = object : AirportCatalog {
            private val airports = listOf(airport("KRK", "Europe/Warsaw"), airport("FRA", "Europe/Berlin"), airport("NOZ", null)).associateBy { it.iataCode }
            override fun findByIataCode(iataCode: String) = airports[iataCode]
            override fun search(query: String, limit: Int, languageTag: String) = emptyList<Airport>()
        }
    }
}
